"""Bounded, read-only extraction for PDF, DOCX and XLSX documents."""
from __future__ import annotations

from pathlib import Path
from typing import Any
import zipfile

MAX_DOCUMENT_BYTES = 25 * 1024 * 1024
MAX_PDF_PAGES = 100
MAX_DOCX_PARAGRAPHS = 5000
MAX_XLSX_SHEETS = 20
MAX_XLSX_ROWS = 500
MAX_XLSX_COLUMNS = 40
MAX_OUTPUT_CHARS = 120_000


def inspect_document(path: str | Path) -> dict[str, Any]:
    source = Path(path).expanduser().resolve(strict=True)
    if not source.is_file():
        raise ValueError("Only regular document files can be read.")
    if source.is_symlink():
        raise ValueError("Symbolic links are not accepted.")
    if source.stat().st_size > MAX_DOCUMENT_BYTES:
        raise ValueError("Document exceeds the 25 MB inspection limit.")
    suffix = source.suffix.casefold()
    if suffix == ".pdf":
        result = _read_pdf(source)
    elif suffix == ".docx":
        result = _read_docx(source)
    elif suffix == ".xlsx":
        result = _read_xlsx(source)
    else:
        raise ValueError("Supported formats: PDF, DOCX and XLSX. Legacy DOC/XLS and macro-enabled files are not supported.")
    result.update({
        "file_name": source.name,
        "format": suffix.lstrip(".").upper(),
        "size_bytes": source.stat().st_size,
        "read_only": True,
        "note": "Text and cell values were extracted only. No document was modified or uploaded.",
    })
    return result


def _read_pdf(source: Path) -> dict[str, Any]:
    try:
        from pypdf import PdfReader
    except ImportError as exc:
        raise RuntimeError("PDF reader dependency missing: install pypdf.") from exc
    reader = PdfReader(str(source), strict=False)
    if reader.is_encrypted:
        raise ValueError("Encrypted/password-protected PDFs are not opened.")
    if len(reader.pages) > MAX_PDF_PAGES:
        raise ValueError(f"PDF exceeds the {MAX_PDF_PAGES}-page inspection limit.")
    pages = []
    total = 0
    for index, page in enumerate(reader.pages, start=1):
        text = (page.extract_text() or "").strip()
        remaining = MAX_OUTPUT_CHARS - total
        if remaining <= 0:
            break
        text = text[:remaining]
        total += len(text)
        pages.append({"page": index, "text": text})
    return {
        "page_count": len(reader.pages),
        "pages_returned": len(pages),
        "pages": pages,
        "truncated": total >= MAX_OUTPUT_CHARS,
        "extraction": "embedded text only; scanned-image OCR is not performed",
    }


def _read_docx(source: Path) -> dict[str, Any]:
    if not zipfile.is_zipfile(source):
        raise ValueError("DOCX file is not a valid Office Open XML package.")
    try:
        from docx import Document
    except ImportError as exc:
        raise RuntimeError("DOCX reader dependency missing: install python-docx.") from exc
    document = Document(str(source))
    paragraphs = []
    total = 0
    for paragraph in document.paragraphs[:MAX_DOCX_PARAGRAPHS]:
        value = paragraph.text.strip()
        if not value:
            continue
        remaining = MAX_OUTPUT_CHARS - total
        if remaining <= 0:
            break
        value = value[:remaining]
        total += len(value)
        paragraphs.append(value)
    tables = []
    for table in document.tables[:50]:
        rows = []
        for row in table.rows[:100]:
            rows.append([cell.text[:1000] for cell in row.cells[:30]])
        tables.append(rows)
    return {
        "paragraphs": paragraphs,
        "tables": tables,
        "paragraphs_returned": len(paragraphs),
        "truncated": total >= MAX_OUTPUT_CHARS or len(document.paragraphs) > MAX_DOCX_PARAGRAPHS,
    }


def _read_xlsx(source: Path) -> dict[str, Any]:
    if not zipfile.is_zipfile(source):
        raise ValueError("XLSX file is not a valid Office Open XML package.")
    try:
        from openpyxl import load_workbook
    except ImportError as exc:
        raise RuntimeError("XLSX reader dependency missing: install openpyxl.") from exc
    workbook = load_workbook(
        filename=str(source), read_only=True, data_only=False, keep_links=False
    )
    sheets = []
    total_cells = 0
    sheet_names = list(workbook.sheetnames)
    try:
        for worksheet in workbook.worksheets[:MAX_XLSX_SHEETS]:
            rows = []
            for row in worksheet.iter_rows(
                min_row=1, max_row=MAX_XLSX_ROWS,
                min_col=1, max_col=MAX_XLSX_COLUMNS, values_only=True
            ):
                values = [None if value is None else str(value)[:1000] for value in row]
                if any(value is not None for value in values):
                    rows.append(values)
                    total_cells += len(values)
                if total_cells >= 40_000:
                    break
            sheets.append({
                "sheet": worksheet.title,
                "rows": rows,
                "rows_returned": len(rows),
                "truncated": (worksheet.max_row or 0) > MAX_XLSX_ROWS or
                             (worksheet.max_column or 0) > MAX_XLSX_COLUMNS,
            })
            if total_cells >= 40_000:
                break
    finally:
        workbook.close()
    return {
        "sheets": sheets,
        "sheet_count": len(sheet_names),
        "truncated": len(sheet_names) > MAX_XLSX_SHEETS or total_cells >= 40_000,
        "formula_policy": "Formulas are returned as formula text; they are not recalculated.",
    }
