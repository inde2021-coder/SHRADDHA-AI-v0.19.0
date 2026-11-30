"""Safe, preview-first multi-step Windows Office document workflows.

Supported formats: PDF, DOCX, XLSX, PPTX. Every write creates a NEW file;
existing files are never overwritten. Paths stay inside Documents/Downloads/Desktop.
"""
from __future__ import annotations

import hashlib
import json
import os
import secrets
import shutil
import time
from pathlib import Path
from typing import Any

ROOTS = {"documents", "downloads", "desktop"}
MAX_STEPS = 12
MAX_BYTES = 20 * 1024 * 1024


def _roots(home: Path) -> dict[str, Path]:
    result = {}
    base = home.resolve(strict=True)
    for name in ("Documents", "Downloads", "Desktop"):
        try:
            p = (base / name).resolve(strict=True)
            p.relative_to(base)
            if p.is_dir():
                result[name.casefold()] = p
        except (OSError, ValueError):
            continue
    return result


def _path(raw: str, home: Path, *, exists: bool, directory: bool | None = None) -> Path:
    if not isinstance(raw, str) or not raw.strip() or len(raw) > 500:
        raise ValueError("Documents/Downloads/Desktop के अंदर का relative path दें।")
    value = raw.replace("\\", "/").replace("\\", "/").strip()
    parts = [p for p in value.split("/") if p]
    if not parts or parts[0].casefold() not in ROOTS or any(p in {".", ".."} or ":" in p for p in parts):
        raise ValueError("Absolute path, network path और path traversal अनुमति-प्राप्त नहीं हैं।")
    roots = _roots(home)
    root = roots.get(parts[0].casefold())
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
        raise ValueError("PDF में 500 से अधिक pages हैं; सुरक्षित सीमा पार हुई।")
    return "\\n".join((page.extract_text() or "") for page in reader.pages)[:250_000]


def _load_docx(path: Path) -> str:
    from docx import Document
    doc = Document(str(path))
    return "\\n".join(p.text for p in doc.paragraphs)[:250_000]


def _load_xlsx(path: Path) -> str:
    from openpyxl import load_workbook
    book = load_workbook(path, read_only=True, data_only=True)
    chunks = []
    try:
        for sheet in book.worksheets[:30]:
            chunks.append(f"[Sheet: {sheet.title}]")
            for row in sheet.iter_rows(min_row=1, max_row=500, values_only=True):
                chunks.append("\\t".join("" if v is None else str(v) for v in row[:30]))
                if sum(map(len, chunks)) > 250_000:
                    return "\\n".join(chunks)[:250_000]
        return "\\n".join(chunks)[:250_000]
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
                    chunks.append("\\t".join(cell.text for cell in row.cells))
    return "\\n".join(chunks)[:250_000]


def read_document(path: Path) -> dict[str, Any]:
    if path.stat().st_size > MAX_BYTES:
        raise ValueError("Office document 20 MB से बड़ा है।")
    suffix = path.suffix.casefold()
    readers = {".pdf": _load_pdf, ".docx": _load_docx, ".xlsx": _load_xlsx, ".pptx": _load_pptx}
    if suffix not in readers:
        raise ValueError("केवल PDF, DOCX, XLSX और PPTX supported हैं।")
    return {"path": str(path), "format": suffix[1:].upper(), "text": readers[suffix](path)}


