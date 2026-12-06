"""Digital-life foundations for Shraddha AI.

This module provides bounded self-healing, verified update staging, and encrypted
memory backup/restore primitives. It deliberately does not execute arbitrary
model-generated code, overwrite live memory during restore, or install unsigned
updates. Integrators must register explicit health checks and recovery handlers.
"""
from __future__ import annotations

import base64
import hashlib
import json
import os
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
                results.append(HealthResult(name, healthy, str(detail)[:500], time.time()))
            except Exception as exc:
                results.append(HealthResult(name, False, f"diagnostic error: {exc}"[:500], time.time()))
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
                detail = repair()
                results.append(RepairResult(health.component, True, str(detail)[:500]))
            except Exception as exc:
                results.append(RepairResult(health.component, False, f"repair failed: {exc}"[:500]))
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
        version = payload["version"]
        digest = payload["artifact_sha256"]
        if not isinstance(version, str) or not version or len(version) > 64:
            raise DigitalLifeError("Invalid release version.")
        if not isinstance(digest, str) or len(digest) != 64 or any(c not in "0123456789abcdef" for c in digest.lower()):
            raise DigitalLifeError("Invalid artifact SHA-256.")
        try:
            public_key = Ed25519PublicKey.from_public_bytes(base64.b64decode(public_key_b64, validate=True))
            signature = base64.b64decode(signature_b64, validate=True)
            canonical = json.dumps(payload, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
            public_key.verify(signature, canonical)
        except (ValueError, InvalidSignature) as exc:
            raise DigitalLifeError("Release signature verification failed.") from exc

        artifact = Path(artifact_path)
        if not artifact.is_file() or artifact.is_symlink():
            raise DigitalLifeError("Release artifact is not a regular file.")
        hasher = hashlib.sha256()
        with artifact.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                hasher.update(chunk)
        if hasher.hexdigest() != digest.lower():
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
        staging = Path(staging_root).resolve()
        staging.mkdir(parents=True, exist_ok=True)
        target_dir = Path(tempfile.mkdtemp(prefix="release-", dir=staging))
        target = target_dir / source.name
        shutil.copyfile(source, target)
        actual = hashlib.sha256(target.read_bytes()).hexdigest()
        if actual != expected_sha256.lower():
            shutil.rmtree(target_dir, ignore_errors=True)
            raise DigitalLifeError("Staged artifact failed digest verification.")
        return target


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
                    continue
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

        with tempfile.SpooledTemporaryFile(max_size=16 * 1024 * 1024) as buffer:
            with zipfile.ZipFile(buffer, "w", compression=zipfile.ZIP_DEFLATED) as archive:
                manifest = {"version": _ARCHIVE_VERSION, "created_at": int(time.time()), "files": []}
                for path, relative in files:
                    data = path.read_bytes()
                    manifest["files"].append({"path": relative, "size": len(data), "sha256": hashlib.sha256(data).hexdigest()})
                    archive.writestr(relative, data)
                archive.writestr("SHRADDHA-MANIFEST.json", json.dumps(manifest, separators=(",", ":")))
            buffer.seek(0)
            plaintext = buffer.read(_MAX_ARCHIVE_BYTES + 1)
        if len(plaintext) > _MAX_ARCHIVE_BYTES:
            raise DigitalLifeError("Compressed memory archive exceeds size limit.")
        encrypted = _ARCHIVE_MAGIC + salt + nonce + AESGCM(key).encrypt(nonce, plaintext, _ARCHIVE_MAGIC)
        temporary = output.with_name(output.name + ".tmp")
        try:
            with temporary.open("xb") as stream:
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
        return {"path": str(output), "files": len(files), "plaintext_bytes": total,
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
        staging = Path(staging_root).resolve()
        staging.mkdir(parents=True, exist_ok=True)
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
