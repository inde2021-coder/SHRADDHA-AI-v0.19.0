"""Bounded file/document workspace operations for Windows PC Companion.

Operations are restricted to Documents, Downloads and Desktop. No shell,
arbitrary paths, deletion, overwrite, or automatic upload is supported.
"""
from pathlib import Path
import hashlib
import re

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
