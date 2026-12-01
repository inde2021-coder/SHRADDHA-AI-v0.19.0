"""User-approved, bounded multi-step workflows inside one selected Windows folder.

Supported operations are read_text, create_text, copy_file, move_file, rename_file
and make_directory. No delete, execution, shell, network path or overwrite operation
is exposed. Each mutating step is confirmed separately after a preview.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable
import hashlib
import json
import os
import secrets
import shutil
import time


MAX_STEPS = 12
MAX_TEXT_BYTES = 256 * 1024
MAX_FILE_BYTES = 20 * 1024 * 1024
TEXT_EXTENSIONS = {
    ".txt", ".md", ".csv", ".json", ".log", ".yaml", ".yml",
    ".xml", ".html", ".htm", ".py", ".kt", ".java", ".js", ".ts",
    ".css", ".ini", ".toml"
}
SUPPORTED_OPERATIONS = {
    "read_text", "read_document", "create_document", "create_text", "copy_file", "move_file", "rename_file", "make_directory"
}


@dataclass
class PendingWorkflow:
    token: str
    steps: list[dict[str, Any]]
    preview: list[dict[str, Any]]
    created_at: float


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(64 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


class ApprovedWindowsFileWorkflow:
    """A selected-root file workflow with preview, one-shot approval and replay protection."""

    def __init__(self, selected_root: str | Path):
        self.root = Path(selected_root).expanduser().resolve(strict=True)
        if not self.root.is_dir():
            raise ValueError("Select an existing folder as the workflow root.")
        self._pending: dict[str, PendingWorkflow] = {}

    def _path(self, relative: str, *, must_exist: bool = False) -> Path:
        if not isinstance(relative, str) or not relative.strip() or len(relative) > 240:
            raise ValueError("Every file path must be a non-empty relative path under 240 characters.")
        raw = relative.strip().replace("/", os.sep)
        candidate_parts = Path(raw).parts
        if (Path(raw).is_absolute() or any(part in {"", ".", ".."} for part in candidate_parts)
                or ":" in raw or raw.startswith(("\\\\", "//"))):
            raise ValueError("Absolute paths, drive paths and path traversal are blocked.")
        candidate = self.root.joinpath(*candidate_parts)
        # Reject symlinks at every existing path component, including parent folders.
        cursor = self.root
        for part in candidate_parts:
            cursor = cursor / part
            if cursor.is_symlink():
                raise ValueError("Symbolic links and junction-like path escapes are not allowed.")
        resolved = candidate.resolve(strict=must_exist)
        try:
            resolved.relative_to(self.root)
        except ValueError as exc:
            raise ValueError("The requested path escapes the selected workflow folder.") from exc
        if must_exist and not resolved.exists():
            raise FileNotFoundError("The requested file or folder does not exist.")
        return resolved

    def _validate_step(self, step: object) -> dict[str, Any]:
        if not isinstance(step, dict):
            raise ValueError("Every workflow step must be a JSON object.")
        operation = step.get("operation")
        if operation not in SUPPORTED_OPERATIONS:
            raise ValueError("Unsupported operation. Allowed: " + ", ".join(sorted(SUPPORTED_OPERATIONS)))
        normalized: dict[str, Any] = {"operation": operation}
        if operation == "create_document":
            target = self._path(step.get("path", ""))
            document = step.get("document")
            if target.suffix.casefold() not in {".pdf", ".docx", ".xlsx"}:
                raise ValueError("Document creation supports PDF, DOCX and XLSX only.")
            if not isinstance(document, dict) or len(json.dumps(document, ensure_ascii=False).encode("utf-8")) > MAX_TEXT_BYTES:
                raise ValueError("Document structure must be a JSON object up to 256 KB.")
            if target.exists():
                raise FileExistsError("Overwrite is blocked; choose a new destination filename.")
            normalized.update(path=step["path"], document=document)
        elif operation == "create_text":
            target = self._path(step.get("path", ""))
            text = step.get("content")
            if not isinstance(text, str) or len(text.encode("utf-8")) > MAX_TEXT_BYTES:
                raise ValueError("New text content must be UTF-8 text up to 256 KB.")
            if target.suffix.casefold() not in TEXT_EXTENSIONS:
                raise ValueError("New documents must use a supported text/document extension.")
            if target.exists():
                raise FileExistsError("Overwrite is blocked; choose a new destination filename.")
            normalized.update(path=step["path"], content=text)
        elif operation == "make_directory":
            target = self._path(step.get("path", ""))
            if target.exists():
                raise FileExistsError("The destination folder already exists.")
            normalized["path"] = step["path"]
        elif operation in {"read_text", "read_document"}:
            source = self._path(step.get("path", ""), must_exist=True)
            if not source.is_file():
                raise ValueError("Only regular files can be read.")
            if operation == "read_text":
                if source.suffix.casefold() not in TEXT_EXTENSIONS:
                    raise ValueError("Text read is limited to supported UTF-8 text/document files.")
                if source.stat().st_size > MAX_TEXT_BYTES:
                    raise ValueError("Text preview is limited to 256 KB.")
            else:
                if source.suffix.casefold() not in {".pdf", ".docx", ".xlsx"}:
                    raise ValueError("Document inspection supports PDF, DOCX and XLSX only.")
                if source.stat().st_size > 25 * 1024 * 1024:
                    raise ValueError("Document inspection is limited to 25 MB.")
            normalized["path"] = step["path"]
        else:
            source = self._path(step.get("source", ""), must_exist=True)
            if not source.is_file() or source.stat().st_size > MAX_FILE_BYTES:
                raise ValueError("Copy/move/rename is limited to regular files up to 20 MB.")
            destination_value = step.get("destination") if operation in {"copy_file", "move_file"} else step.get("new_path")
            destination = self._path(destination_value or "")
            if destination.exists():
                raise FileExistsError("Overwrite is blocked; choose a new destination filename.")
            normalized.update(source=step["source"], destination=destination_value) if operation in {"copy_file", "move_file"} else normalized.update(source=step["source"], new_path=destination_value)
        return normalized

    def preview(self, steps: list[dict[str, Any]]) -> dict[str, Any]:
        if not isinstance(steps, list) or not 1 <= len(steps) <= MAX_STEPS:
            raise ValueError(f"Provide between 1 and {MAX_STEPS} workflow steps.")
        normalized = [self._validate_step(step) for step in steps]
        preview: list[dict[str, Any]] = []
        for index, step in enumerate(normalized, start=1):
            operation = step["operation"]
            item: dict[str, Any] = {"step": index, "operation": operation}
            if operation in {"read_text", "read_document", "copy_file", "move_file", "rename_file"}:
                source = self._path(step["path"] if operation in {"read_text", "read_document"} else step["source"], must_exist=True)
                item.update(source=str(source.relative_to(self.root)), source_sha256=_sha256(source),
                            source_size=source.stat().st_size)
            if operation in {"create_text", "create_document", "make_directory"}:
                item["destination"] = step["path"]
            elif operation in {"copy_file", "move_file"}:
                item["destination"] = step["destination"]
            elif operation == "rename_file":
                item["destination"] = step["new_path"]
            if operation == "create_text":
                item["content_sha256"] = hashlib.sha256(step["content"].encode("utf-8")).hexdigest()
                item["content_bytes"] = len(step["content"].encode("utf-8"))
            elif operation == "create_document":
                encoded = json.dumps(step["document"], ensure_ascii=False, sort_keys=True).encode("utf-8")
                item["content_sha256"] = hashlib.sha256(encoded).hexdigest()
                item["content_bytes"] = len(encoded)
                item["format"] = Path(step["path"]).suffix.upper()
            preview.append(item)
        token = secrets.token_urlsafe(24)
        self._pending[token] = PendingWorkflow(token, normalized, preview, time.monotonic())
        return {
            "approval_token": token,
            "selected_root": str(self.root),
            "steps": preview,
            "safety": "No action has run. Each step needs a separate local confirmation. Existing files are never overwritten.",
        }

    def execute(self, approval_token: str,
                approve_step: Callable[[dict[str, Any]], bool]) -> dict[str, Any]:
        pending = self._pending.pop(str(approval_token or ""), None)
        if pending is None or time.monotonic() - pending.created_at > 600:
            raise ValueError("Workflow approval is missing, expired or already used. Preview it again.")
        completed: list[dict[str, Any]] = []
        stopped = False
        remaining_plan: list[dict[str, Any]] = []
        for index, (step, preview) in enumerate(zip(pending.steps, pending.preview)):
            operation = step["operation"]
            # Re-check source fingerprint and destination immediately before each step.
            if operation in {"read_text", "read_document", "copy_file", "move_file", "rename_file"}:
                source_key = "path" if operation in {"read_text", "read_document"} else "source"
                source = self._path(step[source_key], must_exist=True)
                if _sha256(source) != preview["source_sha256"]:
                    raise RuntimeError("A source file changed after preview; workflow stopped. Preview again.")
            destination_value = (
                step.get("path") if operation in {"create_text", "create_document", "make_directory"} else
                step.get("destination") if operation in {"copy_file", "move_file"} else
                step.get("new_path") if operation == "rename_file" else None
            )
            destination = self._path(destination_value) if destination_value else None
            if destination is not None and destination.exists():
                raise FileExistsError("A destination appeared after preview; overwrite is blocked.")
            if not approve_step(preview):
                completed.append({"step": preview["step"], "status": "skipped_by_user", "operation": operation})
                stopped = True
                # The declined step is intentionally excluded. Resume can only
                # preview future steps, never replay completed or declined work.
                remaining_plan = pending.steps[index + 1:]
                break
            if operation == "read_text":
                source = self._path(step["path"], must_exist=True)
                result = source.read_text(encoding="utf-8")
                completed.append({"step": preview["step"], "status": "read", "path": step["path"], "content": result[:MAX_TEXT_BYTES]})
            elif operation == "read_document":
                from .document_inspector import inspect_document
                source = self._path(step["path"], must_exist=True)
                completed.append({"step": preview["step"], "status": "inspected", "path": step["path"], "document": inspect_document(source)})
            elif operation == "create_document":
                from .document_creator import create_document
                destination.parent.mkdir(parents=True, exist_ok=True)
                result = create_document(destination, step["document"])
                completed.append({"step": preview["step"], "status": "created", **result})
            elif operation == "create_text":
                destination.parent.mkdir(parents=True, exist_ok=True)
                # Exclusive create guarantees an existing destination is never replaced.
                with destination.open("x", encoding="utf-8", newline="") as stream:
                    stream.write(step["content"])
                completed.append({"step": preview["step"], "status": "created", "path": step["path"]})
            elif operation == "make_directory":
                destination.mkdir(parents=True, exist_ok=False)
                completed.append({"step": preview["step"], "status": "created", "path": step["path"]})
            elif operation == "copy_file":
                source = self._path(step["source"], must_exist=True)
                destination.parent.mkdir(parents=True, exist_ok=True)
                with source.open("rb") as src, destination.open("xb") as dst:
                    shutil.copyfileobj(src, dst, length=64 * 1024)
                shutil.copystat(source, destination, follow_symlinks=False)
                completed.append({"step": preview["step"], "status": "copied", "source": step["source"], "destination": step["destination"]})
            elif operation == "move_file":
                source = self._path(step["source"], must_exist=True)
                destination.parent.mkdir(parents=True, exist_ok=True)
                with source.open("rb") as src, destination.open("xb") as dst:
                    shutil.copyfileobj(src, dst, length=64 * 1024)
                shutil.copystat(source, destination, follow_symlinks=False)
                source.unlink()
                completed.append({"step": preview["step"], "status": "moved", "source": step["source"], "destination": step["destination"]})
            elif operation == "rename_file":
                source = self._path(step["source"], must_exist=True)
                destination.parent.mkdir(parents=True, exist_ok=True)
                with source.open("rb") as src, destination.open("xb") as dst:
                    shutil.copyfileobj(src, dst, length=64 * 1024)
                shutil.copystat(source, destination, follow_symlinks=False)
                source.unlink()
                completed.append({"step": preview["step"], "status": "renamed", "source": step["source"], "destination": step["new_path"]})
        return {
            "completed": completed,
            "stopped": stopped,
            "remaining_steps": len(remaining_plan),
            "remaining_plan": remaining_plan,
            "note": "Completed and declined steps are excluded from remaining_plan. Resume creates a fresh preview and asks approval for every remaining step.",
        }
