"""Concrete, bounded Windows and browser adapters for Independent Brain.

The plan instruction uses a deliberately small grammar. No natural-language text is
executed as a command and no shell, PowerShell, eval, or arbitrary process is invoked.
"""
from __future__ import annotations

import hashlib
import os
import re
import shutil
import tempfile
import webbrowser
from pathlib import Path
from typing import Mapping
from urllib.parse import urlparse

from independent_brain_dispatch import AdapterResult, WindowsCapabilityDispatcher


_ALLOWED_EXTENSIONS = {
    ".txt", ".md", ".csv", ".json", ".xml", ".yaml", ".yml",
    ".py", ".js", ".ts", ".tsx", ".kt", ".java", ".html", ".css",
    ".toml", ".ini", ".log"
}
_MAX_FILE_BYTES = 256_000


def _fields(instruction: str) -> dict[str, str]:
    fields: dict[str, str] = {}
    for line in instruction.splitlines():
        match = re.fullmatch(r"([a-z_]{1,24})=(.*)", line.strip())
        if match:
            fields[match.group(1)] = match.group(2).strip()
    return fields


def _safe_path(root: Path, relative: str, *, must_exist: bool = False) -> Path:
    if not relative or len(relative) > 500:
        raise ValueError("A bounded relative path is required")
    candidate = Path(relative)
    if candidate.is_absolute() or any(part in {"..", ""} for part in candidate.parts):
        raise ValueError("Absolute paths and parent traversal are blocked")
    resolved_root = root.resolve(strict=True)
    target = (resolved_root / candidate).resolve(strict=must_exist)
    if target != resolved_root and resolved_root not in target.parents:
        raise PermissionError("Path escapes the approved Windows folder")
    current = resolved_root
    for part in candidate.parts:
        current = current / part
        if current.is_symlink():
            raise PermissionError("Symlinks are not allowed in approved file operations")
    if must_exist and not target.is_file() and not target.is_dir():
        raise FileNotFoundError("Requested path does not exist")
    return target


def _text_file(path: Path) -> None:
    if path.suffix.lower() not in _ALLOWED_EXTENSIONS:
        raise ValueError("This file type is not enabled for text operations")
    if path.stat().st_size > _MAX_FILE_BYTES:
        raise ValueError("File exceeds the 256 KB operation limit")


def register_windows_file_adapters(dispatcher: WindowsCapabilityDispatcher, file_root: str) -> None:
    if not file_root:
        return
    root = Path(file_root).expanduser().resolve(strict=True)
    if not root.is_dir():
        raise NotADirectoryError("The configured --file-root must be a directory")

    def list_files(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        folder = _safe_path(root, fields.get("path", "."), must_exist=True)
        if not folder.is_dir():
            raise NotADirectoryError("path must identify a folder")
        names = []
        for item in sorted(folder.iterdir(), key=lambda p: p.name.casefold()):
            if item.name.startswith(".") or item.is_symlink():
                continue
            names.append(item.name + ("/" if item.is_dir() else ""))
            if len(names) == 100:
                break
        evidence = "folder=" + str(folder.relative_to(root)) + "; entries=" + str(len(names))
        return AdapterResult("Listed approved-folder entries", evidence + "; names=" + " | ".join(names), True)

    def read_file(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        path = _safe_path(root, fields.get("path", ""), must_exist=True)
        if not path.is_file():
            raise IsADirectoryError("path must identify a file")
        _text_file(path)
        data = path.read_text(encoding="utf-8-sig")
        digest = hashlib.sha256(data.encode("utf-8")).hexdigest()
        return AdapterResult("Read approved text file", f"path={path.relative_to(root)}; sha256={digest}; chars={len(data)}; preview={data[:4000]}", True)

    def search_files(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        query = fields.get("query", "")
        if not query or len(query) > 120:
            raise ValueError("Use query=... (1-120 characters)")
        folder = _safe_path(root, fields.get("path", "."), must_exist=True)
        if not folder.is_dir():
            raise NotADirectoryError("path must identify a folder")
        hits = []
        visited = 0
        for base, dirs, files in os.walk(folder, followlinks=False):
            dirs[:] = [d for d in dirs if not d.startswith(".") and not (Path(base) / d).is_symlink()]
            for name in files:
                path = Path(base) / name
                if path.is_symlink() or path.suffix.lower() not in _ALLOWED_EXTENSIONS:
                    continue
                visited += 1
                if visited > 500:
                    break
                try:
                    _text_file(path)
                    for line_no, line in enumerate(path.read_text(encoding="utf-8-sig").splitlines(), 1):
                        if query.casefold() in line.casefold():
                            hits.append(f"{path.relative_to(root)}:{line_no}: {line[:240]}")
                            if len(hits) >= 50:
                                break
                except (UnicodeError, OSError, ValueError):
                    continue
                if len(hits) >= 50:
                    break
            if visited > 500 or len(hits) >= 50:
                break
        evidence = f"query={query}; files_scanned<={visited}; matches={len(hits)}"
        return AdapterResult("Searched approved text files", evidence + "; " + " | ".join(hits), True)

    def write_file(step: Mapping[str, object]) -> AdapterResult:
        instruction = str(step.get("instruction", ""))
        header, sep, body = instruction.partition("\ncontent:\n")
        fields = _fields(header)
        if not sep or "path" not in fields or len(body.encode("utf-8")) > _MAX_FILE_BYTES:
            raise ValueError("Write format: path=relative-file followed by a content: line and file body")
        path = _safe_path(root, fields["path"])
        if path.exists() and not path.is_file():
            raise IsADirectoryError("Target is not a regular file")
        if path.suffix.lower() not in _ALLOWED_EXTENSIONS:
            raise ValueError("This file type is not enabled for writes")
        if path.exists() and fields.get("overwrite") != "yes":
            raise FileExistsError("Existing file requires overwrite=yes in the approved plan")
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            backup_dir = root / ".shraddha-backups"
            backup_dir.mkdir(exist_ok=True)
            backup = backup_dir / (path.name + "." + str(__import__("time").time_ns()) + ".bak")
            shutil.copy2(path, backup)
        fd, temp_name = tempfile.mkstemp(prefix=".shraddha-", dir=str(path.parent))
        try:
            with os.fdopen(fd, "w", encoding="utf-8", newline="") as stream:
                stream.write(body)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temp_name, path)
        finally:
            if os.path.exists(temp_name):
                os.unlink(temp_name)
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        return AdapterResult("Wrote approved text file atomically", f"path={path.relative_to(root)}; sha256={digest}; bytes={path.stat().st_size}", True)

    dispatcher.register("windows.files.list", list_files)
    dispatcher.register("windows.files.read", read_file)
    dispatcher.register("windows.files.search", search_files)
    dispatcher.register("windows.files.write", write_file)


def register_browser_adapter(dispatcher: WindowsCapabilityDispatcher) -> None:
    def open_url(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        url = fields.get("url", "")
        parsed = urlparse(url)
        if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
            raise ValueError("Browser adapter accepts only an explicit HTTPS url=... instruction")
        if not webbrowser.open(url, new=2, autoraise=True):
            raise RuntimeError("Windows did not accept the browser-open request")
        return AdapterResult("Opened HTTPS page in the default browser",
                             f"host={parsed.hostname}; url={url[:500]}; browser_open_request=accepted", True)

    dispatcher.register("browser.open_url", open_url)


def register_builtin_windows_adapters(dispatcher: WindowsCapabilityDispatcher, file_root: str) -> None:
    register_browser_adapter(dispatcher)
    register_windows_file_adapters(dispatcher, file_root)
