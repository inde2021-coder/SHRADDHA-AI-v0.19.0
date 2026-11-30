"""Bounded file/document workspace operations for Windows PC Companion.

Operations are restricted to Documents, Downloads and Desktop. No shell,
arbitrary paths, deletion, overwrite, or automatic upload is supported.
"""
from pathlib import Path
import re

try:
    from .approved_paths import APPROVED_ROOTS
except ImportError:
    from approved_paths import APPROVED_ROOTS

TEXT_EXTENSIONS = {".txt", ".md", ".csv", ".json", ".log", ".ini"}
MAX_READ_BYTES = 256_000
MAX_WRITE_BYTES = 128_000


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
            elif resolved.parent.is_dir() and not resolved.exists():
                candidates.append(resolved)
        except (OSError, ValueError):
            continue
    if len(candidates) != 1:
        raise FileNotFoundError("Path is missing or ambiguous across Documents, Downloads and Desktop.")
    return candidates[0]

def list_workspace(relative_folder="", home=None, limit=100):
    if relative_folder.strip():
        folder = _resolve(relative_folder, home)
    else:
        roots = _roots(home)
        if len(roots) != 1:
            raise ValueError("Specify Documents, Downloads or Desktop as the folder.")
        folder = roots[0]
    if not folder.is_dir():
        raise ValueError("The selected path is not a folder.")
    items = []
    for item in sorted(folder.iterdir(), key=lambda p: p.name.casefold())[:max(1, min(int(limit), 100))]:
        try:
            if item.is_symlink():
                continue
            items.append({"name": item.name[:180], "kind": "folder" if item.is_dir() else "file"})
        except OSError:
            continue
    return items


def read_text_document(relative_path, home=None):
    path = _resolve(relative_path, home)
    if not path.is_file() or path.suffix.casefold() not in TEXT_EXTENSIONS:
        raise ValueError("Only TXT, Markdown, CSV, JSON, LOG and INI documents can be read.")
    if path.stat().st_size > MAX_READ_BYTES:
        raise ValueError("Document exceeds the 256 KB reading limit.")
    raw = path.read_text(encoding="utf-8-sig", errors="replace")
    return raw[:MAX_READ_BYTES]


def create_text_document(relative_path, content, home=None):
    path = _resolve(relative_path, home, must_exist=False)
    if path.suffix.casefold() not in TEXT_EXTENSIONS:
        raise ValueError("Only TXT, Markdown, CSV, JSON, LOG and INI files can be created.")
    if not isinstance(content, str) or len(content.encode("utf-8")) > MAX_WRITE_BYTES:
        raise ValueError("Document content exceeds the 128 KB limit.")
    if path.exists():
        raise FileExistsError("The file already exists; overwrite is disabled.")
    if not path.parent.is_dir():
        raise FileNotFoundError("The destination folder must already exist.")
    with path.open("x", encoding="utf-8", newline="") as handle:
        handle.write(content)
        handle.flush()
    return {"created": True, "name": path.name, "bytes": path.stat().st_size}
