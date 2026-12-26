"""Shared v1 command endpoint used by paired Windows and browser transports.

The endpoint accepts the same camelCase wire schema as Android's
UniversalCommandProtocol. It persists idempotency claims before dispatch and
never upgrades a transport acknowledgement to VERIFIED without fresh evidence.
"""
from __future__ import annotations

from pathlib import Path
from typing import Callable
import json
import os
import inspect
import math
import time
import unicodedata

try:
    from .universal_command_protocol import (
        BrowserProtocolClient, CommandEvidence, CommandRequest, CommandResponse,
        has_fresh_matched_evidence, request_confirmation_is_satisfied,
    )
except ImportError:  # Running agent.py directly from the companion folder.
    from universal_command_protocol import (
        BrowserProtocolClient, CommandEvidence, CommandRequest, CommandResponse,
        has_fresh_matched_evidence, request_confirmation_is_satisfied,
    )

def windows_accessibility_command_response(command_id: str, action_ok: bool,
                                           evidence: dict | None, dispatched_at_ms: int,
                                           now_ms: int | None = None,
                                           action_kind: str | None = None) -> dict:
    """Build the strict v1 response for generic Windows UIA actions.

    A successful local dispatch is not completion: only a fresh, matched UIA
    postcondition bound to this action may produce VERIFIED. AKKPS browser-DOM
    evidence uses its separate contract and must not be passed here.
    """
    if not isinstance(command_id, str) or not command_id or len(command_id) > 128:
        raise ValueError("invalid_command_id")
    if type(action_ok) is not bool:
        raise ValueError("invalid_action_status")
    items = ()
    expected_postconditions = {
        "open_app": "APP_LAUNCH_CONFIRMED",
        "click_text": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_CLICK_TEXT",
        "scroll": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_SCROLL",
        "back": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_BACK",
        "home": "WINDOWS_DESKTOP_SHOWN_WITH_EXPECTED_TEXT",
        "swipe": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_SWIPE",
        "type": "EXACT_TEXT_PRESENT_IN_PLANNED_EDIT_FIELD",
    }
    binding_matches = (
        isinstance(action_kind, str) and action_kind in expected_postconditions
        and evidence.get("action_id") == command_id
        and evidence.get("action_kind") == action_kind
        and evidence.get("target_application") == "windows.desktop"
        and evidence.get("kind") == expected_postconditions.get(action_kind)
    ) if isinstance(evidence, dict) else False
    if (action_ok and isinstance(evidence, dict)
            and evidence.get("source") == "windows_accessibility" and binding_matches):
        title = evidence.get("target_window")
        postcondition = evidence.get("kind")
        observed = evidence.get("observed_at_epoch_ms")
        if (isinstance(title, str) and title.strip()
                and isinstance(postcondition, str) and postcondition.strip()
                and isinstance(observed, int) and not isinstance(observed, bool)):
            try:
                candidate = CommandEvidence(
                    source="windows_accessibility",
                    observedAtEpochMs=observed,
                    packageOrOrigin=title[:512],
                    postcondition=postcondition[:256],
                    matched=True,
                )
                if has_fresh_matched_evidence((candidate,), dispatched_at_ms, now_ms):
                    items = (candidate,)
            except (TypeError, ValueError):
                items = ()
    if items:
        response = CommandResponse(command_id, "VERIFIED", "fresh_windows_accessibility_postcondition", items)
    elif action_ok:
        response = CommandResponse(command_id, "EXECUTED_UNVERIFIED", "windows_action_postcondition_not_verified")
    else:
        # A false return does not prove the OS/UI action had no side effect.
        # The adapter may fail after issuing a click, keystroke, or navigation.
        response = CommandResponse(command_id, "UNKNOWN",
                                   "windows_action_result_uncertain_do_not_retry")
    return response.to_wire()


