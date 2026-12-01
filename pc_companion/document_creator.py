"""Create new PDF, DOCX and XLSX files from explicit structured content."""
from __future__ import annotations

import os
import tempfile
from io import BytesIO
from pathlib import Path
from typing import Any, BinaryIO


def create_document(path: str | Path, document: dict[str, Any]) -> dict[str, Any]:
    target = Path(path)
    if target.exists():
        raise FileExistsError("Document already exists; overwrite is blocked.")
    if not isinstance(document, dict):
        raise ValueError("Document content must be a JSON object.")
    fmt = target.suffix.casefold()
    if fmt not in {".docx", ".pdf", ".xlsx"}:
        raise ValueError("Document creation supports .pdf, .docx and .xlsx only.")
    target.parent.mkdir(parents=True, exist_ok=True)
    output = BytesIO()
    if fmt == ".docx":
        _create_docx(output, document)
    elif fmt == ".pdf":
        _create_pdf(output, document)
    elif fmt == ".xlsx":
        _create_xlsx(output, document)
    payload = output.getvalue()

    # Build the complete file beside the destination, then publish it with an
    # atomic no-replace hard link. The final name is never visible while bytes
    # are still being written, and a concurrent destination always wins.
    temporary_path: Path | None = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="wb",
            dir=target.parent,
            prefix=f".{target.name}.",
            suffix=".tmp",
            delete=False,
        ) as stream:
            temporary_path = Path(stream.name)
            stream.write(payload)
            stream.flush()
            os.fsync(stream.fileno())
        os.link(temporary_path, target)
    finally:
        if temporary_path is not None:
            try:
                temporary_path.unlink()
            except FileNotFoundError:
                pass

    return {"created": True, "path": str(target), "format": fmt.lstrip(".").upper(), "size_bytes": len(payload)}


def _create_docx(output: BinaryIO, data: dict[str, Any]) -> None:
    try:
        from docx import Document
    except ImportError as exc:
        raise RuntimeError("Install python-docx to create DOCX files.") from exc
    doc = Document()
    title = str(data.get("title", "")).strip()
    if title:
        doc.add_heading(title[:200], 0)
    for item in data.get("paragraphs", [])[:500]:
        if isinstance(item, dict):
            doc.add_paragraph(str(item.get("text", ""))[:8000], style=str(item.get("style", "Normal")))
        else:
            doc.add_paragraph(str(item)[:8000])
    for table_data in data.get("tables", [])[:20]:
        if not isinstance(table_data, list) or not table_data:
            continue
        width = min(20, max((len(row) for row in table_data if isinstance(row, list)), default=0))
        if not width:
            continue
        table = doc.add_table(rows=0, cols=width)
        table.style = "Table Grid"
        for row in table_data[:200]:
            if isinstance(row, list):
                cells = table.add_row().cells
                for index, value in enumerate(row[:width]):
                    cells[index].text = str(value)[:2000]
    doc.save(output)


def _create_pdf(output: BinaryIO, data: dict[str, Any]) -> None:
    try:
        from reportlab.lib.pagesizes import A4
        from reportlab.lib.styles import getSampleStyleSheet
        from reportlab.platypus import SimpleDocTemplate, Paragraph, Spacer
        from xml.sax.saxutils import escape
    except ImportError as exc:
        raise RuntimeError("Install reportlab to create PDF files.") from exc
    styles = getSampleStyleSheet()
    story = []
    title = str(data.get("title", "")).strip()
    if title:
        story.append(Paragraph(escape(title[:200]), styles["Title"]))
        story.append(Spacer(1, 12))
    for item in data.get("paragraphs", [])[:500]:
        value = item.get("text", "") if isinstance(item, dict) else item
        story.append(Paragraph(escape(str(value)[:8000]).replace("\n", "<br/>"), styles["BodyText"]))
        story.append(Spacer(1, 6))
    SimpleDocTemplate(output, pagesize=A4, title=title[:200]).build(story)


def _create_xlsx(output: BinaryIO, data: dict[str, Any]) -> None:
    try:
        from openpyxl import Workbook
    except ImportError as exc:
        raise RuntimeError("Install openpyxl to create XLSX files.") from exc
    workbook = Workbook()
    first = True
    for sheet_data in data.get("sheets", [])[:20]:
        if not isinstance(sheet_data, dict):
            continue
        title = str(sheet_data.get("name", "Sheet"))[:31] or "Sheet"
        sheet = workbook.active if first else workbook.create_sheet()
        first = False
        sheet.title = title
        for row in sheet_data.get("rows", [])[:1000]:
            if isinstance(row, list):
                sheet.append([str(value)[:8000] if value is not None else None for value in row[:100]])
    workbook.save(output)
