"""Bounded multi-step Windows file workflows with preview and local approval.

No shell, PowerShell, arbitrary executable launch, deletion, overwrite, or network
path access. All paths are rooted in the current user's Documents/Downloads/Desktop.
"""
from __future__ import annotations

import hashlib
import json
import os
import secrets
import shutil
import time
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

ROOT_NAMES = ("Documents", "Downloads", "Desktop")
TEXT_SUFFIXES = {".txt", ".md", ".csv", ".json", ".log", ".xml", ".yaml", ".yml", ".docx"}
MAX_STEPS = 12
MAX_FILE_BYTES = 2 * 1024 * 1024
MAX_SEARCH_RESULTS = 100


def _root_map(home: str | Path | None = None) -> dict[str, Path]:
    base = (Path(home) if home else Path.home()).resolve(strict=True)
    roots: dict[str, Path] = {}
    for name in ROOT_NAMES:
        try:
            root = (base / name).resolve(strict=True)
            root.relative_to(base)
            if root.is_dir():
                roots[name.casefold()] = root
        except (OSError, ValueError):
            continue
    return roots


def _safe_path(raw: str, *, must_exist: bool, kind: str | None = None,
               home: str | Path | None = None) -> Path:
    if not isinstance(raw, str) or not raw.strip() or len(raw) > 500:
        raise ValueError("Documents/Downloads/Desktop के अंदर का bounded relative path दें।")
    value = raw.strip().replace("/", "\\")
    if value.startswith("\\") or ":" in value or "\x00" in value:
        raise ValueError("Absolute path, drive path और network share अनुमति-प्राप्त नहीं हैं।")
    parts = [p for p in value.split("\\") if p]
    if not parts or parts[0].casefold() not in {x.casefold() for x in ROOT_NAMES}:
        raise ValueError("Path की शुरुआत Documents, Downloads या Desktop से होनी चाहिए।")
    if len(parts) == 1 and kind != "folder":
        raise ValueError("इस operation के लिए user folder के अंदर का path आवश्यक है।")
    if any(p in {".", ".."} or p.endswith((" ", ".")) for p in parts):
        raise ValueError("Path traversal या ambiguous path segment अस्वीकार है।")
    roots = _root_map(home)
    root = roots.get(parts[0].casefold())
    if root is None:
        raise FileNotFoundError("यह user folder मौजूद नहीं है या सुरक्षित रूप से resolve नहीं हुआ।")
    candidate = root.joinpath(*parts[1:])
    # Resolve existing ancestors to detect symlink/junction escapes before writing.
    parent = candidate if candidate.exists() else candidate.parent
    resolved_parent = parent.resolve(strict=True) if must_exist or parent.exists() else None
    if resolved_parent is not None:
        resolved_parent.relative_to(root)
    resolved = candidate.resolve(strict=True) if candidate.exists() else candidate
    resolved.relative_to(root)
    if must_exist and not resolved.exists():
        raise FileNotFoundError("दिया गया path नहीं मिला।")
    if kind == "file" and (not resolved.exists() or not resolved.is_file()):
        raise ValueError("दिया गया path file नहीं है।")
    if kind == "folder" and (not resolved.exists() or not resolved.is_dir()):
        raise ValueError("दिया गया path folder नहीं है।")
    if not must_exist and resolved.exists():
        raise FileExistsError("मौजूदा file/folder को overwrite नहीं किया जाएगा।")
    return resolved


def _read_text(path: Path) -> str:
    if path.suffix.casefold() not in TEXT_SUFFIXES:
        raise ValueError("अभी TXT, MD, CSV, JSON, LOG, XML, YAML और DOCX documents पढ़े जा सकते हैं।")
    if path.stat().st_size > MAX_FILE_BYTES:
        raise ValueError("File 2 MB से बड़ी है; सुरक्षित preview सीमा पार हुई।")
    if path.suffix.casefold() == ".docx":
        try:
            with zipfile.ZipFile(path, "r") as archive:
                info = archive.getinfo("word/document.xml")
                if info.file_size > MAX_FILE_BYTES:
                    raise ValueError("DOCX document XML सुरक्षित preview सीमा से बड़ा है।")
                xml = archive.read("word/document.xml")
            root = ET.fromstring(xml)
            ns = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
            paragraphs = []
            for paragraph in root.findall(".//w:p", ns):
                value = "".join(node.text or "" for node in paragraph.findall(".//w:t", ns))
                if value.strip(): paragraphs.append(value)
            return "\\n".join(paragraphs)[:100_000]
        except (zipfile.BadZipFile, KeyError, ET.ParseError) as exc:
            raise ValueError("DOCX file पढ़ने योग्य Office document नहीं है।") from exc
    return path.read_text(encoding="utf-8-sig", errors="replace")[:100_000]


