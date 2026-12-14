"""Allowlisted Windows UI actions. No shell execution or arbitrary process launch."""
try:
    from .approved_paths import open_user_path, list_user_folder, find_user_files, copy_or_move_user_file
except ImportError:
    from approved_paths import open_user_path, list_user_folder, find_user_files, copy_or_move_user_file
import re


_SENSITIVE_WINDOW = re.compile(
    r"(?i)\b(?:password|passcode|otp|one[- ]time|pin|cvv|cvc|api[ -]?key|access[ -]?token|bearer[ -]?token|private[ -]?key|client[ -]?secret|refresh[ -]?token|seed phrase|bank|payment|checkout|account|card|wallet|credential|sign[ -]?in|login|captcha|security code|verification code|recovery phrase|secret key|two.factor|mfa|2fa)\b|"
    r"पासवर्ड|ओटीपी|पिन|बैंक|बँक|भुगतान|पेमेंट|यूपीआई|खाता|खाते|कार्ड|वॉलेट|सुरक्षित|लॉगिन|साइन इन"
)
_SENSITIVE_LINE = re.compile(
    r"(?i)\b(?:password|passcode|otp|one[- ]time|pin|cvv|cvc|api[ -]?key|access[ -]?token|bearer[ -]?token|private[ -]?key|client[ -]?secret|refresh[ -]?token|security code|verification code|"
    r"recovery phrase|recovery code|secret key|seed phrase|captcha|account number|card number|bank|payment|upi|"
    r"account|card|wallet)\b|"
    r"पासवर्ड|ओटीपी|पिन|गुप्त कोड|सत्यापन कोड|खाता संख्या|कार्ड नंबर|यूपीआई|बैंक|बँक|भुगतान|पेमेंट|खाता|खाते|कार्ड|वॉलेट|सुरक्षित"
)
_LONG_NUMBER = re.compile(r"(?<!\d)(?:\d[ -]?){4,}(?!\d)")
_CLICKABLE_TYPES = {"Button", "Hyperlink", "TabItem", "MenuItem", "CheckBox", "RadioButton"}


_SENSITIVE_COMPACT_LABELS = {
    "password", "passcode", "otp", "onetimepassword", "onetimecode",
    "verificationcode", "securitycode", "apikey", "accesstoken", "bearertoken",
    "privatekey", "clientsecret", "refreshtoken", "secretkey", "recoveryphrase",
    "recoverycode", "seedphrase", "captcha", "cvv", "cvc", "upipin", "bankpin",
    "bank", "payment", "upi", "account", "card", "wallet", "pin", "mfa", "twofactor", "2fa"
}


def _has_sensitive_ocr_label(value):
    if _SENSITIVE_LINE.search(value):
        return True
    tokens = re.findall(r"[a-z]+|[0-9]+", value.casefold())
    if any(
        "".join(tokens[index:index + count]) in _SENSITIVE_COMPACT_LABELS
        for index in range(len(tokens))
        for count in range(1, 13)
    ):
        return True
    compact_hindi = re.sub(r"[^\u0900-\u097F]", "", value)
    return bool(re.search(r"(?:पासवर्ड|पासकोड|ओटीपी|यूपीआईपिन|बैंकपिन|पिन|कैप्चा|सत्यापनकोड|सुरक्षाकोड|गुप्तकुंजी|रिकवरीकोड)", compact_hindi))
def redact_ocr_text(raw):
    """Redact credential-labelled lines and adjacent values before returning OCR."""
    if not isinstance(raw, str):
        return ""
    output = []
    hide_next = False
    for line in raw[:24000].splitlines()[:200]:
        value = line.strip()[:500]
        if not value:
            continue
        if _has_sensitive_ocr_label(value):
            output.append("[संवेदनशील OCR पंक्ति छिपाई गई]")
            hide_next = True
            continue
        if hide_next:
            output.append("[संवेदनशील जानकारी छिपाई गई]")
            hide_next = False
            continue
        output.append(_LONG_NUMBER.sub("[अंक छिपाए गए]", value))
    return "\n".join(output)[:12000]


