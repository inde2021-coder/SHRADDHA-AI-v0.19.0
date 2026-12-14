"""Safe open-file/open-folder helpers restricted to standard user folders."""
import os
import re
import hashlib
import heapq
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
    for item in heapq.nsmallest(limit, root.iterdir(), key=lambda value: value.name.casefold()):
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

        # Use incremental scandir traversal rather than os.walk: os.walk first
        # materializes every child name in a directory, so a single directory
        # with millions of entries could exhaust memory before our visit limit.
        stack = [root]
        while stack:
            current = stack.pop()
            visited += 1
            if visited > 10000:
                return found
            try:
                with os.scandir(current) as entries:
                    for entry in entries:
                        visited += 1
                        if visited > 10000:
                            return found
                        try:
                            if entry.is_symlink():
                                continue
                            if entry.is_dir(follow_symlinks=False):
                                stack.append(Path(entry.path))
                                continue
                            if not entry.is_file(follow_symlinks=False):
                                continue
                            if needle not in entry.name.casefold():
                                continue
                            candidate = Path(entry.path)
                            resolved = candidate.resolve(strict=True)
                            resolved.relative_to(root)
                            if resolved.is_file():
                                found.append(str(resolved))
                            if len(found) >= limit:
                                return found
                        except (OSError, ValueError):
                            continue
            except OSError:
                continue
    return found


def copy_or_move_user_file(source, destination, move=False, home=None):
    """Copy or move one file between approved folders without following links or overwriting."""
    import shutil
    from pathlib import PurePosixPath

    if type(move) is not bool:
        raise ValueError("Invalid file operation.")

    def split_scoped(value):
        if (not isinstance(value, str) or not value.strip() or len(value) > 260 or
                any(ord(character) < 32 or ord(character) == 127 for character in value)):
            raise ValueError("A bounded approved-folder path without control characters is required.")
        normalized = value.strip().replace("\\", "/")
        parts = PurePosixPath(normalized).parts
        roots = {name.casefold(): name for name in APPROVED_ROOTS}
        if (len(parts) < 2 or parts[0].casefold() not in roots or
                any(part in {"", ".", ".."} or ":" in part for part in parts)):
            raise ValueError("Use a relative path inside Documents, Downloads or Desktop.")
        return roots[parts[0].casefold()], parts[1:]

    source_root, source_parts = split_scoped(source)
    dest_root, dest_parts = split_scoped(destination)
    root_home = (Path(home) if home is not None else Path.home()).resolve(strict=True)

    def approved_root(folder):
        root = root_home / folder
        if root.is_symlink() or (hasattr(root, "is_junction") and root.is_junction()):
            raise ValueError("Redirected or linked approved folders are not allowed for file transfers.")
        root = root.resolve(strict=True)
        root.relative_to(root_home)
        if not root.is_dir():
            raise ValueError("Approved folder is unavailable.")
        return root

    def reject_link_components(root, parts, include_leaf=True):
        current = root
        selected = parts if include_leaf else parts[:-1]
        for part in selected:
            current = current / part
            if current.is_symlink() or (hasattr(current, "is_junction") and current.is_junction()):
                raise ValueError("Symbolic links and junctions are not allowed in file transfer paths.")

    src_root = approved_root(source_root)
    dst_root = approved_root(dest_root)
    reject_link_components(src_root, source_parts)
    source_path = src_root.joinpath(*source_parts).resolve(strict=True)
    source_path.relative_to(src_root)
    if not source_path.is_file():
        raise FileNotFoundError("The requested source file was not found.")

    reject_link_components(dst_root, dest_parts, include_leaf=False)
    dest_parent = dst_root.joinpath(*dest_parts[:-1]).resolve(strict=True)
    dest_parent.relative_to(dst_root)
    if not dest_parent.is_dir():
        raise FileNotFoundError("The destination folder was not found.")
    filename = dest_parts[-1]
    reserved_windows_names = {"CON", "PRN", "AUX", "NUL"} | {
        prefix + str(number) for prefix in ("COM", "LPT") for number in range(1, 10)
    }
    stem = filename.split(".", 1)[0].upper()
    if (not filename or filename in {".", ".."} or filename.endswith((" ", ".")) or
            any(ord(character) < 32 or ord(character) == 127 for character in filename) or
            any(ch in filename for ch in ('/', "\\", ':', '<', '>', '"', '|', '?', '*')) or
            stem in reserved_windows_names):
        raise ValueError("Destination filename is invalid or reserved by Windows.")
    target = dest_parent / filename
    if target.exists() or target.is_symlink():
        raise FileExistsError("Destination already exists; overwrite is not allowed.")

    created = False
    try:
        source_digest = hashlib.sha256()
        with source_path.open("rb") as src:
            before = os.fstat(src.fileno())
            with target.open("xb") as dst:
                created = True
                while True:
                    chunk = src.read(1024 * 1024)
                    if not chunk:
                        break
                    source_digest.update(chunk)
                    dst.write(chunk)
                dst.flush()
                os.fsync(dst.fileno())
            after = os.fstat(src.fileno())
        target_stat = target.stat()
        target_digest = hashlib.sha256()
        with target.open("rb") as copied:
            for chunk in iter(lambda: copied.read(1024 * 1024), b""):
                target_digest.update(chunk)
        if (before.st_size != after.st_size or before.st_mtime_ns != after.st_mtime_ns or
                before.st_ino != after.st_ino or before.st_size != target_stat.st_size or
                source_digest.digest() != target_digest.digest()):
            raise OSError("Source changed during transfer or copied file SHA-256 verification failed.")
        if move:
            # Re-check that the source path still names the exact bytes copied before unlinking it.
            current = source_path.stat()
            current_digest = hashlib.sha256()
            with source_path.open("rb") as current_source:
                for chunk in iter(lambda: current_source.read(1024 * 1024), b""):
                    current_digest.update(chunk)
            if ((current.st_ino, current.st_size, current.st_mtime_ns) !=
                    (after.st_ino, after.st_size, after.st_mtime_ns) or
                    current_digest.digest() != source_digest.digest()):
                raise OSError("Source changed before move could be finalized.")
            source_path.unlink()
        return ("Moved " if move else "Copied ") + source_path.name + " to " + dest_root + "/" + "/".join(dest_parts)
    except Exception:
        if created:
            try:
                target.unlink()
            except OSError:
                pass
        raise
