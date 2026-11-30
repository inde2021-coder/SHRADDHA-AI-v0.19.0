"""Bounded Microsoft Office adapters for the Windows Independent Brain.

Only macro-free .docx/.xlsx/.pptx files under the explicitly approved --file-root
are opened. Each operation is a separate locally-confirmed workflow step.
"""
from __future__ import annotations

import hashlib
import os
import re
import shutil
import tempfile
from pathlib import Path
from typing import Mapping

from independent_brain_dispatch import AdapterResult, CapabilityNotConfigured, WindowsCapabilityDispatcher

_LIMIT = 2 * 1024 * 1024


def _fields(instruction: str) -> dict[str, str]:
    result = {}
    for line in instruction.splitlines():
        match = re.fullmatch(r"([a-z_][a-z0-9_]*)=(.*)", line.strip())
        if match:
            result[match.group(1)] = match.group(2).strip()
    return result


def _body(instruction: str, marker: str) -> str:
    _, sep, value = instruction.partition(marker + "\n")
    if not sep or len(value.encode("utf-8")) > _LIMIT:
        raise ValueError(f"Provide a {marker} block up to 2 MB")
    return value


def _path(root: Path, value: str, extension: str, must_exist: bool) -> Path:
    if not value or len(value) > 400:
        raise ValueError("A relative Office file path is required")
    candidate = Path(value)
    reserved = {"CON", "PRN", "AUX", "NUL"} | {f"COM{i}" for i in range(1, 10)} | {f"LPT{i}" for i in range(1, 10)}
    if candidate.is_absolute() or any(
        part == ".." or ":" in part or part.endswith((".", " ")) or part.split(".")[0].upper() in reserved
        for part in candidate.parts
    ):
        raise PermissionError("Office paths must be relative and cannot use traversal, alternate streams or reserved names")
    target = root / candidate
    resolved = target.resolve(strict=must_exist)
    if resolved != root and root not in resolved.parents:
        raise PermissionError("Office path escaped the approved folder")
    current = root
    for part in candidate.parts:
        current = current / part
        if current.is_symlink():
            raise PermissionError("Office operations do not follow symlinks")
    if resolved.suffix.lower() != extension:
        raise ValueError(f"Only {extension} files are supported by this adapter")
    if must_exist and (not resolved.is_file() or resolved.stat().st_size > 100 * 1024 * 1024):
        raise ValueError("Office source must be a regular file no larger than 100 MB")
    return resolved


def _backup(path: Path) -> None:
    backup_root = path.parent / ".shraddha-backups"
    if backup_root.is_symlink():
        raise PermissionError("Backup directory symlinks are blocked")
    backup_root.mkdir(exist_ok=True)
    backup = backup_root / (path.name + "." + str(__import__("time").time_ns()) + ".bak")
    shutil.copy2(path, backup)


