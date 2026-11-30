"""Preview-first, bounded Windows workflows for PDF, Word, Excel and PowerPoint.

Content edits/conversions create a new output file. Explicit move/rename operations
relocate the original file. All paths are confined to Documents/Downloads/Desktop.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import secrets
import shutil
import time
from pathlib import Path
from typing import Any

ROOTS = {"documents", "downloads", "desktop"}
MAX_STEPS = 30
MAX_BYTES = 20 * 1024 * 1024
MAX_TEXT = 250_000


def _replace_paragraph_text_preserving_runs(paragraph, find: str, replacement: str) -> int:
    """Replace text while retaining run formatting outside the replaced span."""
    if not find:
        return 0
    changed = 0
    search_from = 0
    while True:
        runs = list(paragraph.runs)
        combined = "".join(run.text for run in runs)
        start = combined.find(find, search_from)
        if start < 0:
            return changed
        end = start + len(find)
        cursor = 0
        first = last = None
        first_offset = last_offset = 0
        for index, run in enumerate(runs):
            next_cursor = cursor + len(run.text)
            if first is None and start < next_cursor:
                first, first_offset = index, start - cursor
            if end <= next_cursor:
                last, last_offset = index, end - cursor
                break
            cursor = next_cursor
        if first is None or last is None:
            return changed
        if first == last:
            value = runs[first].text
            runs[first].text = value[:first_offset] + replacement + value[last_offset:]
        else:
            runs[first].text = runs[first].text[:first_offset] + replacement
            for index in range(first + 1, last):
                runs[index].text = ""
            runs[last].text = runs[last].text[last_offset:]
        changed += 1
        # Skip inserted replacement text so find strings contained in replacement
        # cannot cause an infinite loop; continue scanning the original suffix.
        search_from = start + len(replacement)


def _verify_output_file(path: Path) -> dict[str, Any]:
    if not path.is_file() or path.stat().st_size <= 0 or path.stat().st_size > MAX_BYTES:
        raise RuntimeError("Output verification failed or output exceeds 20 MB.")
    suffix = path.suffix.casefold()
    if suffix == ".pdf":
        from pypdf import PdfReader
        reader = PdfReader(str(path), strict=True)
        if not reader.pages:
            raise RuntimeError("Generated PDF में कोई page नहीं है।")
        return {"format": "pdf", "pages": len(reader.pages)}
    if suffix == ".docx":
        from zipfile import ZipFile
        from docx import Document
        with ZipFile(path) as archive:
            if archive.testzip() is not None:
                raise RuntimeError("Generated Word archive corrupt है।")
        document = Document(str(path))
        return {"format": "docx", "paragraphs": len(document.paragraphs), "tables": len(document.tables)}
    if suffix == ".xlsx":
        from zipfile import ZipFile
        from openpyxl import load_workbook
        with ZipFile(path) as archive:
            if archive.testzip() is not None:
                raise RuntimeError("Generated Excel archive corrupt है।")
        book = load_workbook(path, read_only=True, data_only=False)
        try:
            return {"format": "xlsx", "sheets": list(book.sheetnames)}
        finally:
            book.close()
    if suffix == ".pptx":
        from zipfile import ZipFile
        from pptx import Presentation
        with ZipFile(path) as archive:
            if archive.testzip() is not None:
                raise RuntimeError("Generated PowerPoint archive corrupt है।")
        deck = Presentation(str(path))
        return {"format": "pptx", "slides": len(deck.slides)}
    if suffix in {".png", ".jpg", ".jpeg", ".bmp"}:
        with path.open("rb") as stream:
            header = stream.read(8)
        valid = (suffix == ".png" and header.startswith(b"\x89PNG\r\n\x1a\n")) or (suffix in {".jpg", ".jpeg"} and header.startswith(b"\xff\xd8")) or (suffix == ".bmp" and header.startswith(b"BM"))
        if not valid:
            raise RuntimeError("Image output signature अमान्य है।")
        return {"format": suffix.lstrip("."), "bytes": path.stat().st_size}
    if suffix in {".txt", ".csv"}:
        path.read_text(encoding="utf-8")
        return {"format": suffix.lstrip("."), "bytes": path.stat().st_size}
    return {"format": suffix.lstrip("."), "bytes": path.stat().st_size}


def _roots(home: Path) -> dict[str, Path]:
    result = {}
    base = home.resolve(strict=True)
    for name in ("Documents", "Downloads", "Desktop"):
        try:
            path = (base / name).resolve(strict=True)
            path.relative_to(base)
            if path.is_dir():
                result[name.casefold()] = path
        except (OSError, ValueError):
            continue
    return result


def _path(raw: str, home: Path, *, exists: bool, directory: bool | None = None) -> Path:
    if not isinstance(raw, str) or not raw.strip() or len(raw) > 500:
        raise ValueError("Documents/Downloads/Desktop के अंदर का relative path दें।")
    value = raw.replace("\\", "/").strip()
    parts = [part for part in value.split("/") if part]
    if not parts or parts[0].casefold() not in ROOTS or any(part in {".", ".."} or ":" in part for part in parts):
        raise ValueError("Absolute/network path और path traversal अनुमति-प्राप्त नहीं हैं।")
    root = _roots(home).get(parts[0].casefold())
    if root is None:
        raise FileNotFoundError("Documents/Downloads/Desktop folder उपलब्ध नहीं है।")
    candidate = root.joinpath(*parts[1:])
    if candidate.exists():
        resolved = candidate.resolve(strict=True)
    else:
        parent = candidate.parent.resolve(strict=True)
        parent.relative_to(root)
        resolved = candidate
    resolved.relative_to(root)
    if exists and not resolved.exists():
        raise FileNotFoundError(f"File नहीं मिली: {raw}")
    if not exists and resolved.exists():
        raise FileExistsError("Existing destination overwrite नहीं होगी; नया नाम चुनें।")
    if directory is True and exists and not resolved.is_dir():
        raise ValueError("यह folder नहीं है।")
    if directory is False and exists and not resolved.is_file():
        raise ValueError("यह file नहीं है।")
    return resolved


def _load_pdf(path: Path) -> str:
    from pypdf import PdfReader
    reader = PdfReader(str(path))
    if len(reader.pages) > 500:
        raise ValueError("PDF में 500 से अधिक pages हैं।")
    return "\n".join(page.extract_text() or "" for page in reader.pages)[:MAX_TEXT]


def _load_docx(path: Path) -> str:
    from docx import Document
    doc = Document(str(path))
    chunks = [paragraph.text for paragraph in doc.paragraphs]
    for table in doc.tables:
        for row in table.rows:
            chunks.append("\t".join(cell.text for cell in row.cells))
    return "\n".join(chunks)[:MAX_TEXT]


def _load_xlsx(path: Path) -> str:
    from openpyxl import load_workbook
    book = load_workbook(path, read_only=True, data_only=True)
    chunks = []
    try:
        for sheet in book.worksheets[:30]:
            chunks.append(f"[Sheet: {sheet.title}]")
            for row in sheet.iter_rows(min_row=1, max_row=500, values_only=True):
                chunks.append("\t".join("" if value is None else str(value) for value in row[:30]))
                if sum(map(len, chunks)) > MAX_TEXT:
                    return "\n".join(chunks)[:MAX_TEXT]
        return "\n".join(chunks)[:MAX_TEXT]
    finally:
        book.close()


def _load_pptx(path: Path) -> str:
    from pptx import Presentation
    deck = Presentation(str(path))
    chunks = []
    for index, slide in enumerate(deck.slides[:200], 1):
        chunks.append(f"[Slide {index}]")
        for shape in slide.shapes:
            if getattr(shape, "has_text_frame", False):
                chunks.append(shape.text)
            if getattr(shape, "has_table", False):
                for row in shape.table.rows:
                    chunks.append("\t".join(cell.text for cell in row.cells))
    return "\n".join(chunks)[:MAX_TEXT]


def read_document(path: Path) -> dict[str, Any]:
    if path.stat().st_size > MAX_BYTES:
        raise ValueError("Office document 20 MB से बड़ा है।")
    suffix = path.suffix.casefold()
    readers = {".pdf": _load_pdf, ".docx": _load_docx, ".xlsx": _load_xlsx, ".pptx": _load_pptx}
    if suffix not in readers:
        raise ValueError("केवल PDF, DOCX, XLSX और PPTX supported हैं।")
    return {"path": str(path), "format": suffix[1:].upper(), "text": readers[suffix](path)}


class OfficeWorkflow:
    """Validate a complete plan, then execute once after a local confirmation."""

    def __init__(self, home: str | Path | None = None, *, progress_callback=None):
        self.progress_callback = progress_callback if callable(progress_callback) else None
        self.home = Path(home or Path.home()).resolve()
        self.pending: dict[str, tuple[str, float, list[dict[str, Any]]]] = {}
        self.resume_context: dict[str, dict[str, Any]] = {}
        self.last_run_id: str | None = None
        local_root = Path(os.environ.get("LOCALAPPDATA", str(self.home / ".shraddha-ai")))
        self.recovery_dir = local_root / "ShraddhaAI" / "office-workflows"
        self.recovery_dir.mkdir(parents=True, exist_ok=True)

    def _write_recovery(self, path: Path, payload: dict[str, Any]) -> None:
        temporary = path.with_suffix(".tmp")
        encoded = json.dumps(payload, ensure_ascii=False, sort_keys=True)
        if len(encoded.encode("utf-8")) > 2 * 1024 * 1024:
            raise ValueError("Workflow recovery journal 2 MB से बड़ा है; resume journal नहीं लिखा गया।")
        # Flush journal bytes before the atomic replace so a sudden Windows
        # process/OS restart is less likely to leave a zero-length checkpoint.
        with temporary.open("w", encoding="utf-8", newline="") as stream:
            stream.write(encoded)
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temporary, path)
        try:
            directory_fd = os.open(str(path.parent), os.O_RDONLY)
            try:
                os.fsync(directory_fd)
            finally:
                os.close(directory_fd)
        except OSError:
            # Directory fsync is not supported by every Windows filesystem.
            pass

    def list_recoverable(self) -> list[dict[str, Any]]:
        """Return only structurally valid, identity-bound recovery entries.

        This is a metadata-only index: it never exposes document contents or paths.
        Full digest/path/output validation is repeated by prepare_resume before preview.
        """
        items = []
        for path in self.recovery_dir.glob("*.json"):
            try:
                recovery_id = path.stem
                if not re.fullmatch(r"[a-f0-9]{64}", recovery_id):
                    continue
                journal = json.loads(path.read_text(encoding="utf-8"))
                if not isinstance(journal, dict) or journal.get("state") not in {"running", "interrupted", "needs_review"}:
                    continue
                steps = journal.get("steps")
                if not isinstance(steps, list) or not 1 <= len(steps) <= MAX_STEPS:
                    continue
                digest = hashlib.sha256(json.dumps(steps, ensure_ascii=False, sort_keys=True).encode()).hexdigest()
                if digest != journal.get("digest") or journal.get("run_id", digest) != recovery_id:
                    continue
                completed = journal.get("completed_steps", 0)
                active = journal.get("active_step")
                if type(completed) is not int or not 0 <= completed <= len(steps):
                    continue
                if active is not None and (type(active) is not int or not completed < active <= len(steps)):
                    continue
                next_step = steps[completed] if completed < len(steps) else {}
                if not isinstance(next_step, dict):
                    continue
                items.append({
                    "recovery_id": recovery_id, "state": journal["state"],
                    "completed_steps": completed, "total_steps": len(steps),
                    "remaining_steps": len(steps) - completed,
                    "active_step": active, "next_operation": str(next_step.get("op", ""))[:48],
                    "error": str(journal.get("error", ""))[:240],
                    "requires_inspection": active is not None,
                })
            except (OSError, ValueError, TypeError):
                continue
        return sorted(items, key=lambda item: item["recovery_id"], reverse=True)

    def prepare_resume(self, recovery_id: str, *, retry_interrupted_step: bool = False) -> dict[str, Any]:
        if not isinstance(recovery_id, str) or not re.fullmatch(r"[a-f0-9]{64}", recovery_id):
            raise ValueError("Recovery ID अमान्य है।")
        path = self.recovery_dir / (recovery_id + ".json")
        journal = json.loads(path.read_text(encoding="utf-8"))
        if journal.get("state") not in {"running", "interrupted", "needs_review"}:
            raise PermissionError("यह workflow recovery के लिए उपलब्ध नहीं है।")
        steps = journal.get("steps")
        if not isinstance(steps, list) or not 1 <= len(steps) <= MAX_STEPS:
            raise ValueError("Recovery journal में workflow plan अमान्य है।")
        digest = hashlib.sha256(json.dumps(steps, ensure_ascii=False, sort_keys=True).encode()).hexdigest()
        stored_run_id = journal.get("run_id", digest)
        if digest != journal.get("digest") or stored_run_id != recovery_id:
            raise PermissionError("Recovery plan/run ID mismatch; resume रोक दिया गया।")
        active = journal.get("active_step")
        completed = journal.get("completed_steps", 0)
        if not isinstance(completed, int) or isinstance(completed, bool) or not 0 <= completed <= len(steps):
            raise ValueError("Recovery journal completed-step count अमान्य है।")
        if active is not None and (not isinstance(active, int) or isinstance(active, bool) or not completed < active <= len(steps)):
            raise ValueError("Recovery journal active-step index अमान्य है।")
        if active is not None:
            if not retry_interrupted_step:
                raise PermissionError("बीच में रुके step का परिणाम अनिश्चित है। पहले output जाँचें; partial output हटाने और source सुरक्षित होने की पुष्टि के बाद ही retry चुनें।")
            step = steps[int(active) - 1]
            destination_relative = Path(step["destination"]).relative_to(self.home).as_posix()
            try:
                _path(destination_relative, self.home, exists=True, directory=False)
            except FileNotFoundError:
                _path(destination_relative, self.home, exists=False)
            else:
                raise FileExistsError("Interrupted step का destination अभी मौजूद है। उसे manually inspect करके हटाएँ; automatic overwrite नहीं होगा।")
            if step["op"] in {"move", "rename"}:
                source_value = step.get("source", "")
                if source_value.startswith("@step:"):
                    raise PermissionError("Chained move/rename interrupted हुआ; manual recovery आवश्यक है।")
                _path(Path(source_value).relative_to(self.home).as_posix(), self.home, exists=True, directory=False)
            journal["active_step"] = None
            active = None
        completed = int(journal.get("completed_steps", 0))
        outputs = journal.get("step_outputs", {})
        for key, value in outputs.items():
            output = _path(Path(value).relative_to(self.home).as_posix(), self.home, exists=True, directory=False)
            _verify_output_file(output)
        approval_id = secrets.token_urlsafe(24)
        self.pending[approval_id] = (digest, time.monotonic() + 180, steps)
        self.resume_context[approval_id] = {
            "journal_path": str(path), "recovery_id": recovery_id, "completed_steps": completed,
            "results": journal.get("results", []), "step_outputs": outputs,
            "journal": journal,
        }
        return {
            "approval_id": approval_id, "recovery_id": recovery_id,
            "completed_steps": completed, "total_steps": len(steps),
            "remaining_steps": len(steps) - completed,
            "active_step": active,
            "next_operation": next((step.get("op") for index, step in enumerate(steps, 1) if index > completed), None),
            "steps": [f"{i}. {step.get('op')} → {Path(step.get('destination', '')).name}" for i, step in enumerate(steps, 1) if i > completed],
            "requires_local_approval": True,
            "warning": "Resume केवल शेष steps चलाएगा; पहले पूरे हुए steps दोबारा execute नहीं होंगे।",
        }

    def search(self, folder: str, query: str, limit: int = 60) -> list[dict[str, str]]:
        root = _path(folder, self.home, exists=True, directory=True)
        needle = query.strip().casefold()
        if not needle or len(needle) > 120:
            raise ValueError("Search शब्द 1–120 अक्षरों का होना चाहिए।")
        found = []
        for current, dirs, files in os.walk(root):
            dirs[:] = [name for name in dirs if name not in {"$RECYCLE.BIN", "System Volume Information"}]
            for name in files:
                path = Path(current) / name
                if needle in name.casefold() and path.suffix.casefold() in {".pdf", ".docx", ".xlsx", ".pptx"}:
                    try:
                        path.resolve(strict=True).relative_to(root)
                        found.append({"name": name, "path": path.relative_to(self.home).as_posix()})
                    except (OSError, ValueError):
                        continue
                    if len(found) >= max(1, min(int(limit), 100)):
                        return found
        return found

    def read(self, relative_path: str) -> dict[str, Any]:
        return read_document(_path(relative_path, self.home, exists=True, directory=False))

    def preview(self, steps: list[dict[str, Any]]) -> dict[str, Any]:
        if not isinstance(steps, list) or not 1 <= len(steps) <= MAX_STEPS:
            raise ValueError("एक workflow में 1–30 steps होने चाहिए।")
        clean, descriptions, destinations = [], [], set()
        planned_outputs: dict[int, Path] = {}

        def resolve_preview_source(value: Any, current_step: int) -> tuple[Path, int | None]:
            if isinstance(value, str) and value.startswith("@step:"):
                try:
                    referenced_step = int(value.split(":", 1)[1])
                except ValueError as exc:
                    raise ValueError("Step reference का format @step:N होना चाहिए।") from exc
                if referenced_step < 1 or referenced_step >= current_step or referenced_step not in planned_outputs:
                    raise ValueError("Source reference केवल पहले वाले step के output को point कर सकता है।")
                return planned_outputs[referenced_step], referenced_step
            if not isinstance(value, str):
                raise ValueError("Source path string होना चाहिए।")
            path = _path(value, self.home, exists=True, directory=False)
            if path.stat().st_size > MAX_BYTES:
                raise ValueError("Source document 20 MB से बड़ा है।")
            return path, None

        fields = {
            "copy": {"source", "destination"}, "move": {"source", "destination"},
            "rename": {"source", "new_name"}, "pdf_to_text": {"source", "destination"},
            "pdf_merge": {"sources", "destination"}, "pdf_rotate_pages": {"source", "destination", "pages", "degrees"}, "pdf_extract_pages": {"source", "destination", "pages"},
            "docx_append": {"source", "destination", "text"}, "docx_replace_text": {"source", "destination", "find", "replace"}, "docx_create": {"destination", "title", "paragraphs"},
            "docx_format_paragraph": {"source", "destination", "paragraph_index", "style", "bold", "italic", "alignment"},
            "docx_add_table": {"source", "destination", "headers", "rows"},
            "docx_set_page_layout": {"source", "destination", "orientation", "page_size", "margin_top", "margin_bottom", "margin_left", "margin_right"},
            "docx_set_header_footer": {"source", "destination", "header", "footer", "alignment", "bold", "include_page_number"},
            "xlsx_set_cell": {"source", "destination", "sheet", "cell", "value"}, "xlsx_create": {"destination", "sheet", "rows"},
            "xlsx_append_row": {"source", "destination", "sheet", "values"},
            "xlsx_set_formula": {"source", "destination", "sheet", "cell", "formula"},
            "xlsx_add_sheet": {"source", "destination", "sheet", "rows"},
            "xlsx_rename_sheet": {"source", "destination", "sheet", "new_name"},
            "xlsx_format_range": {"source", "destination", "sheet", "cell_range", "style"},
            "xlsx_configure_sheet": {"source", "destination", "sheet", "freeze_panes", "auto_filter", "column_widths", "hide_gridlines"},
            "xlsx_add_chart": {"source", "destination", "sheet", "chart_type", "data_range", "categories_range", "anchor", "title", "style", "width", "height", "legend_position", "x_axis_title", "y_axis_title"},
            "pptx_add_slide": {"source", "destination", "title", "body"},
            "pptx_add_layout_slide": {"source", "destination", "layout_index", "title", "body"}, "pptx_create": {"destination", "title", "slides"},
            "pptx_replace_text": {"source", "destination", "find", "replace"},
            "pptx_add_text_box": {"source", "destination", "slide", "text", "left", "top", "width", "height", "font_size", "bold"},
            "pptx_add_table": {"source", "destination", "slide", "rows", "left", "top", "width", "height"},
            "pptx_set_notes": {"source", "destination", "slide", "notes"},
            "pptx_set_slide_background": {"source", "destination", "slide", "color"},
            "pptx_format_text": {"source", "destination", "slide", "shape_index", "font_size", "bold", "italic", "color", "alignment"},
            "pptx_add_image": {"source", "destination", "slide", "image_path", "left", "top", "width", "height"},
        }
        for index, raw in enumerate(steps, 1):
            if not isinstance(raw, dict):
                raise ValueError("हर step JSON object होना चाहिए।")
            op = raw.get("op")
            required_fields = fields.get(op, set())
            if op == "xlsx_add_chart":
                required_fields = required_fields - {"style", "width", "height", "legend_position", "x_axis_title", "y_axis_title"}
            if op not in fields or set(raw) - ({"op"} | fields[op]) or not required_fields.issubset(raw):
                raise ValueError(f"Step {index}: operation के fields missing या unsupported हैं।")
            step: dict[str, Any] = {"op": op}
            source = None
            source_ref = None
            if op in {"copy", "move", "rename", "pdf_to_text", "pdf_rotate_pages", "pdf_extract_pages", "docx_append", "docx_replace_text", "docx_format_paragraph", "docx_add_table", "docx_set_page_layout", "docx_set_header_footer", "xlsx_set_cell", "xlsx_append_row", "xlsx_set_formula", "xlsx_add_sheet", "xlsx_rename_sheet", "xlsx_format_range", "xlsx_configure_sheet", "xlsx_add_chart", "pptx_add_slide", "pptx_add_layout_slide", "pptx_replace_text", "pptx_add_text_box", "pptx_add_table", "pptx_set_notes", "pptx_set_slide_background", "pptx_format_text", "pptx_add_image"}:
                source, source_ref = resolve_preview_source(raw["source"], index)
                expected = {
                    "pdf_to_text": ".pdf", "pdf_rotate_pages": ".pdf", "pdf_extract_pages": ".pdf",
                    "docx_append": ".docx", "docx_replace_text": ".docx", "docx_format_paragraph": ".docx", "docx_add_table": ".docx", "docx_set_page_layout": ".docx", "docx_set_header_footer": ".docx",
                    "xlsx_set_cell": ".xlsx", "xlsx_append_row": ".xlsx", "xlsx_set_formula": ".xlsx", "xlsx_add_sheet": ".xlsx", "xlsx_rename_sheet": ".xlsx", "xlsx_format_range": ".xlsx", "xlsx_configure_sheet": ".xlsx", "xlsx_add_chart": ".xlsx",
                    "pptx_add_slide": ".pptx", "pptx_add_layout_slide": ".pptx", "pptx_replace_text": ".pptx", "pptx_add_text_box": ".pptx", "pptx_add_table": ".pptx", "pptx_set_notes": ".pptx", "pptx_set_slide_background": ".pptx", "pptx_format_text": ".pptx", "pptx_add_image": ".pptx",
                }.get(op)
                if expected and source.suffix.casefold() != expected:
                    raise ValueError(f"{op} के लिए source {expected} होना चाहिए।")
                step["source"] = f"@step:{source_ref}" if source_ref else str(source)

            if op == "rename":
                new_name = raw["new_name"]
                if not isinstance(new_name, str) or not new_name or Path(new_name).name != new_name or new_name in {".", ".."}:
                    raise ValueError("Rename में केवल नया file name दें।")
                destination = _path((source.parent.relative_to(self.home) / new_name).as_posix(), self.home, exists=False)
            elif op == "pdf_merge":
                items = raw["sources"]
                if not isinstance(items, list) or not 2 <= len(items) <= 10:
                    raise ValueError("PDF merge के लिए 2–10 source PDFs दें।")
                sources, normalized_sources = [], []
                for item in items:
                    path, referenced_step = resolve_preview_source(item, index)
                    sources.append(path)
                    normalized_sources.append(f"@step:{referenced_step}" if referenced_step else str(path))
                if any(path.suffix.casefold() != ".pdf" for path in sources):
                    raise ValueError("PDF merge में केवल PDF files हो सकती हैं।")
                if any(path.exists() and path.stat().st_size > MAX_BYTES for path in sources):
                    raise ValueError("कोई PDF source 20 MB से बड़ा है।")
                step["sources"] = normalized_sources
                destination = _path(raw["destination"], self.home, exists=False)
                if destination.suffix.casefold() != ".pdf":
                    raise ValueError("Merged PDF output .pdf होना चाहिए।")
            else:
                destination = _path(raw["destination"], self.home, exists=False)

            expected_dest = {
                "pdf_to_text": ".txt", "pdf_merge": ".pdf", "pdf_rotate_pages": ".pdf", "pdf_extract_pages": ".pdf",
                "docx_append": ".docx", "docx_replace_text": ".docx", "docx_format_paragraph": ".docx", "docx_add_table": ".docx", "docx_set_page_layout": ".docx", "docx_set_header_footer": ".docx",
                "xlsx_set_cell": ".xlsx", "xlsx_append_row": ".xlsx", "xlsx_set_formula": ".xlsx", "xlsx_add_sheet": ".xlsx", "xlsx_rename_sheet": ".xlsx", "xlsx_format_range": ".xlsx", "xlsx_configure_sheet": ".xlsx", "xlsx_add_chart": ".xlsx",
                "pptx_add_slide": ".pptx", "pptx_add_layout_slide": ".pptx", "pptx_replace_text": ".pptx", "pptx_add_text_box": ".pptx", "pptx_add_table": ".pptx", "pptx_set_notes": ".pptx", "pptx_set_slide_background": ".pptx", "pptx_format_text": ".pptx", "pptx_add_image": ".pptx",
            }.get(op)
            if expected_dest and destination.suffix.casefold() != expected_dest:
                raise ValueError(f"{op} का output {expected_dest} होना चाहिए।")
            if source and op in {"copy", "move", "rename"} and destination.suffix.casefold() != source.suffix.casefold():
                raise ValueError("Copy/move/rename में file extension नहीं बदल सकते।")
            key = str(destination).casefold()
            if key in destinations:
                raise ValueError("एक workflow में duplicate output destination नहीं हो सकता।")
            destinations.add(key)
            step["destination"] = str(destination)
            planned_outputs[index] = destination
            if source_ref is not None and op in {"move", "rename"}:
                planned_outputs[source_ref] = destination

            if op == "pdf_extract_pages":
                pages = raw["pages"]
                if not isinstance(pages, list) or not 1 <= len(pages) <= 200 or any(not isinstance(n, int) or isinstance(n, bool) or n < 1 for n in pages):
                    raise ValueError("PDF extract में 1–200 valid page numbers दें।")
                step["pages"] = sorted(set(pages))
            elif op == "docx_format_paragraph":
                paragraph_index, style, bold, italic, alignment = raw["paragraph_index"], raw["style"], raw["bold"], raw["italic"], raw["alignment"]
                if not isinstance(paragraph_index, int) or isinstance(paragraph_index, bool) or paragraph_index < 1 or not isinstance(style, str) or style not in {"Normal", "Title", "Subtitle", "Heading 1", "Heading 2", "Heading 3", "Quote", "Intense Quote", "List Bullet", "List Number"} or not isinstance(bold, bool) or not isinstance(italic, bool) or not isinstance(alignment, str) or alignment not in {"left", "center", "right", "justify"}:
                    raise ValueError("Word paragraph formatting options अमान्य हैं।")
                step.update(paragraph_index=paragraph_index, style=style, bold=bold, italic=italic, alignment=alignment)
            elif op == "docx_set_header_footer":
                header, footer, alignment, bold, page_number = raw["header"], raw["footer"], raw["alignment"], raw["bold"], raw["include_page_number"]
                if any(not isinstance(v, str) or len(v) > 500 for v in (header, footer)) or alignment not in {"left", "center", "right"} or not isinstance(bold, bool) or not isinstance(page_number, bool):
                    raise ValueError("Word header/footer text, alignment या options अमान्य हैं।")
                step.update(header=header, footer=footer, alignment=alignment, bold=bold, include_page_number=page_number)
            elif op == "docx_set_page_layout":
                orientation, page_size = raw["orientation"], raw["page_size"]
                margins = [raw[k] for k in ("margin_top", "margin_bottom", "margin_left", "margin_right")]
                if orientation not in {"portrait", "landscape"} or page_size not in {"A4", "A3", "Letter", "Legal"} or any(not isinstance(v, (int, float)) or not 0.1 <= v <= 3 for v in margins):
                    raise ValueError("Word page layout orientation, size या margins अमान्य हैं।")
                step.update(orientation=orientation, page_size=page_size, margin_top=margins[0], margin_bottom=margins[1], margin_left=margins[2], margin_right=margins[3])
            elif op == "docx_add_table":
                headers, rows = raw["headers"], raw["rows"]
                if not isinstance(headers, list) or not 1 <= len(headers) <= 20 or any(not isinstance(v, str) or len(v) > 200 for v in headers) or not isinstance(rows, list) or len(rows) > 100:
                    raise ValueError("Word table में 1–20 headers और अधिकतम 100 rows दें।")
                if any(not isinstance(row, list) or len(row) != len(headers) or any(not isinstance(v, (str, int, float, bool, type(None))) for v in row) for row in rows):
                    raise ValueError("Word table की हर row में headers जितने scalar cells होने चाहिए।")
                step.update(headers=headers, rows=rows)
            elif op == "docx_create":
                title, paragraphs = raw["title"], raw["paragraphs"]
                if not isinstance(title, str) or len(title) > 200 or not isinstance(paragraphs, list) or len(paragraphs) > 100 or any(not isinstance(x, str) or len(x) > 20000 for x in paragraphs):
                    raise ValueError("Word create में title और अधिकतम 100 text paragraphs दें।")
                step.update(title=title, paragraphs=paragraphs)
            elif op == "xlsx_create":
                sheet, rows = raw["sheet"], raw["rows"]
                if not isinstance(sheet, str) or not sheet or len(sheet) > 31 or not isinstance(rows, list) or not 1 <= len(rows) <= 100:
                    raise ValueError("Excel create में sheet name और 1–100 rows दें।")
                if any(not isinstance(row, list) or not 1 <= len(row) <= 30 or any(not isinstance(v, (str, int, float, bool, type(None))) or (isinstance(v, str) and len(v) > 10000) for v in row) for row in rows):
                    raise ValueError("Excel rows में 1–30 scalar values प्रति row दें।")
                step.update(sheet=sheet, rows=rows)
            elif op == "pptx_add_layout_slide":
                layout_index, title, body = raw["layout_index"], raw["title"], raw["body"]
                if not isinstance(layout_index, int) or isinstance(layout_index, bool) or not 0 <= layout_index <= 30 or not isinstance(title, str) or len(title) > 200 or not isinstance(body, str) or len(body) > 10000:
                    raise ValueError("PowerPoint layout index/title/body अमान्य हैं।")
                step.update(layout_index=layout_index, title=title, body=body)
            elif op == "pptx_create":
                title, slides = raw["title"], raw["slides"]
                if not isinstance(title, str) or not title.strip() or len(title) > 200 or not isinstance(slides, list) or not 1 <= len(slides) <= 20:
                    raise ValueError("PowerPoint create में title और 1–20 slides दें।")
                if any(not isinstance(slide, dict) or set(slide) != {"title", "body"} or not isinstance(slide["title"], str) or len(slide["title"]) > 200 or not isinstance(slide["body"], str) or len(slide["body"]) > 10000 for slide in slides):
                    raise ValueError("हर PowerPoint slide में title और body text आवश्यक हैं।")
                step.update(title=title, slides=slides)
            if op == "pdf_rotate_pages":
                pages, degrees = raw["pages"], raw["degrees"]
                if not isinstance(pages, list) or not 1 <= len(pages) <= 200 or any(not isinstance(n, int) or isinstance(n, bool) or n < 1 for n in pages) or degrees not in {90, 180, 270}:
                    raise ValueError("PDF rotation में page numbers और 90/180/270 degrees दें।")
                step.update(pages=sorted(set(pages)), degrees=degrees)
            elif op == "docx_append":
                value = raw["text"]
                if not isinstance(value, str) or not value.strip() or len(value) > 20_000:
                    raise ValueError("Word में जोड़ने के लिए 1–20,000 अक्षरों का text दें।")
                step["text"] = value
            elif op in {"docx_replace_text", "pptx_replace_text"}:
                find, replacement = raw["find"], raw["replace"]
                if not isinstance(find, str) or not find or len(find) > 500 or not isinstance(replacement, str) or len(replacement) > 5000:
                    raise ValueError("Find/replace text अमान्य है।")
                step.update(find=find, replace=replacement)
            elif op in {"xlsx_set_cell", "xlsx_append_row"}:
                sheet = raw["sheet"]
                if not isinstance(sheet, str) or not sheet or len(sheet) > 31:
                    raise ValueError("Excel sheet name अमान्य है।")
                step["sheet"] = sheet
                if op == "xlsx_set_cell":
                    import re
                    cell, value = raw["cell"], raw["value"]
                    if not isinstance(cell, str) or not re.fullmatch(r"[A-Z]{1,3}[1-9][0-9]{0,6}", cell.upper()):
                        raise ValueError("Excel cell address अमान्य है।")
                    if not isinstance(value, (str, int, float, bool)) or (isinstance(value, str) and len(value) > 10_000):
                        raise ValueError("Excel cell value scalar text/number/boolean होना चाहिए।")
                    step.update(cell=cell.upper(), value=value)
                else:
                    values = raw["values"]
                    if not isinstance(values, list) or not 1 <= len(values) <= 30 or any(not isinstance(v, (str, int, float, bool, type(None))) or (isinstance(v, str) and len(v) > 10_000) for v in values):
                        raise ValueError("Excel row में 1–30 scalar cell values दें।")
                    step["values"] = values
            elif op == "xlsx_set_formula":
                import re
                formula = raw["formula"]
                allowed_functions = {"SUM", "AVERAGE", "COUNT", "COUNTA", "COUNTBLANK", "COUNTIFS", "MIN", "MAX", "IF", "IFERROR", "IFS", "AND", "OR", "NOT", "ROUND", "ROUNDUP", "ROUNDDOWN", "ABS", "PRODUCT", "SUMIF", "SUMIFS", "SUMPRODUCT", "SUBTOTAL", "VLOOKUP", "HLOOKUP", "XLOOKUP", "INDEX", "MATCH", "CONCAT", "CONCATENATE", "LEFT", "RIGHT", "MID", "LEN", "TRIM", "UPPER", "LOWER", "TEXT", "VALUE", "ISBLANK", "ISNUMBER", "TODAY", "NOW", "DATE", "YEAR", "MONTH", "DAY"}
                if not isinstance(formula, str) or not formula.startswith("=") or len(formula) > 500 or any(token in formula.upper() for token in ("[", "]", "|")):
                    raise ValueError("Excel formula external-data/unsafe functions या external workbook reference नहीं रख सकता।")
                functions = set(re.findall(r"([A-Z][A-Z0-9_.]*)\s*\(", formula.upper()))
                if functions - allowed_functions:
                    raise ValueError("Excel formula में unsupported function है: " + ", ".join(sorted(functions - allowed_functions)))
                cell = raw["cell"]
                if not isinstance(cell, str) or not re.fullmatch(r"[A-Z]{1,3}[1-9][0-9]{0,6}", cell.upper()):
                    raise ValueError("Excel cell address अमान्य है।")
                step.update(cell=cell.upper(), formula=formula)
            elif op == "xlsx_add_sheet":
                sheet, rows = raw["sheet"], raw["rows"]
                if not isinstance(sheet, str) or not sheet or len(sheet) > 31 or any(ch in sheet for ch in "[]:*?/\\\\") or not isinstance(rows, list) or len(rows) > 100:
                    raise ValueError("Excel new sheet name या rows अमान्य हैं।")
                if any(not isinstance(row, list) or not 1 <= len(row) <= 30 or any(not isinstance(v, (str, int, float, bool, type(None))) for v in row) for row in rows):
                    raise ValueError("Excel sheet rows में 1–30 scalar values प्रति row दें।")
                step.update(sheet=sheet, rows=rows)
            elif op == "xlsx_add_chart":
                import re
                sheet, chart_type = raw["sheet"], raw["chart_type"]
                data_range, categories_range, anchor, title = raw["data_range"], raw["categories_range"], raw["anchor"], raw["title"]
                range_pattern = r"\$?[A-Z]{1,3}\$?[1-9][0-9]{0,6}:\$?[A-Z]{1,3}\$?[1-9][0-9]{0,6}"
                if not isinstance(sheet, str) or not sheet or len(sheet) > 31 or not isinstance(chart_type, str) or chart_type not in {"bar", "line", "area", "pie", "doughnut"} or not isinstance(data_range, str) or not re.fullmatch(range_pattern, data_range.upper()) or not isinstance(categories_range, str) or not re.fullmatch(range_pattern, categories_range.upper()) or not isinstance(anchor, str) or not re.fullmatch(r"[A-Z]{1,3}[1-9][0-9]{0,6}", anchor.upper()) or not isinstance(title, str) or len(title) > 200:
                    raise ValueError("Excel chart type, range, anchor या title अमान्य है।")
                style, width, height = raw.get("style", 10), raw.get("width", 15), raw.get("height", 8)
                legend, x_title, y_title = raw.get("legend_position", "r"), raw.get("x_axis_title", ""), raw.get("y_axis_title", "")
                if not isinstance(style, int) or isinstance(style, bool) or not 1 <= style <= 48 or not isinstance(width, (int, float)) or not 5 <= width <= 40 or not isinstance(height, (int, float)) or not 5 <= height <= 30 or legend not in {"", "l", "r", "t", "b"} or not isinstance(x_title, str) or len(x_title) > 120 or not isinstance(y_title, str) or len(y_title) > 120:
                    raise ValueError("Excel chart style, size, legend या axis titles अमान्य हैं।")
                step.update(sheet=sheet, chart_type=chart_type, data_range=data_range.upper(), categories_range=categories_range.upper(), anchor=anchor.upper(), title=title, style=style, width=float(width), height=float(height), legend_position=legend, x_axis_title=x_title, y_axis_title=y_title)
            elif op == "xlsx_configure_sheet":
                sheet = raw["sheet"]
                freeze_panes = raw.get("freeze_panes", "")
                auto_filter = raw.get("auto_filter", "")
                widths = raw.get("column_widths", {})
                hide_gridlines = raw.get("hide_gridlines", False)
                import re
                if not isinstance(sheet, str) or not sheet or len(sheet) > 31 or not isinstance(freeze_panes, str) or (freeze_panes and not re.fullmatch(r"[A-Z]{1,3}[1-9][0-9]{0,6}", freeze_panes.upper())) or not isinstance(auto_filter, str) or (auto_filter and not re.fullmatch(r"[A-Z]{1,3}[1-9][0-9]{0,6}:[A-Z]{1,3}[1-9][0-9]{0,6}", auto_filter.upper())) or not isinstance(widths, dict) or len(widths) > 30 or any(not isinstance(k, str) or not re.fullmatch(r"[A-Z]{1,3}", k.upper()) or not isinstance(v, (int, float)) or not 2 <= v <= 80 for k, v in widths.items()) or not isinstance(hide_gridlines, bool):
                    raise ValueError("Excel sheet layout settings अमान्य हैं।")
                step.update(sheet=sheet, freeze_panes=freeze_panes.upper(), auto_filter=auto_filter.upper(), column_widths=widths, hide_gridlines=hide_gridlines)
            elif op == "xlsx_rename_sheet":
                sheet, new_name = raw["sheet"], raw["new_name"]
                if not isinstance(sheet, str) or not sheet or not isinstance(new_name, str) or not new_name or len(new_name) > 31 or any(ch in new_name for ch in "[]:*?/\\\\"):
                    raise ValueError("Excel sheet rename values अमान्य हैं।")
                step.update(sheet=sheet, new_name=new_name)
            elif op == "xlsx_format_range":
                import re
                sheet, cell_range, style = raw["sheet"], raw["cell_range"], raw["style"]
                if not isinstance(sheet, str) or not sheet or len(sheet) > 31 or not isinstance(cell_range, str) or not re.fullmatch(r"[A-Z]{1,3}[1-9][0-9]{0,6}(:[A-Z]{1,3}[1-9][0-9]{0,6})?", cell_range.upper()) or not isinstance(style, dict) or not style or set(style) - {"bold", "italic", "font_size", "number_format", "fill_color", "font_color", "horizontal"}:
                    raise ValueError("Excel range/style fields अमान्य हैं।")
                if any(key in style and not isinstance(style[key], bool) for key in ("bold", "italic")) or ("font_size" in style and (not isinstance(style["font_size"], (int, float)) or not 6 <= style["font_size"] <= 72)) or any(key in style and (not isinstance(style[key], str) or len(style[key]) > 80) for key in ("number_format", "fill_color", "font_color")) or ("horizontal" in style and style["horizontal"] not in {"left", "center", "right"}):
                    raise ValueError("Excel style values अमान्य हैं।")
                for color_key in ("fill_color", "font_color"):
                    if color_key in style and not re.fullmatch(r"[0-9A-Fa-f]{6}", style[color_key]):
                        raise ValueError("Excel colors छह digit RGB hex होने चाहिए।")
                step.update(sheet=sheet, cell_range=cell_range.upper(), style=style)
            elif op == "pptx_add_slide":
                title, body = raw["title"], raw["body"]
                if not isinstance(title, str) or not title.strip() or len(title) > 200 or not isinstance(body, str) or len(body) > 10_000:
                    raise ValueError("Slide title/body length अमान्य है।")
                step.update(title=title, body=body)

            elif op == "pptx_add_text_box":
                values = [raw[k] for k in ("left", "top", "width", "height", "font_size")]
                if not isinstance(raw["slide"], int) or isinstance(raw["slide"], bool) or raw["slide"] < 1 or not isinstance(raw["text"], str) or len(raw["text"]) > 10000 or any(not isinstance(v, (int, float)) or v < 0 or v > 40 for v in values[:4]) or not isinstance(values[4], (int, float)) or raw["width"] <= 0 or raw["height"] <= 0 or not 6 <= raw["font_size"] <= 96 or not isinstance(raw["bold"], bool):
                    raise ValueError("PowerPoint text box geometry/content अमान्य है।")
                step.update({k: raw[k] for k in ("slide", "text", "left", "top", "width", "height", "font_size", "bold")})
            elif op == "pptx_add_table":
                rows = raw["rows"]
                if not isinstance(raw["slide"], int) or isinstance(raw["slide"], bool) or raw["slide"] < 1 or not isinstance(rows, list) or not 1 <= len(rows) <= 30 or any(not isinstance(row, list) or not 1 <= len(row) <= 12 or any(not isinstance(v, (str, int, float, bool, type(None))) for v in row) for row in rows):
                    raise ValueError("PowerPoint table में 1–30 rows और 1–12 columns दें।")
                values = [raw[k] for k in ("left", "top", "width", "height")]
                if any(not isinstance(v, (int, float)) or v < 0 or v > 40 for v in values) or raw["width"] <= 0 or raw["height"] <= 0:
                    raise ValueError("PowerPoint table geometry अमान्य है।")
                step.update({k: raw[k] for k in ("slide", "rows", "left", "top", "width", "height")})
            elif op == "pptx_set_slide_background":
                import re
                if not isinstance(raw["slide"], int) or isinstance(raw["slide"], bool) or raw["slide"] < 1 or not isinstance(raw["color"], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", raw["color"]):
                    raise ValueError("PowerPoint slide background slide/color अमान्य है।")
                step.update(slide=raw["slide"], color=raw["color"].upper())
            elif op == "pptx_set_notes":
                if not isinstance(raw["slide"], int) or isinstance(raw["slide"], bool) or raw["slide"] < 1 or not isinstance(raw["notes"], str) or len(raw["notes"]) > 10000:
                    raise ValueError("PowerPoint slide notes अमान्य हैं।")
                step.update(slide=raw["slide"], notes=raw["notes"])
            elif op == "pptx_format_text":
                import re
                if not isinstance(raw["slide"], int) or isinstance(raw["slide"], bool) or raw["slide"] < 1 or not isinstance(raw["shape_index"], int) or isinstance(raw["shape_index"], bool) or raw["shape_index"] < 1 or not isinstance(raw["font_size"], (int, float)) or not 6 <= raw["font_size"] <= 96 or not isinstance(raw["bold"], bool) or not isinstance(raw["italic"], bool) or not isinstance(raw["color"], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", raw["color"]):
                    raise ValueError("PowerPoint text formatting values अमान्य हैं।")
                if not isinstance(raw["alignment"], str) or raw["alignment"] not in {"left", "center", "right", "justify"}:
                    raise ValueError("PowerPoint text alignment अमान्य है।")
                step.update({k: raw[k] for k in ("slide", "shape_index", "font_size", "bold", "italic", "color", "alignment")})
            elif op == "pptx_add_image":
                image_path, image_ref = resolve_preview_source(raw["image_path"], index)
                if image_path.suffix.casefold() not in {".png", ".jpg", ".jpeg", ".bmp"} or (image_path.exists() and image_path.stat().st_size > MAX_BYTES):
                    raise ValueError("PowerPoint image PNG/JPG/BMP और 20 MB से छोटी होनी चाहिए।")
                values = [raw[k] for k in ("left", "top", "width", "height")]
                if not isinstance(raw["slide"], int) or isinstance(raw["slide"], bool) or raw["slide"] < 1 or any(not isinstance(v, (int, float)) or v < 0 or v > 40 for v in values) or raw["width"] <= 0 or raw["height"] <= 0:
                    raise ValueError("PowerPoint image position/size अमान्य है।")
                step.update(slide=raw["slide"], image_path=f"@step:{image_ref}" if image_ref else str(image_path), left=raw["left"], top=raw["top"], width=raw["width"], height=raw["height"])
            if op in {"copy", "move", "rename"}:
                descriptions.append(f"{index}. {op}: {source.name} → {destination.name}")
            elif op == "pdf_to_text":
                descriptions.append(f"{index}. PDF text निकालें: {source.name} → {destination.name}")
            elif op == "pdf_merge":
                descriptions.append(f"{index}. {len(step['sources'])} PDF merge करें → {destination.name}")
            elif op == "pdf_rotate_pages":
                descriptions.append(f"{index}. {len(step['pages'])} PDF pages rotate करें → {destination.name}")
            elif op == "pdf_extract_pages":
                descriptions.append(f"{index}. PDF से {len(step['pages'])} pages निकालें → {destination.name}")
            elif op == "docx_create":
                descriptions.append(f"{index}. नया Word document बनाएँ → {destination.name}")
            elif op == "xlsx_create":
                descriptions.append(f"{index}. नई Excel workbook बनाएँ → {destination.name}")
            elif op == "pptx_create":
                descriptions.append(f"{index}. नई PowerPoint presentation बनाएँ → {destination.name}")
            elif op.startswith("docx_"):
                descriptions.append(f"{index}. Word {op.removeprefix('docx_')}: {source.name} → {destination.name}")
            elif op.startswith("xlsx_"):
                descriptions.append(f"{index}. Excel {op.removeprefix('xlsx_')}: {destination.name}")
            else:
                descriptions.append(f"{index}. PowerPoint {op.removeprefix('pptx_')}: {destination.name}")
            clean.append(step)

        digest = hashlib.sha256(json.dumps(clean, ensure_ascii=False, sort_keys=True).encode()).hexdigest()
        approval_id = secrets.token_urlsafe(24)
        self.pending[approval_id] = (digest, time.monotonic() + 180, clean)
        return {"approval_id": approval_id, "expires_in_seconds": 180, "steps": descriptions,
                "requires_local_approval": True, "warning": "Preview only. Content edits create new files; move/rename relocates the original."}

    def execute_approved(self, approval_id: str, *, approved: bool, progress_callback=None) -> dict[str, Any]:
        progress_callback = progress_callback or self.progress_callback
        pending = self.pending.pop(str(approval_id), None)
        if not pending:
            raise PermissionError("Approval अमान्य, expired या पहले इस्तेमाल हो चुका है।")
        digest, expires, steps = pending
        if time.monotonic() > expires:
            raise PermissionError("Approval expire हो गया; नया preview बनाएँ।")
        if not approved:
            return {"ok": False, "cancelled": True, "completed_steps": 0}
        if hashlib.sha256(json.dumps(steps, ensure_ascii=False, sort_keys=True).encode()).hexdigest() != digest:
            raise PermissionError("Preview बदल गया; execution रोक दी गई।")
        resume = self.resume_context.pop(str(approval_id), None)
        if resume:
            journal_path = Path(resume["journal_path"])
            self.last_run_id = str(resume["recovery_id"])
            completed_steps = int(resume["completed_steps"])
            results = list(resume["results"])
            step_outputs: dict[int, Path] = {int(k): Path(v) for k, v in resume["step_outputs"].items()}
            journal = resume["journal"]
        else:
            run_id = secrets.token_hex(32)
            self.last_run_id = run_id
            journal_path = self.recovery_dir / (run_id + ".json")
            completed_steps = 0
            results = []
            step_outputs: dict[int, Path] = {}
            journal = {
                "digest": digest, "run_id": run_id, "steps": steps, "completed_steps": 0,
                "active_step": None, "step_outputs": {}, "results": [],
                "state": "running", "error": "",
            }
        self._write_recovery(journal_path, journal)
        progress_revision = int(journal.get("sync_revision", -1))

        def emit_progress(event: str, status: str, active_step=None, error="") -> None:
            nonlocal progress_revision
            if not callable(progress_callback):
                return
            progress_revision += 1
            journal["sync_revision"] = progress_revision
            # Persist the revision before sending it so a resumed run never reuses it.
            self._write_recovery(journal_path, journal)
            next_index = completed_steps + 1
            display_next_step = active_step + 1 if active_step is not None else next_index
            outputs = [
                {"step": item.get("step"), "operation": item.get("operation", ""),
                 "file_name": Path(str(item.get("output", ""))).name}
                for item in results[-8:] if isinstance(item, dict)
            ]
            snapshot = {
                "run_id": str(journal.get("run_id", self.last_run_id or "")),
                "status": status, "completed_steps": completed_steps,
                "total_steps": len(steps), "remaining_steps": max(0, len(steps) - completed_steps),
                "active_step": active_step, "next_step": display_next_step if display_next_step <= len(steps) else None,
                "recoverable": status in {"interrupted", "cancelled", "needs_review"},
                "revision": progress_revision,
                "outputs": outputs,
            }
            if error:
                snapshot["message"] = str(error)[:240]
            try:
                progress_callback(event, snapshot)
            except Exception:
                # A dropped phone/relay must never interrupt local document work.
                pass

        emit_progress("PLAN_SNAPSHOT", "running")

        def resolve_execution_source(value: str) -> Path:
            if value.startswith("@step:"):
                try:
                    ref_index = int(value.split(":", 1)[1])
                    resolved = step_outputs[ref_index]
                except (ValueError, KeyError) as exc:
                    raise RuntimeError("पहले step का output उपलब्ध नहीं है; workflow रोक दिया गया।") from exc
                return _path(resolved.relative_to(self.home).as_posix(), self.home, exists=True, directory=False)
            return _path(Path(value).relative_to(self.home).as_posix(), self.home, exists=True, directory=False)

        for index, step in enumerate(steps, 1):
            if index <= completed_steps:
                continue
            op = step["op"]
            destination = None
            source = None
            created_output = op not in {"move", "rename"}
            journal["active_step"] = index
            journal["state"] = "running"
            journal["error"] = ""
            self._write_recovery(journal_path, journal)
            emit_progress("STEP_STARTED", "running", active_step=index)
            try:
                destination = _path(Path(step["destination"]).relative_to(self.home).as_posix(), self.home, exists=False)
                source = resolve_execution_source(step["source"]) if "source" in step else None
                if op == "copy":
                    shutil.copy2(source, destination)
                elif op in {"move", "rename"}:
                    source.rename(destination)
                elif op == "pdf_extract_pages":
                    from pypdf import PdfReader, PdfWriter
                    reader, writer = PdfReader(str(source)), PdfWriter()
                    if any(number > len(reader.pages) for number in step["pages"]):
                        raise ValueError("PDF में मांगा गया page number मौजूद नहीं है।")
                    for number in step["pages"]:
                        writer.add_page(reader.pages[number - 1])
                    with destination.open("xb") as out:
                        writer.write(out)
                elif op == "docx_create":
                    from docx import Document
                    doc = Document()
                    if step["title"]:
                        doc.add_heading(step["title"], 0)
                    for paragraph in step["paragraphs"]:
                        doc.add_paragraph(paragraph)
                    doc.save(str(destination))
                elif op == "xlsx_create":
                    from openpyxl import Workbook
                    book = Workbook()
                    sheet = book.active
                    sheet.title = step["sheet"]
                    for row in step["rows"]:
                        sheet.append(row)
                    book.save(destination)
                    book.close()
                elif op == "pptx_create":
                    from pptx import Presentation
                    deck = Presentation()
                    cover_layout = deck.slide_layouts[0]
                    cover = deck.slides.add_slide(cover_layout)
                    if cover.shapes.title:
                        cover.shapes.title.text = step["title"]
                    for item in step["slides"]:
                        layout = deck.slide_layouts[1] if len(deck.slide_layouts) > 1 else deck.slide_layouts[0]
                        slide = deck.slides.add_slide(layout)
                        if slide.shapes.title:
                            slide.shapes.title.text = item["title"]
                        placeholders = [shape for shape in slide.placeholders if shape != slide.shapes.title]
                        if placeholders:
                            placeholders[0].text = item["body"]
                    deck.save(destination)
                elif op == "pdf_to_text":
                    with destination.open("x", encoding="utf-8") as out:
                        out.write(_load_pdf(source))
                elif op == "pdf_merge":
                    from pypdf import PdfWriter
                    writer = PdfWriter()
                    try:
                        for raw_path in step["sources"]:
                            checked = resolve_execution_source(raw_path)
                            if checked.suffix.casefold() != ".pdf":
                                raise ValueError("PDF merge source अब PDF नहीं है।")
                            writer.append(str(checked))
                        with destination.open("xb") as out:
                            writer.write(out)
                    finally:
                        writer.close()
                elif op == "pdf_rotate_pages":
                    from pypdf import PdfReader, PdfWriter
                    reader, writer = PdfReader(str(source)), PdfWriter()
                    if any(number > len(reader.pages) for number in step["pages"]):
                        raise ValueError("PDF में मांगा गया page number मौजूद नहीं है।")
                    for number, page in enumerate(reader.pages, 1):
                        if number in step["pages"]:
                            page.rotate(step["degrees"])
                        writer.add_page(page)
                    with destination.open("xb") as out:
                        writer.write(out)
                elif op in {"docx_append", "docx_replace_text", "docx_format_paragraph", "docx_add_table", "docx_set_page_layout", "docx_set_header_footer"}:
                    from docx import Document
                    doc = Document(str(source))
                    if op == "docx_set_header_footer":
                        from docx.enum.text import WD_ALIGN_PARAGRAPH
                        alignment = {"left": WD_ALIGN_PARAGRAPH.LEFT, "center": WD_ALIGN_PARAGRAPH.CENTER, "right": WD_ALIGN_PARAGRAPH.RIGHT}[step["alignment"]]
                        for section in doc.sections:
                            for target, value in ((section.header, step["header"]), (section.footer, step["footer"])):
                                target.is_linked_to_previous = False
                                paragraph = target.paragraphs[0]
                                paragraph.text = value
                                paragraph.alignment = alignment
                                for run in paragraph.runs:
                                    run.bold = step["bold"]
                            if step["include_page_number"]:
                                paragraph = section.footer.paragraphs[0]
                                paragraph.add_run("  Page ")
                                from docx.oxml import OxmlElement
                                from docx.oxml.ns import qn
                                field = OxmlElement("w:fldSimple")
                                field.set(qn("w:instr"), "PAGE")
                                paragraph._p.append(field)
                    elif op == "docx_set_page_layout":
                        from docx.shared import Inches, Mm
                        from docx.enum.section import WD_ORIENT
                        sizes = {"A4": (Mm(210), Mm(297)), "A3": (Mm(297), Mm(420)), "Letter": (Inches(8.5), Inches(11)), "Legal": (Inches(8.5), Inches(14))}
                        width, height = sizes[step["page_size"]]
                        for section in doc.sections:
                            section.orientation = WD_ORIENT.LANDSCAPE if step["orientation"] == "landscape" else WD_ORIENT.PORTRAIT
                            section.page_width, section.page_height = (height, width) if step["orientation"] == "landscape" else (width, height)
                            section.top_margin = Inches(step["margin_top"])
                            section.bottom_margin = Inches(step["margin_bottom"])
                            section.left_margin = Inches(step["margin_left"])
                            section.right_margin = Inches(step["margin_right"])
                    elif op == "docx_append":
                        doc.add_paragraph(step["text"])
                    elif op == "docx_add_table":
                        table = doc.add_table(rows=1, cols=len(step["headers"]))
                        table.style = "Table Grid"
                        for index, header in enumerate(step["headers"]):
                            table.rows[0].cells[index].text = header
                        for values in step["rows"]:
                            cells = table.add_row().cells
                            for index, value in enumerate(values):
                                cells[index].text = "" if value is None else str(value)
                    elif op == "docx_format_paragraph":
                        if step["paragraph_index"] > len(doc.paragraphs):
                            raise ValueError("Word paragraph index document में मौजूद नहीं है।")
                        from docx.enum.text import WD_ALIGN_PARAGRAPH
                        paragraph = doc.paragraphs[step["paragraph_index"] - 1]
                        paragraph.style = step["style"]
                        paragraph.alignment = {"left": WD_ALIGN_PARAGRAPH.LEFT, "center": WD_ALIGN_PARAGRAPH.CENTER, "right": WD_ALIGN_PARAGRAPH.RIGHT, "justify": WD_ALIGN_PARAGRAPH.JUSTIFY}[step["alignment"]]
                        for run in paragraph.runs:
                            run.bold = step["bold"]
                            run.italic = step["italic"]
                    else:
                        for paragraph in doc.paragraphs:
                            if step["find"] in paragraph.text:
                                _replace_paragraph_text_preserving_runs(paragraph, step["find"], step["replace"])
                        for table in doc.tables:
                            for row in table.rows:
                                for cell in row.cells:
                                    for paragraph in cell.paragraphs:
                                        if step["find"] in paragraph.text:
                                            _replace_paragraph_text_preserving_runs(paragraph, step["find"], step["replace"])
                    doc.save(str(destination))
                elif op in {"xlsx_set_cell", "xlsx_append_row", "xlsx_set_formula", "xlsx_add_sheet", "xlsx_rename_sheet", "xlsx_format_range", "xlsx_configure_sheet", "xlsx_add_chart"}:
                    from openpyxl import load_workbook
                    from openpyxl.styles import Alignment, Font, PatternFill
                    book = load_workbook(source)
                    try:
                        if op == "xlsx_add_sheet":
                            if step["sheet"] in book.sheetnames:
                                raise ValueError("इस नाम की Excel sheet पहले से मौजूद है।")
                            sheet = book.create_sheet(step["sheet"])
                            for row in step["rows"]:
                                sheet.append(row)
                        else:
                            if step["sheet"] not in book.sheetnames:
                                raise ValueError(f"Excel sheet नहीं मिली: {step['sheet']}")
                            sheet = book[step["sheet"]]
                            if op == "xlsx_set_cell":
                                sheet[step["cell"]] = step["value"]
                            elif op == "xlsx_set_formula":
                                sheet[step["cell"]] = step["formula"]
                            elif op == "xlsx_append_row":
                                sheet.append(step["values"])
                            elif op == "xlsx_add_chart":
                                from openpyxl.chart import BarChart, LineChart, AreaChart, PieChart, DoughnutChart, Reference
                                chart_class = {"bar": BarChart, "line": LineChart, "area": AreaChart, "pie": PieChart, "doughnut": DoughnutChart}[step["chart_type"]]
                                chart = chart_class()
                                chart.title = step["title"]
                                chart.style = step["style"]
                                if step["legend_position"] and chart.legend is not None:
                                    chart.legend.position = step["legend_position"]
                                if step["x_axis_title"] and hasattr(chart, "x_axis"):
                                    chart.x_axis.title = step["x_axis_title"]
                                if step["y_axis_title"] and hasattr(chart, "y_axis"):
                                    chart.y_axis.title = step["y_axis_title"]
                                data_ref = Reference(sheet, range_string=f"'{step['sheet']}'!{step['data_range']}")
                                categories_ref = Reference(sheet, range_string=f"'{step['sheet']}'!{step['categories_range']}")
                                if step["chart_type"] == "scatter":
                                    from openpyxl.chart import Series
                                    chart.series.append(Series(data_ref, categories_ref, title_from_data=True))
                                else:
                                    chart.add_data(data_ref, titles_from_data=True)
                                    chart.set_categories(categories_ref)
                                sheet.add_chart(chart, step["anchor"])
                                # Set dimensions after the chart is fully populated and attached;
                                # openpyxl may otherwise retain its default drawing extent.
                                chart.width = step["width"]
                                chart.height = step["height"]
                            elif op == "xlsx_configure_sheet":
                                if step["freeze_panes"]:
                                    sheet.freeze_panes = step["freeze_panes"]
                                if step["auto_filter"]:
                                    sheet.auto_filter.ref = step["auto_filter"]
                                for column, width in step["column_widths"].items():
                                    sheet.column_dimensions[column.upper()].width = width
                                sheet.sheet_view.showGridLines = not step["hide_gridlines"]
                            elif op == "xlsx_rename_sheet":
                                if step["new_name"] in book.sheetnames:
                                    raise ValueError("इस नाम की Excel sheet पहले से मौजूद है।")
                                sheet.title = step["new_name"]
                            else:
                                for row in sheet[step["cell_range"]]:
                                    cells = row if isinstance(row, tuple) else (row,)
                                    for cell in cells:
                                        style = step["style"]
                                        old_font = cell.font
                                        cell.font = Font(name=old_font.name, sz=style.get("font_size", old_font.sz), b=style.get("bold", old_font.bold), i=style.get("italic", old_font.italic), color=style.get("font_color", old_font.color))
                                        if "number_format" in style:
                                            cell.number_format = style["number_format"]
                                        if "fill_color" in style:
                                            cell.fill = PatternFill(fill_type="solid", fgColor=style["fill_color"])
                                        if "horizontal" in style:
                                            cell.alignment = Alignment(horizontal=style["horizontal"], vertical=cell.alignment.vertical, wrap_text=cell.alignment.wrap_text)
                        book.calculation.fullCalcOnLoad = True
                        book.calculation.forceFullCalc = True
                        book.calculation.calcMode = "auto"
                        book.save(destination)
                    finally:
                        book.close()
                elif op in {"pptx_add_slide", "pptx_add_layout_slide", "pptx_replace_text", "pptx_add_text_box", "pptx_add_table", "pptx_set_notes", "pptx_format_text", "pptx_add_image"}:
                    from pptx import Presentation
                    from pptx.util import Inches, Pt
                    deck = Presentation(str(source))
                    if op in {"pptx_add_slide", "pptx_add_layout_slide"}:
                        layout_index = step["layout_index"] if op == "pptx_add_layout_slide" else (1 if len(deck.slide_layouts) > 1 else 0)
                        if layout_index >= len(deck.slide_layouts):
                            raise ValueError("PowerPoint layout index उपलब्ध नहीं है।")
                        layout = deck.slide_layouts[layout_index]
                        slide = deck.slides.add_slide(layout)
                        if slide.shapes.title:
                            slide.shapes.title.text = step["title"]
                        elif step["title"]:
                            title_box = slide.shapes.add_textbox(Inches(0.5), Inches(0.25), Inches(9), Inches(0.8))
                            title_box.text_frame.text = step["title"]
                        placeholders = [shape for shape in slide.placeholders if shape != slide.shapes.title and getattr(shape, "has_text_frame", False)]
                        if placeholders:
                            placeholders[0].text = step["body"]
                        elif step["body"]:
                            body_box = slide.shapes.add_textbox(Inches(0.7), Inches(1.35), Inches(8.6), Inches(5.2))
                            body_box.text_frame.text = step["body"]
                    elif op == "pptx_add_text_box":
                        if step["slide"] > len(deck.slides):
                            raise ValueError("PowerPoint slide index मौजूद नहीं है।")
                        shape = deck.slides[step["slide"] - 1].shapes.add_textbox(Inches(step["left"]), Inches(step["top"]), Inches(step["width"]), Inches(step["height"]))
                        paragraph = shape.text_frame.paragraphs[0]
                        paragraph.text = step["text"]
                        for run in paragraph.runs:
                            run.font.size = Pt(step["font_size"])
                            run.font.bold = step["bold"]
                    elif op == "pptx_add_table":
                        if step["slide"] > len(deck.slides):
                            raise ValueError("PowerPoint slide index मौजूद नहीं है।")
                        rows = step["rows"]
                        columns = max(len(row) for row in rows)
                        table = deck.slides[step["slide"] - 1].shapes.add_table(len(rows), columns, Inches(step["left"]), Inches(step["top"]), Inches(step["width"]), Inches(step["height"])).table
                        for row_index, row in enumerate(rows):
                            for column_index, value in enumerate(row):
                                table.cell(row_index, column_index).text = "" if value is None else str(value)
                    elif op == "pptx_set_slide_background":
                        if step["slide"] > len(deck.slides):
                            raise ValueError("PowerPoint slide index मौजूद नहीं है।")
                        from pptx.dml.color import RGBColor
                        fill = deck.slides[step["slide"] - 1].background.fill
                        fill.solid()
                        fill.fore_color.rgb = RGBColor.from_string(step["color"])
                    elif op == "pptx_set_notes":
                        if step["slide"] > len(deck.slides):
                            raise ValueError("PowerPoint slide index मौजूद नहीं है।")
                        deck.slides[step["slide"] - 1].notes_slide.notes_text_frame.text = step["notes"]
                    elif op == "pptx_format_text":
                        if step["slide"] > len(deck.slides):
                            raise ValueError("PowerPoint slide index मौजूद नहीं है।")
                        text_shapes = [shape for shape in deck.slides[step["slide"] - 1].shapes if getattr(shape, "has_text_frame", False)]
                        if step["shape_index"] > len(text_shapes):
                            raise ValueError("PowerPoint text shape index मौजूद नहीं है।")
                        from pptx.dml.color import RGBColor
                        from pptx.enum.text import PP_ALIGN
                        shape = text_shapes[step["shape_index"] - 1]
                        for paragraph in shape.text_frame.paragraphs:
                            paragraph.alignment = {"left": PP_ALIGN.LEFT, "center": PP_ALIGN.CENTER, "right": PP_ALIGN.RIGHT, "justify": PP_ALIGN.JUSTIFY}[step["alignment"]]
                            for run in paragraph.runs:
                                run.font.size = Pt(step["font_size"])
                                run.font.bold = step["bold"]
                                run.font.italic = step["italic"]
                                run.font.color.rgb = RGBColor.from_string(step["color"])
                    elif op == "pptx_add_image":
                        if step["slide"] > len(deck.slides):
                            raise ValueError("PowerPoint slide index मौजूद नहीं है।")
                        image_path = resolve_execution_source(step["image_path"])
                        deck.slides[step["slide"] - 1].shapes.add_picture(str(image_path), Inches(step["left"]), Inches(step["top"]), Inches(step["width"]), Inches(step["height"]))
                    else:
                        for slide in deck.slides:
                            for shape in slide.shapes:
                                if getattr(shape, "has_text_frame", False) and step["find"] in shape.text:
                                    for paragraph in shape.text_frame.paragraphs:
                                        _replace_paragraph_text_preserving_runs(paragraph, step["find"], step["replace"])
                                if getattr(shape, "has_table", False):
                                    for row in shape.table.rows:
                                        for cell in row.cells:
                                            if step["find"] in cell.text:
                                                for paragraph in cell.text_frame.paragraphs:
                                                    _replace_paragraph_text_preserving_runs(paragraph, step["find"], step["replace"])
                    deck.save(destination)
                else:
                    raise ValueError("Unknown operation blocked.")
                verification = _verify_output_file(destination)
                step_outputs[index] = destination
                if step.get("source", "").startswith("@step:") and op in {"move", "rename"}:
                    prior_index = int(step["source"].split(":", 1)[1])
                    step_outputs[prior_index] = destination
                results.append({"step": index, "operation": op, "output": str(destination), "verified": True, "verification": verification})
                completed_steps = index
                journal.update({
                    "completed_steps": completed_steps, "active_step": None,
                    "step_outputs": {str(k): str(v) for k, v in step_outputs.items()},
                    "results": results, "state": "running", "error": "",
                })
                self._write_recovery(journal_path, journal)
                emit_progress("STEP_RESULT", "running", active_step=None)
            except Exception as exc:
                if created_output and destination is not None and destination.exists():
                    try:
                        destination.unlink()
                    except OSError:
                        pass
                elif op in {"move", "rename"} and source is not None and destination is not None and destination.exists() and not source.exists():
                    try:
                        destination.rename(source)
                    except OSError:
                        pass
                journal.update({
                    "completed_steps": completed_steps, "active_step": None,
                    "step_outputs": {str(k): str(v) for k, v in step_outputs.items()},
                    "results": results, "state": "interrupted", "error": str(exc)[:500],
                })
                self._write_recovery(journal_path, journal)
                emit_progress("CHECKPOINT", "interrupted", active_step=index, error=exc)
                raise
        journal.update({
            "completed_steps": completed_steps, "active_step": None,
            "step_outputs": {str(k): str(v) for k, v in step_outputs.items()},
            "results": results, "state": "completed", "error": "",
        })
        emit_progress("CHECKPOINT", "completed")
        try:
            journal_path.unlink()
        except OSError:
            pass
        return {"ok": True, "completed_steps": len(results), "total_steps": len(steps),
                "remaining_steps": max(0, len(steps) - len(results)), "results": results,
                "run_id": str(journal.get("run_id", self.last_run_id or "")),
                "recovery_id": str(journal.get("run_id", self.last_run_id or "")), "state": "completed"}
