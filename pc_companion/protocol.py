"""Strict validation for remote actions received by the Windows companion."""
import json
import ipaddress
import math
import re
import time
import urllib.parse
import unicodedata


REMOTE_ACTION_APPROVAL_MAX_SECONDS = 40.0


def remote_action_approval_is_fresh(started_at: float, now: float | None = None) -> bool:
    """Reject a local approval returned after the caller's bounded result wait."""
    current = time.monotonic() if now is None else now
    if (not isinstance(started_at, (int, float)) or isinstance(started_at, bool) or
            not isinstance(current, (int, float)) or isinstance(current, bool) or
            not math.isfinite(float(started_at)) or not math.isfinite(float(current))):
        return False
    elapsed = float(current) - float(started_at)
    return 0.0 <= elapsed <= REMOTE_ACTION_APPROVAL_MAX_SECONDS


_ALLOWED = {"tap", "swipe", "type", "click_text", "open_app", "open_file", "open_folder", "home", "back", "scroll", "key_press", "hardware_status", "set_volume", "set_brightness", "power", "ocr", "akkps_open", "akkps_runner", "akkps_inspect", "akkps_module", "akkps_workflow", "browser_workspace", "find_file", "list_folder", "browser_read", "browser_extract", "browser_fill", "workspace_list", "workspace_read", "workspace_create", "copy_file", "move_file"}
_ALLOWED_CHORDS = {"enter", "escape", "tab", "ctrl+c", "ctrl+f", "ctrl+l", "ctrl+z", "alt+tab", "alt+left", "alt+right", "ctrl+s", "ctrl+a", "ctrl+v", "ctrl+x", "shift+tab"}
_DEVICE_ID = re.compile(r"^[a-f0-9]{24}$")
_SESSION_ID = re.compile(r"^[A-Za-z0-9_-]{16,64}$")
_SECRET_TEXT = re.compile(
    r"(?i)(?:\b(?:password|passcode|otp|one[- ]time (?:password|code|pin)|pin|cvv|cvc|api[ -]?key|access[ -]?token|bearer[ -]?token|private[ -]?key|client[ -]?secret|refresh[ -]?token|security code|verification code|captcha|secret key|recovery phrase|seed phrase|two.factor|2fa|mfa|bank|payment|upi|account|card|wallet)\b|"
    r"पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी|बैंक|बँक|भुगतान|पेमेंट|भरणा|यूपीआई|खाता|खाते|कार्ड|वॉलेट)"
)

_SECRET_COMPACT = {
    "password", "passcode", "onetimepassword", "onetimecode", "otp",
    "verificationcode", "securitycode", "apikey", "accesstoken", "bearertoken",
    "privatekey", "clientsecret", "refreshtoken", "secretkey", "recoveryphrase",
    "seedphrase", "twofactor", "2fa", "mfa", "recoverycode", "captcha",
    "cvv", "cvc", "upipin", "bankpin", "bank", "payment", "upi", "account",
    "card", "wallet", "pin"
}


def _contains_secret_text(value):
    visible = "".join(
        char for char in unicodedata.normalize("NFKC", value)
        if unicodedata.category(char) != "Cf"
    )
    if _SECRET_TEXT.search(visible):
        return True
    tokens = re.findall(r"[a-z]+|[0-9]+", visible.casefold())
    if any(
        "".join(tokens[index:index + count]) in _SECRET_COMPACT
        for index in range(len(tokens))
        for count in range(1, 13)
    ):
        return True
    compact_hindi = re.sub(r"[^\u0900-\u097F]", "", visible)
    return bool(re.search(r"(?:पासवर्ड|पासकोड|ओटीपी|यूपीआईपिन|बैंकपिन|पिन|कैप्चा|सत्यापनकोड|सुरक्षाकोड|गुप्तकुंजी|रिकवरीकोड)", compact_hindi))



def valid_pairing_ids(session_id, device_id):
    """Validate the opaque identifiers accepted by the relay before making requests."""
    return isinstance(session_id, str) and _SESSION_ID.fullmatch(session_id) is not None and \
        isinstance(device_id, str) and _DEVICE_ID.fullmatch(device_id) is not None


def claim_remote_action_id(seen_actions, peer_id, action_id, now, ttl_seconds=600, max_entries=4096):
    """Claim an action ID without evicting any still-live replay receipt."""
    if not isinstance(seen_actions, dict) or not isinstance(peer_id, str) or re.fullmatch(r"[A-Za-z0-9_-]{1,80}", peer_id) is None:
        return False
    if not isinstance(action_id, str) or re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) is None:
        return False
    if not _number(now) or not _number(ttl_seconds) or ttl_seconds <= 0 or not isinstance(max_entries, int) or isinstance(max_entries, bool) or max_entries < 1:
        return False
    now = float(now)
    for key, seen_at in list(seen_actions.items()):
        if not _number(seen_at) or now - float(seen_at) > ttl_seconds:
            seen_actions.pop(key, None)
    key = (peer_id, action_id)
    if key in seen_actions or len(seen_actions) >= max_entries:
        return False
    seen_actions[key] = now
    return True


