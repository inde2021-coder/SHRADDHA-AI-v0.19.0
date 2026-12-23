"""Local-only, manifest-verified model library for the Shraddha PC companion.

Imports are explicit user actions. This module never downloads, executes or deserializes
model code. It stores packs under the current user's application data directory.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import tempfile
import zipfile
from pathlib import Path, PurePosixPath
from urllib.parse import urlparse

SCHEMA = "shraddha-model-pack/v1"
MAX_PACK_BYTES = 10 * 1024 * 1024 * 1024
MAX_FILES = 512
MAX_MANIFEST_BYTES = 256 * 1024
PACK_ID = re.compile(r"^[a-z0-9][a-z0-9._-]{1,63}$")
SHA256 = re.compile(r"^[a-fA-F0-9]{64}$")
TASKS = {"asr", "translation", "tts", "llm", "biometric"}
LANGUAGES = {"hi", "en", "mr", "sa", "pav"}
ENGINES = {"sherpa-onnx-nemo-ctc", "indictrans2", "indicf5", "piper-vits", "litert-lm", "onnx-runtime"}
BLOCKED_SUFFIXES = {".exe", ".dll", ".so", ".dylib", ".bat", ".cmd", ".ps1", ".sh", ".py", ".pyc", ".jar", ".dex", ".apk", ".pkl", ".pickle", ".pt", ".pth", ".ckpt", ".bin", ".joblib"}


def default_library_root() -> Path:
    """Return a per-user data directory without requiring third-party packages."""
    if os.name == "nt":
        base = Path(os.environ.get("LOCALAPPDATA") or os.environ.get("APPDATA") or Path.home() / "AppData" / "Local")
    else:
        base = Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local" / "share")
    return base / "ShraddhaAI" / "ModelLibrary"


def _safe_relative_path(raw: str) -> PurePosixPath:
    if not isinstance(raw, str) or not raw or "\\" in raw or ":" in raw:
        raise ValueError("Model manifest contains an invalid relative file path.")
    path = PurePosixPath(raw)
    if path.is_absolute() or any(part in {"", ".", ".."} for part in path.parts):
        raise ValueError("Model manifest contains an invalid relative file path; paths must remain inside the selected pack.")
    if Path(*path.parts).suffix.lower() in BLOCKED_SUFFIXES:
        raise ValueError("Executable or unsafe serialized code files are not accepted as model assets.")
    return path


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def _load_and_validate_manifest(folder: Path) -> dict:
    root = Path(folder)
    if root.is_symlink() or not root.is_dir():
        raise ValueError("Choose a real local folder, not a symbolic link.")
    manifest_path = root / "shraddha-model-pack.json"
    if manifest_path.is_symlink() or not manifest_path.is_file() or manifest_path.stat().st_size > MAX_MANIFEST_BYTES:
        raise ValueError("Pack must contain a small regular shraddha-model-pack.json manifest.")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if not isinstance(manifest, dict) or manifest.get("schema") != SCHEMA:
        raise ValueError("Unsupported model pack manifest schema.")
    pack_id = manifest.get("id")
    if not isinstance(pack_id, str) or not PACK_ID.fullmatch(pack_id):
        raise ValueError("Model pack id must use 2–64 lowercase letters, digits, dots, underscores or hyphens.")
    if manifest.get("task") not in TASKS or manifest.get("language") not in LANGUAGES:
        raise ValueError("Model pack task or language is not supported by the catalogue.")
    if manifest.get("engine") not in ENGINES:
        raise ValueError("Model pack engine is not in the supported engine allowlist.")
    for field in ("version", "license", "name"):
        value = manifest.get(field)
        if not isinstance(value, str) or not value.strip() or len(value) > 256:
            raise ValueError(f"Model pack manifest requires a valid {field}.")
    source = manifest.get("source_url")
    parsed = urlparse(source) if isinstance(source, str) else None
    if not parsed or parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError("Model pack source_url must be an HTTPS publisher/project URL.")
    if manifest.get("task") == "translation" and manifest.get("engine") == "indictrans2":
        if manifest.get("direction") not in {"en-indic", "indic-en", "indic-indic"}:
            raise ValueError("IndicTrans2 packs must declare direction as en-indic, indic-en or indic-indic.")
    files = manifest.get("files")
    if not isinstance(files, dict) or not 1 <= len(files) <= MAX_FILES:
        raise ValueError("Model pack must declare between 1 and 512 files with SHA-256 digests.")
    normalized = {}
    for raw_path, expected in files.items():
        relative = _safe_relative_path(raw_path)
        if not isinstance(expected, str) or not SHA256.fullmatch(expected):
            raise ValueError(f"Invalid SHA-256 digest for {raw_path}.")
        normalized[relative.as_posix()] = expected.lower()
    return {**manifest, "files": normalized}


def _verify_tree(folder: Path, manifest: dict) -> dict:
    root = Path(folder)
    expected = manifest["files"]
    observed = set()
    total = 0
    for current, directories, names in os.walk(root, followlinks=False):
        current_path = Path(current)
        for name in directories:
            candidate = current_path / name
            if candidate.is_symlink():
                raise ValueError("Model pack contains a symbolic-link directory.")
        for name in names:
            candidate = current_path / name
            relative = candidate.relative_to(root).as_posix()
            if candidate.is_symlink() or not candidate.is_file():
                raise ValueError("Model pack contains a symbolic link or non-regular file.")
            if relative == "shraddha-model-pack.json":
                continue
            if relative not in expected:
                raise ValueError(f"Undeclared file in model pack: {relative}")
            size = candidate.stat().st_size
            total += size
            if total > MAX_PACK_BYTES:
                raise ValueError("Model pack exceeds the 10 GiB storage safety limit.")
            if not _sha256(candidate).lower() == expected[relative]:
                raise ValueError(f"SHA-256 verification failed for {relative}.")
            observed.add(relative)
    missing = set(expected) - observed
    if missing:
        raise ValueError("Model pack is missing declared files: " + ", ".join(sorted(missing)[:8]))
    return {"files": len(observed), "size_bytes": total, "verified": True}


def install_pack(source_folder: str | Path, library_root: str | Path | None = None) -> dict:
    """Verify and atomically copy a user-selected pack. Existing pack IDs are never overwritten."""
    source = Path(source_folder).expanduser()
    manifest = _load_and_validate_manifest(source)
    verification = _verify_tree(source, manifest)
    root = Path(library_root) if library_root is not None else default_library_root()
    root.mkdir(parents=True, exist_ok=True)
    if root.is_symlink():
        raise ValueError("Model library root must not be a symbolic link.")
    free_bytes = shutil.disk_usage(root).free
    if free_bytes < verification["size_bytes"] + 100 * 1024 * 1024:
        raise OSError("Not enough free disk space for this model pack plus a 100 MiB safety reserve.")
    destination = root / manifest["id"]
    if destination.exists():
        raise FileExistsError("This model pack ID is already installed; remove it explicitly before importing a replacement.")
    staging = Path(tempfile.mkdtemp(prefix=manifest["id"] + ".importing-", dir=str(root)))
    try:
        for relative in manifest["files"]:
            source_file = source.joinpath(*PurePosixPath(relative).parts)
            target_file = staging.joinpath(*PurePosixPath(relative).parts)
            target_file.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source_file, target_file)
        shutil.copyfile(source / "shraddha-model-pack.json", staging / "shraddha-model-pack.json")
        staged_manifest = _load_and_validate_manifest(staging)
        staged_verification = _verify_tree(staging, staged_manifest)
        if staged_verification != verification:
            raise ValueError("Copied model pack did not match the source verification result.")
        os.replace(staging, destination)
    except Exception:
        shutil.rmtree(staging, ignore_errors=True)
        raise
    return {
        "id": manifest["id"], "name": manifest["name"], "task": manifest["task"],
        "language": manifest["language"], "engine": manifest["engine"],
        "version": manifest["version"], "license": manifest["license"],
        "source_url": manifest["source_url"], "direction": manifest.get("direction"),
        "file_digests": dict(manifest["files"]), **verification, "path": str(destination)
    }


def list_installed(library_root: str | Path | None = None, verify: bool = True) -> list[dict]:
    root = Path(library_root) if library_root is not None else default_library_root()
    if not root.exists():
        return []
    if root.is_symlink() or not root.is_dir():
        raise ValueError("Model library root is not a trusted directory.")
    entries = []
    for folder in sorted(root.iterdir(), key=lambda item: item.name.casefold()):
        if folder.is_symlink() or not folder.is_dir() or not PACK_ID.fullmatch(folder.name):
            continue
        try:
            manifest = _load_and_validate_manifest(folder)
            if manifest["id"] != folder.name:
                raise ValueError("Installed folder name does not match manifest ID.")
            result = _verify_tree(folder, manifest) if verify else {"verified": False}
            entries.append({
                "id": manifest["id"], "name": manifest["name"], "task": manifest["task"],
                "language": manifest["language"], "engine": manifest["engine"],
                "version": manifest["version"], "license": manifest["license"],
                "source_url": manifest["source_url"], "direction": manifest.get("direction"),
                "file_digests": dict(manifest["files"]), "path": str(folder), **result
            })
        except Exception as exc:
            entries.append({"id": folder.name, "name": folder.name, "verified": False, "error": str(exc), "path": str(folder)})
    return entries



def public_status_snapshot(library_root: str | Path | None = None, *, limit: int = 64) -> dict:
    """Return a bounded, path-free inventory suitable for explicit paired-device status sharing."""
    if type(limit) is not int or not 1 <= limit <= 64:
        raise ValueError("Library status limit must be between 1 and 64.")
    installed = list_installed(library_root, verify=True)
    packs = []
    for item in installed[:limit]:
        pack_id = item.get("id")
        if not isinstance(pack_id, str) or not PACK_ID.fullmatch(pack_id):
            continue
        verified = item.get("verified") is True
        error = item.get("error")
        packs.append({
            "id": pack_id,
            "name": str(item.get("name", pack_id))[:100],
            "task": item.get("task") if item.get("task") in TASKS else "unknown",
            "language": item.get("language") if item.get("language") in LANGUAGES else "unknown",
            "version": str(item.get("version", ""))[:64],
            "verified": verified,
            "status": "verified" if verified else "integrity_failed",
        })
    return {
        "schema": "shraddha-library-status/v1",
        "generatedAt": int(__import__("time").time() * 1000),
        "totalInstalled": len(installed),
        "truncated": len(installed) > limit,
        "packs": packs,
    }


def remove_pack(pack_id: str, library_root: str | Path | None = None, *, confirm: bool = False) -> None:
    """Remove only an exact installed pack ID after explicit caller confirmation."""
    if not confirm:
        raise PermissionError("Explicit confirmation is required before removing a model pack.")
    if not isinstance(pack_id, str) or not PACK_ID.fullmatch(pack_id):
        raise ValueError("Invalid model pack ID.")
    root = Path(library_root) if library_root is not None else default_library_root()
    if root.is_symlink() or not root.is_dir():
        raise ValueError("Model library root is not a trusted directory.")
    target = root / pack_id
    if target.is_symlink() or not target.is_dir() or target.parent.resolve() != root.resolve():
        raise FileNotFoundError("The exact model pack is not installed in this library.")
    deactivate_pack_runtime(target)
    shutil.rmtree(target)



def export_pack(pack_id: str, destination_zip: str | Path, library_root: str | Path | None = None) -> Path:
    """Export a verified pack as a portable ZIP without changing the installed copy."""
    if not isinstance(pack_id, str) or not PACK_ID.fullmatch(pack_id):
        raise ValueError("Invalid model pack ID.")
    root = Path(library_root) if library_root is not None else default_library_root()
    if root.is_symlink() or not root.is_dir():
        raise ValueError("Model library root is not a trusted directory.")
    folder = root / pack_id
    if folder.is_symlink() or not folder.is_dir() or folder.parent.resolve() != root.resolve():
        raise FileNotFoundError("The exact model pack is not installed in this library.")
    manifest = _load_and_validate_manifest(folder)
    if manifest["id"] != pack_id:
        raise ValueError("Installed folder name does not match manifest ID.")
    _verify_tree(folder, manifest)
    destination = Path(destination_zip).expanduser()
    if destination.suffix.lower() != ".zip":
        raise ValueError("Choose a .zip destination for portable model-pack export.")
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_name(destination.name + ".partial")
    try:
        with zipfile.ZipFile(temporary, "w", compression=zipfile.ZIP_STORED, allowZip64=True) as archive:
            archive.write(folder / "shraddha-model-pack.json", "shraddha-model-pack.json")
            for relative in manifest["files"]:
                archive.write(folder.joinpath(*PurePosixPath(relative).parts), relative)
        os.replace(temporary, destination)
    except Exception:
        temporary.unlink(missing_ok=True)
        raise
    return destination


def install_pack_archive(archive_path: str | Path, library_root: str | Path | None = None) -> dict:
    """Safely unpack and verify a portable ZIP before using the normal atomic installer."""
    source = Path(archive_path).expanduser()
    if source.is_symlink() or not source.is_file():
        raise ValueError("Choose a regular local ZIP file.")
    root = Path(library_root) if library_root is not None else default_library_root()
    root.mkdir(parents=True, exist_ok=True)
    if root.is_symlink() or not root.is_dir():
        raise ValueError("Model library root must not be a symbolic link.")
    with tempfile.TemporaryDirectory(prefix="shraddha-pack-transfer-") as temporary:
        staging = Path(temporary)
        try:
            with zipfile.ZipFile(source, "r") as archive:
                members = archive.infolist()
                if not 1 <= len(members) <= MAX_FILES + 1:
                    raise ValueError("Portable pack archive has an invalid number of entries.")
                total = 0
                seen = set()
                for member in members:
                    name = member.filename
                    relative = _safe_relative_path(name)
                    normalized = relative.as_posix()
                    if normalized in seen or member.is_dir():
                        raise ValueError("Portable pack archive contains duplicate paths or directory entries.")
                    seen.add(normalized)
                    mode = (member.external_attr >> 16) & 0xFFFF
                    if mode and (mode & 0o170000) not in (0, 0o100000):
                        raise ValueError("Portable pack archive contains a non-regular file.")
                    total += member.file_size
                    if total > MAX_PACK_BYTES + MAX_MANIFEST_BYTES:
                        raise ValueError("Portable pack archive exceeds the 10 GiB safety limit.")
                    target = staging.joinpath(*relative.parts)
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with archive.open(member, "r") as incoming, target.open("xb") as outgoing:
                        shutil.copyfileobj(incoming, outgoing, length=1024 * 1024)
            return install_pack(staging, root)
        except zipfile.BadZipFile as exc:
            raise ValueError("Selected portable model pack is not a valid ZIP archive.") from exc


MANAGED_RUNTIME_ENV_GROUPS = {
    "asr": {
        "SHRADDHA_ASR_MODEL_HI", "SHRADDHA_ASR_MODEL_EN",
        "SHRADDHA_ASR_MODEL_MR", "SHRADDHA_ASR_MODEL_SA",
        "SHRADDHA_ASR_TOKENS_EN", "SHRADDHA_ASR_TOKENS_INDIC",
    },
    "translation": {
        "SHRADDHA_TRANSLATION_EN_INDIC_MODEL_DIR",
        "SHRADDHA_TRANSLATION_INDIC_EN_MODEL_DIR",
        "SHRADDHA_TRANSLATION_INDIC_INDIC_MODEL_DIR",
    },
    "tts": {"SHRADDHA_INDICF5_MODEL_DIR"},
}
MANAGED_RUNTIME_ENV_KEYS = set().union(*MANAGED_RUNTIME_ENV_GROUPS.values())


def apply_runtime_environment(environment: dict[str, str], environ=None) -> dict[str, str]:
    """Activate exact model routes without disabling other languages or translation directions."""
    target = os.environ if environ is None else environ
    if not isinstance(environment, dict) or not environment or any(
        key not in MANAGED_RUNTIME_ENV_KEYS or not isinstance(value, str) or not value.strip()
        for key, value in environment.items()
    ):
        raise ValueError("Runtime environment contains an unsupported key or invalid path.")
    selected_groups = [
        keys for keys in MANAGED_RUNTIME_ENV_GROUPS.values()
        if set(environment).intersection(keys)
    ]
    if len(selected_groups) != 1:
        raise ValueError("A single model activation must target exactly one supported task family.")
    # Each environment key represents one language or translation direction.
    # Replacing an entire task family made it impossible to activate the three
    # IndicTrans2 directions together or keep Hindi and Marathi ASR side by side.
    target.update(environment)
    return dict(environment)



def deactivate_pack_runtime(pack_path: str | Path, environ=None) -> None:
    """Clear only active runtime paths contained by the exact pack being removed."""
    target = os.environ if environ is None else environ
    root = Path(pack_path).expanduser().resolve()
    for key in MANAGED_RUNTIME_ENV_KEYS:
        raw_value = target.get(key)
        if not isinstance(raw_value, str) or not raw_value.strip():
            continue
        candidate = Path(raw_value).expanduser().resolve()
        if candidate == root or root in candidate.parents:
            target.pop(key, None)


def runtime_environment(pack: dict, library_root: str | Path | None = None) -> dict[str, str]:
    """Return session-only env vars for verified packs; never persists machine settings."""
    raw_root = pack.get("path")
    if not isinstance(raw_root, str) or not raw_root.strip():
        raise ValueError("Selected model pack has no local installation path.")
    candidate = Path(raw_root).expanduser()
    if candidate.is_symlink() or not candidate.is_dir():
        raise ValueError("Selected model pack path is missing or is a symbolic link.")
    root = candidate.resolve()
    trusted_library = Path(library_root) if library_root is not None else default_library_root()
    if trusted_library.is_symlink() or not trusted_library.is_dir():
        raise ValueError("The trusted model library root is missing or is a symbolic link.")
    trusted_root = trusted_library.resolve()
    if root.parent != trusted_root or root.name != pack.get("id"):
        raise ValueError("Selected model pack must be an immediate child of the trusted Library root; outside paths are not allowed.")
    manifest = _load_and_validate_manifest(root)
    if manifest["id"] != pack.get("id"):
        raise ValueError("Selected model pack ID does not match its installed manifest.")
    _verify_tree(root, manifest)
    task = manifest.get("task")
    language = manifest.get("language")
    engine = manifest.get("engine")
    if task == "asr" and engine == "sherpa-onnx-nemo-ctc" and language in {"hi", "mr", "en"}:
        files = manifest["files"]
        model_key = next((key for key in files if key.endswith((".onnx", ".model")) and "token" not in key.lower()), None)
        tokens_key = next((key for key in files if "token" in key.lower() and key.endswith(".txt")), None)
        if not model_key or not tokens_key:
            raise ValueError("ASR pack must declare one model file and one tokens .txt file.")
        return {
            "SHRADDHA_ASR_MODEL_" + language.upper(): str(root / model_key),
            ("SHRADDHA_ASR_TOKENS_EN" if language == "en" else "SHRADDHA_ASR_TOKENS_INDIC"): str(root / tokens_key)
        }
    if task == "translation" and engine == "indictrans2":
        direction = manifest.get("direction")
        env_key = {
            "en-indic": "SHRADDHA_TRANSLATION_EN_INDIC_MODEL_DIR",
            "indic-en": "SHRADDHA_TRANSLATION_INDIC_EN_MODEL_DIR",
            "indic-indic": "SHRADDHA_TRANSLATION_INDIC_INDIC_MODEL_DIR"
        }.get(direction)
        if not env_key:
            raise ValueError("Translation pack must declare a supported direction.")
        return {env_key: str(root)}
    if task == "tts" and engine == "indicf5" and language in {"hi", "mr"}:
        return {"SHRADDHA_INDICF5_MODEL_DIR": str(root)}
    raise ValueError("This model pack has no active PC runtime adapter; it remains stored but unused.")
