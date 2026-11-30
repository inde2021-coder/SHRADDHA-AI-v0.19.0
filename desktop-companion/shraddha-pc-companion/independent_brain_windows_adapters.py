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

from independent_brain_dispatch import AdapterResult, CapabilityNotConfigured, WindowsCapabilityDispatcher


_ALLOWED_EXTENSIONS = {
    ".txt", ".md", ".csv", ".json", ".xml", ".yaml", ".yml",
    ".py", ".js", ".ts", ".tsx", ".kt", ".java", ".html", ".css",
    ".toml", ".ini", ".log"
}
_MAX_FILE_BYTES = 256_000
_COPYABLE_EXTENSIONS = _ALLOWED_EXTENSIONS | {".pdf", ".docx", ".xlsx", ".pptx"}


def _fields(instruction: str) -> dict[str, str]:
    fields: dict[str, str] = {}
    for line in instruction.splitlines():
        match = re.fullmatch(r"([a-z_][a-z0-9_]{0,31})=(.*)", line.strip())
        if match:
            fields[match.group(1)] = match.group(2).strip()
    return fields


def _tail_field(instruction: str, name: str) -> str:
    match = re.search(r"(?im)^\s*" + re.escape(name) + r"\s*[:=]\s*", instruction)
    return instruction[match.end():].strip() if match else ""