def claim_remote_action_id_for_key_epoch(seen_actions, peer_id, fingerprint, action_id, max_entries=4096):
    """Claim an action ID for the full lifetime of a mutually verified E2E key epoch."""
    fingerprint_pattern = r"(?:[A-F0-9]{4}-){7}[A-F0-9]{4}"
    if (not isinstance(seen_actions, dict) or
            not isinstance(peer_id, str) or re.fullmatch(r"[A-Za-z0-9_-]{1,80}", peer_id) is None or
            not isinstance(fingerprint, str) or re.fullmatch(fingerprint_pattern, fingerprint) is None or
            not isinstance(action_id, str) or re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) is None or
            not isinstance(max_entries, int) or isinstance(max_entries, bool) or not 1 <= max_entries <= 8192):
        return False
    # A new verified fingerprint is a new cryptographic epoch. Only then may the
    # previous receipts for that peer be discarded; same-epoch receipts never expire.
    for key in list(seen_actions):
        if isinstance(key, tuple) and len(key) == 3 and key[0] == peer_id and key[1] != fingerprint:
            seen_actions.pop(key, None)
    key = (peer_id, fingerprint, action_id)
    if key in seen_actions or len(seen_actions) >= max_entries:
        return False
    seen_actions[key] = True
    return True

def _number(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(float(value))


def _normalized(value):
    return _number(value) and 0.0 <= float(value) <= 1.0


def validate_remote_action(action):
    if not isinstance(action, dict):
        return None
    kind = action.get("kind")
    if not isinstance(kind, str) or kind not in _ALLOWED:
        return None
    # Reject unknown fields rather than silently accepting client-supplied scripts,
    # commands, paths or future protocol fields that this version does not understand.
    allowed_fields = {
        "tap": {"kind", "x", "y"},
        "swipe": {"kind", "x1", "y1", "x2", "y2", "expectedVisibleText"},
        "type": {"kind", "text", "target"},
        "click_text": {"kind", "text", "expectedVisibleText", "requiredContextText", "expectedMessageText", "explicitlyAuthorizedByUser"},
        "open_app": {"kind", "appName"},
        "open_file": {"kind", "path"},
        "find_file": {"kind", "name"},
        "copy_file": {"kind", "source", "destination"},
        "move_file": {"kind", "source", "destination"},
        "list_folder": {"kind", "folder"},
        "open_folder": {"kind", "path"},
        "home": {"kind", "expectedVisibleText"},
        "back": {"kind", "expectedVisibleText"},
        "scroll": {"kind", "amount", "expectedVisibleText"},
        "key_press": {"kind", "chord"},
        "hardware_status": {"kind"},
        "set_volume": {"kind", "percent"},
        "set_brightness": {"kind", "percent"},
        "power": {"kind", "operation"},
        "ocr": {"kind"},
        "akkps_open": {"kind"},
        "akkps_runner": {"kind"},
        "akkps_inspect": {"kind"},
        "akkps_module": {"kind", "module"},
        "akkps_workflow": {"kind", "operation", "section", "button", "values", "field", "query", "option", "tool", "record_id"},
        "browser_workspace": {"kind", "url"},
        "browser_read": {"kind"},
        "browser_extract": {"kind", "topics"},
        "browser_fill": {"kind", "label", "value"},
        "workspace_list": {"kind", "path"},
        "workspace_read": {"kind", "path"},
        "workspace_create": {"kind", "path", "content"},
    }
    if set(action) - allowed_fields[kind]:
        return None
    clean = {"kind": kind}
    if kind == "tap":
        if not _normalized(action.get("x")) or not _normalized(action.get("y")):
            return None
        clean.update(x=float(action["x"]), y=float(action["y"]))
    elif kind == "swipe":
        keys = ("x1", "y1", "x2", "y2")
        if not all(_normalized(action.get(key)) for key in keys):
            return None
        expected = action.get("expectedVisibleText", "")
        if not isinstance(expected, str) or len(expected) > 120 or (expected and _contains_secret_text(expected)):
            return None
        clean.update({key: float(action[key]) for key in keys})
        if expected.strip():
            clean["expectedVisibleText"] = expected.strip()
    elif kind == "type":
        text, target = action.get("text"), action.get("target")
        if not isinstance(text, str) or not text.strip() or len(text) > 2000 or _contains_secret_text(text):
            return None
        if not isinstance(target, str) or not target.strip() or len(target.strip()) > 120 or _contains_secret_text(target):
            return None
        clean.update(text=text, target=target.strip())
    elif kind == "click_text":
        text = action.get("text")
        expected = action.get("expectedVisibleText", "")
        if not isinstance(text, str) or not text.strip() or len(text) > 120 or _contains_secret_text(text):
            return None
        if not isinstance(expected, str) or len(expected) > 120 or (expected and _contains_secret_text(expected)):
            return None
        clean["text"] = text.strip()
        if expected:
            clean["expectedVisibleText"] = expected.strip()
        recipient = action.get("requiredContextText", "")
        message = action.get("expectedMessageText", "")
        explicitly_authorized = action.get("explicitlyAuthorizedByUser", False)
        if (not isinstance(recipient, str) or len(recipient) > 160 or (recipient and _contains_secret_text(recipient)) or
                not isinstance(message, str) or len(message) > 2000 or (message and _contains_secret_text(message)) or
                not isinstance(explicitly_authorized, bool)):
            return None
        if recipient.strip():
            clean["requiredContextText"] = recipient.strip()
        if message:
            clean["expectedMessageText"] = message
        if "explicitlyAuthorizedByUser" in action:
            clean["explicitlyAuthorizedByUser"] = explicitly_authorized
    elif kind == "open_app":
        name = action.get("appName")
        if not isinstance(name, str) or not name.strip() or len(name) > 80:
            return None
        if any(ch in name for ch in ("\\", "/", ":", "\x00")) or ".." in name:
            return None
        clean["appName"] = name.strip()
    elif kind == "find_file":
        name = action.get("name")
        if not isinstance(name, str) or not name.strip() or len(name) > 120 or _contains_secret_text(name):
            return None
        if any(ord(ch) < 32 for ch in name) or any(ch in name for ch in ("/", "\\", ":", "*", "?", '"', "<", ">", "|")):
            return None
        clean["name"] = name.strip()
    elif kind in {"copy_file", "move_file"}:
        def valid_scoped_path(value):
            if not isinstance(value, str) or not value.strip() or len(value) > 260:
                return False
            normalized = value.strip().replace("\\", "/")
            parts = normalized.split("/")
            return (len(parts) >= 2 and parts[0].casefold() in {"documents", "downloads", "desktop"}
                    and all(part and part not in {".", ".."} and ":" not in part
                            and not any(ord(ch) < 32 for ch in part) for part in parts))
        source, destination = action.get("source"), action.get("destination")
        if not valid_scoped_path(source) or not valid_scoped_path(destination):
            return None
        if source == destination:
            return None
        def canonical_scoped_path(value):
            normalized = value.strip().replace("\\", "/")
            parts = normalized.split("/")
            roots = {"documents": "Documents", "downloads": "Downloads", "desktop": "Desktop"}
            return "/".join([roots[parts[0].casefold()]] + parts[1:])
        clean.update(source=canonical_scoped_path(source), destination=canonical_scoped_path(destination))
    elif kind == "list_folder":
        folder = action.get("folder")
        if folder not in {"Documents", "Downloads", "Desktop"}:
            return None
        clean["folder"] = folder
    elif kind in {"open_file", "open_folder"}:
        path = action.get("path")
        if not isinstance(path, str) or not path.strip() or len(path) > 260:
            return None
        path = path.strip()
        if path.startswith("/") or re.match(r"^[A-Za-z]:", path) or not re.fullmatch(r"[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*", path):
            return None
        if any(part in {".", ".."} for part in path.split("/")):
            return None
        clean["path"] = path
    elif kind == "browser_read":
        clean["kind"] = kind
    elif kind == "browser_fill":
        label, value = action.get("label"), action.get("value")
        if (not isinstance(label, str) or not label.strip() or len(label.strip()) > 100 or
                _contains_secret_text(label) or
                re.search(r"(?i)(password|passcode|otp|code|secret|token|authorization|payment|card|cvv|pin|captcha|security|verification|bank|पासवर्ड|ओटीपी|कैप्चा|भुगतान|पिन|सत्यापन|गुप्त)", label)):
            return None
        if (not isinstance(value, str) or not value.strip() or len(value) > 2000 or
                _contains_secret_text(value)):
            return None
        clean.update(label=label.strip(), value=value)
    elif kind == "browser_extract":
        topics = action.get("topics")
        allowed_topics = {"price", "date", "contact", "links", "headings", "summary"}
        if (not isinstance(topics, list) or not 1 <= len(topics) <= 5 or
                any(not isinstance(topic, str) or topic not in allowed_topics for topic in topics) or
                len(set(topics)) != len(topics)):
            return None
        clean["topics"] = list(topics)
    elif kind in {"workspace_list", "workspace_read", "workspace_create"}:
        path = action.get("path", "")
        if not isinstance(path, str) or not path.strip() or len(path) > 260:
            return None
        normalized = path.strip().replace("\\", "/")
        if normalized.startswith("/") or re.match(r"^[A-Za-z]:", normalized):
            return None
        parts = normalized.split("/")
        if any(part in {"", ".", ".."} or ":" in part for part in parts):
            return None
        if parts[0].casefold() not in {"documents", "downloads", "desktop"}:
            return None
        clean["path"] = normalized
        if kind == "workspace_create":
            content = action.get("content")
            if not isinstance(content, str) or len(content.encode("utf-8")) > 3_000 or _contains_secret_text(content):
                return None
            clean["content"] = content
    elif kind == "browser_workspace":
        url = action.get("url", "https://github.com")
        if not isinstance(url, str) or len(url) > 1500:
            return None
        # Reject ambiguous URL spellings before parsing: browsers may repair
        # backslashes/control characters differently from urllib.parse.
        if any(char.isspace() or ord(char) < 0x20 or ord(char) == 0x7f for char in url) or "\\\\" in url:
            return None
        try:
            parsed = urllib.parse.urlsplit(url)
            port = parsed.port
        except ValueError:
            return None
        if (parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password or
                port not in (None, 443) or parsed.netloc.endswith(":")):
            return None
        # DNS treats a final root dot as equivalent to the undotted hostname.
        # Normalize before local-host suffix checks to prevent localhost./printer.local. bypasses.
        host = parsed.hostname.casefold().rstrip(".")
        # Browsers normalize shortened, integer, hexadecimal and octal IPv4
        # host forms; reject them before the browser can reinterpret them as loopback.
        numeric_address_host = re.fullmatch(
            r"(?i)(?:0x[0-9a-f]+|[0-9]+)(?:\.(?:0x[0-9a-f]+|[0-9]+))*", host
        ) is not None
        if (not host or host == "localhost" or host.endswith(".localhost") or
                host.endswith((".local", ".internal")) or numeric_address_host):
            return None
        try:
            address = ipaddress.ip_address(host)
        except ValueError:
            address = None
        if address is not None and not address.is_global:
            return None
        sensitive_query_keys = {
            "token", "access_token", "refresh_token", "id_token", "api_key", "apikey",
            "client_secret", "secret", "password", "passcode", "otp", "code", "auth",
            "authorization", "session", "sessionid", "signature", "sig"
        }
        if any(key.casefold() in sensitive_query_keys
               for key, _value in urllib.parse.parse_qsl(parsed.query, keep_blank_values=True) +
               urllib.parse.parse_qsl(parsed.fragment, keep_blank_values=True)):
            return None
        if _contains_secret_text(parsed.query) or _contains_secret_text(parsed.fragment):
            return None
        clean["url"] = url
    elif kind == "key_press":
        chord = action.get("chord")
        if not isinstance(chord, str) or chord.lower() not in _ALLOWED_CHORDS:
            return None
        clean["chord"] = chord.lower()
    elif kind in {"set_volume", "set_brightness"}:
        percent = action.get("percent")
        if not isinstance(percent, int) or isinstance(percent, bool) or not 0 <= percent <= 100:
            return None
        clean["percent"] = percent
    elif kind == "power":
        operation = action.get("operation")
        if operation not in {"shutdown", "restart", "sleep"}:
            return None
        clean["operation"] = operation
    elif kind in {"hardware_status", "ocr", "akkps_open", "akkps_runner", "akkps_inspect"}:
        pass
    elif kind == "akkps_module":
        module = action.get("module")
        if module not in {"farmers", "plots", "awd reports", "profile", "data sync"}:
            return None
        clean["module"] = module
    elif kind == "akkps_workflow":
        operation = action.get("operation")
        if not isinstance(operation, str):
            return None
        operations = {
            "inspect_map", "verify_map_layers", "add_awd_row", "fill_awd_row",
            "autocomplete", "activate_map_tool", "attach_document", "upload_document",
            "attach_boundary_kml", "upload_boundary_kml", "reopen_plot_after_boundary_upload"
        }
        if operation not in operations:
            return None
        operation_fields = {
            "inspect_map": {"kind", "operation"},
            "verify_map_layers": {"kind", "operation"},
            "add_awd_row": {"kind", "operation", "section", "button"},
            "fill_awd_row": {"kind", "operation", "values"},
            "autocomplete": {"kind", "operation", "field", "query", "option"},
            "activate_map_tool": {"kind", "operation", "tool", "button"},
            "attach_document": {"kind", "operation", "field"},
            "upload_document": {"kind", "operation", "button"},
            "attach_boundary_kml": {"kind", "operation", "field"},
            "upload_boundary_kml": {"kind", "operation", "button"},
            "reopen_plot_after_boundary_upload": {"kind", "operation", "record_id"}
        }
        if set(action) - operation_fields[operation]:
            return None
        clean["operation"] = operation
        def safe_label(key, limit=100):
            value = action.get(key)
            if not isinstance(value, str) or not value.strip() or len(value.strip()) > limit or _contains_secret_text(value):
                return None
            return value.strip()
        if operation == "add_awd_row":
            section, button = safe_label("section"), safe_label("button", 80)
            if (not section or not button or
                    not re.search(r"(add|row|जोड़|पंक्ति)", button, re.I) or
                    re.search(r"(submit|delete|remove|clear|cancel|reset|जमा|सबमिट|हटाएं|मिटाएं)", button, re.I)):
                return None
            clean.update(section=section, button=button)
        elif operation == "fill_awd_row":
            values = action.get("values")
            if not isinstance(values, dict) or not 1 <= len(values) <= 30:
                return None
            normalized = {}
            for label, value in values.items():
                if (not isinstance(label, str) or not label.strip() or len(label.strip()) > 100 or
                        _contains_secret_text(label) or not isinstance(value, str) or
                        not value.strip() or len(value) > 2000 or _contains_secret_text(value)):
                    return None
                normalized_label = label.strip()
                if normalized_label in normalized:
                    return None
                normalized[normalized_label] = value
            clean["values"] = normalized
        elif operation == "autocomplete":
            field, query, option = safe_label("field"), safe_label("query", 160), safe_label("option", 160)
            if not field or not query or len(query) < 2 or not option:
                return None
            clean.update(field=field, query=query, option=option)
        elif operation == "activate_map_tool":
            tool, button = action.get("tool"), safe_label("button")
            if (not isinstance(tool, str) or tool not in {"draw", "edit"} or not button or
                    re.search(r"(save|upload|submit|delete|remove|clear|cancel|reset|जमा|सबमिट|हटाएं|मिटाएं|साफ)", button, re.I) or
                    not re.search(r"(draw|polygon|edit|vertex|boundary|geometry|point|बहुभुज|सीमा|बिंदु|रेखा|नक्शा|मानचित्र|संपादित)", button, re.I)):
                return None
            clean.update(tool=tool, button=button)
        elif operation in {"attach_document", "attach_boundary_kml"}:
            field = safe_label("field")
            if not field:
                return None
            clean["field"] = field
        elif operation in {"upload_document", "upload_boundary_kml"}:
            button = safe_label("button")
            if not button:
                return None
            if operation == "upload_document" and (
                    not re.search(r"(upload|attach|अपलोड|संलग्न)", button, re.I) or
                    re.search(r"(submit|delete|remove|clear|जमा|सबमिट|हटाएं)", button, re.I)):
                return None
            if operation == "upload_boundary_kml" and (
                    not re.search(r"(boundary|kml|upload|save|सीमा|अपलोड)", button, re.I) or
                    re.search(r"(submit|delete|remove|clear|जमा|सबमिट|हटाएं)", button, re.I)):
                return None
            clean["button"] = button
        elif operation == "reopen_plot_after_boundary_upload":
            record_id = action.get("record_id")
            if not isinstance(record_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,120}", record_id.strip()):
                return None
            clean["record_id"] = record_id.strip()
        if len(json.dumps(clean, ensure_ascii=False, separators=(",", ":"))) > 8000:
            return None
    elif kind == "scroll":
        amount = action.get("amount", 5)
        expected = action.get("expectedVisibleText", "")
        if not isinstance(amount, int) or isinstance(amount, bool) or not -20 <= amount <= 20 or amount == 0:
            return None
        if not isinstance(expected, str) or len(expected) > 120 or (expected and _contains_secret_text(expected)):
            return None
        clean["amount"] = amount
        if expected.strip():
            clean["expectedVisibleText"] = expected.strip()
    elif kind in {"back", "home"}:
        expected = action.get("expectedVisibleText", "")
        if not isinstance(expected, str) or len(expected) > 120 or (expected and _contains_secret_text(expected)):
            return None
        if expected.strip():
            clean["expectedVisibleText"] = expected.strip()
    return clean


def validate_remote_action_envelope(payload, action_kind):
    """Accept the Android protocol's direct action object or legacy wrapped envelope."""
    if not isinstance(payload, dict):
        return None
    candidate = payload.get("action", payload)
    action = validate_remote_action(candidate)
    if not action or action.get("kind") != action_kind:
        return None
    return action


def valid_remote_action_evidence(evidence, action_id, action_kind):
    """Validate the v1 target-application evidence envelope before it is sent to Android."""
    if not isinstance(evidence, dict):
        return False
    expected_fields = {
        "contract_version", "action_id", "action_kind", "target_application",
        "target_window", "source", "kind", "observed_at_epoch_ms",
        "before_fingerprint", "after_fingerprint", "state_summary",
        "record_id", "parent_record_id",
    }
    if set(evidence) != expected_fields:
        return False
    if not isinstance(action_id, str) or re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) is None:
        return False
    if type(evidence.get("contract_version")) is not int or evidence["contract_version"] != 1:
        return False
    if evidence.get("action_id") != action_id:
        return False
    if evidence.get("action_kind") != action_kind or not isinstance(action_kind, str) or not 1 <= len(action_kind) <= 32:
        return False
    target = evidence.get("target_application")
    window = evidence.get("target_window")
    source = evidence.get("source")
    kind = evidence.get("kind")

    def safe_contract_text(value, maximum, allow_blank=False):
        if not isinstance(value, str):
            return False
        units = len(value.encode("utf-16-le", errors="surrogatepass")) // 2
        return (
            units <= maximum and (allow_blank or bool(value.strip())) and
            not any(unicodedata.category(char) in {"Cc", "Cf"} for char in value)
        )

    if not isinstance(target, str) or not safe_contract_text(target.strip(), 200):
        return False
    if any(char.isspace() for char in target.strip()):
        return False
    if not isinstance(window, str) or not safe_contract_text(window.strip(), 240):
        return False
    if source != "windows_browser_dom":
        return False
    target = target.strip()
    try:
        parsed_target = urllib.parse.urlparse(target)
        host = parsed_target.hostname
        path_segments = parsed_target.path.split("/")[1:]
        if (parsed_target.scheme.lower() != "https" or host not in {"akkps.ngo", "www.akkps.ngo"} or
                parsed_target.port not in (None, 443) or parsed_target.username or parsed_target.password or
                parsed_target.netloc.lower() not in {host, f"{host}:443"} or
                parsed_target.query or parsed_target.fragment or "?" in target or "#" in target or
                "%" in parsed_target.path or "\\" in parsed_target.path or
                not path_segments or path_segments[0] != "runner" or
                any(not segment or segment in {".", ".."} for segment in path_segments[1:])):
            return False
    except ValueError:
        return False
    if not isinstance(kind, str) or kind not in {
        "VISIBLE_STATE_CHANGED", "MESSAGE_VISIBLE_IN_TARGET", "SENT_ITEM_VISIBLE",
        "FORM_SUBMISSION_CONFIRMED", "RECORD_ID_CONFIRMED", "UPLOAD_RESPONSE_CONFIRMED",
        "POST_RELOAD_STATE_CONFIRMED"
    }:
        return False
    observed = evidence.get("observed_at_epoch_ms")
    if not isinstance(observed, int) or isinstance(observed, bool) or observed <= 0:
        return False
    now_ms = int(time.time() * 1000)
    # Match Android's freshness window; authenticated but old evidence is still replayable.
    if observed < now_ms - 10 * 60 * 1000 or observed > now_ms + 2 * 60 * 1000:
        return False
    before = evidence.get("before_fingerprint")
    after = evidence.get("after_fingerprint")
    if not isinstance(before, str) or re.fullmatch(r"[a-fA-F0-9]{64}", before) is None:
        return False
    if not isinstance(after, str) or re.fullmatch(r"[a-fA-F0-9]{64}", after) is None:
        return False
    if before == after and kind != "POST_RELOAD_STATE_CONFIRMED":
        return False
    summary = evidence.get("state_summary")
    if not safe_contract_text(summary, 1000):
        return False
    for field in ("record_id", "parent_record_id"):
        value = evidence.get(field, "")
        if not safe_contract_text(value, 160, allow_blank=True):
            return False
    return True


