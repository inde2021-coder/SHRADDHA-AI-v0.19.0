"""Strict validation for remote actions received by the Windows companion."""
import json
import math
import re
import time
import urllib.parse
import unicodedata

_ALLOWED = {"tap", "swipe", "type", "click_text", "open_app", "open_file", "open_folder", "home", "back", "scroll", "key_press", "hardware_status", "set_volume", "set_brightness", "power", "ocr", "akkps_open", "akkps_runner", "akkps_inspect", "akkps_module", "akkps_workflow", "office_workflow", "office_workflow_resume", "office_workflow_recoveries", "website_operator", "browser_workflow"}
_ALLOWED_CHORDS = {"enter", "escape", "tab", "ctrl+c", "ctrl+f", "ctrl+z", "alt+tab", "alt+left", "alt+right", "ctrl+s", "ctrl+a", "ctrl+v", "ctrl+x", "shift+tab"}
_DEVICE_ID = re.compile(r"^[a-f0-9]{24}$")
_SESSION_ID = re.compile(r"^[A-Za-z0-9_-]{16,64}$")
_SECRET_TEXT = re.compile(r"(?i)(?:\b(?:password|passcode|otp|one[- ]time (?:password|code|pin)|pin|cvv|cvc|security code|verification code|captcha|secret key|recovery phrase)\b|पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी)")

_SECRET_COMPACT = re.compile(
    r"(?i)(?:password|passcode|onetimepassword|onetimecode|otp|"
    r"verificationcode|securitycode|secretkey|recoveryphrase|"
    r"recoverycode|captcha|cvv|cvc|upipin|bankpin)"
)