def _active_window():
    """Return active window bounds/title, failing closed for unknown or sensitive windows."""
    import pygetwindow
    active = pygetwindow.getActiveWindow()
    if not active:
        raise RuntimeError("No active desktop window is available.")
    title = str(active.title or "").strip()
    if not title or _SENSITIVE_WINDOW.search(title):
        raise RuntimeError("OCR and text targeting are blocked on unknown or sensitive windows.")
    bounds = (int(active.left), int(active.top), int(active.width), int(active.height))
    if bounds[2] < 80 or bounds[3] < 60:
        raise RuntimeError("The active window bounds are not readable.")
    return active, title, bounds



def focused_control_is_sensitive(desktop_factory=None):
    """Fail closed when UIA cannot prove the focused control is safe for text entry."""
    try:
        if desktop_factory is None:
            from pywinauto import Desktop
            desktop_factory = Desktop
        root = desktop_factory(backend="uia").get_active()
        if not root:
            return True
        controls = [root] + root.descendants()[:1500]
        focused = [control for control in controls if control.has_keyboard_focus()]
        if len(focused) != 1:
            return True

        current = focused[0]
        for _ in range(4):
            info = current.element_info
            element = getattr(info, "element", None)
            if (str(getattr(info, "control_type", "")).casefold() in {"passwordbox", "credential"} or
                    bool(getattr(element, "CurrentIsPassword", False))):
                return True
            labels = [
                str(getattr(info, "name", "") or ""),
                str(getattr(info, "automation_id", "") or ""),
                str(getattr(info, "class_name", "") or ""),
                str(getattr(info, "control_type", "") or "")
            ]
            if any(_has_sensitive_ocr_label(label) for label in labels):
                return True
            parent = current.parent()
            if parent is None:
                break
            for sibling in parent.children():
                sibling_info = sibling.element_info
                sibling_labels = [
                    str(getattr(sibling_info, "name", "") or ""),
                    str(getattr(sibling_info, "automation_id", "") or ""),
                    str(getattr(sibling_info, "class_name", "") or ""),
                    str(getattr(sibling_info, "control_type", "") or "")
                ]
                if any(_has_sensitive_ocr_label(label) for label in sibling_labels):
                    return True
            current = parent
        return False
    except Exception:
        # UIA uncertainty must never turn into permission to paste into an unknown field.
        return True



def focused_control_matches_target(target, desktop_factory=None):
    """Require one safe focused Edit control whose UIA name/automation id matches the planned field."""
    if not isinstance(target, str) or not target.strip() or _has_sensitive_ocr_label(target):
        return False
    try:
        if focused_control_is_sensitive(desktop_factory):
            return False
        if desktop_factory is None:
            from pywinauto import Desktop
            desktop_factory = Desktop
        root = desktop_factory(backend="uia").get_active()
        controls = [root] + root.descendants()[:1500]
        focused = [control for control in controls if control.has_keyboard_focus()]
        if len(focused) != 1:
            return False
        info = focused[0].element_info
        if str(getattr(info, "control_type", "")).casefold() != "edit":
            return False
        wanted = " ".join(target.casefold().split())
        labels = {
            " ".join(str(getattr(info, key, "") or "").casefold().split())
            for key in ("name", "automation_id")
        }
        return wanted in labels
    except Exception:
        return False


def focused_control_value_matches(target, expected, desktop_factory=None):
    """Compare the live focused Edit value in memory; never return or persist the value."""
    if not isinstance(expected, str) or not expected or not focused_control_matches_target(target, desktop_factory):
        return False
    try:
        if desktop_factory is None:
            from pywinauto import Desktop
            desktop_factory = Desktop
        root = desktop_factory(backend="uia").get_active()
        controls = [root] + root.descendants()[:1500]
        focused = [control for control in controls if control.has_keyboard_focus()]
        if len(focused) != 1:
            return False
        control = focused[0]
        try:
            actual = control.get_value()
        except Exception:
            actual = control.window_text()
        return isinstance(actual, str) and actual == expected
    except Exception:
        return False