class UniversalCommandEndpoint:
    """Durable endpoint boundary; callers provide platform dispatch and verifier."""

    def __init__(self, journal_path=None):
        if journal_path is None:
            base = Path(os.environ.get("APPDATA") or (Path.home() / ".local" / "share"))
            folder = base / "ShraddhaAI"
            folder.mkdir(parents=True, exist_ok=True)
            journal_path = folder / "universal_command_endpoint.sqlite3"
        self._client = BrowserProtocolClient(journal_path)

    def handle(self, wire_request: dict, dispatch: Callable,
               verify: Callable, user_confirmed: bool = False) -> dict:
        """Return a v1 wire response. Evidence must be fresh and platform-specific."""
        response = self._client.execute(
            wire_request, dispatch=dispatch, verify=verify,
            user_confirmed=user_confirmed,
        )
        return response.to_wire()

    async def handle_async(self, wire_request: dict, dispatch: Callable,
                           verify: Callable, user_confirmed: bool = False) -> dict:
        """Async platform adapter for the live paired-device WebSocket handler."""
        try:
            request = CommandRequest.from_wire(wire_request)
        except (TypeError, ValueError) as exc:
            return CommandResponse(
                commandId=str(wire_request.get("commandId", ""))[:128]
                if isinstance(wire_request, dict) else "",
                outcome="REJECTED", reason=str(exc)[:256],
            ).to_wire()

        try:
            claimed, prior = self._client._claim(request)
        except Exception:
            return CommandResponse(request.commandId, "REJECTED",
                                   "durable_journal_unavailable_do_not_execute").to_wire()
        if not claimed:
            if prior is not None and prior.commandId != request.commandId:
                response = CommandResponse(request.commandId, "REJECTED",
                                           "idempotency_key_command_id_mismatch")
            elif prior is not None and prior.outcome in {"VERIFIED", "REJECTED"}:
                response = prior
            elif prior is not None and prior.reason == "journal_receipt_corrupt":
                response = CommandResponse(request.commandId, "UNKNOWN", "journal_receipt_corrupt")
            else:
                response = CommandResponse(request.commandId, "UNKNOWN",
                                           "uncertain_prior_attempt_do_not_retry")
            return response.to_wire()

        # Mirror the receiver-side authorization gate used by BrowserProtocolClient.
        # In particular, clearing the confirmation flag cannot authorize an arbitrary
        # SEND: the payload must prove explicit, unique, one-to-one user intent.
        if not request_confirmation_is_satisfied(request, user_confirmed):
            response = CommandResponse(request.commandId, "REJECTED",
                                       "explicit_user_confirmation_required")
        else:
            try:
                dispatched_at_ms = time.time_ns() // 1_000_000
                dispatched = dispatch(request)
                if inspect.isawaitable(dispatched):
                    dispatched = await dispatched
                if dispatched is not True:
                    # A false acknowledgement may follow a side effect; never replay it.
                    response = CommandResponse(request.commandId, "UNKNOWN",
                                               "dispatch_result_uncertain_do_not_retry")
                else:
                    evidence = verify(request)
                    if inspect.isawaitable(evidence):
                        evidence = await evidence
                    if isinstance(evidence, CommandEvidence):
                        evidence = (evidence,)
                    elif not isinstance(evidence, (list, tuple)):
                        evidence = ()
                    matched = has_fresh_matched_evidence(evidence, dispatched_at_ms)
                    response = CommandResponse(
                        request.commandId, "VERIFIED" if matched else "EXECUTED_UNVERIFIED",
                        "fresh_postcondition_matched" if matched else "postcondition_not_verified",
                        tuple(evidence[:64]),
                    )
            except Exception as exc:
                response = CommandResponse(request.commandId, "UNKNOWN",
                                           "dispatch_or_verification_uncertain:" + type(exc).__name__)

        try:
            if not self._client._finish(request, response):
                return CommandResponse(request.commandId, "UNKNOWN",
                                       "outcome_uncertain_journal_write_failed_do_not_retry").to_wire()
        except Exception:
            return CommandResponse(request.commandId, "UNKNOWN",
                                   "outcome_uncertain_journal_write_failed_do_not_retry").to_wire()
        return response.to_wire()