def remote_action_requires_local_approval(action, requested_confirmation=False):
    """Enforce PC-local approval for high-impact actions even if a client omits the flag.

    A dictated one-to-one Send can avoid a second prompt only when the authenticated
    Android planner supplies an exact recipient, exact message, and explicit intent.
    The Windows UIA verifier still rechecks the unique recipient before dispatch.
    """
    if requested_confirmation is True:
        return True
    if not isinstance(action, dict):
        return True
    kind = action.get("kind")
    if kind in {
        "power", "copy_file", "move_file", "workspace_create",
        "akkps_workflow", "set_brightness",
    }:
        return True
    if kind != "click_text":
        return False
    label = str(action.get("text", "")).strip().casefold()
    high_impact = {
        "delete", "remove", "pay", "pay now", "transfer", "purchase", "buy",
        "send money", "send payment", "money transfer", "पैसे भेजें", "पैसे भेजो", "राशि भेजें",
        "publish", "post", "share", "forward", "follow", "unfollow",
        "comment", "like", "submit", "confirm", "भुगतान", "हटाएं",
        "हटाओ", "मिटाओ", "लाइक", "शेयर", "फॉलो", "कमेंट", "टिप्पणी",
        "खरीदें", "खरीदो", "पोस्ट करें", "प्रकाशित करें", "ट्रांसफर",
    }
    is_send_label = bool(re.fullmatch(
        r"(?iu)(?:send(?:\s+(?:the\s+)?message)?(?:\s+now)?|"
        r"send\s+to\s+.+|भेज(?:ें|ो|िए|ना| दो| दीजिए| देना)?|सेंड(?:\s+मैसेज)?)",
        label,
    ))
    if any(term in label for term in high_impact):
        return True
    if is_send_label:
        recipient = str(action.get("requiredContextText", "")).strip()
        message = str(action.get("expectedMessageText", "")).strip()
        expected = str(action.get("expectedVisibleText", "")).strip()
        explicitly_authorized = action.get("explicitlyAuthorizedByUser") is True
        multi_recipient = bool(re.search(
            r"(?i)(?:\b(?:all|everyone|group|broadcast|team|and|or)\b|"
            r"सभी|सबको|ग्रुप|समूह|सर्व|और|आणि|[,/&;+])",
            recipient,
        ))
        return not (
            explicitly_authorized and recipient and len(recipient) <= 160
            and message and expected == message and len(message) <= 2000
            and not multi_recipient
        )
    return label in high_impact