def focused_control_value_snapshot_matches(target, expected, desktop_factory=None):
    """Return True/False for a readable safe field, or None when its state is unknown."""
    if not isinstance(expected, str) or not expected or not focused_control_matches_target(target, desktop_factory):
        return None
    try:
        if desktop_factory is None:
            from pywinauto import Desktop
            desktop_factory = Desktop
        root = desktop_factory(backend="uia").get_active()
        controls = [root] + root.descendants()[:1500]
        focused = [control for control in controls if control.has_keyboard_focus()]
        if len(focused) != 1:
            return None
        control = focused[0]
        try:
            actual = control.get_value()
        except Exception:
            actual = control.window_text()
        return actual == expected if isinstance(actual, str) else None
    except Exception:
        return None


def focused_control_value_transition_verified(target, expected, value_matched_before, desktop_factory=None):
    """Require a fresh transition to the exact planned field value; an already-matching
    value is not evidence that this command entered anything.
    """
    if value_matched_before is not False:
        return False
    return focused_control_value_matches(target, expected, desktop_factory)


def _unique_vertical_scroll_control(root):
    """Return the sole visible vertical UIA scroll container, or None on ambiguity."""
    matches = []
    for control in ([root] + root.descendants()[:1500]):
        try:
            if not control.is_visible():
                continue
            pattern = control.iface_scroll
            if bool(pattern.CurrentVerticallyScrollable):
                matches.append((control, pattern))
        except Exception:
            continue
    return matches[0] if len(matches) == 1 else None


def scroll_unique_accessibility_area(amount, desktop_factory=None):
    """Scroll only the one visible UIA vertical scroll container; never guess by pointer."""
    if not isinstance(amount, int) or isinstance(amount, bool) or amount == 0 or abs(amount) > 20:
        raise ValueError("Scroll amount is outside the approved range.")
    _active_window()
    if desktop_factory is None:
        from pywinauto import Desktop
        desktop_factory = Desktop
    root = desktop_factory(backend="uia").get_active()
    match = _unique_vertical_scroll_control(root)
    if match is None:
        raise RuntimeError("Scroll blocked: exactly one visible vertical UIA scroll area is required.")
    _control, pattern = match
    # UIA ScrollAmount: 2 = small decrement, 4 = small increment.
    direction = 4 if amount < 0 else 2
    for _ in range(min(abs(amount), 5)):
        pattern.Scroll(0, direction)
    return "Scrolled the unique visible Windows UIA area."


def capture_active_window_accessibility_state(desktop_factory=None):
    """Capture safe UIA labels and scrollability metadata; never captures field values or page content."""
    import time
    try:
        _, title, _ = _active_window()
        if desktop_factory is None:
            from pywinauto import Desktop
            desktop_factory = Desktop
        root = desktop_factory(backend="uia").get_active()
        labels = []
        scrollable_count = 0
        for control in ([root] + root.descendants()[:1500]):
            try:
                if not control.is_visible():
                    continue
                info = control.element_info
                name = str(getattr(info, "name", "") or "").strip()
                if name and not _has_sensitive_ocr_label(name):
                    labels.append(" ".join(name.split())[:200])
                try:
                    if bool(control.iface_scroll.CurrentVerticallyScrollable):
                        scrollable_count += 1
                except Exception:
                    pass
            except Exception:
                continue
        return {"title": title[:240], "labels": tuple(labels[:1500]),
                "scrollable_count": scrollable_count,
                "observed_at_epoch_ms": int(time.time() * 1000)}
    except Exception:
        return None