def parse_shared_pc_action(payload: dict, action_id: str, action_kind: str):
    """Decode and bind the authenticated v1 envelope to one allowlisted PC action."""
    request = CommandRequest.from_wire(payload)
    if (request.commandId != action_id or request.idempotencyKey != action_id or
            request.target != "windows.desktop"):
        raise ValueError("shared_command_correlation_or_target_mismatch")
    try:
        action_payload = json.loads(request.payload)
    except (TypeError, ValueError) as exc:
        raise ValueError("shared_action_payload_invalid") from exc
    try:
        from .protocol import validate_remote_action_envelope
    except ImportError:  # Running agent.py directly from the companion folder.
        from protocol import validate_remote_action_envelope
    action = validate_remote_action_envelope(action_payload, action_kind)
    if not action or action.get("kind") != action_kind:
        raise ValueError("shared_action_kind_mismatch")
    if action_kind == "click_text":
        normalized_label = " ".join(str(action.get("text", "")).casefold().split())
        if normalized_label in {"like", "like button", "लाइक", "पसंद"}:
            raise ValueError("windows_like_requires_verified_post_context")
    if action_kind == "type":
        normalized_field = " ".join(str(action.get("target", "")).casefold().split())
        if normalized_field in {"terminal", "powershell", "command prompt", "command line", "cmd", "open", "run"}:
            raise ValueError("windows_terminal_typing_not_supported")
    normalized = legacy_pc_action_to_request(
        action_id, action,
        requires_user_confirmation=request.requiresUserConfirmation
    )
    if request.action != normalized["action"]:
        raise ValueError("shared_protocol_semantic_mismatch")
    return request, action


def validate_android_remote_plan(actions):
    """Fail before dispatch if a multi-step plan lacks per-step Android verification."""
    if not isinstance(actions, list) or not actions:
        raise ValueError("android_remote_plan_empty_or_invalid")
    if len(actions) > 1:
        raise ValueError(
            "android_multistep_requires_verified_postconditions; send one action at a time"
        )
    for action in actions:
        legacy_pc_action_to_request(
            "workflow_validation_0001", action,
            target="android.accessibility", requires_user_confirmation=True
        )
    return True