def _contains_secret_text(value):
    visible = "".join(
        char for char in unicodedata.normalize("NFKC", value)
        if unicodedata.category(char) != "Cf"
    )
    if _SECRET_TEXT.search(visible):
        return True
    compact = re.sub(r"[^a-z0-9]+", "", visible.casefold())
    if _SECRET_COMPACT.search(compact):
        return True
    tokens = re.findall(r"[a-z]+|[0-9]+", visible.casefold())
    return any(
        "".join(tokens[index:index + count]) in {"pin", "upipin", "bankpin"}
        for index in range(len(tokens))
        for count in (1, 2, 3, 4)
    )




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
        "swipe": {"kind", "x1", "y1", "x2", "y2"},
        "type": {"kind", "text"},
        "click_text": {"kind", "text"},
        "open_app": {"kind", "appName"},
        "open_file": {"kind", "path"},
        "open_folder": {"kind", "path"},
        "home": {"kind"},
        "back": {"kind"},
        "scroll": {"kind", "amount"},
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
        "office_workflow": {"kind", "plan_json"},
        "office_workflow_resume": {"kind", "recovery_id"},
        "office_workflow_recoveries": {"kind"},
        "website_operator": {"kind", "request_json"},
        "browser_workflow": {"kind", "request_json"},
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
        clean.update({key: float(action[key]) for key in keys})
    elif kind in {"type", "click_text"}:
        text = action.get("text")
        limit = 2000 if kind == "type" else 120
        if not isinstance(text, str) or not text.strip() or len(text) > limit:
            return None
        if kind == "type" and _contains_secret_text(text):
            return None
        clean["text"] = text
    elif kind == "open_app":
        name = action.get("appName")
        if not isinstance(name, str) or not name.strip() or len(name) > 80:
            return None
        if any(ch in name for ch in ("\\", "/", ":", "\x00")) or ".." in name:
            return None
        clean["appName"] = name.strip()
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
    elif kind == "office_workflow":
        raw_plan = action.get("plan_json")
        if not isinstance(raw_plan, str) or not 2 <= len(raw_plan) <= 48000 or _contains_secret_text(raw_plan):
            return None
        try:
            plan = json.loads(raw_plan)
        except (TypeError, json.JSONDecodeError):
            return None
        if not isinstance(plan, list) or not 1 <= len(plan) <= 30 or any(not isinstance(x, dict) for x in plan):
            return None
        allowed_ops = {"copy", "move", "rename", "pdf_to_text", "pdf_merge", "pdf_rotate_pages", "pdf_extract_pages", "docx_append", "docx_replace_text", "docx_create", "docx_format_paragraph", "docx_add_table", "docx_set_page_layout", "docx_set_header_footer", "xlsx_set_cell", "xlsx_append_row", "xlsx_create", "xlsx_set_formula", "xlsx_add_sheet", "xlsx_rename_sheet", "xlsx_format_range", "xlsx_configure_sheet", "xlsx_add_chart", "pptx_add_slide", "pptx_add_layout_slide", "pptx_replace_text", "pptx_add_text_box", "pptx_add_table", "pptx_set_notes", "pptx_set_slide_background", "pptx_format_text", "pptx_add_image"}
        if any(x.get("op") not in allowed_ops for x in plan):
            return None
        if any(any(k in x for k in ("token", "password", "authorization", "secret")) for x in plan for k in x):
            return None
        clean["plan_json"] = json.dumps(plan, ensure_ascii=False, separators=(",", ":"))
    elif kind == "office_workflow_resume":
        recovery_id = action.get("recovery_id")
        if not isinstance(recovery_id, str) or re.fullmatch(r"[a-f0-9]{64}", recovery_id) is None:
            return None
        clean["recovery_id"] = recovery_id
    elif kind == "website_operator":
        raw_request = action.get("request_json")
        if not isinstance(raw_request, str) or not 2 <= len(raw_request) <= 10000 or _contains_secret_text(raw_request):
            return None
        try:
            request = json.loads(raw_request)
        except (TypeError, json.JSONDecodeError):
            return None
        if not isinstance(request, dict) or request.get("provider") not in {"github", "vercel"}:
            return None
        if any(k.casefold() in {"token", "authorization", "password", "secret", "api_key"} for k in request):
            return None
        if request["provider"] == "github":
            if request.get("action") not in {"create_issue", "create_pull_request", "comment"}:
                return None
            if not isinstance(request.get("repo"), str) or not re.fullmatch(r"[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}", request["repo"]):
                return None
            if not isinstance(request.get("payload"), dict) or len(request["payload"]) > 8:
                return None
        else:
            if request.get("action") != "deploy" or not all(isinstance(request.get(k), str) and request[k] for k in ("project_id", "repo_id", "ref")):
                return None
            if request.get("target", "preview") not in {"preview", "production"}:
                return None
        clean["request_json"] = json.dumps(request, ensure_ascii=False, separators=(",", ":"))
    elif kind == "browser_workflow":
        raw_request = action.get("request_json")
        if not isinstance(raw_request, str) or not 2 <= len(raw_request) <= 40000 or _contains_secret_text(raw_request):
            return None
        try:
            request = json.loads(raw_request)
            try:
                from .browser_workflows import validate_browser_plan
            except ImportError:
                from browser_workflows import validate_browser_plan
            plan = validate_browser_plan(request)
        except (TypeError, ValueError, json.JSONDecodeError, ImportError):
            return None
        clean["request_json"] = json.dumps(plan, ensure_ascii=False, separators=(",", ":"))
    elif kind == "scroll":
        amount = action.get("amount", 5)
        if not isinstance(amount, int) or isinstance(amount, bool) or not -20 <= amount <= 20 or amount == 0:
            return None
        clean["amount"] = amount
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
    if not isinstance(action_id, str) or re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) is None:
        return False
    if evidence.get("contract_version") != 1 or evidence.get("action_id") != action_id:
        return False
    if evidence.get("action_kind") != action_kind or not isinstance(action_kind, str) or not 1 <= len(action_kind) <= 32:
        return False
    target = evidence.get("target_application")
    window = evidence.get("target_window")
    source = evidence.get("source")
    kind = evidence.get("kind")
    if not isinstance(target, str) or not 1 <= len(target.strip()) <= 200:
        return False
    if not isinstance(window, str) or not 1 <= len(window.strip()) <= 240:
        return False
    if source != "windows_browser_dom":
        return False
    try:
        parsed_target = urllib.parse.urlparse(target)
        if (parsed_target.scheme != "https" or parsed_target.hostname not in {"akkps.ngo", "www.akkps.ngo"} or
                parsed_target.port not in (None, 443) or parsed_target.username or parsed_target.password or
                not (parsed_target.path == "/runner" or parsed_target.path.startswith("/runner/"))):
            return False
    except ValueError:
        return False
    if kind not in {
        "VISIBLE_STATE_CHANGED", "MESSAGE_VISIBLE_IN_TARGET", "SENT_ITEM_VISIBLE",
        "FORM_SUBMISSION_CONFIRMED", "RECORD_ID_CONFIRMED", "UPLOAD_RESPONSE_CONFIRMED",
        "POST_RELOAD_STATE_CONFIRMED"
    }:
        return False
    observed = evidence.get("observed_at_epoch_ms")
    if not _number(observed) or isinstance(observed, bool) or observed <= 0:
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
    if not isinstance(summary, str) or not summary.strip() or len(summary) > 1000:
        return False
    for field in ("record_id", "parent_record_id"):
        value = evidence.get(field, "")
        if not isinstance(value, str) or len(value) > 160:
            return False
    return True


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


def valid_phone_remote_action_result(payload, action_kind):
    """Validate the minimal result contract emitted by the Android phone receiver."""
    return (
        isinstance(payload, dict)
        and set(payload) == {"ok", "result", "action_kind"}
        and type(payload.get("ok")) is bool
        and isinstance(payload.get("result"), str)
        and 1 <= len(payload["result"]) <= 14000
        and remote_action_result_kind_matches(payload, action_kind)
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
