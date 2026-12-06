"""Bounded file/document workspace operations for Windows PC Companion.

Operations are restricted to Documents, Downloads and Desktop. No shell,
arbitrary paths, deletion, overwrite, or automatic upload is supported.
"""
from pathlib import Path
import hashlib
import re
import os

try:
    from .approved_paths import APPROVED_ROOTS
except ImportError:
    from approved_paths import APPROVED_ROOTS

TEXT_EXTENSIONS = {".txt", ".md", ".csv", ".json", ".log", ".ini"}
MAX_READ_BYTES = 256_000
MAX_WRITE_BYTES = 128_000
_SENSITIVE_PATH = re.compile(
    r"(?i)(password|passwd|secret|token|credential|api[_ -]?key|private[_ -]?key|"
    r"id_rsa|keystore|\.env|bank|upi|recovery[_ -]?phrase)"
)
_SENSITIVE_LINE = re.compile(
    r"(?i)(password|passwd|passcode|otp|one[- ]time|secret|credential|api[_ -]?key|"
    r"access[_ -]?token|refresh[_ -]?token|private key|authorization|bearer\s+|"
    r"aws_access_key|client_secret|recovery phrase|पासवर्ड|ओटीपी|गुप्त कुंजी|यूपीआई)"
)
_TOKEN_VALUE = re.compile(
    r"(?i)\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,}|"
    r"sk_(?:live|test)_[A-Za-z0-9]{16,}|xox[baprs]-[A-Za-z0-9-]{16,})\b"
)


def _ensure_non_sensitive_path(relative_path):
    # Check every user-selected component, not only the leaf filename.
    # _resolve returns an absolute Path, while callers/tests may also pass a
    # relative string. Strip the approved root and inspect only user components.
    approved = {name.casefold() for name in APPROVED_ROOTS}
    if isinstance(relative_path, Path):
        raw_parts = list(relative_path.parts)
        root_index = next((i for i, part in enumerate(raw_parts)
                           if part.casefold() in approved), None)
        if root_index is not None:
            raw_parts = raw_parts[root_index + 1:]
    elif isinstance(relative_path, str):
        raw_parts = [part for part in relative_path.strip().replace("\\", "/").split("/") if part]
        if raw_parts and raw_parts[0].casefold() in approved:
            raw_parts = raw_parts[1:]
    else:
        raise ValueError("A valid workspace path is required.")
    if any(_SENSITIVE_PATH.search(part) for part in raw_parts):
        raise ValueError("Credential and secret-named paths cannot be read or created remotely.")


def _redact_document_text(raw):
    safe_lines = []
    for line in str(raw).splitlines():
        if _SENSITIVE_LINE.search(line) or _TOKEN_VALUE.search(line):
            safe_lines.append("[sensitive document line omitted]")
        else:
            safe_lines.append(line[:4000])
    return "\n".join(safe_lines)[:MAX_READ_BYTES]


def _roots(home=None):
    base = Path(home).resolve(strict=True) if home is not None else Path.home().resolve(strict=True)
    roots = []
    for name in APPROVED_ROOTS:
        try:
            root = (base / name).resolve(strict=True)
            root.relative_to(base)
            if root.is_dir():
                roots.append(root)
        except (OSError, ValueError):
            continue
    return roots


def _resolve(relative_path, home=None, must_exist=True):
    if not isinstance(relative_path, str) or not relative_path.strip() or len(relative_path) > 260:
        raise ValueError("A valid relative workspace path is required.")
    raw = relative_path.strip().replace("/", chr(92))
    if raw.startswith(chr(92) * 2) or re.match(r"^[A-Za-z]:", raw) or chr(0) in raw:
        raise ValueError("Absolute and network paths are not allowed.")
    parts = [p for p in raw.split(chr(92)) if p]
    if not parts or any(p in {".", ".."} or ":" in p for p in parts):
        raise ValueError("Path traversal is not allowed.")
    roots = _roots(home)
    explicit_root = parts[0].casefold() in {name.casefold() for name in APPROVED_ROOTS}
    candidates = []
    for root in roots:
        if explicit_root and root.name.casefold() != parts[0].casefold():
            continue
        relative_parts = parts[1:] if explicit_root else parts
        if not relative_parts:
            candidates.append(root)
            continue
        try:
            candidate = root.joinpath(*relative_parts)
            resolved = candidate.resolve(strict=must_exist)
            resolved.relative_to(root)
            if must_exist:
                if resolved.exists():
                    candidates.append(resolved)
            elif resolved.parent.is_dir():
                candidates.append(resolved)
        except (OSError, ValueError):
            continue
    if len(candidates) != 1:
        raise FileNotFoundError("Path is missing or ambiguous across Documents, Downloads and Desktop.")
    return candidates[0]