def windows_send_context_preflight(recipient, message, desktop_factory=None):
    """Require one exact visible recipient and one exact non-password composer value.

    Message text is inspected only in memory for this pre-dispatch check; it is never
    returned, logged, or persisted by this helper.
    """
    if (not isinstance(recipient, str) or not recipient.strip() or len(recipient) > 160 or
            not isinstance(message, str) or not message.strip() or len(message) > 2000 or
            _has_sensitive_ocr_label(recipient) or _has_sensitive_ocr_label(message)):
        return False
    try:
        if desktop_factory is None:
            from pywinauto import Desktop
            desktop_factory = Desktop
        root = desktop_factory(backend="uia").get_active()
        controls = [root] + root.descendants()[:1500]
        wanted_recipient = " ".join(recipient.casefold().split())
        recipient_matches = []
        message_fields = []
        for control in controls:
            try:
                if not control.is_visible():
                    continue
                info = control.element_info
                name = " ".join(str(getattr(info, "name", "") or "").casefold().split())
                control_type = str(getattr(info, "control_type", "") or "")
                if name == wanted_recipient and control_type in {"Text", "ListItem", "Button", "TabItem"}:
                    recipient_matches.append(control)
                if control_type not in {"Edit", "Document"}:
                    continue
                try:
                    if bool(info.element.CurrentIsPassword):
                        continue
                except Exception:
                    pass
                try:
                    value = control.get_value()
                except Exception:
                    value = control.window_text()
                if isinstance(value, str) and value == message:
                    message_fields.append(control)
            except Exception:
                continue
        return len(recipient_matches) == 1 and len(message_fields) == 1
    except Exception:
        return False


def click_unique_text(label):
    """Click one exact visible UI Automation control; ambiguity never falls back to coordinates."""
    if _has_sensitive_ocr_label(str(label)):
        raise RuntimeError("Click blocked: the requested control is credential, payment or verification related.")
    _, _, _bounds = _active_window()
    from pywinauto import Desktop
    root = Desktop(backend="uia").get_active()
    wanted = " ".join(str(label).casefold().split())
    matches = []
    for control in root.descendants()[:1500]:
        try:
            info = control.element_info
            name = " ".join(str(info.name or "").casefold().split())
            if (name == wanted and info.control_type in _CLICKABLE_TYPES
                    and control.is_visible() and control.is_enabled()):
                matches.append(control)
        except Exception:
            continue
    if len(matches) != 1:
        if not matches:
            raise RuntimeError("No exact visible clickable control matched that text.")
        raise RuntimeError("More than one control has that text; refusing an ambiguous click.")
    matches[0].click_input()
    return "Clicked the unique visible control labelled: " + str(label)[:120]


def select_ocr_languages(available):
    """Select installed English/Hindi Tesseract packs and report missing packs."""
    installed = {str(item).strip().casefold() for item in available if isinstance(item, str)}
    requested = ["eng", "hin"]
    return ([language for language in requested if language in installed],
            [language for language in requested if language not in installed])


def read_active_window_ocr(pyautogui):
    """Read only the active non-sensitive window using local Tesseract Hindi+English OCR."""
    _, title, (left, top, width, height) = _active_window()
    try:
        import pytesseract
    except ImportError as exc:
        raise RuntimeError("Install the optional pytesseract package and the Windows Tesseract OCR engine with Hindi (hin) and English (eng) language data.") from exc
    try:
        installed = pytesseract.get_languages(config="")
    except Exception as exc:
        raise RuntimeError("Tesseract is not installed or its executable is not on PATH.") from exc
    selected, missing = select_ocr_languages(installed)
    if not selected:
        raise RuntimeError("No supported OCR language data found. Install Tesseract eng and/or hin traineddata.")
    image = pyautogui.screenshot(region=(max(0, left), max(0, top), width, height))
    try:
        raw = pytesseract.image_to_string(image, lang="+".join(selected), config="--psm 6")
    except Exception as exc:
        raise RuntimeError("Installed Tesseract OCR language data could not process this window.") from exc
    safe = redact_ocr_text(raw)
    if not safe.strip():
        raise RuntimeError("No non-sensitive readable text was found in the active window.")
    language_note = "English + Hindi" if not missing else " + ".join(selected) + " only (missing " + ", ".join(missing) + ")"
    return "OCR • " + title[:100] + " • " + language_note + "\n" + safe