def legacy_pc_action_to_request(
    action_id: str, action: dict, target: str = "windows.desktop",
    requires_user_confirmation: bool = True,
) -> dict:
    """Normalize a paired-PC action into the common v1 request envelope."""
    if not isinstance(action, dict):
        raise ValueError("action_must_be_object")
    kind = action.get("kind")
    # Only map actions with a genuinely equivalent v1 semantic. Never disguise
    # a swipe, key press, read/extract, home, or workspace mutation as CLICK/TYPE;
    # those need dedicated protocol actions and platform-specific postconditions.
    mapping = {
        "open_app": "OPEN", "browser_workspace": "OPEN", "browser_open": "OPEN",
        "open_file": "OPEN", "file_open": "OPEN", "open_folder": "OPEN", "akkps_open": "OPEN",
        "akkps_runner": "OPEN", "akkps_module": "OPEN", "click_text": "CLICK",
        "tap": "CLICK", "double_click": "CLICK", "right_click": "CLICK",
        "ocr_click": "CLICK", "ocr_double_click": "CLICK", "ocr_right_click": "CLICK",
        "type": "TYPE", "browser_fill": "TYPE", "scroll": "SCROLL",
        "back": "BACK", "home": "HOME", "swipe": "SWIPE", "ocr_drag": "SWIPE",
        "key_press": "KEY_PRESS", "browser_read": "READ", "browser_extract": "READ",
        "ocr": "READ", "screenshot": "READ", "file_list": "READ", "file_read": "READ",
        "file_search": "READ", "workspace_list": "READ", "workspace_read": "READ",
        "folder_open": "OPEN", "find_file": "READ", "list_folder": "READ",
        "akkps_inspect": "READ", "hardware_status": "READ", "web_search": "READ",
        "select_file": "SELECT_FILE", "workspace_create": "CREATE",
        "file_write": "CREATE", "folder_create": "CREATE",
        "copy_file": "DESKTOP_ACTION", "move_file": "DESKTOP_ACTION",
        "file_manage": "DESKTOP_ACTION", "media_control": "DESKTOP_ACTION",
        "system_control": "DESKTOP_ACTION", "akkps_workflow": "DESKTOP_ACTION",
        "set_volume": "DESKTOP_ACTION", "set_brightness": "DESKTOP_ACTION",
        "power": "DESKTOP_ACTION", "offline_chat": "DESKTOP_ACTION",
        "code_assistant": "DESKTOP_ACTION", "clipboard_transform": "DESKTOP_ACTION",
        "browser_choice": "DESKTOP_ACTION",
    }
    protocol_action = mapping.get(kind)
    if protocol_action is None:
        raise ValueError("unsupported_pc_action_for_shared_protocol")
    if target == "android.accessibility":
        # Android's paired-device receiver has a deliberately smaller exact
        # action schema than the Windows companion. Do not send PC-only actions
        # or aliases that Android cannot execute and validate.
        android_fields = {
            "tap": {"kind", "x", "y"},
            "swipe": {"kind", "x1", "y1", "x2", "y2"},
            "type": {"kind", "text"},
            "click_text": {"kind", "text"},
            "open_app": {"kind", "appName"},
            "home": {"kind"},
            "back": {"kind"},
            "scroll": {"kind", "amount"},
        }
        expected_fields = android_fields.get(kind)
        valid_scroll_shape = kind == "scroll" and set(action) == {"kind"}
        if expected_fields is None or (set(action) != expected_fields and not valid_scroll_shape):
            raise ValueError("unsupported_android_accessibility_action_schema")
        # Mirror the Android receiver's primitive bounds before placing the
        # action in the shared envelope; malformed values should fail here.
        if kind in {"tap", "swipe"}:
            coordinate_fields = ("x", "y") if kind == "tap" else ("x1", "y1", "x2", "y2")
            for field in coordinate_fields:
                value = action.get(field)
                if not isinstance(value, (int, float)) or isinstance(value, bool):
                    raise ValueError("invalid_android_accessibility_coordinate")
                try:
                    coordinate = float(value)
                except (OverflowError, ValueError):
                    raise ValueError("invalid_android_accessibility_coordinate") from None
                if not math.isfinite(coordinate) or not 0.0 <= coordinate <= 1.0:
                    raise ValueError("invalid_android_accessibility_coordinate")
        if kind in {"type", "click_text"}:
            try:
                from .protocol import _contains_secret_text
            except ImportError:  # Running agent.py directly from the companion folder.
                from protocol import _contains_secret_text
            text_value = action.get("text")
            max_units = 2_000 if kind == "type" else 120
            utf16_units = len(text_value.encode("utf-16-le")) // 2 if isinstance(text_value, str) else 0
            if (not isinstance(text_value, str) or not text_value.strip() or utf16_units > max_units or
                    any(unicodedata.category(char) in {"Cc", "Cf"} for char in text_value) or
                    _contains_secret_text(text_value)):
                raise ValueError("invalid_android_accessibility_text")
        if kind == "open_app":
            app_name = action.get("appName")
            units = len(app_name.encode("utf-16-le")) // 2 if isinstance(app_name, str) else 0
            if (not isinstance(app_name, str) or not app_name.strip() or units > 80 or
                    any(unicodedata.category(char) in {"Cc", "Cf"} for char in app_name) or
                    any(char in app_name for char in ("/", "\\", ":")) or ".." in app_name):
                raise ValueError("invalid_android_accessibility_app_name")
        if kind == "scroll" and "amount" in action:
            amount = action["amount"]
            if not isinstance(amount, (int, float)) or isinstance(amount, bool):
                raise ValueError("invalid_android_accessibility_scroll_amount")
            try:
                numeric_amount = float(amount)
            except (OverflowError, ValueError):
                raise ValueError("invalid_android_accessibility_scroll_amount") from None
            if (not math.isfinite(numeric_amount) or not -5.0 <= numeric_amount <= 5.0 or
                    numeric_amount == 0.0 or numeric_amount % 1.0 != 0.0):
                raise ValueError("invalid_android_accessibility_scroll_amount")
    payload = json.dumps(action, ensure_ascii=False, separators=(",", ":"))
    request = {
        "protocolVersion": 1,
        "commandId": action_id,
        "idempotencyKey": action_id,
        "target": target,
        "action": protocol_action,
        "payload": payload,
        "requiresUserConfirmation": requires_user_confirmation,
    }
    CommandRequest.from_wire(request)
    return request
