"""Digital-life foundations for Shraddha AI.

This module provides bounded self-healing, verified update staging, and encrypted
memory backup/restore primitives. It deliberately does not execute arbitrary
model-generated code, overwrite live memory during restore, or install unsigned
updates. Integrators must register explicit health checks and recovery handlers.
"""
from __future__ import annotations

import base64
from contextlib import contextmanager
import hashlib
import json
import os
import re
import shutil
import stat
import tempfile
import time
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
from typing import Callable, Iterable, Mapping

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.scrypt import Scrypt

_ARCHIVE_MAGIC = b"SHRADDHA-MEMORY-V1\x00"
_ARCHIVE_VERSION = 1
_MAX_ARCHIVE_BYTES = 256 * 1024 * 1024
_MAX_FILES = 20_000
_MAX_FILE_BYTES = 32 * 1024 * 1024
_MAX_TOTAL_BYTES = 512 * 1024 * 1024
_EXCLUDED_PARTS = {
    ".git", "__pycache__", "node_modules", ".venv", "venv",
    "cookies", "browser-profile", "browserprofile", "cache",
}
_EXCLUDED_NAMES = {
    ".env", ".env.local", "credentials.json", "secrets.json",
    "id_rsa", "id_ed25519", "device-token", "device_token",
}


class DigitalLifeError(RuntimeError):
    """Base error for safe digital-life operations."""


@dataclass(frozen=True)
class HealthResult:
    component: str
    healthy: bool
    detail: str
    checked_at: float


@dataclass(frozen=True)
class RepairResult:
    component: str
    repaired: bool
    detail: str