def remote_action_requires_uncertain_recovery(action_kind, operation):
    """Operations whose outcome may be ambiguous after dispatch and must never auto-retry."""
    return (
        action_kind == "akkps_workflow" and operation in {
            "upload_document", "upload_boundary_kml", "reopen_plot_after_boundary_upload",
            "fill_awd_row", "autocomplete", "add_awd_row", "activate_map_tool"
        }
    )


def remote_action_result_kind_matches(payload, action_kind):
    """Require the decrypted result payload to bind the same kind as its relay envelope."""
    return (
        isinstance(payload, dict)
        and isinstance(action_kind, str)
        and 1 <= len(action_kind) <= 32
        and payload.get("action_kind") == action_kind
    )


def valid_phone_remote_action_result(payload, action_kind, command_id=None):
    """Validate legacy or shared-v1 Android results and bind v1 to its request ID."""
    if not isinstance(payload, dict):
        return False
    legacy_fields = {"ok", "result", "action_kind"}
    shared_fields = legacy_fields | {
        "protocolVersion", "commandId", "outcome", "reason", "evidence"
    }
    if set(payload) not in (legacy_fields, shared_fields):
        return False
    if (type(payload.get("ok")) is not bool
            or not isinstance(payload.get("result"), str)
            or not 1 <= len(payload["result"]) <= 14000
            or not remote_action_result_kind_matches(payload, action_kind)):
        return False
    if set(payload) == legacy_fields:
        # The live paired-device consumer always supplies command_id; do not
        # permit a downgrade from the authenticated shared-v1 response contract.
        return command_id is None
    if (type(payload.get("protocolVersion")) is not int
            or payload["protocolVersion"] != 1
            or not isinstance(payload.get("commandId"), str)
            or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", payload["commandId"])
            or (command_id is not None and payload["commandId"] != command_id)
            or not isinstance(payload.get("outcome"), str)
            or payload["outcome"] not in {
                "ACCEPTED", "EXECUTED_UNVERIFIED", "VERIFIED", "REJECTED", "UNKNOWN"
            }
            or not isinstance(payload.get("reason"), str)
            or len(payload["reason"]) > 256):
        return False
    evidence = payload.get("evidence")
    if not isinstance(evidence, list) or len(evidence) > 64:
        return False
    evidence_fields = {
        "source", "observedAtEpochMs", "packageOrOrigin", "postcondition", "matched"
    }
    for item in evidence:
        if (not isinstance(item, dict) or set(item) != evidence_fields
                or not isinstance(item.get("source"), str) or not 1 <= len(item["source"]) <= 80
                or type(item.get("observedAtEpochMs")) is not int or item["observedAtEpochMs"] <= 0
                or not isinstance(item.get("packageOrOrigin"), str)
                or not 1 <= len(item["packageOrOrigin"]) <= 512
                or not isinstance(item.get("postcondition"), str)
                or not 1 <= len(item["postcondition"]) <= 256
                or type(item.get("matched")) is not bool):
            return False
    # A phone response can advance only as a clearly marked unverified dispatch
    # or as independently evidenced verification. Other protocol states are not
    # actionable results for this request/response path.
    if payload["outcome"] not in {"EXECUTED_UNVERIFIED", "VERIFIED"}:
        return False
    if (payload["outcome"] == "EXECUTED_UNVERIFIED" and
            not payload["result"].startswith("EXECUTED_UNVERIFIED:")):
        return False
    if payload["ok"] != (payload["outcome"] == "VERIFIED"):
        return False
    if payload["outcome"] == "VERIFIED" and (
            not evidence or not all(item["matched"] for item in evidence)):
        return False
    return True