def paste_text_preserving_clipboard(text, pyautogui, clipboard, delay_seconds=0.25):
    """Paste approved text while restoring the user's previous clipboard contents."""
    import time
    try:
        previous = clipboard.paste()
    except Exception as exc:
        raise RuntimeError("Clipboard could not be read; refusing to overwrite it.") from exc
    try:
        clipboard.copy(text)
        pyautogui.hotkey("ctrl", "v")
        if delay_seconds > 0:
            time.sleep(min(float(delay_seconds), 1.0))
    finally:
        try:
            clipboard.copy(previous if isinstance(previous, str) else "")
        except Exception as exc:
            raise RuntimeError("Text may have been pasted, but clipboard restoration failed.") from exc
    return "Text pasted; previous clipboard restored."


def capture_active_window_state():
    """Capture a bounded, non-sensitive foreground-window identity for postcondition checks."""
    import time
    try:
        import pygetwindow
        active = pygetwindow.getActiveWindow()
        if not active:
            return None
        title = str(active.title or "").strip()
        if not title or _SENSITIVE_WINDOW.search(title):
            return None
        return {"title": title[:240], "observed_at_epoch_ms": int(time.time() * 1000)}
    except Exception:
        return None


def windows_open_app_postcondition(app_name, before, after):
    """Require a fresh foreground window whose title identifies the requested app."""
    if not isinstance(app_name, str) or not app_name.strip():
        return False
    if not isinstance(before, dict) or not isinstance(after, dict):
        return False
    before_time = before.get("observed_at_epoch_ms")
    after_time = after.get("observed_at_epoch_ms")
    title = after.get("title")
    if (not isinstance(before_time, int) or isinstance(before_time, bool) or
            not isinstance(after_time, int) or isinstance(after_time, bool) or
            after_time <= before_time or not isinstance(title, str) or not title.strip() or
            _SENSITIVE_WINDOW.search(title)):
        return False
    aliases = {
        "edge": ("edge", "microsoft edge"),
        "chrome": ("chrome", "google chrome"),
        "powershell": ("powershell", "windows powershell"),
        "terminal": ("terminal", "windows terminal"),
        "task manager": ("task manager",),
        "notepad": ("notepad",),
        "calculator": ("calculator",),
        "paint": ("paint",),
        "settings": ("settings",),
    }
    wanted = " ".join(app_name.casefold().split())
    candidates = aliases.get(wanted, (wanted,))
    actual_tokens = re.findall(r"[a-z0-9]+", title.casefold())
    for candidate in candidates:
        candidate_tokens = re.findall(r"[a-z0-9]+", candidate.casefold())
        if candidate_tokens and any(
            actual_tokens[index:index + len(candidate_tokens)] == candidate_tokens
            for index in range(len(actual_tokens) - len(candidate_tokens) + 1)
        ):
            return True
    return False