class WindowsFileWorkflow:
    """Plan, preview, locally approve and execute bounded file-operation batches."""
    def __init__(self, home: str | Path | None = None):
        self.home = Path(home) if home else Path.home()
        self._pending: dict[str, tuple[str, float, list[dict[str, Any]]]] = {}

    def search(self, folder: str, query: str, max_results: int = 50) -> list[dict[str, str]]:
        root = _safe_path(folder, must_exist=True, kind="folder", home=self.home)
        needle = str(query or "").strip().casefold()
        if not needle or len(needle) > 120:
            raise ValueError("Search शब्द 1–120 अक्षरों का होना चाहिए।")
        limit = max(1, min(int(max_results), MAX_SEARCH_RESULTS))
        results = []
        for current, dirs, files in os.walk(root):
            dirs[:] = [d for d in dirs if d not in {"$RECYCLE.BIN", "System Volume Information"}]
            for name in sorted(dirs + files, key=str.casefold):
                if needle in name.casefold():
                    path = Path(current) / name
                    try:
                        path.resolve(strict=True).relative_to(root)
                        results.append({"name": name, "path": str(path.relative_to(self.home.resolve())).replace("\\", "/"),
                                        "kind": "folder" if path.is_dir() else "file"})
                    except (OSError, ValueError):
                        continue
                    if len(results) >= limit:
                        return results
        return results

    def read(self, path: str) -> dict[str, str]:
        target = _safe_path(path, must_exist=True, kind="file", home=self.home)
        return {"path": path, "content": _read_text(target)}

    def preview(self, steps: list[dict[str, Any]]) -> dict[str, Any]:
        if not isinstance(steps, list) or not 1 <= len(steps) <= MAX_STEPS:
            raise ValueError("एक workflow में 1 से 12 steps होने चाहिए।")
        clean: list[dict[str, Any]] = []
        descriptions = []
        planned_dirs: set[str] = set()
        for index, item in enumerate(steps, 1):
            if not isinstance(item, dict):
                raise ValueError("हर workflow step object होना चाहिए।")
            op = item.get("op")
            if op not in {"copy", "move", "rename", "create_folder", "write_text"}:
                raise ValueError("अनुमति-प्राप्त operations: copy, move, rename, create_folder, write_text.")
            step = {"op": op}
            if op in {"copy", "move"}:
                src = _safe_path(str(item.get("source", "")), must_exist=True, home=self.home)
                if not src.is_file():
                    raise ValueError("Copy/move में source file होना चाहिए।")
                dest = _safe_path(str(item.get("destination", "")), must_exist=False, home=self.home)
                parent_key = str(dest.parent.resolve()).casefold()
                if not dest.parent.is_dir() and parent_key not in planned_dirs:
                    raise ValueError("Destination folder पहले से मौजूद हो या इसी workflow में पहले बनाया गया हो।")
                step.update(source=str(src), destination=str(dest))
                descriptions.append(f"{index}. {op}: {src.name} → {dest.name}")
            elif op == "rename":
                src = _safe_path(str(item.get("source", "")), must_exist=True, home=self.home)
                if not src.is_file():
                    raise ValueError("Rename केवल file के लिए उपलब्ध है।")
                name = str(item.get("new_name", "")).strip()
                if not name or len(name) > 120 or name in {".", ".."} or any(c in name for c in '\\/:*?"<>|'):
                    raise ValueError("नया file name मान्य नहीं है।")
                dest = src.with_name(name)
                if dest.exists():
                    raise FileExistsError("Rename target पहले से मौजूद है।")
                step.update(source=str(src), destination=str(dest))
                descriptions.append(f"{index}. Rename: {src.name} → {name}")
            elif op == "create_folder":
                dest = _safe_path(str(item.get("path", "")), must_exist=False, home=self.home)
                parent_key = str(dest.parent.resolve()).casefold()
                if not dest.parent.is_dir() and parent_key not in planned_dirs:
                    raise ValueError("नया folder बनाने के लिए parent folder मौजूद हो या पहले step में बनाया गया हो।")
                step["destination"] = str(dest)
                planned_dirs.add(str(dest.resolve()).casefold())
                descriptions.append(f"{index}. नया folder: {dest.name}")
            else:
                dest = _safe_path(str(item.get("path", "")), must_exist=False, home=self.home)
                parent_key = str(dest.parent.resolve()).casefold()
                if not dest.parent.is_dir() and parent_key not in planned_dirs:
                    raise ValueError("नई file का parent folder मौजूद हो या workflow के पहले step में बनाया गया हो।")
                if dest.suffix.casefold() not in {".txt", ".md", ".csv", ".json"}:
                    raise ValueError("नई file केवल TXT, MD, CSV या JSON हो सकती है।")
                content = item.get("content")
                if not isinstance(content, str) or len(content.encode("utf-8")) > MAX_FILE_BYTES:
                    raise ValueError("Text content 2 MB से कम होना चाहिए।")
                step.update(destination=str(dest), content=content)
                descriptions.append(f"{index}. नई {dest.suffix.upper()} file: {dest.name} ({len(content)} अक्षर)")
            clean.append(step)
        digest = hashlib.sha256(json.dumps(clean, ensure_ascii=False, sort_keys=True).encode()).hexdigest()
        token = secrets.token_urlsafe(24)
        self._pending[token] = (digest, time.monotonic() + 180, clean)
        return {"approval_id": token, "expires_in_seconds": 180,
                "steps": descriptions, "requires_local_approval": True,
                "warning": "यह preview है। Execute करने के लिए Windows PC पर स्पष्ट Yes/No approval जरूरी है।"}

    def execute_approved(self, approval_id: str, *, approved: bool) -> dict[str, Any]:
        pending = self._pending.pop(str(approval_id), None)
        if not pending:
            raise PermissionError("Approval ID अमान्य, इस्तेमाल हो चुका या उपलब्ध नहीं है।")
        digest, expires, steps = pending
        if time.monotonic() > expires:
            raise PermissionError("Approval समय समाप्त हो गया; नया preview बनाएँ।")
        if not approved:
            return {"ok": False, "cancelled": True, "completed_steps": 0}
        current = hashlib.sha256(json.dumps(steps, ensure_ascii=False, sort_keys=True).encode()).hexdigest()
        if current != digest:
            raise PermissionError("Preview बदल गया; execution रोकी गई।")
        results = []
        for index, step in enumerate(steps, 1):
            op = step["op"]
            if op in {"copy", "move", "rename"}:
                src, dest = Path(step["source"]), Path(step["destination"])
                src = _safe_path(str(src.relative_to(self.home.resolve())).replace("\\", "/"),
                                 must_exist=True, home=self.home)
                dest = _safe_path(str(dest.relative_to(self.home.resolve())).replace("\\", "/"),
                                  must_exist=False, home=self.home)
                if dest.exists():
                    raise FileExistsError("Target पहले से मौजूद है; overwrite नहीं किया जाएगा।")
                if op == "copy":
                    shutil.copy2(src, dest)
                else:
                    src.rename(dest)
                results.append({"step": index, "ok": True, "operation": op,
                                "path": str(dest), "verified": dest.exists() and dest.is_file()})
            elif op == "create_folder":
                dest = Path(step["destination"])
                rel = str(dest.relative_to(self.home.resolve())).replace("\\", "/")
                dest = _safe_path(rel, must_exist=False, home=self.home)
                dest.mkdir()
                results.append({"step": index, "ok": True, "operation": op,
                                "path": str(dest), "verified": dest.is_dir()})
            else:
                dest = Path(step["destination"])
                rel = str(dest.relative_to(self.home.resolve())).replace("\\", "/")
                dest = _safe_path(rel, must_exist=False, home=self.home)
                payload = step["content"].encode("utf-8")
                with dest.open("xb") as handle:
                    handle.write(payload)
                results.append({"step": index, "ok": True, "operation": op,
                                "path": str(dest), "verified": dest.is_file() and dest.stat().st_size == len(payload)})
        return {"ok": True, "completed_steps": len(results), "results": results}