def normalize_remote_action_result(action_id, action_kind, payload):
    """Emit one strict shared-v1 result shape for every Windows result path."""
    if (not isinstance(action_id, str) or
            not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) or
            not isinstance(action_kind, str) or not 1 <= len(action_kind) <= 32):
        raise ValueError("invalid_remote_result_correlation")
    raw = payload if isinstance(payload, dict) else {}
    if "action_kind" in raw and raw.get("action_kind") != action_kind:
        raise ValueError("remote_result_action_kind_mismatch")
    result_text = raw.get("result")
    if not isinstance(result_text, str) or not result_text.strip():
        result_text = raw.get("reason")
    if not isinstance(result_text, str) or not result_text.strip():
        result_text = "Remote action did not complete successfully."
    result_text = result_text[:14000]

    response = None
    try:
        try:
            from .universal_command_protocol import CommandResponse
        except ImportError:  # Running the companion modules as local scripts.
            from universal_command_protocol import CommandResponse
        response = CommandResponse.from_wire({
            "protocolVersion": raw.get("protocolVersion"),
            "commandId": raw.get("commandId"),
            "outcome": raw.get("outcome"),
            "reason": raw.get("reason"),
            "evidence": raw.get("evidence"),
        })
        if response is None or response.commandId != action_id:
            response = None
    except (ImportError, TypeError, ValueError):
        response = None

    if response is not None:
        outcome = response.outcome
        evidence = [item.__dict__.copy() for item in response.evidence]
        if outcome == "VERIFIED" and not response.may_report_success():
            outcome = "EXECUTED_UNVERIFIED"
        reason = response.reason
    else:
        raw_outcome = raw.get("outcome")
        if isinstance(raw_outcome, str) and raw_outcome in {"uncertain", "UNKNOWN"}:
            outcome = "UNKNOWN"
        elif raw.get("ok") is True:
            outcome = "EXECUTED_UNVERIFIED"
        else:
            outcome = "REJECTED"
        evidence = []
        reason_value = raw.get("reason")
        reason = reason_value if isinstance(reason_value, str) else result_text
    normalized = {
        "protocolVersion": 1,
        "commandId": action_id,
        "outcome": outcome,
        "reason": reason[:256],
        "evidence": evidence,
        "ok": outcome == "VERIFIED",
        "result": result_text,
        "action_kind": action_kind,
    }
    for key in ("operation", "targetEvidence", "automatic_retry", "record_submitted"):
        if key in raw and isinstance(raw[key], (str, bool, dict, list)):
            normalized[key] = raw[key]
    # AKKPS uses its own action-bound target evidence object; keep it separate
    # from the shared-v1 evidence array rather than corrupting that schema.
    if "targetEvidence" not in normalized and isinstance(raw.get("evidence"), dict):
        normalized["targetEvidence"] = raw["evidence"]
    return normalized