class HealthSupervisor:
    """Runs registered diagnostics and only invokes explicitly registered repairs."""

    def __init__(self) -> None:
        self._checks: dict[str, Callable[[], tuple[bool, str]]] = {}
        self._repairs: dict[str, Callable[[], str]] = {}

    def register(self, component: str, check: Callable[[], tuple[bool, str]],
                 repair: Callable[[], str] | None = None) -> None:
        key = self._valid_name(component)
        if key in self._checks:
            raise ValueError(f"Health component already registered: {key}")
        self._checks[key] = check
        if repair is not None:
            self._repairs[key] = repair

    @staticmethod
    def _safe_detail(value: object, limit: int = 500) -> str:
        """Bound diagnostics and redact common credential-bearing fragments."""
        detail = str(value)
        detail = re.sub(
            r"(?i)\b(password|passcode|otp|pin|api[_ -]?key|access[_ -]?token|refresh[_ -]?token|secret|authorization)\b(\s*[:=]\s*)([^\s,;]+)",
            r"\1\2[REDACTED]", detail,
        )
        detail = re.sub(r"(?i)\bBearer\s+[^\s,;]+", "Bearer [REDACTED]", detail)
        return detail[:max(0, min(limit, 500))]

    @staticmethod
    def _valid_name(value: str) -> str:
        if not isinstance(value, str) or not value or len(value) > 80:
            raise ValueError("Component names must be 1-80 characters.")
        if any(ch not in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_." for ch in value):
            raise ValueError("Invalid component name.")
        return value

    def inspect(self) -> list[HealthResult]:
        results: list[HealthResult] = []
        for name, check in tuple(self._checks.items()):
            try:
                healthy, detail = check()
                if type(healthy) is not bool:
                    raise TypeError("Health check must return (bool, detail).")
                results.append(HealthResult(name, healthy, self._safe_detail(detail), time.time()))
            except Exception as exc:
                results.append(HealthResult(name, False, self._safe_detail(f"diagnostic error: {exc}"), time.time()))
        return results

    def repair_unhealthy(self) -> list[RepairResult]:
        """Repair only known components with locally registered, bounded handlers."""
        results: list[RepairResult] = []
        for health in self.inspect():
            if health.healthy:
                continue
            repair = self._repairs.get(health.component)
            if repair is None:
                results.append(RepairResult(health.component, False, "No approved repair handler; manual recovery required."))
                continue
            try:
                repair_detail = self._safe_detail(repair(), 350)
                # A repair handler's return value is not proof of recovery. Re-run
                # the registered diagnostic and report success only when it passes.
                check = self._checks[health.component]
                healthy, check_detail = check()
                if type(healthy) is not bool:
                    raise TypeError("Health check must return (bool, detail).")
                if healthy:
                    results.append(RepairResult(
                        health.component, True,
                        self._safe_detail(f"{repair_detail}; verified healthy: {check_detail}"),
                    ))
                else:
                    results.append(RepairResult(
                        health.component, False,
                        self._safe_detail(f"repair did not restore health: {check_detail}"),
                    ))
            except Exception as exc:
                results.append(RepairResult(health.component, False, self._safe_detail(f"repair/recheck failed: {exc}")))
        return results


class SignedReleaseVerifier:
    """Verifies signed release metadata and artifact digest before installation."""

    @staticmethod
    def verify(manifest: Mapping[str, object], signature_b64: str,
               public_key_b64: str, artifact_path: str | Path) -> dict:
        if not isinstance(manifest, Mapping):
            raise DigitalLifeError("Release manifest must be an object.")
        payload = dict(manifest)
        required = {"product", "version", "artifact_sha256", "min_schema"}
        if not required.issubset(payload):
            raise DigitalLifeError("Release manifest is missing required fields.")
        if payload["product"] != "ShraddhaAI":
            raise DigitalLifeError("Release product identity mismatch.")
        min_schema = payload["min_schema"]
        if type(min_schema) is not int or not 1 <= min_schema <= 1_000_000:
            raise DigitalLifeError("Release manifest minimum schema version is invalid.")
        version = payload["version"]
        digest = payload["artifact_sha256"]
        if not isinstance(version, str) or not version or len(version) > 64:
            raise DigitalLifeError("Invalid release version.")
        if not isinstance(digest, str) or len(digest) != 64 or any(c not in "0123456789abcdef" for c in digest.lower()):
            raise DigitalLifeError("Invalid artifact SHA-256.")
        if (not isinstance(public_key_b64, str) or len(public_key_b64) > 64 or
                not isinstance(signature_b64, str) or len(signature_b64) > 128):
            raise DigitalLifeError("Release public key or signature encoding is invalid.")
        try:
            public_key_bytes = base64.b64decode(public_key_b64, validate=True)
            signature_bytes = base64.b64decode(signature_b64, validate=True)
            if len(public_key_bytes) != 32 or len(signature_bytes) != 64:
                raise ValueError("Unexpected Ed25519 key or signature length.")
            canonical = json.dumps(
                payload, sort_keys=True, separators=(",", ":"), ensure_ascii=False
            ).encode("utf-8")
            if len(canonical) > 64 * 1024:
                raise ValueError("Release manifest exceeds the 64 KiB limit.")
            public_key = Ed25519PublicKey.from_public_bytes(public_key_bytes)
            public_key.verify(signature_bytes, canonical)
        except (ValueError, TypeError, UnicodeError, InvalidSignature) as exc:
            raise DigitalLifeError("Release signature verification failed.") from exc
        artifact = Path(artifact_path)
        actual_digest = VerifiedReleaseActivator._sha256_file(artifact)
        if actual_digest != digest.lower():
            raise DigitalLifeError("Release artifact digest mismatch.")
        return {"product": "ShraddhaAI", "version": version, "artifact_sha256": digest.lower(), "verified": True}

    @staticmethod
    def stage(artifact_path: str | Path, staging_root: str | Path,
              expected_sha256: str) -> Path:
        """Copy a previously verified artifact into a fresh staging directory."""
        source = Path(artifact_path)
        if not source.is_file() or source.is_symlink():
            raise DigitalLifeError("Only a regular verified artifact can be staged.")
        if not isinstance(expected_sha256, str) or len(expected_sha256) != 64:
            raise DigitalLifeError("Invalid expected digest.")
        requested_staging = Path(staging_root).expanduser()
        if requested_staging.is_symlink():
            raise DigitalLifeError("Release staging directory cannot be a symbolic link.")
        requested_staging.mkdir(parents=True, exist_ok=True)
        staging = requested_staging.resolve()
        if not staging.is_dir():
            raise DigitalLifeError("Release staging path must be a directory.")
        target_dir = Path(tempfile.mkdtemp(prefix="release-", dir=staging))
        target = target_dir / source.name
        try:
            VerifiedReleaseActivator._sha256_file(source)
            shutil.copyfile(source, target)
            actual = VerifiedReleaseActivator._sha256_file(target)
            if actual != expected_sha256.lower():
                raise DigitalLifeError("Staged artifact failed digest verification.")
        except Exception:
            shutil.rmtree(target_dir, ignore_errors=True)
            raise
        return target


class ReleaseTrustStore:
    """Pinned Ed25519 release keys with old-key-authorized rotation.

    The initial key map must come from a trusted application distribution channel
    (for example, a pinned key shipped with the signed app). A manifest cannot
    introduce its own trust key. Rotations are signed by an already trusted key.
    Persistence and platform keystore protection belong to the platform adapter.
    """

    def __init__(self, trusted_keys: Mapping[str, str]):
        if not isinstance(trusted_keys, Mapping) or not trusted_keys:
            raise DigitalLifeError("At least one pinned release key is required.")
        self._keys: dict[str, str] = {}
        for key_id, encoded in trusted_keys.items():
            self._validate_key_id(key_id)
            self._decode_public_key(encoded)
            self._keys[key_id] = encoded

    @staticmethod
    def _validate_key_id(key_id: str) -> None:
        if (not isinstance(key_id, str) or not key_id or len(key_id) > 64
                or any(ch not in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_." for ch in key_id)):
            raise DigitalLifeError("Invalid release key identifier.")

    @staticmethod
    def _decode_public_key(encoded: str) -> Ed25519PublicKey:
        try:
            raw = base64.b64decode(encoded, validate=True)
            if len(raw) != 32:
                raise ValueError("Ed25519 public keys must be 32 bytes.")
            return Ed25519PublicKey.from_public_bytes(raw)
        except (TypeError, ValueError) as exc:
            raise DigitalLifeError("Invalid pinned Ed25519 public key.") from exc

    def verify_release(self, manifest: Mapping[str, object], signature_b64: str,
                       key_id: str, artifact_path: str | Path) -> dict:
        self._validate_key_id(key_id)
        encoded = self._keys.get(key_id)
        if encoded is None:
            raise DigitalLifeError("Release signing key is not trusted.")
        if not isinstance(manifest, Mapping) or manifest.get("signing_key_id") != key_id:
            raise DigitalLifeError("Release manifest signing key identity mismatch.")
        return SignedReleaseVerifier.verify(manifest, signature_b64, encoded, artifact_path)

    def rotate_key(self, *, old_key_id: str, new_key_id: str,
                   new_public_key_b64: str, rotation_signature_b64: str) -> None:
        """Add a key only when the currently pinned old key signs the exact rotation."""
        self._validate_key_id(old_key_id)
        self._validate_key_id(new_key_id)
        if old_key_id == new_key_id or new_key_id in self._keys:
            raise DigitalLifeError("Release key rotation must introduce a new key identifier.")
        old_encoded = self._keys.get(old_key_id)
        if old_encoded is None:
            raise DigitalLifeError("Release rotation signer is not trusted.")
        self._decode_public_key(new_public_key_b64)
        rotation = {
            "product": "ShraddhaAI",
            "purpose": "release-key-rotation",
            "old_key_id": old_key_id,
            "new_key_id": new_key_id,
            "new_public_key_b64": new_public_key_b64,
        }
        canonical = json.dumps(rotation, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        try:
            signature = base64.b64decode(rotation_signature_b64, validate=True)
            self._decode_public_key(old_encoded).verify(signature, canonical)
        except (ValueError, InvalidSignature) as exc:
            raise DigitalLifeError("Release key rotation signature verification failed.") from exc
        self._keys[new_key_id] = new_public_key_b64

    def trusted_key_ids(self) -> tuple[str, ...]:
        return tuple(sorted(self._keys))


class VerifiedReleaseActivator:
    """Explicitly activates verified immutable release slots with rollback metadata.

    This is a filesystem-level activation primitive, not an OS installer. The host
    application must call activate only after user/administrator approval and must
    pin the state directory to an application-owned location.
    """

    def __init__(self, releases_root: str | Path):
        requested_root = Path(releases_root).expanduser()
        if requested_root.is_symlink():
            raise DigitalLifeError("Release root cannot be a symbolic link.")
        requested_root.mkdir(parents=True, exist_ok=True)
        if not requested_root.is_dir():
            raise DigitalLifeError("Release root must be a real application-owned directory.")
        self.root = requested_root.resolve()
        self._state = self.root / "activation.json"
        self._lock = self.root / ".activation.lock"

    @staticmethod
    def _sha256_file(path: Path) -> str:
        if not path.is_file() or path.is_symlink() or path.stat().st_size > 200 * 1024 * 1024:
            raise DigitalLifeError("Release artifact is missing, unsafe, or exceeds the 200 MiB limit.")
        digest = hashlib.sha256()
        with path.open("rb") as stream:
            buffer = bytearray(64 * 1024)
            try:
                while True:
                    count = stream.readinto(buffer)
                    if not count:
                        break
                    digest.update(memoryview(buffer)[:count])
            finally:
                buffer[:] = b"\\0" * len(buffer)
        return digest.hexdigest()

    @staticmethod
    def _version(value: str) -> str:
        import re
        if not isinstance(value, str) or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+-]{0,63}", value):
            raise DigitalLifeError("Invalid release version identifier.")
        if value in {".", ".."} or ".." in value.split("/"):
            raise DigitalLifeError("Unsafe release version identifier.")
        return value

    def _read_state(self) -> dict:
        if not self._state.exists():
            return {"active": None, "previous": None, "history": []}
        if self._state.is_symlink() or not self._state.is_file():
            raise DigitalLifeError("Release activation state is unsafe.")
        try:
            state = json.loads(self._state.read_text(encoding="utf-8"))
        except Exception as exc:
            raise DigitalLifeError("Release activation state is corrupt.") from exc
        if (not isinstance(state, dict) or
                set(state) != {"active", "previous", "history"} or
                not isinstance(state["history"], list) or len(state["history"]) > 100):
            raise DigitalLifeError("Release activation state has an invalid schema.")
        for key in ("active", "previous"):
            if state[key] is not None:
                self._version(state[key])
        for item in state["history"]:
            self._version(item)
        return state

    def _write_state(self, state: dict) -> None:
        temporary = self.root / ("activation-" + os.urandom(8).hex() + ".tmp")
        payload = json.dumps(state, sort_keys=True, separators=(",", ":"))
        try:
            with temporary.open("x", encoding="utf-8") as stream:
                try:
                    os.chmod(temporary, 0o600)
                except OSError:
                    pass
                stream.write(payload)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temporary, self._state)
            try:
                directory_fd = os.open(self.root, getattr(os, "O_DIRECTORY", 0) | os.O_RDONLY)
                try:
                    os.fsync(directory_fd)
                finally:
                    os.close(directory_fd)
            except OSError:
                pass
        finally:
            if temporary.exists():
                temporary.unlink()

    @contextmanager
    def _exclusive_lock(self):
        """Serialize activation metadata and immutable-slot changes across processes."""
        if self._lock.is_symlink():
            raise DigitalLifeError("Release activation lock cannot be a symbolic link.")
        flags = os.O_CREAT | os.O_RDWR | getattr(os, "O_NOFOLLOW", 0)
        if os.name == "nt":
            flags |= getattr(os, "O_BINARY", 0)
        try:
            descriptor = os.open(self._lock, flags, 0o600)
        except OSError as exc:
            raise DigitalLifeError("Release activation lock could not be opened safely.") from exc
        try:
            import stat
            if not stat.S_ISREG(os.fstat(descriptor).st_mode):
                raise DigitalLifeError("Release activation lock must be a regular file.")
            os.chmod(self._lock, 0o600)
            with os.fdopen(descriptor, "r+b") as stream:
                descriptor = -1
                if os.name == "nt":
                    import msvcrt
                    stream.seek(0, os.SEEK_END)
                    if stream.tell() == 0:
                        stream.write(b"\\0")
                        stream.flush()
                    stream.seek(0)
                    msvcrt.locking(stream.fileno(), msvcrt.LK_LOCK, 1)
                    try:
                        yield
                    finally:
                        stream.seek(0)
                        msvcrt.locking(stream.fileno(), msvcrt.LK_UNLCK, 1)
                else:
                    import fcntl
                    fcntl.flock(stream.fileno(), fcntl.LOCK_EX)
                    try:
                        yield
                    finally:
                        fcntl.flock(stream.fileno(), fcntl.LOCK_UN)
        finally:
            if descriptor >= 0:
                os.close(descriptor)

    def activate(self, verified_artifact: str | Path, *, version: str,
                 expected_sha256: str, approval_confirmed: bool) -> dict:
        with self._exclusive_lock():
            return self._activate_locked(
                verified_artifact, version=version,
                expected_sha256=expected_sha256,
                approval_confirmed=approval_confirmed,
            )

    def _activate_locked(self, verified_artifact: str | Path, *, version: str,
                         expected_sha256: str, approval_confirmed: bool) -> dict:
        """Install a previously verified artifact into a new immutable slot."""
        version = self._version(version)
        if approval_confirmed is not True:
            raise DigitalLifeError("Explicit activation approval is required.")
        if (not isinstance(expected_sha256, str) or len(expected_sha256) != 64 or
                any(ch not in "0123456789abcdef" for ch in expected_sha256.lower())):
            raise DigitalLifeError("Invalid expected release digest.")
        source = Path(verified_artifact)
        if not source.is_file() or source.is_symlink():
            raise DigitalLifeError("Only a regular verified staged artifact can be activated.")
        digest = self._sha256_file(source)
        if digest != expected_sha256.lower():
            raise DigitalLifeError("Staged release digest changed before activation.")
        slot = self.root / version
        if slot.exists() or slot.is_symlink():
            raise DigitalLifeError("Release slot already exists; immutable slots cannot be overwritten.")
        state = self._read_state()
        temporary_slot = Path(tempfile.mkdtemp(prefix=".release-", dir=self.root))
        try:
            target = temporary_slot / source.name
            shutil.copyfile(source, target)
            if self._sha256_file(target) != digest:
                raise DigitalLifeError("Release slot copy failed integrity verification.")
            (temporary_slot / "release.json").write_text(
                json.dumps({"version": version, "artifact": source.name, "sha256": digest},
                           sort_keys=True, separators=(",", ":")),
                encoding="utf-8",
            )
            os.replace(temporary_slot, slot)
            updated = {
                "active": version,
                "previous": state["active"],
                "history": (state["history"] + ([state["active"]] if state["active"] else []))[-100:],
            }
            self._write_state(updated)
        except Exception:
            if temporary_slot.exists():
                shutil.rmtree(temporary_slot, ignore_errors=True)
            # If state commit failed, keep the new immutable slot for diagnosis;
            # do not delete a slot that may already be referenced by durable state.
            raise
        return {"active": version, "previous": updated["previous"], "sha256": digest}

    def rollback(self, *, approval_confirmed: bool) -> dict:
        with self._exclusive_lock():
            return self._rollback_locked(approval_confirmed=approval_confirmed)

    def _rollback_locked(self, *, approval_confirmed: bool) -> dict:
        """Switch active metadata to the last known previous immutable slot."""
        if approval_confirmed is not True:
            raise DigitalLifeError("Explicit rollback approval is required.")
        state = self._read_state()
        previous = state["previous"]
        if previous is None:
            raise DigitalLifeError("No previous verified release is available for rollback.")
        slot = self.root / previous
        if slot.is_symlink() or not slot.is_dir():
            raise DigitalLifeError("Previous release slot is missing or unsafe.")
        metadata_path = slot / "release.json"
        if metadata_path.is_symlink() or not metadata_path.is_file():
            raise DigitalLifeError("Previous release metadata is missing or unsafe.")
        try:
            metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
            artifact_name = metadata["artifact"]
            if (not isinstance(artifact_name, str) or Path(artifact_name).name != artifact_name
                    or metadata["version"] != previous):
                raise ValueError("invalid slot metadata")
            artifact = slot / artifact_name
            if artifact.is_symlink() or not artifact.is_file():
                raise ValueError("missing artifact")
            if self._sha256_file(artifact) != metadata["sha256"]:
                raise ValueError("digest mismatch")
        except Exception as exc:
            raise DigitalLifeError("Previous release failed rollback integrity checks.") from exc
        self._write_state({
            "active": previous,
            "previous": state["active"],
            "history": (state["history"] + ([state["active"]] if state["active"] else []))[-100:],
        })
        return {"active": previous, "previous": state["active"], "rolled_back": True}

    def status(self) -> dict:
        with self._exclusive_lock():
            state = self._read_state()
            return {"active": state["active"], "previous": state["previous"],
                    "history": list(state["history"])}


class EncryptedMemoryArchive:
    """Password-encrypted backup of explicitly selected memory files.

    Restore extracts into a new staging directory. It never overwrites the live
    memory store; the application must review and explicitly activate the result.
    """

    @staticmethod
    def _derive_key(password: str, salt: bytes) -> bytes:
        if not isinstance(password, str) or len(password) < 12:
            raise DigitalLifeError("Use a backup password of at least 12 characters.")
        return Scrypt(salt=salt, length=32, n=2**15, r=8, p=1).derive(password.encode("utf-8"))

    @staticmethod
    def _allowed_file(path: Path) -> bool:
        if path.is_symlink() or not path.is_file():
            return False
        parts = {part.casefold() for part in path.parts}
        if parts & _EXCLUDED_PARTS or path.name.casefold() in _EXCLUDED_NAMES:
            return False
        return True

    @staticmethod
    def _read_selected_file(path: Path) -> bytes:
        """Read a selected file without following a last-moment symlink swap or unbounded growth."""
        flags = os.O_RDONLY | getattr(os, "O_BINARY", 0) | getattr(os, "O_NOFOLLOW", 0)
        try:
            descriptor = os.open(path, flags)
        except OSError as exc:
            raise DigitalLifeError("Selected memory file could not be opened safely.") from exc
        with os.fdopen(descriptor, "rb") as stream:
            metadata = os.fstat(stream.fileno())
            if not stat.S_ISREG(metadata.st_mode) or metadata.st_size > _MAX_FILE_BYTES:
                raise DigitalLifeError("Selected memory file is unsafe or exceeds the 32 MiB limit.")
            data = stream.read(_MAX_FILE_BYTES + 1)
            if len(data) > _MAX_FILE_BYTES or len(data) != metadata.st_size:
                raise DigitalLifeError("Selected memory file changed or exceeded its size limit while being read.")
            return data

    @classmethod
    def create(cls, selected_paths: Iterable[str | Path], output_path: str | Path,
               password: str) -> dict:
        """Create a portable encrypted archive from user-selected files/directories."""
        salt, nonce = os.urandom(16), os.urandom(12)
        key = cls._derive_key(password, salt)
        output = Path(output_path)
        output.parent.mkdir(parents=True, exist_ok=True)
        files: list[tuple[Path, str]] = []
        seen: set[str] = set()
        total = 0
        for item in selected_paths:
            source = Path(item).expanduser()
            if not source.exists() or source.is_symlink():
                raise DigitalLifeError(f"Selected memory path is unavailable or unsafe: {source}")
            candidates = [source] if source.is_file() else sorted(source.rglob("*"))
            for candidate in candidates:
                if not cls._allowed_file(candidate):
                    continue
                resolved = candidate.resolve()
                try:
                    relative = candidate.relative_to(source if source.is_dir() else source.parent).as_posix()
                except ValueError as exc:
                    raise DigitalLifeError("Memory path escaped selected root.") from exc
                safe = PurePosixPath(relative)
                if safe.is_absolute() or ".." in safe.parts or not safe.parts:
                    raise DigitalLifeError("Unsafe archive path.")
                if relative in seen:
                    raise DigitalLifeError(
                        f"Selected memory paths contain a duplicate archive name: {relative}"
                    )
                size = resolved.stat().st_size
                if size > _MAX_FILE_BYTES:
                    raise DigitalLifeError(f"Memory file exceeds size limit: {relative}")
                total += size
                if total > _MAX_TOTAL_BYTES or len(files) >= _MAX_FILES:
                    raise DigitalLifeError("Selected memory exceeds archive limits.")
                seen.add(relative)
                files.append((resolved, relative))
        if not files:
            raise DigitalLifeError("No eligible memory files were selected.")

        actual_total = 0
        with tempfile.SpooledTemporaryFile(max_size=16 * 1024 * 1024) as buffer:
            with zipfile.ZipFile(buffer, "w", compression=zipfile.ZIP_DEFLATED) as archive:
                manifest = {"version": _ARCHIVE_VERSION, "created_at": int(time.time()), "files": []}
                for path, relative in files:
                    data = cls._read_selected_file(path)
                    actual_total += len(data)
                    if actual_total > _MAX_TOTAL_BYTES:
                        raise DigitalLifeError("Selected memory changed and now exceeds the total archive limit.")
                    manifest["files"].append({"path": relative, "size": len(data), "sha256": hashlib.sha256(data).hexdigest()})
                    archive.writestr(relative, data)
                archive.writestr("SHRADDHA-MANIFEST.json", json.dumps(manifest, separators=(",", ":")))
            buffer.seek(0)
            plaintext = buffer.read(_MAX_ARCHIVE_BYTES + 1)
        if len(plaintext) > _MAX_ARCHIVE_BYTES:
            raise DigitalLifeError("Compressed memory archive exceeds size limit.")
        encrypted = _ARCHIVE_MAGIC + salt + nonce + AESGCM(key).encrypt(nonce, plaintext, _ARCHIVE_MAGIC)
        descriptor, temporary_name = tempfile.mkstemp(
            prefix=output.name + ".", suffix=".tmp", dir=output.parent
        )
        temporary = Path(temporary_name)
        try:
            with os.fdopen(descriptor, "wb") as stream:
                try:
                    os.chmod(temporary, 0o600)
                except OSError:
                    pass
                stream.write(encrypted)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temporary, output)
        finally:
            if temporary.exists():
                temporary.unlink()
        return {"path": str(output), "files": len(files), "plaintext_bytes": actual_total,
                "encrypted_bytes": len(encrypted), "encrypted": True}

    @classmethod
    def restore_to_staging(cls, archive_path: str | Path, staging_root: str | Path,
                           password: str) -> dict:
        """Decrypt, validate and extract to a new directory without live overwrite."""
        source = Path(archive_path)
        if not source.is_file() or source.is_symlink() or source.stat().st_size > _MAX_ARCHIVE_BYTES + 128:
            raise DigitalLifeError("Memory archive is missing, unsafe, or too large.")
        blob = source.read_bytes()
        header_len = len(_ARCHIVE_MAGIC)
        if not blob.startswith(_ARCHIVE_MAGIC) or len(blob) < header_len + 28:
            raise DigitalLifeError("Unsupported or damaged memory archive.")
        salt = blob[header_len:header_len + 16]
        nonce = blob[header_len + 16:header_len + 28]
        key = cls._derive_key(password, salt)
        try:
            plaintext = AESGCM(key).decrypt(nonce, blob[header_len + 28:], _ARCHIVE_MAGIC)
        except Exception as exc:
            raise DigitalLifeError("Memory archive password or authentication is invalid.") from exc
        requested_staging = Path(staging_root).expanduser()
        if requested_staging.is_symlink():
            raise DigitalLifeError("Memory restore staging directory cannot be a symbolic link.")
        requested_staging.mkdir(parents=True, exist_ok=True)
        staging = requested_staging.resolve()
        if not staging.is_dir():
            raise DigitalLifeError("Memory restore staging path must be a directory.")
        destination = Path(tempfile.mkdtemp(prefix="memory-restore-", dir=staging))
        total = 0
        count = 0
        try:
            with zipfile.ZipFile(__import__("io").BytesIO(plaintext), "r") as archive:
                entries = archive.infolist()
                if len(entries) > _MAX_FILES + 1:
                    raise DigitalLifeError("Memory archive contains too many entries.")
                names = set()
                for info in entries:
                    name = PurePosixPath(info.filename)
                    mode = (info.external_attr >> 16) & 0xFFFF
                    if (name.is_absolute() or ".." in name.parts or not name.parts or
                            stat.S_ISLNK(mode) or info.filename in names):
                        raise DigitalLifeError("Unsafe or duplicate path in memory archive.")
                    names.add(info.filename)
                    if info.is_dir():
                        continue
                    if info.file_size > _MAX_FILE_BYTES:
                        raise DigitalLifeError("Memory archive contains an oversized file.")
                    total += info.file_size
                    if total > _MAX_TOTAL_BYTES:
                        raise DigitalLifeError("Memory archive exceeds extraction limit.")
                    target = destination.joinpath(*name.parts)
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with archive.open(info, "r") as reader, target.open("xb") as writer:
                        shutil.copyfileobj(reader, writer, length=1024 * 1024)
                    count += 1
                manifest_path = destination / "SHRADDHA-MANIFEST.json"
                if not manifest_path.is_file():
                    raise DigitalLifeError("Memory archive manifest is missing.")
                manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
                if (not isinstance(manifest, dict) or manifest.get("version") != _ARCHIVE_VERSION
                        or not isinstance(manifest.get("files"), list)):
                    raise DigitalLifeError("Unsupported memory manifest.")
                expected: set[str] = set()
                for entry in manifest["files"]:
                    if not isinstance(entry, dict):
                        raise DigitalLifeError("Invalid memory manifest entry.")
                    relative = entry.get("path")
                    size = entry.get("size")
                    digest = entry.get("sha256")
                    if (not isinstance(relative, str) or "\\" in relative
                            or type(size) is not int or size < 0
                            or not isinstance(digest, str) or len(digest) != 64
                            or any(ch not in "0123456789abcdef" for ch in digest)):
                        raise DigitalLifeError("Invalid memory manifest entry.")
                    rel = PurePosixPath(relative)
                    if (rel.is_absolute() or ".." in rel.parts or not rel.parts
                            or relative == "SHRADDHA-MANIFEST.json" or relative in expected):
                        raise DigitalLifeError("Invalid or duplicate path in memory manifest.")
                    expected.add(relative)
                    target = destination.joinpath(*rel.parts)
                    if not target.is_file() or target.is_symlink():
                        raise DigitalLifeError("Memory manifest references a missing or unsafe file.")
                    data = target.read_bytes()
                    if len(data) != size or hashlib.sha256(data).hexdigest() != digest:
                        raise DigitalLifeError("Memory file integrity verification failed.")
                extracted = {
                    p.relative_to(destination).as_posix()
                    for p in destination.rglob("*") if p.is_file() and p != manifest_path
                }
                if extracted != expected:
                    raise DigitalLifeError("Memory archive contains unlisted or missing files.")
        except Exception:
            shutil.rmtree(destination, ignore_errors=True)
            raise
        return {"staging_path": str(destination), "files": max(0, count - 1),
                "bytes": total, "verified": True, "activated": False}


# Durable task journal -------------------------------------------------------

import sqlite3
import uuid

_TASK_STATES = {
    "queued", "running", "waiting_user", "paused",
    "completed", "cancelled", "failed", "uncertain",
}
_TASK_TRANSITIONS = {
    "queued": {"running", "cancelled"},
    "running": {"waiting_user", "paused", "completed", "cancelled", "failed", "uncertain"},
    "waiting_user": {"running", "paused", "cancelled", "failed"},
    "paused": {"running", "cancelled"},
    "uncertain": {"running", "paused", "cancelled", "failed"},
    "completed": set(),
    "cancelled": set(),
    "failed": {"queued"},
}
_SECRET_TEXT = __import__("re").compile(
    r"(?i)(password|passcode|otp|one.time.code|pin|cvv|cvc|api.?key|access.?token|refresh.?token|secret|"
    r"पासवर्ड|ओटीपी|पिन|गुप्त कुंजी|सुरक्षा कोड)"
)


@dataclass(frozen=True)
class TaskJournalRecord:
    task_id: str
    title: str
    state: str
    created_at: float
    updated_at: float
    current_step: int
    detail: str


@dataclass(frozen=True)
class TaskActionRecord:
    task_id: str
    action_id: str
    action_kind: str
    external: bool
    state: str
    payload_sha256: str
    started_at: float
    finished_at: float | None


class DurableTaskJournal:
    """SQLite-backed task/checkpoint journal with crash-safe action uncertainty.

    The journal stores task labels and hashes, never action payloads or credentials.
    A started action is never replayed automatically after a process restart: its
    outcome is marked uncertain until the operator re-observes the target system.
    """

    def __init__(self, database_path: str | Path):
        self.path = Path(database_path).expanduser()
        self.path.parent.mkdir(parents=True, exist_ok=True)
        if self.path.is_symlink():
            raise DigitalLifeError("Task journal database cannot be a symlink.")
        self._initialize()

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(str(self.path), timeout=10, isolation_level=None)
        connection.row_factory = sqlite3.Row
        connection.execute("PRAGMA foreign_keys=ON")
        connection.execute("PRAGMA busy_timeout=10000")
        return connection

    @contextmanager
    def _session(self):
        connection = self._connect()
        try:
            with connection:
                yield connection
        finally:
            connection.close()

    def _initialize(self) -> None:
        with self._session() as db:
            db.execute("PRAGMA journal_mode=WAL")
            db.execute("PRAGMA synchronous=FULL")
            db.executescript("""
                CREATE TABLE IF NOT EXISTS tasks (
                    task_id TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    state TEXT NOT NULL,
                    created_at REAL NOT NULL,
                    updated_at REAL NOT NULL,
                    current_step INTEGER NOT NULL DEFAULT 0,
                    detail TEXT NOT NULL DEFAULT ''
                );
                CREATE TABLE IF NOT EXISTS checkpoints (
                    task_id TEXT NOT NULL REFERENCES tasks(task_id) ON DELETE CASCADE,
                    step_index INTEGER NOT NULL,
                    checkpoint_key TEXT NOT NULL,
                    state TEXT NOT NULL,
                    evidence_sha256 TEXT NOT NULL DEFAULT '',
                    created_at REAL NOT NULL,
                    PRIMARY KEY(task_id, step_index, checkpoint_key)
                );
                CREATE TABLE IF NOT EXISTS actions (
                    task_id TEXT NOT NULL REFERENCES tasks(task_id) ON DELETE CASCADE,
                    action_id TEXT NOT NULL,
                    action_kind TEXT NOT NULL,
                    external INTEGER NOT NULL,
                    state TEXT NOT NULL,
                    payload_sha256 TEXT NOT NULL,
                    evidence_sha256 TEXT NOT NULL DEFAULT '',
                    started_at REAL NOT NULL,
                    finished_at REAL,
                    PRIMARY KEY(task_id, action_id)
                );
                CREATE INDEX IF NOT EXISTS idx_tasks_state_updated ON tasks(state, updated_at);
                CREATE INDEX IF NOT EXISTS idx_actions_state ON actions(state);
            """)
            action_columns = {row["name"] for row in db.execute("PRAGMA table_info(actions)").fetchall()}
            if "evidence_sha256" not in action_columns:
                db.execute("ALTER TABLE actions ADD COLUMN evidence_sha256 TEXT NOT NULL DEFAULT ''")
        try:
            os.chmod(self.path, 0o600)
        except OSError:
            pass

    @staticmethod
    def _safe_label(value: str, maximum: int, field: str) -> str:
        if not isinstance(value, str):
            raise DigitalLifeError(f"{field} must be text.")
        cleaned = " ".join(value.split())
        if not cleaned or len(cleaned) > maximum or _SECRET_TEXT.search(cleaned):
            raise DigitalLifeError(f"{field} is empty, too long, or appears to contain secret data.")
        if any(ord(char) < 32 for char in cleaned):
            raise DigitalLifeError(f"{field} contains control characters.")
        return cleaned

    @staticmethod
    def _digest(value: str) -> str:
        if not isinstance(value, str) or len(value) != 64 or any(ch not in "0123456789abcdef" for ch in value.lower()):
            raise DigitalLifeError("Expected a lowercase or uppercase SHA-256 digest.")
        return value.lower()

    def create_task(self, title: str) -> TaskJournalRecord:
        safe_title = self._safe_label(title, 120, "Task title")
        now = time.time()
        task_id = uuid.uuid4().hex
        with self._session() as db:
            db.execute(
                "INSERT INTO tasks(task_id,title,state,created_at,updated_at) VALUES(?,?,?,?,?)",
                (task_id, safe_title, "queued", now, now),
            )
        return self.get_task(task_id)

    def get_task(self, task_id: str) -> TaskJournalRecord:
        with self._session() as db:
            row = db.execute("SELECT * FROM tasks WHERE task_id=?", (task_id,)).fetchone()
        if row is None:
            raise DigitalLifeError("Task was not found.")
        return TaskJournalRecord(
            row["task_id"], row["title"], row["state"], row["created_at"],
            row["updated_at"], row["current_step"], row["detail"],
        )

    def transition(self, task_id: str, new_state: str, *, expected_state: str | None = None,
                   detail: str = "") -> TaskJournalRecord:
        if new_state not in _TASK_STATES:
            raise DigitalLifeError("Unknown task state.")
        safe_detail = "" if not detail else self._safe_label(detail, 500, "Task detail")
        now = time.time()
        with self._session() as db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("SELECT state FROM tasks WHERE task_id=?", (task_id,)).fetchone()
            if row is None:
                raise DigitalLifeError("Task was not found.")
            current = row["state"]
            if expected_state is not None and current != expected_state:
                raise DigitalLifeError("Task state changed; refresh before transitioning.")
            if new_state != current and new_state not in _TASK_TRANSITIONS.get(current, set()):
                raise DigitalLifeError(f"Invalid task transition: {current} -> {new_state}.")
            if new_state == "running" and current in {"paused", "uncertain", "waiting_user"}:
                unresolved_actions = db.execute(
                    "SELECT COUNT(*) AS n FROM actions WHERE task_id=? AND state='uncertain'",
                    (task_id,),
                ).fetchone()["n"]
                unresolved_checkpoints = db.execute(
                    "SELECT COUNT(*) AS n FROM checkpoints WHERE task_id=? AND state='uncertain'",
                    (task_id,),
                ).fetchone()["n"]
                if unresolved_actions or unresolved_checkpoints:
                    raise DigitalLifeError(
                        "Task cannot resume until every uncertain action and checkpoint is reconciled from fresh evidence."
                    )
            db.execute(
                "UPDATE tasks SET state=?,updated_at=?,detail=? WHERE task_id=?",
                (new_state, now, safe_detail, task_id),
            )
        return self.get_task(task_id)

    def add_checkpoint(self, task_id: str, step_index: int, checkpoint_key: str,
                       state: str, evidence_sha256: str = "") -> None:
        if type(step_index) is not int or not 0 <= step_index <= 10000:
            raise DigitalLifeError("Checkpoint step index is invalid.")
        key = self._safe_label(checkpoint_key, 100, "Checkpoint key")
        if state not in {"pending", "verified", "failed", "uncertain"}:
            raise DigitalLifeError("Unknown checkpoint state.")
        if state == "verified" and not evidence_sha256:
            raise DigitalLifeError("A verified checkpoint requires a fresh evidence SHA-256.")
        digest = self._digest(evidence_sha256) if evidence_sha256 else ""
        now = time.time()
        with self._session() as db:
            db.execute("BEGIN IMMEDIATE")
            task = db.execute("SELECT state FROM tasks WHERE task_id=?", (task_id,)).fetchone()
            if task is None:
                raise DigitalLifeError("Task was not found.")
            if task["state"] not in {"running", "paused", "uncertain"}:
                raise DigitalLifeError("Checkpoints can only be recorded for active or paused tasks.")
            db.execute(
                """INSERT INTO checkpoints(task_id,step_index,checkpoint_key,state,evidence_sha256,created_at)
                   VALUES(?,?,?,?,?,?)
                   ON CONFLICT(task_id,step_index,checkpoint_key) DO UPDATE SET
                   state=excluded.state,evidence_sha256=excluded.evidence_sha256,created_at=excluded.created_at""",
                (task_id, step_index, key, state, digest, now),
            )
            db.execute(
                "UPDATE tasks SET current_step=?,updated_at=? WHERE task_id=?",
                (step_index, now, task_id),
            )

    def begin_action(self, task_id: str, action_id: str, action_kind: str,
                     payload_sha256: str, *, external: bool) -> TaskActionRecord:
        if not isinstance(action_id, str) or not __import__("re").fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id):
            raise DigitalLifeError("Action ID is invalid.")
        kind = self._safe_label(action_kind, 80, "Action kind")
        digest = self._digest(payload_sha256)
        if type(external) is not bool:
            raise DigitalLifeError("External-action flag must be boolean.")
        now = time.time()
        with self._session() as db:
            db.execute("BEGIN IMMEDIATE")
            task = db.execute("SELECT state FROM tasks WHERE task_id=?", (task_id,)).fetchone()
            if task is None or task["state"] != "running":
                raise DigitalLifeError("Only a running task can begin an action.")
            try:
                db.execute(
                    """INSERT INTO actions(task_id,action_id,action_kind,external,state,payload_sha256,started_at)
                       VALUES(?,?,?,?,?,?,?)""",
                    (task_id, action_id, kind, int(external), "started", digest, now),
                )
            except sqlite3.IntegrityError as exc:
                raise DigitalLifeError("Duplicate action ID blocked; action will not be replayed.") from exc
        return TaskActionRecord(task_id, action_id, kind, external, "started", digest, now, None)

    def finish_action(self, task_id: str, action_id: str, state: str) -> None:
        if state not in {"completed", "failed", "uncertain"}:
            raise DigitalLifeError("Action result state must be completed, failed, or uncertain.")
        now = time.time()
        with self._session() as db:
            cursor = db.execute(
                "UPDATE actions SET state=?,finished_at=? WHERE task_id=? AND action_id=? AND state='started'",
                (state, now, task_id, action_id),
            )
            if cursor.rowcount != 1:
                raise DigitalLifeError("Action is missing or has already been finalized.")

    def resolve_uncertain_action(self, task_id: str, action_id: str, outcome: str,
                                 evidence_sha256: str) -> None:
        """Reconcile a possibly completed external action from fresh operator evidence.

        This records a human/system-observed outcome; it does not perform or replay
        the action. A SHA-256 evidence reference is mandatory and raw evidence is
        deliberately not stored in the journal.
        """
        if outcome not in {"completed", "failed"}:
            raise DigitalLifeError("Reconciled action outcome must be completed or failed.")
        digest = self._digest(evidence_sha256)
        now = time.time()
        with self._session() as db:
            db.execute("BEGIN IMMEDIATE")
            task = db.execute("SELECT state FROM tasks WHERE task_id=?", (task_id,)).fetchone()
            if task is None or task["state"] not in {"paused", "uncertain"}:
                raise DigitalLifeError("Uncertain actions can only be reconciled while the task is paused.")
            cursor = db.execute(
                """UPDATE actions SET state=?,evidence_sha256=?,finished_at=?
                   WHERE task_id=? AND action_id=? AND state='uncertain'""",
                (outcome, digest, now, task_id, action_id),
            )
            if cursor.rowcount != 1:
                raise DigitalLifeError("No unresolved action matched; refresh task evidence before reconciling.")

    def recover_after_restart(self) -> dict:
        """Pause interrupted tasks and mark all in-flight actions uncertain; never replay."""
        now = time.time()
        with self._session() as db:
            db.execute("BEGIN IMMEDIATE")
            rows = db.execute("SELECT task_id FROM tasks WHERE state='running'").fetchall()
            task_ids = [row["task_id"] for row in rows]
            db.execute(
                "UPDATE actions SET state='uncertain',finished_at=? WHERE state='started' AND task_id IN (SELECT task_id FROM tasks WHERE state='running')",
                (now,),
            )
            db.execute(
                "UPDATE checkpoints SET state='uncertain' WHERE state='pending' AND task_id IN "
                "(SELECT task_id FROM tasks WHERE state='running')"
            )
            db.execute(
                "UPDATE tasks SET state='paused',updated_at=?,detail=? WHERE state='running'",
                (now, "Interrupted by process restart; re-observe before resuming."),
            )
        return {"paused_tasks": task_ids, "uncertain_actions": True, "replay_performed": False}

    def list_checkpoints(self, task_id: str) -> list[dict]:
        with self._session() as db:
            rows = db.execute(
                "SELECT step_index,checkpoint_key,state,evidence_sha256,created_at FROM checkpoints "
                "WHERE task_id=? ORDER BY step_index,checkpoint_key", (task_id,)
            ).fetchall()
        return [dict(row) for row in rows]

    def list_actions(self, task_id: str) -> list[TaskActionRecord]:
        with self._session() as db:
            rows = db.execute(
                "SELECT * FROM actions WHERE task_id=? ORDER BY started_at,action_id", (task_id,)
            ).fetchall()
        return [TaskActionRecord(
            row["task_id"], row["action_id"], row["action_kind"], bool(row["external"]),
            row["state"], row["payload_sha256"], row["started_at"], row["finished_at"],
        ) for row in rows]