def _digest(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def _start_com(progid: str):
    try:
        import pythoncom
        import win32com.client
    except ImportError as exc:
        raise CapabilityNotConfigured("Install Office adapter dependency: py -m pip install -r requirements-office.txt") from exc
    pythoncom.CoInitialize()
    app = None
    try:
        app = win32com.client.DispatchEx(progid)
        if hasattr(app, "Visible"):
            app.Visible = False
        if hasattr(app, "DisplayAlerts"):
            app.DisplayAlerts = 0
        if hasattr(app, "AutomationSecurity"):
            app.AutomationSecurity = 3
        return pythoncom, app
    except Exception:
        if app is not None:
            try:
                app.Quit()
            except Exception:
                pass
        pythoncom.CoUninitialize()
        raise


def _stop_com(pythoncom, app) -> None:
    try:
        app.Quit()
    finally:
        pythoncom.CoUninitialize()


def register_office_adapters(dispatcher: WindowsCapabilityDispatcher, file_root: str) -> None:
    if not file_root:
        return
    root = Path(file_root).expanduser().resolve(strict=True)
    if not root.is_dir():
        raise NotADirectoryError("--file-root must be a directory")

    def pdf_read(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        path = _path(root, fields.get("path", ""), ".pdf", True)
        if path.stat().st_size > 50 * 1024 * 1024:
            raise ValueError("PDF reading is limited to 50 MB")
        try:
            from pypdf import PdfReader
        except ImportError as exc:
            raise CapabilityNotConfigured("Install PDF reader dependency: py -m pip install -r requirements-office.txt") from exc
        reader = PdfReader(str(path), strict=True)
        if reader.is_encrypted:
            raise PermissionError("Password-protected PDFs are not opened by the Independent Brain adapter")
        if len(reader.pages) > 100:
            raise ValueError("PDF reading is limited to 100 pages")
        pages = []
        for index, page in enumerate(reader.pages):
            value = (page.extract_text() or "").strip()
            if value:
                pages.append(f"Page {index + 1}: {value[:3000]}")
            if sum(len(item) for item in pages) >= 24000:
                break
        return AdapterResult("Read bounded PDF text", f"path={path.relative_to(root)}; sha256={_digest(path)}; pages={len(reader.pages)}; text=" + "\\n".join(pages)[:24000], True)

    def word_read(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        path = _path(root, fields.get("path", ""), ".docx", True)
        pythoncom, app = _start_com("Word.Application")
        doc = None
        try:
            doc = app.Documents.Open(str(path), ReadOnly=True, AddToRecentFiles=False, ConfirmConversions=False)
            value = doc.Content.Text[:24000]
            return AdapterResult("Read Word document text", f"path={path.relative_to(root)}; sha256={_digest(path)}; chars={len(value)}; text={value}", True)
        finally:
            if doc is not None:
                doc.Close(False)
            _stop_com(pythoncom, app)

    def word_write(step: Mapping[str, object]) -> AdapterResult:
        instruction = str(step.get("instruction", ""))
        fields = _fields(instruction)
        path = _path(root, fields.get("path", ""), ".docx", False)
        content = _body(instruction, "content:")
        if path.exists() and fields.get("overwrite") != "yes":
            raise FileExistsError("Existing Word document requires overwrite=yes")
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            _backup(path)
        pythoncom, app = _start_com("Word.Application")
        doc = None
        try:
            doc = app.Documents.Add()
            doc.Content.Text = content
            doc.SaveAs2(str(path), FileFormat=16)
            doc.Close(False)
            doc = None
        finally:
            if doc is not None:
                doc.Close(False)
            _stop_com(pythoncom, app)
        return AdapterResult("Created Word document", f"path={path.relative_to(root)}; sha256={_digest(path)}; bytes={path.stat().st_size}", True)

    def excel_create_workbook(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        path = _path(root, fields.get("path", ""), ".xlsx", False)
        sheet = fields.get("sheet", "Sheet1")
        if not re.fullmatch(r"[A-Za-z0-9_ ]{1,31}", sheet):
            raise ValueError("Excel worksheet name must be 1-31 letters, digits, spaces or underscores")
        if path.exists() and fields.get("overwrite") != "yes":
            raise FileExistsError("Existing Excel workbook requires overwrite=yes")
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            _backup(path)
        pythoncom, app = _start_com("Excel.Application")
        book = None
        try:
            book = app.Workbooks.Add()
            worksheet = book.Worksheets(1)
            if worksheet.Name != sheet:
                worksheet.Name = sheet
            book.SaveAs(str(path), FileFormat=51)
            book.Close(True)
            book = None
        finally:
            if book is not None:
                book.Close(False)
            _stop_com(pythoncom, app)
        return AdapterResult(
            "Created Excel workbook",
            f"path={path.relative_to(root)}; sheet={sheet}; sha256={_digest(path)}; bytes={path.stat().st_size}",
            True,
        )

    def excel_read(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        path = _path(root, fields.get("path", ""), ".xlsx", True)
        sheet = fields.get("sheet", "")
        address = fields.get("range", "A1:Z50")
        if not re.fullmatch(r"[A-Za-z0-9_ ]{1,31}", sheet) or not re.fullmatch(r"[A-Za-z]{1,3}[1-9][0-9]{0,6}:[A-Za-z]{1,3}[1-9][0-9]{0,6}", address):
            raise ValueError("Excel read requires sheet= and a bounded range=A1:Z50")
        pythoncom, app = _start_com("Excel.Application")
        book = None
        try:
            book = app.Workbooks.Open(str(path), UpdateLinks=0, ReadOnly=True, IgnoreReadOnlyRecommended=True)
            worksheet = book.Worksheets(sheet)
            values = worksheet.Range(address).Formula
            if not isinstance(values, tuple):
                values = ((values,),)
            rows = ["\t".join("" if cell is None else str(cell)[:500] for cell in row) for row in values]
            result = "\n".join(rows)[:24000]
            return AdapterResult("Read Excel range values and formulas", f"path={path.relative_to(root)}; sheet={sheet}; range={address}; sha256={_digest(path)}; data={result}", True)
        finally:
            if book is not None:
                book.Close(False)
            _stop_com(pythoncom, app)

    def excel_write(step: Mapping[str, object]) -> AdapterResult:
        instruction = str(step.get("instruction", ""))
        fields = _fields(instruction)
        path = _path(root, fields.get("path", ""), ".xlsx", True)
        sheet, address = fields.get("sheet", ""), fields.get("range", "")
        values_text = _body(instruction, "values:")
        if not re.fullmatch(r"[A-Za-z0-9_ ]{1,31}", sheet) or not re.fullmatch(r"[A-Za-z]{1,3}[1-9][0-9]{0,6}(?::[A-Za-z]{1,3}[1-9][0-9]{0,6})?", address):
            raise ValueError("Excel write requires sheet= and range= such as A1 or A1:B2")
        rows = [line.split("\t") for line in values_text.splitlines()]
        if not rows or len(rows) > 200 or max(map(len, rows)) > 50 or sum(map(len, rows)) > 5000:
            raise ValueError("Excel write is limited to 200 rows, 50 columns and 5,000 cells")
        if any(len(cell) > 8000 for row in rows for cell in row):
            raise ValueError("Excel cell value exceeds 8,000 characters")
        if any(re.search(r"(?i)WEBSERVICE\s*\(|HYPERLINK\s*\(|RTD\s*\(|DDE|CALL\s*\(", cell) for row in rows for cell in row):
            raise ValueError("External-data and DDE-style formulas are blocked")
        if not path.exists():
            raise FileNotFoundError("Create an .xlsx workbook in the approved folder before writing cells")
        _backup(path)
        pythoncom, app = _start_com("Excel.Application")
        book = None
        try:
            book = app.Workbooks.Open(str(path), UpdateLinks=0, ReadOnly=False, IgnoreReadOnlyRecommended=True)
            worksheet = book.Worksheets(sheet)
            target = worksheet.Range(address)
            if len(rows) == 1 and len(rows[0]) == 1:
                target.Formula = rows[0][0]
            else:
                target.Resize(len(rows), max(map(len, rows))).Formula = tuple(
                    tuple(cell if cell.startswith("=") else cell for cell in row + [""] * (max(map(len, rows)) - len(row)))
                    for row in rows
                )
            book.Save()
            book.Close(True)
            book = None
        finally:
            if book is not None:
                book.Close(False)
            _stop_com(pythoncom, app)
        return AdapterResult("Updated Excel cells/formulas", f"path={path.relative_to(root)}; sheet={sheet}; range={address}; sha256={_digest(path)}", True)

    def powerpoint_read(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        path = _path(root, fields.get("path", ""), ".pptx", True)
        pythoncom, app = _start_com("PowerPoint.Application")
        presentation = None
        try:
            presentation = app.Presentations.Open(str(path), ReadOnly=True, Untitled=False, WithWindow=False)
            slides = []
            for slide in presentation.Slides:
                parts = []
                for shape in slide.Shapes:
                    if shape.HasTextFrame and shape.TextFrame.HasText:
                        parts.append(str(shape.TextFrame.TextRange.Text)[:1000])
                slides.append(f"Slide {slide.SlideIndex}: " + " | ".join(parts))
                if len(slides) >= 80:
                    break
            return AdapterResult("Read PowerPoint slide text", f"path={path.relative_to(root)}; sha256={_digest(path)}; slides={len(slides)}; " + "\n".join(slides)[:24000], True)
        finally:
            if presentation is not None:
                presentation.Close()
            _stop_com(pythoncom, app)

    def powerpoint_append_slide(step: Mapping[str, object]) -> AdapterResult:
        instruction = str(step.get("instruction", ""))
        fields = _fields(instruction)
        path = _path(root, fields.get("path", ""), ".pptx", True)
        title, body = fields.get("title", ""), _body(instruction, "body:")
        if not title or len(title) > 200 or len(body) > 8000:
            raise ValueError("PowerPoint slide requires title= and body: (max 8 KB)")
        _backup(path)
        pythoncom, app = _start_com("PowerPoint.Application")
        presentation = None
        try:
            presentation = app.Presentations.Open(str(path), ReadOnly=False, Untitled=False, WithWindow=False)
            slide = presentation.Slides.Add(presentation.Slides.Count + 1, 2)
            slide.Shapes.Title.TextFrame.TextRange.Text = title
            slide.Shapes.Placeholders(2).TextFrame.TextRange.Text = body
            presentation.Save()
            presentation.Close()
            presentation = None
        finally:
            if presentation is not None:
                presentation.Close()
            _stop_com(pythoncom, app)
        return AdapterResult("Appended PowerPoint slide", f"path={path.relative_to(root)}; title={title}; sha256={_digest(path)}", True)

    def word_header_footer(step: Mapping[str, object]) -> AdapterResult:
        instruction = str(step.get("instruction", ""))
        fields = _fields(instruction)
        path = _path(root, fields.get("path", ""), ".docx", True)
        header = fields.get("header", "")
        footer = fields.get("footer", "")
        if len(header) > 2000 or len(footer) > 2000 or (not header and not footer):
            raise ValueError("Provide header: and/or footer: text, each up to 2,000 characters")
        _backup(path)
        pythoncom, app = _start_com("Word.Application")
        doc = None
        try:
            doc = app.Documents.Open(str(path), ReadOnly=False, AddToRecentFiles=False, ConfirmConversions=False)
            for section in doc.Sections:
                if header:
                    section.Headers(1).Range.Text = header
                if footer:
                    section.Footers(1).Range.Text = footer
            doc.Save()
            doc.Close(False)
            doc = None
        finally:
            if doc is not None:
                doc.Close(False)
            _stop_com(pythoncom, app)
        return AdapterResult("Updated Word headers and footers",
                             f"path={path.relative_to(root)}; header_chars={len(header)}; footer_chars={len(footer)}; sha256={_digest(path)}", True)

    def excel_create_chart(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        path = _path(root, fields.get("path", ""), ".xlsx", True)
        sheet, address = fields.get("sheet", ""), fields.get("range", "")
        chart_type = fields.get("chart_type", "column").lower()
        title = fields.get("title", "Shraddha AI chart")
        chart_types = {"column": 51, "line": 4, "bar": 57, "pie": 5}
        if not re.fullmatch(r"[A-Za-z0-9_ ]{1,31}", sheet) or not re.fullmatch(r"[A-Za-z]{1,3}[1-9][0-9]{0,6}:[A-Za-z]{1,3}[1-9][0-9]{0,6}", address):
            raise ValueError("Excel chart requires sheet= and range=A1:B10")
        if chart_type not in chart_types or not title or len(title) > 160:
            raise ValueError("chart_type must be column, line, bar or pie; title max 160 characters")
        _backup(path)
        pythoncom, app = _start_com("Excel.Application")
        book = None
        try:
            book = app.Workbooks.Open(str(path), UpdateLinks=0, ReadOnly=False, IgnoreReadOnlyRecommended=True)
            worksheet = book.Worksheets(sheet)
            source = worksheet.Range(address)
            if source.Rows.Count < 2 or source.Columns.Count < 2 or source.Rows.Count > 201 or source.Columns.Count > 51:
                raise ValueError("Chart source range must contain headers plus data, within 200 rows and 50 columns")
            chart_object = worksheet.ChartObjects().Add(Left=300, Top=20, Width=520, Height=320)
            chart = chart_object.Chart
            chart.SetSourceData(Source=source)
            chart.ChartType = chart_types[chart_type]
            chart.HasTitle = True
            chart.ChartTitle.Text = title
            book.Save()
            book.Close(True)
            book = None
        finally:
            if book is not None:
                book.Close(False)
            _stop_com(pythoncom, app)
        return AdapterResult("Created Excel chart", f"path={path.relative_to(root)}; sheet={sheet}; range={address}; chart_type={chart_type}; title={title}; sha256={_digest(path)}", True)

    def powerpoint_add_layout_slide(step: Mapping[str, object]) -> AdapterResult:
        instruction = str(step.get("instruction", ""))
        fields = _fields(instruction)
        path = _path(root, fields.get("path", ""), ".pptx", True)
        title, body = fields.get("title", ""), _body(instruction, "body:")
        try:
            layout = int(fields.get("layout", "2"))
        except ValueError as exc:
            raise ValueError("PowerPoint layout must be an integer from 1 to 11") from exc
        if not 1 <= layout <= 11 or not title or len(title) > 200 or len(body) > 8000:
            raise ValueError("PowerPoint slide requires layout=1..11, title= and body: (max 8 KB)")
        _backup(path)
        pythoncom, app = _start_com("PowerPoint.Application")
        presentation = None
        try:
            presentation = app.Presentations.Open(str(path), ReadOnly=False, Untitled=False, WithWindow=False)
            slide = presentation.Slides.Add(presentation.Slides.Count + 1, layout)
            try:
                slide.Shapes.Title.TextFrame.TextRange.Text = title
            except Exception:
                pass
            try:
                slide.Shapes.Placeholders(2).TextFrame.TextRange.Text = body
            except Exception:
                slide.Shapes.AddTextbox(1, 60, 130, 600, 300).TextFrame.TextRange.Text = body
            presentation.Save()
            presentation.Close()
            presentation = None
        finally:
            if presentation is not None:
                presentation.Close()
            _stop_com(pythoncom, app)
        return AdapterResult("Added PowerPoint slide with requested layout",
                             f"path={path.relative_to(root)}; layout={layout}; title={title}; sha256={_digest(path)}", True)

    for capability, handler in (
        ("office.pdf.read", pdf_read),
        ("office.word.read", word_read), ("office.word.write", word_write), ("office.word.header_footer", word_header_footer),
        ("office.excel.create_workbook", excel_create_workbook), ("office.excel.read", excel_read),
        ("office.excel.write", excel_write), ("office.excel.create_chart", excel_create_chart),
        ("office.powerpoint.read", powerpoint_read), ("office.powerpoint.append_slide", powerpoint_append_slide), ("office.powerpoint.add_layout_slide", powerpoint_add_layout_slide),
    ):
        dispatcher.register(capability, handler)