def execute_action(action, pyautogui, clipboard, open_shortcut, monitor_bounds=None,
                   text_clicker=None, ocr_reader=None, akkps_handler=None, focus_guard=None, browser_handler=None, workspace_handler=None):
    kind = action["kind"]
    try:
        # Every remote action that can alter the focused desktop must fail closed
        # when the foreground window is unknown or matches a sensitive title.
        if kind in {"tap", "swipe", "key_press", "scroll", "type", "home", "back"}:
            _active_window()
        width, height = pyautogui.size()
        left, top = 0, 0
        if monitor_bounds:
            left, top, width, height = monitor_bounds
        if kind == "tap":
            pyautogui.click(left + round(action["x"] * (width - 1)), top + round(action["y"] * (height - 1)))
            return True, "Mouse click completed."
        if kind == "swipe":
            x1, y1 = left + round(action["x1"] * (width - 1)), top + round(action["y1"] * (height - 1))
            x2, y2 = left + round(action["x2"] * (width - 1)), top + round(action["y2"] * (height - 1))
            pyautogui.moveTo(x1, y1)
            pyautogui.mouseDown()
            try:
                pyautogui.moveTo(x2, y2, duration=0.35)
            finally:
                pyautogui.mouseUp()
            return True, "Mouse drag completed."
        if kind in {"type", "key_press"}:
            unsafe_focus = focus_guard() if focus_guard else focused_control_is_sensitive()
            if unsafe_focus:
                return False, "Keyboard input blocked: the focused control is sensitive or could not be verified as safe."
        if kind == "type" and action.get("target") and not focused_control_matches_target(action.get("target")):
            return False, "Text entry blocked: the focused edit field does not match the exact planned target."
        if kind == "key_press":
            pyautogui.hotkey(*action["chord"].split("+"))
            return True, "Keyboard shortcut " + action["chord"] + " completed."
        if kind == "type":
            return True, paste_text_preserving_clipboard(action["text"], pyautogui, clipboard)
        if kind == "open_app":
            return (True, "Application shortcut opened.") if open_shortcut(action["appName"]) else (False, "No matching Start Menu shortcut found.")
        if kind in {"open_file", "open_folder", "folder_open"}:
            return True, open_user_path(action["path"], "file" if kind == "open_file" else "folder")
        if kind in {"copy_file", "move_file"}:
            message = copy_or_move_user_file(action["source"], action["destination"], move=(kind == "move_file"))
            return True, message
        if kind == "list_folder":
            entries = list_user_folder(action["folder"])
            return True, ("Folder is empty." if not entries else "\\n".join(entries))[:12000]
        if kind == "find_file":
            matches = find_user_files(action["name"])
            if not matches:
                return True, "No matching file found in approved folders."
            if len(matches) == 1:
                return True, "One candidate found. Review this exact path before copying or moving:\\n" + matches[0][:500]
            return True, ("Multiple matching files found (" + str(len(matches)) + "). Choose one exact path; no file was selected or changed:\\n" + "\\n".join(matches))[:12000]
        if kind in {"workspace_list", "workspace_read", "workspace_create"}:
            if not workspace_handler:
                return False, "Windows workspace is unavailable."
            return True, str(workspace_handler(kind, action))[:12000]
        if kind in {"browser_workspace", "browser_read", "browser_extract", "browser_fill"}:
            if not browser_handler:
                return False, "General browser workspace is unavailable."
            return True, str(browser_handler(action))[:12000]
        if kind == "home":
            pyautogui.hotkey("win", "d")
            return True, "Desktop shown."
        if kind == "back":
            pyautogui.hotkey("alt", "left")
            return True, "Back shortcut sent."
        if kind == "scroll":
            message = scroll_unique_accessibility_area(action["amount"])
            return True, message
        if kind == "click_text":
            label = action["text"]
            message = text_clicker(label) if text_clicker else click_unique_text(label)
            return True, message
        if kind == "ocr":
            message = ocr_reader() if ocr_reader else read_active_window_ocr(pyautogui)
            return True, str(message)[:12000]
        if kind in {"akkps_open", "akkps_runner", "akkps_inspect", "akkps_module"}:
            if not akkps_handler:
                return False, "AKKPS browser operator is unavailable. Install the bundled Playwright runtime."
            return True, str(akkps_handler(kind, action.get("module")))[:12000]
        return False, "Unsupported action."
    except pyautogui.FailSafeException:
        return False, "PyAutoGUI fail-safe triggered; move the pointer away from the top-left corner and re-approve."
    except Exception as exc:
        return False, f"Action failed: {str(exc)[:300]}"