class OfficeWorkflow:
    """Preview exact ordered document operations, then execute after local approval."""
    def __init__(self, home: str | Path | None = None):
        self.home = Path(home or Path.home()).resolve()
        self.pending: dict[str, tuple[str, float, list[dict[str, Any]]]] = {}

    def search(self, folder: str, query: str, limit: int = 60) -> list[dict[str, str]]:
        root = _path(folder, self.home, exists=True, directory=True)
        needle = query.strip().casefold()
        if not needle or len(needle) > 120:
            raise ValueError("Search शब्द 1–120 अक्षरों का होना चाहिए।")
        found = []
        for current, dirs, files in os.walk(root):
            dirs[:] = [d for d in dirs if d not in {"$RECYCLE.BIN", "System Volume Information"}]
            for name in files:
                p = Path(current) / name
                if needle in name.casefold() and p.suffix.casefold() in {".pdf", ".docx", ".xlsx", ".pptx"}:
                    try:
                        p.resolve(strict=True).relative_to(root)
                        found.append({"name": name, "path": str(p.relative_to(self.home)).replace("\\", "/")})
                    except (OSError, ValueError):
                        continue
                    if len(found) >= max(1, min(int(limit), 100)):
                        return found
        return found

    def read(self, relative_path: str) -> dict[str, Any]:
        return read_document(_path(relative_path, self.home, exists=True, directory=False))

    def preview(self, steps: list[dict[str, Any]]) -> dict[str, Any]:
        if not isinstance(steps, list) or not 1 <= len(steps) <= MAX_STEPS:
            raise ValueError("एक workflow में 1–12 steps होने चाहिए।")
        clean, descriptions, destinations = [], [], set()
        for i, raw in enumerate(steps, 1):
            if not isinstance(raw, dict):
                raise ValueError("हर step JSON object होना चाहिए।")
            op = raw.get("op")
            step: dict[str, Any] = {"op": op}
            if op in {"copy", "move", "rename"}:
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                dest_raw = raw.get("destination") if op != "rename" else str(Path(raw.get("source", "")).parent / str(raw.get("new_name", "")))
                dest = _path(str(dest_raw or ""), self.home, exists=False)
                if dest.suffix.casefold() != src.suffix.casefold():
                    raise ValueError("Copy/move/rename में file extension नहीं बदल सकते।")
                step.update(source=str(src), destination=str(dest))
                descriptions.append(f"{i}. {op}: {src.name} → {dest.name}")
            elif op == "pdf_merge":
                from pypdf import PdfWriter
                writer = PdfWriter()
                try:
                    for source_path in step["sources"]:
                        checked = _path(str(Path(source_path).relative_to(self.home)).replace("\\", "/"), self.home, exists=True, directory=False)
                        writer.append(str(checked))
                    with dest.open("xb") as out:
                        writer.write(out)
                finally:
                    writer.close()
            elif op == "pdf_rotate_pages":
                from pypdf import PdfReader, PdfWriter
                reader = PdfReader(str(src)); writer = PdfWriter()
                if any(page_num > len(reader.pages) for page_num in step["pages"]):
                    raise ValueError("PDF में मांगा गया page number मौजूद नहीं है।")
                for page_num, page in enumerate(reader.pages, 1):
                    if page_num in step["pages"]:
                        page.rotate(step["degrees"])
                    writer.add_page(page)
                with dest.open("xb") as out:
                    writer.write(out)
            elif op == "docx_replace_text":
                from docx import Document
                doc = Document(str(src))
                for paragraph in doc.paragraphs:
                    if step["find"] in paragraph.text:
                        paragraph.text = paragraph.text.replace(step["find"], step["replace"])
                for table in doc.tables:
                    for row in table.rows:
                        for cell in row.cells:
                            for paragraph in cell.paragraphs:
                                if step["find"] in paragraph.text:
                                    paragraph.text = paragraph.text.replace(step["find"], step["replace"])
                doc.save(str(dest))
            elif op == "xlsx_append_row":
                from openpyxl import load_workbook
                book = load_workbook(src)
                try:
                    if step["sheet"] not in book.sheetnames:
                        raise ValueError(f"Excel sheet नहीं मिली: {step['sheet']}")
                    book[step["sheet"]].append(step["values"])
                    book.save(dest)
                finally:
                    book.close()
            elif op == "pptx_replace_text":
                from pptx import Presentation
                deck = Presentation(str(src))
                for slide in deck.slides:
                    for shape in slide.shapes:
                        if getattr(shape, "has_text_frame", False) and step["find"] in shape.text:
                            shape.text = shape.text.replace(step["find"], step["replace"])
                        if getattr(shape, "has_table", False):
                            for row in shape.table.rows:
                                for cell in row.cells:
                                    if step["find"] in cell.text:
                                        cell.text = cell.text.replace(step["find"], step["replace"])
                deck.save(dest)
            elif op == "pdf_to_text":
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                if src.suffix.casefold() != ".pdf":
                    raise ValueError("pdf_to_text का source PDF होना चाहिए।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".txt":
                    raise ValueError("PDF text output का extension .txt होना चाहिए।")
                step.update(source=str(src), destination=str(dest))
                descriptions.append(f"{i}. PDF text निकालें: {src.name} → {dest.name}")
            elif op == "docx_append":
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                if src.suffix.casefold() != ".docx":
                    raise ValueError("docx_append का source DOCX होना चाहिए।")
                text = raw.get("text")
                if not isinstance(text, str) or not text.strip() or len(text) > 20_000:
                    raise ValueError("Word में जोड़ने के लिए 1–20,000 अक्षरों का text दें।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".docx":
                    raise ValueError("Word output .docx होना चाहिए।")
                step.update(source=str(src), destination=str(dest), text=text)
                descriptions.append(f"{i}. Word में paragraph जोड़ें: {src.name} → {dest.name}")
            elif op == "xlsx_set_cell":
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                if src.suffix.casefold() != ".xlsx":
                    raise ValueError("xlsx_set_cell का source XLSX होना चाहिए।")
                sheet, cell, value = raw.get("sheet"), raw.get("cell"), raw.get("value")
                import re
                if not isinstance(sheet, str) or not sheet or len(sheet) > 31 or not isinstance(cell, str) or not re.fullmatch(r"[A-Z]{1,3}[1-9][0-9]{0,6}", cell.upper()):
                    raise ValueError("Valid sheet name और cell address आवश्यक हैं।")
                if not isinstance(value, (str, int, float, bool)) or (isinstance(value, str) and len(value) > 10_000):
                    raise ValueError("Cell value scalar text/number/boolean होना चाहिए।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".xlsx":
                    raise ValueError("Excel output .xlsx होना चाहिए।")
                step.update(source=str(src), destination=str(dest), sheet=sheet, cell=cell.upper(), value=value)
                descriptions.append(f"{i}. Excel cell {sheet}!{cell.upper()} update करें: {dest.name}")
            elif op == "pptx_add_slide":
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                if src.suffix.casefold() != ".pptx":
                    raise ValueError("pptx_add_slide का source PPTX होना चाहिए।")
                title, body = raw.get("title", ""), raw.get("body", "")
                if not isinstance(title, str) or not title.strip() or len(title) > 200 or not isinstance(body, str) or len(body) > 10_000:
                    raise ValueError("Slide title/body length अमान्य है।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".pptx":
                    raise ValueError("PowerPoint output .pptx होना चाहिए।")
                step.update(source=str(src), destination=str(dest), title=title, body=body)
                descriptions.append(f"{i}. PowerPoint slide जोड़ें: {src.name} → {dest.name}")
            elif op == "pdf_merge":
                raw_sources = raw.get("sources")
                if not isinstance(raw_sources, list) or not 2 <= len(raw_sources) <= 10:
                    raise ValueError("PDF merge के लिए 2–10 source PDFs दें।")
                sources = [_path(item, self.home, exists=True, directory=False) for item in raw_sources]
                if any(path.suffix.casefold() != ".pdf" for path in sources):
                    raise ValueError("PDF merge में केवल PDF files हो सकती हैं।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".pdf":
                    raise ValueError("Merged PDF output .pdf होना चाहिए।")
                step.update(sources=[str(path) for path in sources], destination=str(dest))
                descriptions.append(f"{i}. {len(sources)} PDF merge करें → {dest.name}")
            elif op == "pdf_rotate_pages":
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                if src.suffix.casefold() != ".pdf":
                    raise ValueError("pdf_rotate_pages का source PDF होना चाहिए।")
                pages, degrees = raw.get("pages"), raw.get("degrees")
                if not isinstance(pages, list) or not 1 <= len(pages) <= 200 or any(not isinstance(n, int) or isinstance(n, bool) or n < 1 for n in pages) or degrees not in {90, 180, 270}:
                    raise ValueError("PDF rotation में page numbers और 90/180/270 degrees दें।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".pdf":
                    raise ValueError("Rotated PDF output .pdf होना चाहिए।")
                step.update(source=str(src), destination=str(dest), pages=sorted(set(pages)), degrees=degrees)
                descriptions.append(f"{i}. {len(set(pages))} PDF pages rotate करें → {dest.name}")
            elif op == "docx_replace_text":
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                if src.suffix.casefold() != ".docx":
                    raise ValueError("docx_replace_text का source DOCX होना चाहिए।")
                find, replacement = raw.get("find"), raw.get("replace")
                if not isinstance(find, str) or not find or len(find) > 500 or not isinstance(replacement, str) or len(replacement) > 5000:
                    raise ValueError("Word find/replace text अमान्य है।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".docx":
                    raise ValueError("Word output .docx होना चाहिए।")
                step.update(source=str(src), destination=str(dest), find=find, replace=replacement)
                descriptions.append(f"{i}. Word में text replace करें → {dest.name}")
            elif op == "xlsx_append_row":
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                if src.suffix.casefold() != ".xlsx":
                    raise ValueError("xlsx_append_row का source XLSX होना चाहिए।")
                sheet, values = raw.get("sheet"), raw.get("values")
                if not isinstance(sheet, str) or not sheet or len(sheet) > 31 or not isinstance(values, list) or not 1 <= len(values) <= 30:
                    raise ValueError("Excel sheet और 1–30 cell values दें।")
                if any(not isinstance(v, (str, int, float, bool, type(None))) or (isinstance(v, str) and len(v) > 10000) for v in values):
                    raise ValueError("Excel row में केवल scalar values दें।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".xlsx":
                    raise ValueError("Excel output .xlsx होना चाहिए।")
                step.update(source=str(src), destination=str(dest), sheet=sheet, values=values)
                descriptions.append(f"{i}. Excel sheet {sheet} में row जोड़ें → {dest.name}")
            elif op == "pptx_replace_text":
                src = _path(raw.get("source", ""), self.home, exists=True, directory=False)
                if src.suffix.casefold() != ".pptx":
                    raise ValueError("pptx_replace_text का source PPTX होना चाहिए।")
                find, replacement = raw.get("find"), raw.get("replace")
                if not isinstance(find, str) or not find or len(find) > 500 or not isinstance(replacement, str) or len(replacement) > 5000:
                    raise ValueError("PowerPoint find/replace text अमान्य है।")
                dest = _path(raw.get("destination", ""), self.home, exists=False)
                if dest.suffix.casefold() != ".pptx":
                    raise ValueError("PowerPoint output .pptx होना चाहिए।")
                step.update(source=str(src), destination=str(dest), find=find, replace=replacement)
                descriptions.append(f"{i}. PowerPoint में text replace करें → {dest.name}")
            else:
                raise ValueError("Allowed operations: copy/move/rename, pdf_to_text/pdf_merge/pdf_rotate_pages, docx_append/docx_replace_text, xlsx_set_cell/xlsx_append_row, pptx_add_slide/pptx_replace_text.")
            key = str(dest).casefold()
            if key in destinations:
                raise ValueError("एक workflow में duplicate output destination नहीं हो सकता।")
            destinations.add(key)
            clean.append(step)
        digest = hashlib.sha256(json.dumps(clean, ensure_ascii=False, sort_keys=True).encode()).hexdigest()
        approval_id = secrets.token_urlsafe(24)
        self.pending[approval_id] = (digest, time.monotonic() + 180, clean)
        return {"approval_id": approval_id, "expires_in_seconds": 180, "steps": descriptions,
                "requires_local_approval": True, "warning": "Preview only. Existing files are never overwritten."}

    def execute_approved(self, approval_id: str, *, approved: bool) -> dict[str, Any]:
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
        results = []
        for index, step in enumerate(steps, 1):
            op = step["op"]
            src = Path(step["source"]) if "source" in step else None
            dest = Path(step["destination"])
            # Revalidate paths immediately before every operation.
            if src:
                src = _path(str(src.relative_to(self.home)).replace("\\", "/"), self.home, exists=True, directory=False)
            dest = _path(str(dest.relative_to(self.home)).replace("\\", "/"), self.home, exists=False)
            if op == "copy":
                shutil.copy2(src, dest)
            elif op in {"move", "rename"}:
                src.rename(dest)
            elif op == "pdf_to_text":
                content = _load_pdf(src)
                with dest.open("x", encoding="utf-8") as out:
                    out.write(content)
            elif op == "docx_append":
                from docx import Document
                doc = Document(str(src))
                doc.add_paragraph(step["text"])
                doc.save(str(dest))
            elif op == "xlsx_set_cell":
                from openpyxl import load_workbook
                book = load_workbook(src)
                try:
                    if step["sheet"] not in book.sheetnames:
                        raise ValueError(f"Excel sheet नहीं मिली: {step['sheet']}")
                    book[step["sheet"]][step["cell"]] = step["value"]
                    book.save(dest)
                finally:
                    book.close()
            elif op == "pptx_add_slide":
                from pptx import Presentation
                deck = Presentation(str(src))
                layout = deck.slide_layouts[1] if len(deck.slide_layouts) > 1 else deck.slide_layouts[0]
                slide = deck.slides.add_slide(layout)
                if slide.shapes.title:
                    slide.shapes.title.text = step["title"]
                placeholders = [shape for shape in slide.placeholders if shape != slide.shapes.title]
                if placeholders:
                    placeholders[0].text = step["body"]
                deck.save(dest)
            else:
                raise ValueError("Unknown operation blocked.")
            if not dest.is_file() or dest.stat().st_size > MAX_BYTES:
                raise RuntimeError("Output verification failed or output exceeds 20 MB.")
            results.append({"step": index, "operation": op, "output": str(dest), "verified": True})
        return {"ok": True, "completed_steps": len(results), "results": results}
