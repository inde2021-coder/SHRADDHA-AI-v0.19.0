"""Safe open-file/open-folder helpers restricted to standard user folders."""
import os
import re
from pathlib import Path

APPROVED_ROOTS = ("Documents", "Downloads", "Desktop")

def resolve_user_path(relative_path, kind, home=None):
    if kind not in {"file", "folder"}:
        raise ValueError("Unsupported path kind.")
    if not isinstance(relative_path, str) or not relative_path.strip() or len(relative_path) > 260:
        raise ValueError("A bounded relative path is required.")
    raw = relative_path.strip().replace("/", chr(92))
    if raw.startswith(chr(92) * 2) or re.match(r"^[A-Za-z]:", raw) or chr(0) in raw:
        raise ValueError("Absolute paths and network shares are not allowed.")
    parts = [part for part in raw.split(chr(92)) if part]
    if not parts or any(part in {".", ".."} or ":" in part for part in parts):
        raise ValueError("Path traversal and drive syntax are not allowed.")
    root_home = (Path(home) if home is not None else Path.home()).resolve(strict=True)
    if not root_home.is_dir():
        raise ValueError("The current user's home directory is unavailable.")
    matches = []
    for name in APPROVED_ROOTS:
        try:
            # Known folders may be junctions/symlinks. Resolve them, but do not
            # allow a redirected Documents/Downloads/Desktop root outside this
            # user's home directory (including network or removable locations).
            root = (root_home / name).resolve(strict=True)
            root.relative_to(root_home)
            if not root.is_dir():
                continue
            candidate = root.joinpath(*parts).resolve(strict=True)
            candidate.relative_to(root)
            if (kind == "file" and candidate.is_file()) or (kind == "folder" and candidate.is_dir()):
                matches.append(candidate)
        except (OSError, ValueError):
            continue
    if len(matches) != 1:
        if not matches:
            raise FileNotFoundError("No matching item in Documents, Downloads or Desktop.")
        raise ValueError("Path is ambiguous across approved user folders.")
    return matches[0]

def open_user_path(relative_path, kind, opener=None, home=None):
    target = resolve_user_path(relative_path, kind, home)
    launch = opener or getattr(os, "startfile", None)
    if launch is None:
        raise RuntimeError("Windows file association launching is unavailable.")
    launch(str(target))
    return "Opened approved " + kind + ": " + target.name


def list_user_folder(folder, home=None, limit=100):
    """List immediate entries in one approved standard folder; never follow links."""
    if folder not in APPROVED_ROOTS or type(limit) is not int or not 1 <= limit <= 100:
        raise ValueError("Unsupported folder listing request.")
    root_home = (Path(home) if home is not None else Path.home()).resolve(strict=True)
    root = (root_home / folder).resolve(strict=True)
    root.relative_to(root_home)
    if not root.is_dir():
        raise ValueError("Approved folder is unavailable.")
    entries = []
    for item in sorted(root.iterdir(), key=lambda value: value.name.casefold()):
        try:
            if item.is_symlink():
                continue
            entries.append(("DIR " if item.is_dir() else "FILE ") + item.name[:180])
            if len(entries) >= limit:
                break
        except OSError:
            continue
    return entries


def find_user_files(name, home=None, limit=30):
    """Find matching filenames under approved roots with bounded traversal."""
    if not isinstance(name, str) or not name.strip() or len(name) > 120 or type(limit) is not int or not 1 <= limit <= 30:
        raise ValueError("Invalid file search request.")
    needle = name.strip().casefold()
    root_home = (Path(home) if home is not None else Path.home()).resolve(strict=True)
    found = []
    visited = 0
    for folder in APPROVED_ROOTS:
        try:
            root = (root_home / folder).resolve(strict=True)
            root.relative_to(root_home)
        except (OSError, ValueError):
            continue
        if not root.is_dir():
            continue
        for current, dirs, files in os.walk(root, topdown=True, followlinks=False):
            dirs[:] = [d for d in dirs if not (Path(current) / d).is_symlink()]
            for filename in files:
                visited += 1
                if visited > 10000:
                    return found
                if needle in filename.casefold():
                    candidate = Path(current) / filename
                    try:
                        resolved = candidate.resolve(strict=True)
                        resolved.relative_to(root)
                        if resolved.is_file():
                            found.append(str(resolved))
                    except (OSError, ValueError):
                        continue
                    if len(found) >= limit:
                        return found
    return found


def copy_or_move_user_file(source, destination, move=False, home=None):
    """Copy or move one file between approved user folders without overwriting."""
    import shutil
    from pathlib import PurePosixPath
    if type(move) is not bool:
        raise ValueError("Invalid file operation.")
    def split_scoped(value):
        if not isinstance(value, str) or not value.strip() or len(value) > 260:
            raise ValueError("A bounded approved-folder path is required.")
        parts = PurePosixPath(value.replace("\\", "/")).parts
        if len(parts) < 2 or parts[0] not in APPROVED_ROOTS or any(part in {"", ".", ".."} or ":" in part for part in parts):
            raise ValueError("Use a relative path inside Documents, Downloads or Desktop.")
        return parts[0], "/".join(parts[1:])
    source_root, source_rel = split_scoped(source)
    dest_root, dest_rel = split_scoped(destination)
    root_home = (Path(home) if home is not None else Path.home()).resolve(strict=True)

    def resolve_inside(folder, relative, expected_kind):
        root = (root_home / folder).resolve(strict=True)
        root.relative_to(root_home)
        candidate = root.joinpath(*PurePosixPath(relative).parts).resolve(strict=True)
        candidate.relative_to(root)
        valid = candidate.is_file() if expected_kind == "file" else candidate.is_dir()
        if not valid:
            raise FileNotFoundError("The requested approved-folder item was not found.")
        return candidate

    source_path = resolve_inside(source_root, source_rel, "file")
    dest_parts = PurePosixPath(dest_rel).parts
    if not dest_parts or any(part in {"", ".", ".."} for part in dest_parts):
        raise ValueError("Destination filename is invalid.")
    filename = dest_parts[-1]
    if filename in {"", ".", ".."} or any(ch in filename for ch in ("/", "\\", ":")):
        raise ValueError("Destination filename is invalid.")
    dest_parent_rel = "/".join(dest_parts[:-1])
    if dest_parent_rel:
        dest_parent = resolve_inside(dest_root, dest_parent_rel, "folder")
    else:
        dest_parent = (root_home / dest_root).resolve(strict=True)
        dest_parent.relative_to(root_home)
    target = dest_parent / filename
    if target.exists() or target.is_symlink():
        raise FileExistsError("Destination already exists; overwrite is not allowed.")
    created = False
    try:
        with source_path.open("rb") as src, target.open("xb") as dst:
            created = True
            shutil.copyfileobj(src, dst, length=1024 * 1024)
            dst.flush()
            os.fsync(dst.fileno())
        if source_path.stat().st_size != target.stat().st_size:
            raise OSError("Copied file size verification failed.")
        if move:
            source_path.unlink()
        return ("Moved " if move else "Copied ") + source_path.name + " to " + dest_root + "/" + dest_rel
    except Exception:
        if created:
            try:
                target.unlink()
            except OSError:
                pass
        raise