def _safe_path(root: Path, relative: str, *, must_exist: bool = False) -> Path:
    if not relative or len(relative) > 500:
        raise ValueError("A bounded relative path is required")
    candidate = Path(relative)
    reserved = {"CON", "PRN", "AUX", "NUL"} | {f"COM{i}" for i in range(1, 10)} | {f"LPT{i}" for i in range(1, 10)}
    if candidate.is_absolute() or any(
        part in {"..", ""} or ":" in part or part.endswith((".", " ")) or
        part.split(".")[0].upper() in reserved
        for part in candidate.parts
    ):
        raise ValueError("Absolute paths, alternate data streams, reserved names and parent traversal are blocked")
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
            if backup_dir.is_symlink():
                raise PermissionError("Backup directory symlinks are not allowed")
            backup_dir.mkdir(exist_ok=True)
            if backup_dir.resolve(strict=True).parent != root:
                raise PermissionError("Backup directory must remain directly under the approved root")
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

    def recycle_file(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        target = _safe_path(root, fields.get("path", ""), must_exist=True)
        if target == root or target.is_symlink():
            raise PermissionError("The approved root itself and symlinks cannot be recycled")
        try:
            from send2trash import send2trash
        except ImportError as exc:
            raise CapabilityNotConfigured("Install Recycle Bin support: py -m pip install send2trash") from exc
        relative = str(target.relative_to(root))
        send2trash(str(target))
        return AdapterResult("Moved the approved item to the Windows Recycle Bin",
                             f"path={relative}; recycle_bin=accepted", True)

    def copy_file(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        source = _safe_path(root, fields.get("source", ""), must_exist=True)
        destination = _safe_path(root, fields.get("destination", ""))
        if not source.is_file() or source.is_symlink():
            raise ValueError("Copy source must be a regular file")
        if source.suffix.lower() not in _COPYABLE_EXTENSIONS or source.stat().st_size > 100 * 1024 * 1024:
            raise ValueError("Copy source must be an approved file type no larger than 100 MB")
        if destination.exists():
            raise FileExistsError("Copy destination already exists; overwrite is not supported")
        if destination.suffix.lower() not in _COPYABLE_EXTENSIONS:
            raise ValueError("Destination extension is not enabled")
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, destination)
        digest = hashlib.sha256(destination.read_bytes()).hexdigest()
        return AdapterResult("Copied approved text file",
                             f"source={source.relative_to(root)}; destination={destination.relative_to(root)}; sha256={digest}", True)

    def move_file(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        source = _safe_path(root, fields.get("source", ""), must_exist=True)
        destination = _safe_path(root, fields.get("destination", ""))
        if not source.is_file() or source.is_symlink():
            raise ValueError("Move source must be a regular file")
        if source.suffix.lower() not in _COPYABLE_EXTENSIONS or source.stat().st_size > 100 * 1024 * 1024:
            raise ValueError("Move source must be an approved file type no larger than 100 MB")
        if destination.exists():
            raise FileExistsError("Move destination already exists; overwrite is not supported")
        if destination.suffix.lower() not in _COPYABLE_EXTENSIONS:
            raise ValueError("Destination extension is not enabled")
        destination.parent.mkdir(parents=True, exist_ok=True)
        os.rename(source, destination)
        digest = hashlib.sha256(destination.read_bytes()).hexdigest()
        return AdapterResult("Moved approved text file",
                             f"source={source.relative_to(root)}; destination={destination.relative_to(root)}; sha256={digest}", True)

    dispatcher.register("windows.files.list", list_files)
    dispatcher.register("windows.files.read", read_file)
    dispatcher.register("windows.files.search", search_files)
    dispatcher.register("windows.files.write", write_file)
    dispatcher.register("windows.files.recycle", recycle_file)
    dispatcher.register("windows.files.copy", copy_file)
    dispatcher.register("windows.files.move", move_file)


def register_browser_adapter(dispatcher: WindowsCapabilityDispatcher, file_root: str = "") -> None:
    approved_root = Path(file_root).expanduser().resolve(strict=True) if file_root else None
    sensitive = re.compile(r"password|sign.?in|log.?in|bank|otp|pin|payment|checkout|credential", re.I)

    def validated_url(fields: dict[str, str]) -> str:
        url = fields.get("url", "")
        parsed = urlparse(url)
        if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
            raise ValueError("Browser adapter accepts only an explicit HTTPS url=... instruction")
        return url

    def open_url(step: Mapping[str, object]) -> AdapterResult:
        url = validated_url(_fields(str(step.get("instruction", ""))))
        try:
            from playwright.sync_api import sync_playwright
        except ImportError as exc:
            raise CapabilityNotConfigured("Install browser automation pack: py -m pip install -r requirements-browser.txt") from exc
        local_root = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData" / "Local")))
        profile = local_root / "ShraddhaAI" / "BrowserProfile"
        profile.mkdir(parents=True, exist_ok=True)
        with sync_playwright() as playwright:
            browser = playwright.chromium.launch_persistent_context(
                user_data_dir=str(profile), headless=False, channel="msedge"
            )
            try:
                page = browser.pages[0] if browser.pages else browser.new_page()
                page.goto(url, wait_until="domcontentloaded", timeout=30000)
                return AdapterResult("Opened HTTPS page in the dedicated Shraddha Edge profile",
                                     f"host={urlparse(page.url).hostname}; title={page.title()[:200]}; navigation=accepted", True)
            finally:
                browser.close()

    def browser_login_setup(step: Mapping[str, object]) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        url = validated_url(fields)
        try:
            from playwright.sync_api import sync_playwright
        except ImportError as exc:
            raise CapabilityNotConfigured("Install browser automation pack: py -m pip install -r requirements-browser.txt") from exc
        local_root = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData" / "Local")))
        profile = local_root / "ShraddhaAI" / "BrowserProfile"
        profile.mkdir(parents=True, exist_ok=True)
        with sync_playwright() as playwright:
            browser = playwright.chromium.launch_persistent_context(
                user_data_dir=str(profile), headless=False, channel="msedge"
            )
            try:
                page = browser.pages[0] if browser.pages else browser.new_page()
                page.goto(url, wait_until="domcontentloaded", timeout=30000)
                input("Complete sign-in/MFA manually in the opened Edge window. Shraddha will not read credentials. Press Enter here when finished: ")
            finally:
                browser.close()
        return AdapterResult("Manual sign-in session closed; browser profile cookies persisted",
                             f"host={urlparse(url).hostname}; profile={profile}; no credentials were read by Shraddha", True)

    def expected_visible(page, expected: str) -> bool:
        if not expected:
            return False
        try:
            locator = page.get_by_text(expected, exact=False)
            if locator.count() < 1:
                return False
            locator.first.wait_for(state="visible", timeout=10000)
            return True
        except Exception:
            return False

    def browser_action(step: Mapping[str, object], operation: str) -> AdapterResult:
        fields = _fields(str(step.get("instruction", "")))
        url = validated_url(fields)
        try:
            from playwright.sync_api import sync_playwright
        except ImportError as exc:
            raise CapabilityNotConfigured("Install browser automation pack: py -m pip install -r requirements-browser.txt") from exc
        local_root = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData" / "Local")))
        profile = local_root / "ShraddhaAI" / "BrowserProfile"
        profile.mkdir(parents=True, exist_ok=True)
        with sync_playwright() as playwright:
            browser = playwright.chromium.launch_persistent_context(
                user_data_dir=str(profile), headless=False, channel="msedge"
            )
            try:
                page = browser.pages[0] if browser.pages else browser.new_page()
                page.goto(url, wait_until="domcontentloaded", timeout=30000)
                title = page.title()[:200]
                if sensitive.search(title) or sensitive.search(page.url):
                    raise PermissionError("Browser automation is blocked on sign-in, payment or credential pages")
                if operation == "instagram_comment_post":
                    parsed = urlparse(page.url)
                    if parsed.hostname not in {"instagram.com", "www.instagram.com"} or not re.fullmatch(r"/(?:p|reel)/[A-Za-z0-9_-]+/?", parsed.path):
                        raise PermissionError("Commenting is limited to one explicit Instagram post/reel URL")
                    comment = _tail_field(str(step.get("instruction", "")), "text") or fields.get("text", "")
                    if not comment or len(comment) > 2200:
                        raise ValueError("Instagram comment must contain 1-2,200 characters")
                    existing = page.get_by_text(comment, exact=True)
                    if existing.count() > 0:
                        return AdapterResult("The exact comment text is already visible; no duplicate was submitted",
                                             f"url={page.url[:500]}; state=comment_already_visible", True)
                    textbox = page.get_by_role("textbox", name=re.compile(r"add a comment", re.I))
                    if textbox.count() != 1:
                        textbox = page.get_by_placeholder(re.compile(r"add a comment", re.I))
                    if textbox.count() != 1:
                        raise RuntimeError("Could not identify one unambiguous Instagram comment field")
                    textbox.fill(comment, timeout=10000)
                    post_button = page.get_by_role("button", name="Post", exact=True)
                    if post_button.count() != 1:
                        raise RuntimeError("Could not identify one unambiguous Instagram Post button")
                    post_button.click(timeout=10000)
                    posted = page.get_by_text(comment, exact=True)
                    posted.first.wait_for(state="visible", timeout=15000)
                    return AdapterResult("Instagram comment submitted through the visible authenticated Edge UI",
                                         f"url={page.url[:500]}; comment_visible=true", True)
                if operation == "instagram_share_story":
                    parsed = urlparse(page.url)
                    if parsed.hostname not in {"instagram.com", "www.instagram.com"} or not re.fullmatch(r"/(?:p|reel)/[A-Za-z0-9_-]+/?", parsed.path):
                        raise PermissionError("Story sharing is limited to one explicit Instagram post/reel URL")
                    share_button = page.get_by_role("button", name="Share", exact=True)
                    if share_button.count() != 1:
                        raise RuntimeError("Could not identify one unambiguous Share control")
                    share_button.click(timeout=10000)
                    add_story = page.get_by_text(re.compile(r"^Add to (your )?story$", re.I), exact=True)
                    if add_story.count() != 1:
                        raise RuntimeError("Instagram did not show one unambiguous Add to story option")
                    add_story.click(timeout=10000)
                    final_share = page.get_by_role("button", name=re.compile(r"^Share$", re.I), exact=True)
                    if final_share.count() != 1:
                        raise RuntimeError("Instagram story composer did not show one unambiguous Share button")
                    final_share.click(timeout=10000)
                    confirmation = page.get_by_text(re.compile(r"(added to your story|shared to your story)", re.I))
                    confirmation.first.wait_for(state="visible", timeout=15000)
                    return AdapterResult("Shared the explicit Instagram post to the connected account's story",
                                         f"url={page.url[:500]}; confirmation=story_share_visible", True)
                if operation == "instagram_like":
                    parsed = urlparse(page.url)
                    if parsed.hostname not in {"instagram.com", "www.instagram.com"} or not re.fullmatch(r"/(?:p|reel)/[A-Za-z0-9_-]+/?", parsed.path):
                        raise PermissionError("Like is limited to one explicitly supplied Instagram post/reel URL")
                    like_button = page.get_by_role("button", name="Like", exact=True)
                    unlike_button = page.get_by_role("button", name="Unlike", exact=True)
                    if unlike_button.count() == 1 and like_button.count() == 0:
                        return AdapterResult("Instagram post was already liked; no toggle was performed",
                                             f"url={page.url[:500]}; state=already_liked", True)
                    if like_button.count() != 1 or unlike_button.count() != 0:
                        raise RuntimeError("Could not identify one unambiguous Like control; no action was taken")
                    like_button.click(timeout=10000)
                    unlike_button.wait_for(state="visible", timeout=10000)
                    return AdapterResult("Instagram post liked through the visible authenticated Edge UI",
                                         f"url={page.url[:500]}; state=Unlike_visible", True)
                target = fields.get("target", "")
                if operation == "read":
                    body = page.locator("body").inner_text(timeout=10000)[:12000]
                    digest = hashlib.sha256(body.encode("utf-8")).hexdigest()
                    return AdapterResult("Read visible browser page text",
                                         f"url={page.url[:500]}; title={title}; sha256={digest}; text={body}", True)
                if operation == "click":
                    if not target or len(target) > 160:
                        raise ValueError("An exact visible target= label is required")
                    locator = page.get_by_text(target, exact=True)
                    if locator.count() != 1:
                        raise ValueError("Exact visible text must resolve to one unique element")
                    locator.click(timeout=10000)
                    expected = str(step.get("expected_outcome", "")).strip()
                    confirmed = expected_visible(page, expected)
                    evidence = f"url={page.url[:500]}; target={target}; expected_outcome={expected[:300]}; observed={confirmed}"
                    return AdapterResult("Clicked one exact visible browser text target",
                                         evidence, confirmed)
                if operation == "download":
                    if approved_root is None:
                        raise CapabilityNotConfigured("Set --file-root before using browser downloads")
                    destination = _safe_path(approved_root, fields.get("destination", ""))
                    if destination.exists() or not target or len(target) > 160:
                        raise ValueError("Download requires a unique target= and a new destination= path")
                    locator = page.get_by_text(target, exact=True)
                    if locator.count() != 1:
                        raise ValueError("Download target text must resolve to one unique element")
                    with page.expect_download(timeout=30000) as download_info:
                        locator.click(timeout=10000)
                    download = download_info.value
                    destination.parent.mkdir(parents=True, exist_ok=True)
                    download.save_as(str(destination))
                    size = destination.stat().st_size
                    if size > 100 * 1024 * 1024:
                        destination.unlink(missing_ok=True)
                        raise ValueError("Downloaded file exceeds the 100 MB limit and was removed")
                    digest = hashlib.sha256(destination.read_bytes()).hexdigest()
                    return AdapterResult("Downloaded file into the approved Windows folder",
                                         f"path={destination.relative_to(approved_root)}; bytes={size}; sha256={digest}", True)
                if operation == "upload":
                    if approved_root is None:
                        raise CapabilityNotConfigured("Set --file-root before using browser uploads")
                    source = _safe_path(approved_root, fields.get("path", ""), must_exist=True)
                    if not source.is_file() or source.stat().st_size > 100 * 1024 * 1024:
                        raise ValueError("Upload source must be a regular file no larger than 100 MB")
                    if not target or len(target) > 160:
                        raise ValueError("Upload requires an exact labelled file input")
                    file_input = page.get_by_label(target, exact=True)
                    if file_input.count() != 1:
                        raise ValueError("File input label must resolve to one unique control")
                    file_input.set_input_files(str(source), timeout=10000)
                    submit_text = fields.get("submit", "")
                    if not submit_text or len(submit_text) > 120:
                        raise ValueError("Upload requires a separate exact submit= button label")
                    button = page.get_by_role("button", name=submit_text, exact=True)
                    if button.count() != 1:
                        raise ValueError("Upload submit button must resolve to one unique button")
                    button.click(timeout=10000)
                    page.wait_for_load_state("domcontentloaded", timeout=15000)
                    expected = str(step.get("expected_outcome", "")).strip()
                    confirmed = expected_visible(page, expected)
                    evidence = f"source={source.relative_to(approved_root)}; submit={submit_text}; expected_outcome={expected[:300]}; observed={confirmed}"
                    return AdapterResult("Uploaded approved file and submitted the labelled form",
                                         evidence, confirmed)
                field_pairs = []
                if operation == "submit":
                    for index in range(1, 11):
                        label, field_value = fields.get(f"field{index}"), fields.get(f"value{index}")
                        if label is None and field_value is None:
                            continue
                        if not label or field_value is None or len(label) > 160 or len(field_value) > 4000:
                            raise ValueError("Each browser form pair requires fieldN=label and valueN=value")
                        field_pairs.append((label, field_value))
                    if not field_pairs and target:
                        field_pairs.append((target, fields.get("value", "")))
                    if not field_pairs:
                        raise ValueError("At least one exact fieldN/valueN pair is required")
                else:
                    if not target or len(target) > 160:
                        raise ValueError("An exact visible target= field label is required")
                    value = fields.get("value", "")
                    if len(value) > 4000:
                        raise ValueError("Browser field value exceeds 4000 characters")
                    field_pairs = [(target, value)]
                filled_fields = []
                for field_label, field_value in field_pairs:
                    field = page.get_by_label(field_label, exact=True)
                    if field.count() != 1:
                        field = page.get_by_placeholder(field_label, exact=True)
                    if field.count() != 1:
                        raise ValueError("Exact label or placeholder must resolve to one unique field")
                    field.fill(field_value, timeout=10000)
                    try:
                        observed_value = field.input_value(timeout=5000)
                    except Exception:
                        observed_value = field.get_attribute("value") or ""
                    if observed_value != field_value:
                        raise RuntimeError("Browser field read-back did not match the requested value")
                    filled_fields.append(field_label)
                if operation == "submit":
                    submit_text = fields.get("submit", "")
                    if not submit_text or len(submit_text) > 120:
                        raise ValueError("A separate exact submit= button label is required")
                    button = page.get_by_role("button", name=submit_text, exact=True)
                    if button.count() != 1:
                        raise ValueError("Submit button label must resolve to one unique button")
                    button.click(timeout=10000)
                    page.wait_for_load_state("domcontentloaded", timeout=15000)
                    expected = str(step.get("expected_outcome", "")).strip()
                    confirmed = expected_visible(page, expected)
                    evidence = f"url={page.url[:500]}; fields={[label for label, _ in field_pairs]}; submit={submit_text}; expected_outcome={expected[:300]}; observed={confirmed}"
                    return AdapterResult("Submitted explicitly labelled browser form fields",
                                         evidence, confirmed)
                return AdapterResult("Filled exact labelled browser field (not submitted)",
                                     f"url={page.url[:500]}; field={target}; readback=matched; value_length={len(fields.get('value', ''))}", True)
            finally:
                browser.close()

    dispatcher.register("browser.open_url", open_url)
    dispatcher.register("instagram.like_post", lambda step: browser_action(step, "instagram_like"))
    dispatcher.register("instagram.comment_post", lambda step: browser_action(step, "instagram_comment_post"))
    dispatcher.register("instagram.share_to_story", lambda step: browser_action(step, "instagram_share_story"))
    dispatcher.register("browser.login_setup", browser_login_setup)
    dispatcher.register("browser.read_page", lambda step: browser_action(step, "read"))
    dispatcher.register("browser.click_text", lambda step: browser_action(step, "click"))
    dispatcher.register("browser.fill_field", lambda step: browser_action(step, "fill"))
    dispatcher.register("browser.submit_form", lambda step: browser_action(step, "submit"))
    if approved_root is not None:
        dispatcher.register("browser.download_file", lambda step: browser_action(step, "download"))
        dispatcher.register("browser.upload_file", lambda step: browser_action(step, "upload"))


def register_builtin_windows_adapters(dispatcher: WindowsCapabilityDispatcher, file_root: str) -> None:
    register_browser_adapter(dispatcher, file_root)
    register_windows_file_adapters(dispatcher, file_root)