def list_workspace(relative_folder="", home=None, limit=100):
    if not isinstance(relative_folder, str):
        raise ValueError("A valid workspace folder is required.")
    if relative_folder.strip():
        _ensure_non_sensitive_path(relative_folder)
        folder = _resolve(relative_folder, home)
    else:
        roots = _roots(home)
        if len(roots) != 1:
            raise ValueError("Specify Documents, Downloads or Desktop as the folder.")
        folder = roots[0]
    # Check the resolved target as well as the user-supplied alias: a benign
    # symlink name must not expose a sensitive directory through its contents.
    _ensure_non_sensitive_path(folder)
    if not folder.is_dir():
        raise ValueError("The selected path is not a folder.")
    items = []
    for item in sorted(folder.iterdir(), key=lambda p: p.name.casefold()):
        try:
            if item.is_symlink() or _SENSITIVE_PATH.search(item.name):
                continue
            items.append({"name": item.name[:180], "kind": "folder" if item.is_dir() else "file"})
            if len(items) >= max(1, min(int(limit), 100)):
                break
        except OSError:
            continue
    return items


def read_text_document(relative_path, home=None):
    _ensure_non_sensitive_path(relative_path)
    path = _resolve(relative_path, home)
    _ensure_non_sensitive_path(path)
    if not path.is_file() or path.suffix.casefold() not in TEXT_EXTENSIONS:
        raise ValueError("Only TXT, Markdown, CSV, JSON, LOG and INI documents can be read.")
    if path.stat().st_size > MAX_READ_BYTES:
        raise ValueError("Document exceeds the 256 KB reading limit.")
    raw = path.read_text(encoding="utf-8-sig", errors="replace")
    return _redact_document_text(raw)


def create_text_document(relative_path, content, home=None):
    _ensure_non_sensitive_path(relative_path)
    path = _resolve(relative_path, home, must_exist=False)
    _ensure_non_sensitive_path(path)
    if path.suffix.casefold() not in TEXT_EXTENSIONS:
        raise ValueError("Only TXT, Markdown, CSV, JSON, LOG and INI files can be created.")
    if not isinstance(content, str) or len(content.encode("utf-8")) > MAX_WRITE_BYTES:
        raise ValueError("Document content exceeds the 128 KB limit.")
    if _SENSITIVE_LINE.search(content) or _TOKEN_VALUE.search(content):
        raise ValueError("Credential-like or sensitive content cannot be written through the remote workspace.")
    if path.exists():
        raise FileExistsError("The file already exists; overwrite is disabled.")
    if not path.parent.is_dir():
        raise FileNotFoundError("The destination folder must already exist.")
    encoded = content.encode("utf-8")
    expected_digest = hashlib.sha256(encoded).hexdigest()
    with path.open("x", encoding="utf-8", newline="") as handle:
        handle.write(content)
        handle.flush()
    observed = path.read_bytes()
    if observed != encoded or hashlib.sha256(observed).hexdigest() != expected_digest:
        try:
            path.unlink()
        except OSError:
            pass
        raise OSError("Created document failed exact content read-back verification.")
    return {
        "created": True,
        "name": path.name,
        "bytes": len(observed),
        "sha256": expected_digest,
        "verified": True,
    }



def _require_local_confirmation(confirmed):
    if confirmed is not True:
        raise PermissionError("This file operation requires explicit local user confirmation.")


def _safe_new_name(name):
    if not isinstance(name, str):
        raise ValueError("A valid file or folder name is required.")
    value = name.strip()
    if (not value or value in {".", ".."} or len(value) > 180 or
            any(char in value for char in ("/", chr(92), ":", chr(0))) or
            _SENSITIVE_PATH.search(value) or any(ord(char) < 32 for char in value)):
        raise ValueError("The new name is invalid or sensitive.")
    return value


def create_workspace_folder(relative_path, confirmed=False, home=None):
    _require_local_confirmation(confirmed)
    _ensure_non_sensitive_path(relative_path)
    folder = _resolve(relative_path, home, must_exist=False)
    _ensure_non_sensitive_path(folder)
    if folder.exists() or folder.is_symlink():
        raise FileExistsError("The folder already exists; overwrite is disabled.")
    if not folder.parent.is_dir():
        raise FileNotFoundError("The parent folder must already exist.")
    folder.mkdir(exist_ok=False)
    if not folder.is_dir() or folder.is_symlink():
        raise OSError("Created folder could not be verified.")
    return {"created": True, "name": folder.name, "verified": True}