def remote_workflow_result_matches(plan_state, peer_id, action_kind, result, command_id=None):
    """Bind an authenticated phone result to its exact peer, action ID, and workflow step."""
    if not isinstance(plan_state, dict) or plan_state.get("peer_id") != peer_id:
        return False
    if command_id is not None and plan_state.get("in_flight_action_id") != command_id:
        return False
    actions = plan_state.get("actions")
    index = plan_state.get("next_index")
    if (not isinstance(actions, list) or type(index) is not int or
            not 0 <= index < len(actions) or not isinstance(actions[index], dict)):
        return False
    expected_kind = actions[index].get("kind")
    return (
        isinstance(expected_kind, str)
        and expected_kind == action_kind
        and isinstance(result, dict)
        and result.get("action_kind") == expected_kind
        and (command_id is None or result.get("commandId") == command_id)
    )


def remote_action_approval_summary(peer_id, action):
    """Build the exact bounded action summary shown before local PC approval."""
    if not isinstance(peer_id, str) or not peer_id.strip() or len(peer_id) > 80:
        return None
    clean = validate_remote_action(action)
    if clean is None:
        return None
    return (
        f"Paired device: {peer_id.strip()}\\n"
        "Exact requested action (review before approving):\\n"
        + json.dumps(clean, ensure_ascii=False, sort_keys=True)
    )