def rename_workspace_item(relative_path, new_name, confirmed=False, home=None):
    _require_local_confirmation(confirmed)
    _ensure_non_sensitive_path(relative_path)
    source = _resolve(relative_path, home)
    _ensure_non_sensitive_path(source)
    if source.is_symlink() or not (source.is_file() or source.is_dir()):
        raise ValueError("Only a regular file or folder can be renamed.")
    name = _safe_new_name(new_name)
    destination = source.parent / name
    _ensure_non_sensitive_path(destination)
    if destination.exists() or destination.is_symlink():
        raise FileExistsError("The destination already exists; overwrite is disabled.")
    source.rename(destination)
    if not destination.exists() or destination.is_symlink() or source.exists():
        raise OSError("Rename could not be verified.")
    return {"renamed": True, "old_name": source.name, "new_name": destination.name, "verified": True}


def delete_workspace_file(relative_path, confirmed=False, home=None):
    _require_local_confirmation(confirmed)
    _ensure_non_sensitive_path(relative_path)
    path = _resolve(relative_path, home)
    _ensure_non_sensitive_path(path)
    if path.is_symlink() or not path.is_file():
        raise ValueError("Only a regular file can be deleted; folder deletion is not supported here.")
    size = path.stat().st_size
    path.unlink()
    if path.exists():
        raise OSError("File deletion could not be verified.")
    return {"deleted": True, "name": path.name, "previous_bytes": size, "verified": True}


def copy_workspace_file(source_path, destination_path, confirmed=False, home=None):
    _require_local_confirmation(confirmed)
    _ensure_non_sensitive_path(source_path)
    _ensure_non_sensitive_path(destination_path)
    source = _resolve(source_path, home)
    destination = _resolve(destination_path, home, must_exist=False)
    _ensure_non_sensitive_path(source)
    _ensure_non_sensitive_path(destination)
    if source.is_symlink() or not source.is_file():
        raise ValueError("Only a regular source file can be copied.")
    if destination.exists() or destination.is_symlink():
        raise FileExistsError("The destination already exists; overwrite is disabled.")
    if not destination.parent.is_dir():
        raise FileNotFoundError("The destination folder must already exist.")
    initial = source.stat()
    if initial.st_size > 100 * 1024 * 1024:
        raise ValueError("File exceeds the 100 MB workspace copy limit.")
    digest = hashlib.sha256()
    copied = 0
    try:
        with source.open("rb") as src, destination.open("xb") as dst:
            while True:
                chunk = src.read(1024 * 1024)
                if not chunk:
                    break
                dst.write(chunk)
                digest.update(chunk)
                copied += len(chunk)
            dst.flush()
            os.fsync(dst.fileno())
        final_source = source.stat()
        if (final_source.st_size != initial.st_size or
                final_source.st_mtime_ns != initial.st_mtime_ns or copied != initial.st_size):
            raise OSError("Source changed while copying; destination was not accepted.")
        observed = hashlib.sha256(destination.read_bytes()).hexdigest()
        expected = digest.hexdigest()
        if destination.stat().st_size != copied or observed != expected:
            raise OSError("Copied file failed size or SHA-256 verification.")
    except Exception:
        try:
            destination.unlink(missing_ok=True)
        except OSError:
            pass
        raise
    return {
        "copied": True, "source": source.name, "destination": destination.name,
        "bytes": copied, "sha256": expected, "verified": True
    }


def move_workspace_file(source_path, destination_path, confirmed=False, home=None):
    _require_local_confirmation(confirmed)
    copied = copy_workspace_file(source_path, destination_path, confirmed=True, home=home)
    source = _resolve(source_path, home)
    if source.is_symlink() or not source.is_file():
        raise OSError("Verified copy exists, but source changed; source was not deleted.")
    try:
        source.unlink()
    except OSError as error:
        return {
            **copied, "moved": False, "source_removed": False,
            "warning": "Verified destination exists; source could not be removed: " + str(error)[:240]
        }
    if source.exists():
        return {
            **copied, "moved": False, "source_removed": False,
            "warning": "Verified destination exists; source deletion could not be verified."
        }
    return {**copied, "moved": True, "source_removed": True}
