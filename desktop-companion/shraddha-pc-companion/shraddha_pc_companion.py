#!/usr/bin/env python3
"""Consent-gated Windows PC companion for Shraddha AI device relay.

This bridge is intentionally opt-in. It never enables control until the PC user
accepts, and text entry requires a second per-action confirmation.
"""
from __future__ import annotations

import argparse
import asyncio
import json
import hashlib
import re
import sqlite3
from contextlib import closing
import io
import os
import platform
import sys
import time
import subprocess
import webbrowser
import html
from pathlib import Path
import urllib.request

# Resolve the shared protocol module when running from the source checkout.
_REPO_ROOT = Path(__file__).resolve().parents[2]
if str(_REPO_ROOT) not in sys.path:
    sys.path.insert(0, str(_REPO_ROOT))
from pc_companion.universal_command_endpoint import (
    UniversalCommandEndpoint, legacy_pc_action_to_request,
)
from pc_companion.protocol import remote_action_approval_is_fresh, remote_action_requires_local_approval
from pc_companion.universal_command_protocol import CommandEvidence, CommandRequest, CommandResponse
from urllib.error import HTTPError, URLError
from urllib.parse import quote

SENSITIVE_WINDOW = re.compile(r"password|passcode|sign.?in|log.?in|bank|otp|pin|payment|checkout|credential|secure|पासवर्ड|ओटीपी|पिन|बैंक|बँक|भुगतान|पेमेंट|यूपीआई|खाता|खाते|कार्ड|वॉलेट|सुरक्षित|लॉग.?इन|साइन.?इन", re.I)
SENSITIVE_INPUT = re.compile(r"(?i)password|passcode|one[ -]?time|\botp\b|\bpin\b|cvv|cvc|security code|verification code|api[_ -]?key|access[_ -]?token|refresh[_ -]?token|bearer|authorization|secret key|recovery phrase|seed phrase|पासवर्ड|ओटीपी|पिन|कैप्चा|गुप्त कुंजी|सुरक्षा कोड|सत्यापन कोड")
SENSITIVE_FILE_PATH = re.compile(r"(?i)(password|passwd|secret|token|credential|api[_ -]?key|private[_ -]?key|id_rsa|keystore|\.env|bank|upi|recovery[_ -]?phrase|पासवर्ड|ओटीपी|गुप्त कुंजी|यूपीआई)")

E2E_SESSION_ID = re.compile(r"^[A-Za-z0-9_-]{16,64}$")
E2E_DEVICE_ID = re.compile(r"^[a-f0-9]{24}$")
E2E_MESSAGE_KINDS = {
    "remote_action", "remote_action_result", "file_transfer_chunk", "clipboard_payload",
    "data_share_payload", "task_handoff", "task_handoff_response", "translation_request",
    "translation_response", "presence_activity", "wellbeing_settings_proposal", "proactive_return",
    "voice_call_invite", "voice_call_accept", "voice_call_reject", "voice_call_busy",
    "voice_call_offer", "voice_call_answer", "voice_call_ice", "voice_call_end",
}
E2E_SHARE_CATEGORIES = {
    "contacts", "media", "documents", "messages", "calendar", "location",
    "device_status", "ai_memory", "clipboard",
}


def _validate_e2e_peer_binding(session_id: str, sender_id: str, receiver_id: str) -> None:
    if not isinstance(session_id, str) or not E2E_SESSION_ID.fullmatch(session_id):
        raise ValueError("Invalid E2E session binding")
    if (not isinstance(sender_id, str) or not E2E_DEVICE_ID.fullmatch(sender_id) or
            not isinstance(receiver_id, str) or not E2E_DEVICE_ID.fullmatch(receiver_id) or
            sender_id == receiver_id):
        raise ValueError("Invalid canonical E2E peer identity")


def _validate_e2e_correlation(kind: str, correlation: str) -> None:
    if not isinstance(kind, str) or kind not in E2E_MESSAGE_KINDS:
        raise ValueError("Unsupported E2E message kind")
    if kind == "presence_activity":
        if correlation != "":
            raise ValueError("Presence heartbeat must not carry a request correlation")
        return
    if kind == "file_transfer_chunk":
        if not isinstance(correlation, str):
            raise ValueError("Invalid file-transfer correlation")
        match = re.fullmatch(r"([A-Za-z0-9_-]{12,64}):([0-9]{1,7})", correlation)
        if not match or int(match.group(2)) > 1_000_000:
            raise ValueError("Invalid file-transfer chunk binding")
    elif kind == "data_share_payload":
        if not isinstance(correlation, str):
            raise ValueError("Invalid data-share correlation")
        match = re.fullmatch(r"([A-Za-z0-9_-]{12,64})\|([a-z_]{2,32})", correlation)
        if not match or match.group(2) not in E2E_SHARE_CATEGORIES:
            raise ValueError("Invalid data-share request binding")
    elif (not isinstance(correlation, str) or not 12 <= len(correlation) <= 64 or
            not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", correlation)):
        raise ValueError("Invalid E2E message correlation")
SUPPORTED_ACTIONS = {"tap", "double_click", "right_click", "swipe", "scroll", "key_press", "back", "home", "type", "click_text", "ocr", "ocr_click", "ocr_double_click", "ocr_right_click", "ocr_drag", "file_list", "file_read", "file_search", "file_write", "file_open", "folder_create", "folder_open", "file_manage", "offline_chat", "code_assistant", "open_app", "media_control", "system_control", "screenshot", "clipboard_transform", "web_search", "browser_open", "browser_fill", "browser_choice", "hardware_status"}
DESKTOP_ACTION_FIELDS = {
    "tap": {"kind", "x", "y"},
    "double_click": {"kind", "x", "y"},
    "right_click": {"kind", "x", "y"},
    "swipe": {"kind", "x1", "y1", "x2", "y2"},
    "scroll": {"kind", "amount"},
    "key_press": {"kind", "chord"},
    "back": {"kind"},
    "home": {"kind"},
    "type": {"kind", "text"},
    "click_text": {"kind", "label", "text"},
    "ocr": {"kind"},
    "ocr_click": {"kind", "label"},
    "ocr_double_click": {"kind", "label"},
    "ocr_right_click": {"kind", "label"},
    "ocr_drag": {"kind", "source_label", "target_label"},
    "file_list": {"kind", "path"},
    "file_read": {"kind", "path"},
    "file_search": {"kind", "path", "query", "limit"},
    "file_write": {"kind", "path", "content", "overwrite"},
    "file_open": {"kind", "path"},
    "folder_create": {"kind", "path"},
    "folder_open": {"kind", "path"},
    "file_manage": {"kind", "operation", "path", "destination"},
    "offline_chat": {"kind", "prompt"},
    "code_assistant": {"kind", "prompt", "path"},
    "open_app": {"kind", "name", "appName"},
    "media_control": {"kind", "command"},
    "system_control": {"kind", "command", "value"},
    "screenshot": {"kind"},
    "clipboard_transform": {"kind", "operation"},
    "web_search": {"kind", "query"},
    "browser_open": {"kind", "url"},
    "browser_fill": {"kind", "label", "value"},
    "browser_choice": {"kind", "label", "control", "choice"},
    "hardware_status": {"kind"},
}

WINDOWS_ONLY_ACTIONS = {"tap", "double_click", "right_click", "swipe", "scroll", "key_press", "back", "home", "type", "click_text", "open_app", "media_control", "system_control", "browser_fill", "browser_choice"}
def has_valid_desktop_action_shape(action: dict) -> bool:
    if not isinstance(action, dict):
        return False
    kind = action.get("kind")
    if not isinstance(kind, str):
        return False
    allowed_fields = DESKTOP_ACTION_FIELDS.get(kind)
    if allowed_fields is None or set(action) - allowed_fields:
        return False
    if kind == "open_app" and (("name" in action) == ("appName" in action)):
        return False
    if kind == "click_text" and (("label" in action) == ("text" in action)):
        return False
    return True




def create_e2e_identity():
    """Create a fresh P-256 identity for this live paired-device connection."""
    import base64
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.hazmat.primitives import serialization
    private = ec.generate_private_key(ec.SECP256R1())
    public = private.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )
    return private, base64.b64encode(public).decode("ascii")


def derive_e2e_peer_key(private, peer_public_b64: str, session_id: str, local_id: str, peer_id: str):
    import base64, hashlib
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.hazmat.primitives.kdf.hkdf import HKDF
    _validate_e2e_peer_binding(session_id, local_id, peer_id)
    if not isinstance(peer_public_b64, str) or not 108 <= len(peer_public_b64) <= 344:
        raise ValueError("Invalid E2E public key encoding size")
    encoded = base64.b64decode(peer_public_b64, validate=True)
    if (not 80 <= len(encoded) <= 256 or
            base64.b64encode(encoded).decode("ascii") != peer_public_b64):
        raise ValueError("Invalid or non-canonical E2E public key")
    public = serialization.load_der_public_key(encoded)
    if not isinstance(public, ec.EllipticCurvePublicKey) or not isinstance(public.curve, ec.SECP256R1):
        raise ValueError("Only P-256 peer keys are accepted")
    shared = private.exchange(ec.ECDH(), public)
    context = f"shraddha-device-e2e-v2|{session_id}|{'|'.join(sorted((local_id, peer_id)))}".encode("utf-8")
    salt = hashlib.sha256(context).digest()
    key = HKDF(algorithm=hashes.SHA256(), length=32, salt=salt, info=context).derive(shared)
    from cryptography.hazmat.primitives import serialization as ser
    own_public = private.public_key().public_bytes(ser.Encoding.DER, ser.PublicFormat.SubjectPublicKeyInfo)
    digest = hashlib.sha256(context + b"".join(sorted((own_public, encoded)))).digest()[:16]
    fingerprint = "-".join(digest.hex().upper()[i:i+4] for i in range(0, 32, 4))
    return key, fingerprint


def clear_peer_key(peer_keys: dict, peer_id: str) -> bool:
    """Drop ephemeral E2E material when a paired peer disconnects or is revoked."""
    if not isinstance(peer_keys, dict) or not isinstance(peer_id, str) or not peer_id:
        return False
    state = peer_keys.pop(peer_id, None)
    if not isinstance(state, dict):
        return False
    key = state.pop("key", None)
    if isinstance(key, bytearray):
        key[:] = b"\x00" * len(key)
    state.clear()
    return True


def e2e_associated_data(session_id: str, sender_id: str, receiver_id: str, kind: str, correlation: str) -> bytes:
    _validate_e2e_peer_binding(session_id, sender_id, receiver_id)
    _validate_e2e_correlation(kind, correlation)
    aad = f"{session_id}|{sender_id}|{receiver_id}|{kind}|{correlation}".encode("utf-8")
    if len(aad) > 1_024:
        raise ValueError("E2E associated data exceeds the supported size")
    return aad


async def send_e2e_message(ws, peer_keys: dict, session_id: str, sender_id: str, target_id: str,
                           kind: str, correlation: str, payload: dict, action_kind: str = "", index: int = -1,
                           category: str = ""):
    import base64, json, secrets
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    _validate_e2e_peer_binding(session_id, sender_id, target_id)
    if kind == "file_transfer_chunk" and (
            not isinstance(index, int) or isinstance(index, bool) or not 0 <= index <= 1_000_000):
        raise ValueError("Invalid file-transfer chunk index")
    _validate_e2e_correlation(kind, "" if kind == "presence_activity" else (
        f"{correlation}:{index}" if kind == "file_transfer_chunk" else
        f"{correlation}|{category}" if kind == "data_share_payload" else correlation
    ))
    if not isinstance(action_kind, str) or len(action_kind) > 32:
        raise ValueError("Invalid E2E action kind")
    if kind == "remote_action" and action_kind not in SUPPORTED_ACTIONS:
        raise ValueError("Unsupported remote action kind")
    state = peer_keys.get(target_id)
    if not state or not state.get("local_confirmed") or not state.get("remote_confirmed"):
        raise RuntimeError("E2E peer fingerprint is not mutually verified")
    if kind == "file_transfer_chunk":
        aad_correlation = f"{correlation}:{index}"
    elif kind == "data_share_payload":
        aad_correlation = f"{correlation}|{category}"
    else:
        aad_correlation = correlation
    if not isinstance(payload, dict) or not isinstance(state.get("key"), (bytes, bytearray)) or len(state["key"]) != 32:
        raise ValueError("Invalid E2E payload or session key")
    nonce = secrets.token_bytes(12)
    plaintext = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    if len(plaintext) > 2_500_000:
        raise ValueError("E2E plaintext exceeds the supported size")
    aad = e2e_associated_data(session_id, sender_id, target_id, kind, aad_correlation)
    ciphertext = AESGCM(bytes(state["key"])).encrypt(nonce, plaintext, aad)
    envelope = {"type": "e2e_message", "targetDeviceId": target_id, "messageKind": kind,
                "nonce": base64.b64encode(nonce).decode("ascii").rstrip("="),
                "ciphertext": base64.b64encode(ciphertext).decode("ascii").rstrip("=")}
    if kind == "file_transfer_chunk":
        envelope.update({"transferId": correlation, "index": index})
    elif kind in {"clipboard_payload", "task_handoff", "task_handoff_response", "translation_request", "translation_response", "proactive_return", "wellbeing_settings_proposal", "voice_call_invite", "voice_call_accept", "voice_call_reject", "voice_call_busy", "voice_call_offer", "voice_call_answer", "voice_call_ice", "voice_call_end"}:
        envelope.update({"requestId": correlation})
    elif kind == "data_share_payload":
        envelope.update({"requestId": correlation, "category": category})
    else:
        envelope.update({"actionId": correlation, "actionKind": action_kind[:32]})
    await ws.send(json.dumps(envelope))


def decrypt_e2e_message(message: dict, peer_keys: dict, session_id: str, local_id: str) -> dict:
    import base64, json
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    if not isinstance(message, dict):
        raise ValueError("E2E message envelope must be an object")
    peer_id = message.get("fromDeviceId")
    kind = message.get("messageKind")
    if not isinstance(peer_id, str) or not E2E_DEVICE_ID.fullmatch(peer_id):
        raise ValueError("Invalid E2E sender identity")
    state = peer_keys.get(peer_id)
    if (not state or not state.get("local_confirmed") or not state.get("remote_confirmed") or
            not isinstance(state.get("key"), (bytes, bytearray)) or len(state["key"]) != 32):
        raise ValueError("E2E peer is not mutually verified")
    action_id = message.get("actionId", "")
    transfer_id = message.get("transferId", "")
    index_value = message.get("index", -1)
    if kind == "file_transfer_chunk":
        if (not isinstance(transfer_id, str) or not isinstance(index_value, int) or
                isinstance(index_value, bool) or not 0 <= index_value <= 1_000_000):
            raise ValueError("Invalid file-transfer correlation fields")
        correlation = f"{transfer_id}:{index_value}"
    elif kind in {"clipboard_payload", "data_share_payload", "task_handoff", "task_handoff_response", "translation_request", "translation_response", "proactive_return", "wellbeing_settings_proposal", "voice_call_invite", "voice_call_accept", "voice_call_reject", "voice_call_busy", "voice_call_offer", "voice_call_answer", "voice_call_ice", "voice_call_end"}:
        correlation = message.get("requestId", "")
        if kind == "data_share_payload":
            correlation = f"{correlation}|{message.get('category', '')}"
    else:
        correlation = action_id
    if kind == "remote_action":
        action_kind = message.get("actionKind")
        if not isinstance(action_kind, str) or action_kind not in SUPPORTED_ACTIONS:
            raise ValueError("Unsupported remote action kind")
    aad = e2e_associated_data(session_id, peer_id, local_id, kind, correlation)
    nonce_text = message.get("nonce", "")
    ciphertext_text = message.get("ciphertext", "")
    if (not isinstance(nonce_text, str) or len(nonce_text) != 16 or
            not isinstance(ciphertext_text, str) or not 22 <= len(ciphertext_text) <= 3_333_356):
        raise ValueError("Invalid or oversized E2E ciphertext encoding")
    nonce = base64.b64decode(nonce_text + ("=" * (-len(nonce_text) % 4)), validate=True)
    ciphertext = base64.b64decode(ciphertext_text + ("=" * (-len(ciphertext_text) % 4)), validate=True)
    if (len(nonce) != 12 or len(ciphertext) not in range(16, 2_500_017) or
            base64.b64encode(nonce).decode("ascii").rstrip("=") != nonce_text or
            base64.b64encode(ciphertext).decode("ascii").rstrip("=") != ciphertext_text):
        raise ValueError("Invalid or non-canonical E2E envelope")
    plain = AESGCM(bytes(state["key"])).decrypt(nonce, ciphertext, aad)
    if len(plain) > 2_500_000:
        raise ValueError("E2E plaintext exceeds the supported size")
    payload = json.loads(plain.decode("utf-8"))
    if not isinstance(payload, dict):
        raise ValueError("Encrypted peer payload must be an object")
    normalized = {"fromDeviceId": peer_id, **payload}
    if kind == "remote_action":
        if "protocolVersion" not in payload:
            raise ValueError("Shared command protocol v1 is required")
        request = CommandRequest.from_wire(payload)
        if (request.commandId != action_id or request.idempotencyKey != action_id
                or request.target != "windows.desktop"
                or request.requiresUserConfirmation is not True):
            raise ValueError("Shared command request binding mismatch")
        legacy_action = json.loads(request.payload)
        if not isinstance(legacy_action, dict):
            raise ValueError("Shared command payload must be an action object")
        if str(message.get("actionKind", "")) != str(legacy_action.get("kind", "")):
            raise ValueError("Shared command action-kind binding mismatch")
        if not has_valid_desktop_action_shape(legacy_action):
            raise ValueError("Shared command action schema is invalid")
        expected_request = legacy_pc_action_to_request(
            action_id, legacy_action, target="windows.desktop"
        )
        if expected_request["action"] != request.action:
            raise ValueError("Shared command action/payload semantic mismatch")
        normalized.update({"type": "remote_action", "actionId": action_id,
                           "action": legacy_action, "universalCommandRequest": payload,
                           "requiresPerActionApproval": True})
    elif kind == "remote_action_result":
        allowed_result_fields = {
            "ok", "result", "action_kind", "protocolVersion", "commandId",
            "outcome", "reason", "evidence"
        }
        if (set(payload) - allowed_result_fields or "protocolVersion" not in payload):
            raise ValueError("Shared command response v1 fields are invalid")
        response_wire = {
            key: payload.get(key) for key in
            ("protocolVersion", "commandId", "outcome", "reason", "evidence")
        }
        try:
            response = CommandResponse.from_wire(response_wire)
        except ValueError as exc:
            raise ValueError("Shared command response correlation or success contract mismatch") from exc
        action_kind = message.get("actionKind")
        result_text = payload.get("result")
        if (response is None or response.commandId != action_id or
                not isinstance(action_kind, str) or action_kind not in SUPPORTED_ACTIONS or
                payload.get("action_kind") != action_kind or
                type(payload.get("ok")) is not bool or
                not isinstance(result_text, str) or not 1 <= len(result_text) <= 14000 or
                (response.outcome == "VERIFIED" and not response.may_report_success()) or
                payload["ok"] != (response.outcome == "VERIFIED")):
            raise ValueError("Shared command response correlation or success contract mismatch")
        normalized["universalCommandResponse"] = response.to_wire()
        normalized.update({"type": "remote_action_result", "actionId": action_id,
                           "actionKind": action_kind})
    elif kind == "file_transfer_chunk":
        normalized.update({"type": "file_transfer_chunk", "transferId": transfer_id, "index": index})
    elif kind == "clipboard_payload":
        normalized.update({"type": "data_share_payload", "category": "clipboard", "requestId": correlation})
    elif kind == "data_share_payload":
        normalized.update({"type": "data_share_payload", "category": str(message.get("category", "")),
                           "requestId": str(message.get("requestId", ""))})
    elif kind in {"task_handoff", "task_handoff_response"}:
        normalized.update({"type": kind, "requestId": str(message.get("requestId", ""))})
    elif kind == "presence_activity":
        observed_at = payload.get("observedAt")
        if (not isinstance(observed_at, int) or isinstance(observed_at, bool) or
                observed_at <= 0 or observed_at > int(time.time() * 1000) + 60_000):
            raise ValueError("Invalid encrypted presence heartbeat timestamp")
        normalized.update({"type": kind, "observedAt": observed_at})
    else:
        raise ValueError("Unsupported encrypted message kind")
    return normalized



def normalize_point(value: object) -> float:
    try:
        return max(0.0, min(1.0, float(value)))
    except (TypeError, ValueError):
        return 0.0


def is_sensitive_window(title: str) -> bool:
    return bool(SENSITIVE_WINDOW.search(title or ""))


def active_window_allows_remote_input(title: str) -> bool:
    """Fail closed when remote input has no known active window or a sensitive one."""
    return isinstance(title, str) and bool(title.strip()) and not is_sensitive_window(title)


def verify_windows_command_postcondition(request, active_window_title: str = "", observed_at_epoch_ms=None,
                                         before_state: dict | None = None,
                                         after_state: dict | None = None):
    """Verify a fresh app launch or one action-bound UIA state transition."""
    try:
        action = json.loads(request.payload)
    except (TypeError, ValueError, json.JSONDecodeError):
        return ()
    if not isinstance(action, dict):
        return ()
    kind = action.get("kind")
    if kind == "open_app":
        if getattr(request, "action", None) != "OPEN":
            return ()
        app_name = str(action.get("name", action.get("appName", ""))).strip().casefold()
        title = active_window_title.strip().casefold() if isinstance(active_window_title, str) else ""
        title_markers = {
            "notepad": ("notepad",),
            "calculator": ("calculator",),
            "paint": ("paint",),
            "task manager": ("task manager",),
            "edge": ("microsoft edge",),
            "chrome": ("google chrome",),
            "powershell": ("powershell",),
            "terminal": ("windows terminal",),
            "settings": ("settings",),
        }
        markers = title_markers.get(app_name)
        if not markers or not title or not any(marker in title for marker in markers):
            return ()
        timestamp = int(observed_at_epoch_ms if observed_at_epoch_ms is not None else time.time() * 1000)
        evidence = CommandEvidence(
            source="windows.active_window",
            observedAtEpochMs=timestamp,
            packageOrOrigin="windows.app:" + app_name[:64],
            postcondition="requested application is the active foreground window",
            matched=True,
        )
        return (evidence,) if evidence.valid() else ()

    expected_request_actions = {
        "click_text": "CLICK", "type": "TYPE", "scroll": "SCROLL",
        "back": "BACK", "home": "HOME",
    }
    if kind not in expected_request_actions or getattr(request, "action", None) != expected_request_actions[kind]:
        return ()
    if not isinstance(before_state, dict) or not isinstance(after_state, dict):
        return ()
    if (before_state.get("window_handle") != after_state.get("window_handle") and kind != "home"):
        return ()
    before_labels = before_state.get("labels")
    after_labels = after_state.get("labels")
    if not isinstance(before_labels, list) or not isinstance(after_labels, list):
        return ()
    def norm(value):
        return " ".join(str(value or "").casefold().split())
    def count_label(state_labels, wanted):
        needle = norm(wanted)
        return sum(1 for label in state_labels if needle and needle in norm(label))
    def context_is_unique(state_labels, context):
        needle = norm(context)
        return bool(needle) and sum(1 for label in state_labels if norm(label) == needle) == 1
    postcondition = ""
    if kind == "click_text":
        expected = str(action.get("expectedVisibleText", "")).strip()
        context = str(action.get("requiredContextText", "")).strip()
        message = str(action.get("expectedMessageText", "")).strip()
        if not expected or count_label(before_labels, expected) != 0 or count_label(after_labels, expected) != 1:
            return ()
        if context and (not context_is_unique(before_labels, context) or
                        not context_is_unique(after_labels, context)):
            return ()
        if message:
            if count_label(before_labels, message) != 0 or count_label(after_labels, message) != 1:
                return ()
            after_edits = after_state.get("edit_fields")
            if not isinstance(after_edits, list):
                return ()
            if any(message in str(item.get("value", "")) for item in after_edits if isinstance(item, dict)):
                return ()
        postcondition = "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_CLICK_TEXT"
    elif kind == "type":
        target = str(action.get("target", "")).strip()
        text_value = str(action.get("text", ""))
        before_fields = before_state.get("edit_fields")
        after_fields = after_state.get("edit_fields")
        if not target or not text_value or not isinstance(before_fields, list) or not isinstance(after_fields, list):
            return ()
        def matching(fields):
            wanted = norm(target)
            return [item for item in fields if isinstance(item, dict) and
                    wanted in {norm(item.get("name")), norm(item.get("help_text")), norm(item.get("automation_id")), norm(item.get("context"))}]
        before_matches, after_matches = matching(before_fields), matching(after_fields)
        if len(before_matches) != 1 or len(after_matches) != 1:
            return ()
        before_field, after_field = before_matches[0], after_matches[0]
        before_identity = before_field.get("automation_id") or before_field.get("name") or before_field.get("help_text") or before_field.get("context")
        after_identity = after_field.get("automation_id") or after_field.get("name") or after_field.get("help_text") or after_field.get("context")
        if (before_identity != after_identity or
                str(before_field.get("value", "")) == text_value or
                str(after_field.get("value", "")) != text_value):
            return ()
        postcondition = "EXACT_TEXT_PRESENT_IN_PLANNED_EDIT_FIELD"
    elif kind in {"scroll", "back", "home"}:
        expected = str(action.get("expectedVisibleText", "")).strip()
        if not expected or count_label(before_labels, expected) != 0 or count_label(after_labels, expected) != 1:
            return ()
        postcondition = {
            "scroll": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_SCROLL",
            "back": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_BACK",
            "home": "WINDOWS_DESKTOP_SHOWN_WITH_EXPECTED_TEXT",
        }[kind]
    else:
        return ()
    title = str(after_state.get("window_title", "")).strip()
    timestamp = after_state.get("observed_at_epoch_ms")
    if not title or not active_window_allows_remote_input(title) or type(timestamp) is not int:
        return ()
    evidence = CommandEvidence(
        source="windows_accessibility",
        observedAtEpochMs=timestamp,
        packageOrOrigin=title[:512],
        postcondition=postcondition,
        matched=True,
    )
    return (evidence,) if evidence.valid() else ()


def capture_active_window_title() -> str:
    """Read only the active window title; unknown capture state is an empty result."""
    try:
        import pygetwindow
        active = pygetwindow.getActiveWindow()
        return active.title if active and isinstance(active.title, str) else ""
    except Exception:
        return ""


def capture_windows_accessibility_state(action: dict | None = None) -> dict | None:
    """Capture bounded, in-memory UIA evidence; never persist field values or page text."""
    try:
        from pywinauto import Desktop
        root = Desktop(backend="uia").get_active()
        root_info = root.element_info
        title = str(root_info.name or root.window_text() or "").strip()
        if not active_window_allows_remote_input(title):
            return None
        handle = getattr(root_info, "handle", 0)
        if not isinstance(handle, int) or handle <= 0:
            return None
        action = action if isinstance(action, dict) else {}
        kind = str(action.get("kind", ""))
        target = " ".join(str(action.get("target", "")).casefold().split())
        expected_message = str(action.get("expectedMessageText", "")).strip()
        read_edit_values = kind == "type" or (kind == "click_text" and bool(expected_message))
        labels = []
        edit_fields = []
        for control in root.descendants()[:1500]:
            try:
                info = control.element_info
                if not bool(info.visible) or not bool(info.enabled):
                    continue
                control_type = str(info.control_type or "")
                name = str(info.name or "").strip()
                help_text = str(getattr(info, "help_text", "") or "").strip()
                automation_id = str(getattr(info, "automation_id", "") or "").strip()
                parent_name = ""
                try:
                    parent_name = str(control.parent().element_info.name or "").strip()
                except Exception:
                    pass
                metadata = " ".join((name, help_text, automation_id, parent_name))
                if SENSITIVE_INPUT.search(metadata) or bool(getattr(info, "is_password", False)):
                    continue
                if name:
                    labels.append(name[:240])
                if not read_edit_values or control_type != "Edit":
                    continue
                if kind == "type":
                    names = [" ".join(value.casefold().split()) for value in (name, help_text, automation_id, parent_name) if value]
                    if not target or target not in names:
                        continue
                try:
                    value = control.get_value()
                except Exception:
                    value = ""
                edit_fields.append({
                    "name": name[:160],
                    "help_text": help_text[:160],
                    "automation_id": automation_id[:160],
                    "context": parent_name[:160],
                    "control_type": control_type,
                    "value": str(value or "")[:2000],
                })
                if len(edit_fields) >= 100:
                    break
            except Exception:
                continue
        return {
            "window_title": title[:240],
            "window_handle": handle,
            "labels": labels[:1500],
            "edit_fields": edit_fields,
            "observed_at_epoch_ms": int(time.time() * 1000),
        }
    except Exception:
        return None


def validate_public_https_url(value: str) -> bool:
    """Allow explicit public HTTPS navigation only; block credentials and local/private hosts."""
    from urllib.parse import urlsplit, unquote_plus
    import ipaddress
    import socket
    if not isinstance(value, str) or not 8 <= len(value) <= 2048 or any(ord(ch) < 32 for ch in value):
        return False
    try:
        parsed = urlsplit(value)
        if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
            return False
        host = parsed.hostname.rstrip(".").casefold()
        if host in {"localhost", "localhost.localdomain"} or host.endswith((".local", ".internal", ".test")):
            return False
        try:
            addresses = {ipaddress.ip_address(host)}
        except ValueError:
            addresses = {ipaddress.ip_address(item[4][0]) for item in socket.getaddrinfo(host, parsed.port or 443, type=socket.SOCK_STREAM)}
        query_keys = [unquote_plus(item.split("=", 1)[0]).casefold() for item in parsed.query.split("&") if item]
        if any(key in {"token", "access_token", "refresh_token", "id_token", "api_key", "apikey",
                       "client_secret", "secret", "password", "passcode", "otp", "code", "auth",
                       "authorization", "session", "sessionid", "signature", "sig"} for key in query_keys):
            return False
        return bool(addresses) and all(address.is_global for address in addresses)
    except Exception:
        return False


def validate_action(action: dict, allow_typing: bool = False, allow_ocr: bool = False, file_root: str = "", offline_model=None) -> bool:
    if not has_valid_desktop_action_shape(action):
        return False
    kind = action["kind"]
    if platform.system() != "Windows" and kind in WINDOWS_ONLY_ACTIONS:
        return False
    if kind not in SUPPORTED_ACTIONS:
        return False
    if kind in {"type", "browser_fill"} and not allow_typing:
        return False
    if kind == "browser_fill":
        label, value = action.get("label"), action.get("value")
        return (isinstance(label, str) and 1 <= len(label.strip()) <= 100 and label.strip() == label and
                not SENSITIVE_INPUT.search(label) and isinstance(value, str) and 1 <= len(value) <= 2000 and
                not SENSITIVE_INPUT.search(value))
    if kind == "browser_choice":
        label, control, choice = action.get("label"), action.get("control"), action.get("choice")
        if not allow_typing:
            return False
        if (not isinstance(label, str) or not 1 <= len(label.strip()) <= 100 or label.strip() != label or
                any(ord(char) < 32 or ord(char) == 127 or ord(char) in {0x200B, 0x200C, 0x200D, 0xFEFF} for char in label) or
                SENSITIVE_INPUT.search(label) or control not in {"dropdown", "checkbox", "radio"} or
                not isinstance(choice, str) or not 1 <= len(choice.strip()) <= 120 or
                choice.strip() != choice or
                any(ord(char) < 32 or ord(char) == 127 or ord(char) in {0x200B, 0x200C, 0x200D, 0xFEFF} for char in choice) or
                SENSITIVE_INPUT.search(choice)):
            return False
        return (control == "checkbox" and choice in {"check", "uncheck"} or
                control == "radio" and choice == "select" or
                control == "dropdown")
    if kind == "key_press":
        chord = action.get("chord")
        allowed_chords = {
            "enter", "escape", "tab", "up", "down", "left", "right", "home", "end",
            "pageup", "pagedown", "ctrl+a", "ctrl+c", "ctrl+f", "ctrl+z", "ctrl+y",
            "alt+tab", "alt+left", "alt+right", "alt+f4", "win+d"
        }
        if not isinstance(chord, str) or (chord not in allowed_chords and chord != "ctrl+v"):
            return False
        # Paste is a text-entry operation; require the same explicit opt-in as typing.
        if chord == "ctrl+v" and not allow_typing:
            return False
    if kind in {"ocr", "ocr_click", "ocr_double_click", "ocr_right_click", "ocr_drag"} and not allow_ocr:
        return False
    if kind in {"ocr_click", "ocr_double_click", "ocr_right_click"}:
        label = action.get("label")
        return isinstance(label, str) and 1 <= len(label.strip()) <= 100 and label.strip() == label and not SENSITIVE_INPUT.search(label)
    if kind == "ocr_drag":
        source = action.get("source_label")
        target = action.get("target_label")
        return all(isinstance(value, str) and 1 <= len(value.strip()) <= 100 and value.strip() == value and not SENSITIVE_INPUT.search(value) for value in (source, target)) and source.casefold() != target.casefold()
    if kind == "offline_chat" and offline_model is None:
        return False
    if kind in {"offline_chat", "code_assistant"}:
        prompt = action.get("prompt")
        if offline_model is None or not isinstance(prompt, str) or not 0 < len(prompt.strip()) <= 4000:
            return False
        if kind == "code_assistant" and "path" in action:
            relative = action.get("path")
            return bool(file_root) and isinstance(relative, str) and 0 < len(relative) <= 500
        return True
    if kind == "open_app":
        # Android's allowlisted remote-action schema uses appName; older local
        # callers use name. Accept both at the Windows dispatch boundary.
        name = action.get("name", action.get("appName"))
        return isinstance(name, str) and name.strip().casefold() in {"notepad", "calculator", "paint", "file explorer", "explorer", "task manager", "settings", "edge", "chrome", "powershell", "terminal"}
    if kind == "media_control":
        return action.get("command") in {"play_pause", "next", "previous", "volume_up", "volume_down", "mute"}
    if kind == "system_control":
        command = action.get("command")
        if command in {
            "lock", "volume_up", "volume_down", "mute", "brightness_up", "brightness_down",
            "shutdown", "restart", "wifi_settings", "bluetooth_settings",
            "network_settings", "airplane_mode_settings"
        }:
            return True
        return command in {"set_brightness", "set_volume"} and isinstance(action.get("value"), int) and not isinstance(action.get("value"), bool) and 0 <= action["value"] <= 100
    if kind in {"screenshot", "hardware_status"}:
        return True
    if kind == "clipboard_transform":
        return action.get("operation") in {"trim", "uppercase", "lowercase", "collapse_whitespace", "remove_blank_lines"}
    if kind == "web_search":
        query = action.get("query")
        return isinstance(query, str) and 2 <= len(query.strip()) <= 160
    if kind == "browser_open":
        return validate_public_https_url(action.get("url"))
    if kind in {"file_list", "file_read", "file_search", "file_write", "file_open", "folder_create", "folder_open", "file_manage"} and not file_root:
        return False
    if kind in {"folder_create", "folder_open", "file_open"}:
        relative = action.get("path")
        return isinstance(relative, str) and 0 < len(relative) <= 500 and relative.strip() == relative
    if kind == "file_manage":
        operation = action.get("operation")
        relative = action.get("path")
        destination = action.get("destination")
        if operation not in {"rename", "move", "copy", "delete"}:
            return False
        if not isinstance(relative, str) or not 0 < len(relative) <= 500 or relative.strip() != relative:
            return False
        if operation in {"rename", "move", "copy"}:
            return isinstance(destination, str) and 0 < len(destination) <= 500 and destination.strip() == destination
        return destination is None
    if kind == "file_list":
        return isinstance(action.get("path", ""), str) and len(action.get("path", "")) <= 500
    if kind == "file_read":
        return isinstance(action.get("path"), str) and 0 < len(action["path"]) <= 500
    if kind == "file_search":
        query = action.get("query")
        relative = action.get("path", "")
        limit = action.get("limit", 20)
        return isinstance(relative, str) and len(relative) <= 500 and isinstance(query, str) and 0 < len(query.strip()) <= 120 and isinstance(limit, int) and not isinstance(limit, bool) and 1 <= limit <= 50
    if kind == "file_write":
        relative = action.get("path")
        content = action.get("content")
        overwrite = action.get("overwrite", False)
        return (isinstance(relative, str) and 0 < len(relative) <= 500 and
                isinstance(content, str) and len(content) <= 256_000 and
                isinstance(overwrite, bool))
    if kind in {"tap", "double_click", "right_click", "swipe"}:
        keys = ("x", "y") if kind in {"tap", "double_click", "right_click"} else ("x1", "y1", "x2", "y2")
        try:
            values = [action[k] for k in keys]
            return all(type(value) in (int, float) and 0.0 <= value <= 1.0 for value in values)
        except (KeyError, TypeError, ValueError):
            return False
    if kind == "type":
        text = action.get("text")
        return isinstance(text, str) and 0 < len(text) <= 500 and not SENSITIVE_INPUT.search(text)
    if kind == "click_text":
        label = action.get("label", action.get("text"))
        return isinstance(label, str) and 0 < len(label.strip()) <= 120 and label.strip() == label
    if kind == "scroll":
        amount = action.get("amount", -3)
        return isinstance(amount, (int, float)) and not isinstance(amount, bool) and -10 <= amount <= 10 and amount != 0
    return kind in {"back", "home", "ocr", "offline_chat", "key_press"}


def resolve_unique_choice_target(candidates, label, control_kind):
    """Resolve one visible, enabled, non-sensitive native browser choice control."""
    if not isinstance(label, str) or not 1 <= len(label.strip()) <= 100 or label.strip() != label:
        return None
    if control_kind not in {"dropdown", "checkbox", "radio"} or SENSITIVE_INPUT.search(label):
        return None
    wanted = " ".join(label.casefold().split())
    matches = []
    for item in candidates:
        if not item.get("visible") or not item.get("enabled"):
            continue
        if item.get("control_kind") != control_kind:
            continue
        metadata = " ".join(str(item.get(key, "")) for key in (
            "name", "help_text", "automation_id", "context"
        ))
        if SENSITIVE_INPUT.search(metadata):
            continue
        names = [" ".join(str(item.get(key, "")).casefold().split()) for key in (
            "name", "help_text", "automation_id"
        ) if item.get(key)]
        if wanted in names:
            matches.append((2, item))
        elif any(re.search(r"(?<![\w])" + re.escape(wanted) + r"(?![\w])", name) for name in names):
            matches.append((1, item))
        elif item.get("context") and re.search(
            r"(?<![\w])" + re.escape(wanted) + r"(?![\w])",
            " ".join(str(item["context"]).casefold().split())
        ):
            matches.append((0, item))
    exact = [item for score, item in matches if score == 2]
    if exact:
        matches = exact
    elif matches:
        best = max(score for score, _item in matches)
        matches = [item for score, item in matches if score == best]
    return matches[0] if len(matches) == 1 else None


def default_pc_action_journal_path() -> Path:
    """Keep only action IDs and bounded outcome codes in the current user's app-data folder."""
    base = Path(os.environ.get("APPDATA") or (Path.home() / ".local" / "share"))
    folder = base / "ShraddhaAI"
    folder.mkdir(parents=True, exist_ok=True)
    return folder / "pc_action_journal.sqlite3"


class PcActionJournal:
    """Crash-safe, cross-process replay protection for paired-PC side effects.

    The action ID is claimed before any UI/desktop effect. A process restart therefore
    cannot replay an action whose outcome may be uncertain. We intentionally retain
    the compact ID ledger instead of evicting old IDs and reopening a replay window.
    """
    def __init__(self, path):
        self.path = str(path)
        Path(self.path).parent.mkdir(parents=True, exist_ok=True)
        with closing(sqlite3.connect(self.path, timeout=5)) as db:
            db.execute("PRAGMA journal_mode=WAL")
            db.execute("""
                CREATE TABLE IF NOT EXISTS pc_actions (
                    sender_id TEXT NOT NULL,
                    action_id TEXT NOT NULL,
                    action_kind TEXT NOT NULL,
                    state TEXT NOT NULL,
                    outcome_code TEXT NOT NULL DEFAULT '',
                    evidence_sha256 TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY(sender_id, action_id)
                )
            """)
            columns = {row[1] for row in db.execute("PRAGMA table_info(pc_actions)").fetchall()}
            if "evidence_sha256" not in columns:
                db.execute("ALTER TABLE pc_actions ADD COLUMN evidence_sha256 TEXT NOT NULL DEFAULT ''")
            # A new process cannot know whether an in-flight desktop side effect completed.
            # Mark it uncertain before accepting any new remote command; never replay it.
            db.execute(
                "UPDATE pc_actions SET state='uncertain', updated_at=? WHERE state='running'",
                (int(time.time()),)
            )
            db.commit()

    def claim(self, sender_id: str, action_id: str, action_kind: str) -> bool:
        if (not isinstance(sender_id, str) or not 1 <= len(sender_id) <= 80 or
                not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id or "") or
                not isinstance(action_kind, str) or not 1 <= len(action_kind) <= 32):
            return False
        now = int(time.time())
        try:
            with closing(sqlite3.connect(self.path, timeout=5)) as db:
                db.execute(
                    "INSERT INTO pc_actions(sender_id,action_id,action_kind,state,created_at,updated_at) VALUES(?,?,?,'running',?,?)",
                    (sender_id, action_id, action_kind, now, now)
                )
                db.commit()
            return True
        except sqlite3.IntegrityError:
            return False

    def finish(self, sender_id: str, action_id: str, outcome_code: str) -> bool:
        if not isinstance(outcome_code, str) or not re.fullmatch(r"[A-Za-z0-9_:-]{1,160}", outcome_code):
            return False
        # A dispatched action without verified postconditions may already have
        # changed the desktop. Keep it in recovery instead of silently clearing
        # the startup gate; only definitive verified/rejected outcomes are terminal.
        terminal = outcome_code in {"verified", "rejected"}
        next_state = "finished" if terminal else "uncertain"
        with closing(sqlite3.connect(self.path, timeout=5)) as db:
            cursor = db.execute(
                "UPDATE pc_actions SET state=?, outcome_code=?, updated_at=? "
                "WHERE sender_id=? AND action_id=? AND state='running'",
                (next_state, outcome_code, int(time.time()), sender_id, action_id)
            )
            db.commit()
            return cursor.rowcount == 1

    def reconcile(self, sender_id: str, action_id: str, outcome_code: str, evidence_sha256: str) -> bool:
        """Record a fresh operator-observed result; never execute or replay the action."""
        if (not isinstance(outcome_code, str) or
                not re.fullmatch(r"(?:observed_completed|observed_failed)", outcome_code) or
                not isinstance(evidence_sha256, str) or
                not re.fullmatch(r"[0-9a-fA-F]{64}", evidence_sha256)):
            return False
        with closing(sqlite3.connect(self.path, timeout=5)) as db:
            cursor = db.execute(
                "UPDATE pc_actions SET state='reconciled', outcome_code=?, evidence_sha256=?, updated_at=? "
                "WHERE sender_id=? AND action_id=? AND state='uncertain'",
                (outcome_code, evidence_sha256.lower(), int(time.time()), sender_id, action_id)
            )
            db.commit()
            return cursor.rowcount == 1

    def uncertain_count(self) -> int:
        with closing(sqlite3.connect(self.path, timeout=5)) as db:
            row = db.execute("SELECT COUNT(*) FROM pc_actions WHERE state='uncertain'").fetchone()
        return int(row[0])

    def list_uncertain(self):
        with closing(sqlite3.connect(self.path, timeout=5)) as db:
            rows = db.execute(
                "SELECT sender_id,action_id,action_kind,created_at FROM pc_actions "
                "WHERE state='uncertain' ORDER BY created_at ASC LIMIT 500"
            ).fetchall()
        return [
            {"sender_id": row[0], "action_id": row[1], "action_kind": row[2], "created_at": row[3]}
            for row in rows
        ]

    def get(self, sender_id: str, action_id: str):
        with closing(sqlite3.connect(self.path, timeout=5)) as db:
            row = db.execute(
                "SELECT action_kind,state,outcome_code FROM pc_actions WHERE sender_id=? AND action_id=?",
                (sender_id, action_id)
            ).fetchone()
        return None if row is None else {"action_kind": row[0], "state": row[1], "outcome_code": row[2]}


CRITICAL_STARTUP_HEALTH_COMPONENTS = frozenset({
    "pc-action-journal",
    "pc-action-recovery",
    "universal-command-journal",
})


def inspect_pc_startup_health(action_journal, command_endpoint, file_root=""):
    """Inspect app-owned journals and the optional user-approved file root before remote actions."""
    results = []

    def check_sqlite(name, path, required_table):
        try:
            with closing(sqlite3.connect(str(path), timeout=5)) as db:
                integrity = db.execute("PRAGMA integrity_check").fetchone()
                table = db.execute(
                    "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                    (required_table,)
                ).fetchone()
            healthy = bool(integrity and integrity[0] == "ok" and table)
            results.append({
                "component": name, "healthy": healthy,
                "detail": "integrity and required table verified" if healthy else "database integrity/schema check failed"
            })
        except Exception:
            results.append({
                "component": name, "healthy": False,
                "detail": "database unavailable; no automatic repair or replay attempted"
            })

    check_sqlite("pc-action-journal", action_journal.path, "pc_actions")
    try:
        uncertain = action_journal.uncertain_count()
        results.append({
            "component": "pc-action-recovery",
            "healthy": uncertain == 0,
            "detail": (
                "No interrupted PC actions require review."
                if uncertain == 0 else
                f"{uncertain} interrupted action(s) have uncertain outcomes; inspect target apps manually. No action was replayed."
            )
        })
    except Exception:
        results.append({
            "component": "pc-action-recovery", "healthy": False,
            "detail": "Uncertain PC action count unavailable; preserve the journal and do not retry prior actions."
        })
    endpoint_path = getattr(getattr(command_endpoint, "_client", None), "journal_path", "")
    if endpoint_path:
        check_sqlite("universal-command-journal", endpoint_path, "browser_command_receipts")
    else:
        results.append({
            "component": "universal-command-journal", "healthy": False,
            "detail": "endpoint journal path unavailable"
        })

    if file_root:
        try:
            raw_root = Path(file_root).expanduser()
            if any(part.is_symlink() for part in (raw_root, *raw_root.parents)):
                raise ValueError("symbolic-link path")
            root = raw_root.resolve(strict=True)
            healthy = root.is_dir() and os.access(root, os.R_OK | os.W_OK)
            results.append({
                "component": "approved-file-root", "healthy": healthy,
                "detail": "approved root is readable/writable" if healthy else "approved root is unavailable or not writable"
            })
        except Exception:
            results.append({
                "component": "approved-file-root", "healthy": False,
                "detail": "approved root unavailable; file operations will be disabled"
            })
    else:
        results.append({
            "component": "approved-file-root", "healthy": True,
            "detail": "not configured; file operations remain disabled"
        })

    is_windows = platform.system() == "Windows"
    results.append({
        "component": "windows-ui-automation",
        "healthy": is_windows,
        "detail": "Windows UI Automation platform available" if is_windows else "Windows-only UI Automation actions are unavailable on this OS"
    })
    return results


def merge_remote_action_protocol_response(result_payload: dict, protocol_response: dict,
                                              action_id: str, action_kind: str) -> dict:
    """Bind Android's boolean success flag to verified shared-v1 evidence only."""
    if (not isinstance(result_payload, dict) or
            not isinstance(action_id, str) or
            not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id) or
            not isinstance(action_kind, str) or action_kind not in SUPPORTED_ACTIONS):
        raise ValueError("invalid_remote_action_result_binding")
    if (not isinstance(protocol_response, dict) or
            protocol_response.get("commandId") != action_id or
            protocol_response.get("outcome") not in {"ACCEPTED", "EXECUTED_UNVERIFIED", "VERIFIED", "REJECTED", "UNKNOWN"}):
        raise ValueError("remote_action_result_command_id_mismatch")
    response = CommandResponse.from_wire(protocol_response)
    if response is None or response.commandId != action_id:
        raise ValueError("remote_action_result_command_id_mismatch")
    if response.outcome == "VERIFIED" and not response.may_report_success():
        response = CommandResponse(
            action_id, "EXECUTED_UNVERIFIED", "verified_outcome_missing_valid_evidence", ()
        )
    merged = dict(result_payload)
    merged.update(response.to_wire())
    merged["action_kind"] = action_kind
    # Local dispatch acceptance is not proof that the target postcondition held.
    merged["ok"] = response.may_report_success()
    return merged


def pc_dispatch_result_is_definite_rejection(result: object) -> bool:
    """Recognize explicit pre-effect blocks and local-user rejections only."""
    lowered = str(result).strip().casefold()
    if lowered.endswith("_rejected_by_pc_user"):
        return True
    # Do not classify generic errors/timeouts as rejection: an exception may
    # occur after a click, write, scroll, or other external side effect.
    return lowered.startswith((
        "blocked", "denied", "unsupported", "invalid", "refused", "cancelled",
        "no_match", "ambiguous", "permission_denied", "not_executed",
        "typing_rejected", "typing_blocked",
    ))


def pc_action_journal_outcome(protocol_outcome: object, result_ok: object) -> str:
    """Map protocol outcomes to durable local terminal/recovery states."""
    if protocol_outcome == "VERIFIED" and result_ok is True:
        return "verified"
    if protocol_outcome == "REJECTED":
        return "rejected"
    if protocol_outcome == "UNKNOWN":
        return "unknown"
    if protocol_outcome == "EXECUTED_UNVERIFIED":
        return "accepted_unverified"
    return "not_verified"


def build_remote_action_result_payload(action_kind: str, result: str) -> dict:
    """Match Android's authenticated result contract; acceptance is not target verification."""
    safe_result = str(result)[:14000]
    lowered = safe_result.strip().casefold()
    failure_prefixes = (
        "blocked", "denied", "action_error:", "failed", "error:", "unsupported",
        "unavailable", "invalid", "refused", "cancelled", "no_match", "ambiguous",
        "file_read_failed", "file_write_failed", "screenshot_capture_unavailable",
        "screenshot_save_failed", "clipboard_empty_or_not_text", "app_launch_failed",
        "permission_denied", "not_found", "not_ready", "not_executed",
        "typing_rejected_by_pc_user", "user_cancelled"
    )
    failure_markers = ("_failed", "_unavailable", "_denied", "_blocked")
    accepted = not lowered.startswith(failure_prefixes) and not any(marker in lowered for marker in failure_markers)
    return {
        # "ok" is retained for the existing Android transport contract. It means
        # the companion accepted/executed the local command, not that the target
        # application independently verified its postcondition.
        "ok": accepted,
        "outcome": "ACCEPTED" if accepted else "REJECTED",
        "action_kind": str(action_kind)[:32],
        "result": safe_result
    }


def remote_action_approval_summary(action: dict) -> str:
    """Show the Windows user bounded, sanitized details before one-shot approval."""
    if not isinstance(action, dict):
        return "Invalid action payload — it will not be executed."
    kind = str(action.get("kind", "unknown"))[:32]
    details = {
        "tap": lambda: f"Position: ({normalize_point(action.get('x')):.2f}, {normalize_point(action.get('y')):.2f})",
        "double_click": lambda: f"Double-click position: ({normalize_point(action.get('x')):.2f}, {normalize_point(action.get('y')):.2f})",
        "right_click": lambda: f"Right-click position: ({normalize_point(action.get('x')):.2f}, {normalize_point(action.get('y')):.2f})",
        "swipe": lambda: f"From ({normalize_point(action.get('x1')):.2f}, {normalize_point(action.get('y1')):.2f}) to ({normalize_point(action.get('x2')):.2f}, {normalize_point(action.get('y2')):.2f})",
        "scroll": lambda: f"Scroll amount: {action.get('amount', -3)}",
        "home": lambda: "Show the Windows desktop.",
        "back": lambda: "Send the Back shortcut to the active window.",
        "key_press": lambda: ("Close the active window; save unsaved work first (local confirmation required)."
            if action.get("chord") == "alt+f4" else
            "Keyboard shortcut: " + str(action.get("chord", ""))[:40]),
        "type": lambda: "Target field: " + redact_ocr_text(str(action.get("target", "")))[:100] +
            " | text: " + (redact_ocr_text(str(action.get("text", "")))[:180] or "[empty or sensitive text]"),
        "click_text": lambda: "Visible control label: " + redact_ocr_text(str(action.get("label", action.get("text", ""))))[:120] +
            (" | context: " + redact_ocr_text(str(action.get("requiredContextText", "")))[:120] if action.get("requiredContextText") else "") +
            (" | message: " + redact_ocr_text(str(action.get("expectedMessageText", "")))[:180] if action.get("expectedMessageText") else ""),
        "ocr_click": lambda: "Find and click one exact visible OCR text line: " + redact_ocr_text(str(action.get("label", "")))[:100],
        "ocr_double_click": lambda: "Find and double-click one exact visible OCR text line: " + redact_ocr_text(str(action.get("label", "")))[:100],
        "ocr_right_click": lambda: "Find and right-click one exact visible OCR text line: " + redact_ocr_text(str(action.get("label", "")))[:100],
        "ocr_drag": lambda: "Drag the unique visible item " + redact_ocr_text(str(action.get("source_label", "")))[:100] + " to " + redact_ocr_text(str(action.get("target_label", "")))[:100],
        "open_app": lambda: "Application: " + str(action.get("name", ""))[:80],
        "file_list": lambda: "List folder: " + str(action.get("path", "."))[:180],
        "file_read": lambda: "Read text file: " + str(action.get("path", ""))[:180],
        "file_open": lambda: "Open file with its default Windows application: " + str(action.get("path", ""))[:180],
        "file_search": lambda: "Search " + str(action.get("path", "."))[:120] + " for " + redact_ocr_text(str(action.get("query", "")))[:100],
        "file_write": lambda: "Write file: " + str(action.get("path", ""))[:160] +
            f" | {len(str(action.get('content', '')))} characters | overwrite={bool(action.get('overwrite', False))} | preview: " +
            redact_ocr_text(str(action.get("content", "")))[:120],
        "folder_create": lambda: "Create folder inside approved root: " + str(action.get("path", ""))[:180],
        "folder_open": lambda: "Open folder in File Explorer: " + str(action.get("path", ""))[:180],
        "file_manage": lambda: "File operation: " + str(action.get("operation", ""))[:12] + " " + str(action.get("path", ""))[:150] + (" -> " + str(action.get("destination", ""))[:150] if action.get("destination") else ""),
        "offline_chat": lambda: "Offline AI prompt: " + redact_ocr_text(str(action.get("prompt", "")))[:160],
        "code_assistant": lambda: "Code assistant prompt: " + redact_ocr_text(str(action.get("prompt", "")))[:160],
        "media_control": lambda: "Media command: " + str(action.get("command", ""))[:40],
        "system_control": lambda: {
            "shutdown": "Shut down this Windows PC (local confirmation required).",
            "restart": "Restart this Windows PC (local confirmation required).",
            "wifi_settings": "Open Windows Wi-Fi settings; the user changes the switch.",
            "bluetooth_settings": "Open Windows Bluetooth settings; the user changes the switch.",
            "network_settings": "Open Windows network settings.",
            "airplane_mode_settings": "Open Windows Airplane Mode settings; availability depends on hardware/Windows."
        }.get(str(action.get("command", "")), "System command: " + str(action.get("command", ""))[:40]),
        "screenshot": lambda: "Capture active non-sensitive window and save screenshot locally.",
        "ocr": lambda: "Read and redact text from the active non-sensitive window.",
        "clipboard_transform": lambda: "Clipboard operation: " + str(action.get("operation", ""))[:40],
        "web_search": lambda: "Search query: " + redact_ocr_text(str(action.get("query", "")))[:140],
        "browser_open": lambda: "Open public HTTPS page in the default browser: " + str(action.get("url", ""))[:240],
        "browser_fill": lambda: "Fill the unique browser field " + str(action.get("label", ""))[:100] + " with: " + redact_ocr_text(str(action.get("value", "")))[:120],
        "browser_choice": lambda: "Set the unique browser " + str(action.get("control", "")) + " control " + str(action.get("label", ""))[:100] + " to " + redact_ocr_text(str(action.get("choice", "")))[:80] + ". The companion will not click Submit; the website may react or auto-submit.",
        "hardware_status": lambda: "Read basic PC hardware status (OS, CPU count, memory and disk capacity).",
    }
    try:
        detail = details[kind]() if kind in details else "Unsupported action kind."
    except Exception:
        detail = "Action details could not be safely summarized."
    return ("Action: " + kind + "\n" + detail).strip()[:700]


def resolve_unique_ocr_line(data: dict, label: str) -> tuple[int, int, int, int] | None:
    """Return one exact OCR line bounding box; zero or multiple matches fail closed."""
    wanted = " ".join(str(label).casefold().split())
    if not wanted or not isinstance(data, dict):
        return None
    required = ("text", "conf", "left", "top", "width", "height", "block_num", "par_num", "line_num")
    if any(key not in data for key in required):
        return None
    try:
        count = len(data["text"])
        if any(len(data[key]) != count for key in required):
            return None
        lines = {}
        for index in range(count):
            word = " ".join(str(data["text"][index]).split())
            if not word:
                continue
            try:
                confidence = float(data["conf"][index])
                left, top = int(data["left"][index]), int(data["top"][index])
                width, height = int(data["width"][index]), int(data["height"][index])
                block, paragraph, line = (int(data[key][index]) for key in ("block_num", "par_num", "line_num"))
            except (TypeError, ValueError):
                continue
            if confidence < 45 or left < 0 or top < 0 or width <= 0 or height <= 0:
                continue
            key = (block, paragraph, line)
            entry = lines.setdefault(key, {"words": [], "left": left, "top": top, "right": left + width, "bottom": top + height})
            entry["words"].append(word)
            entry["left"] = min(entry["left"], left)
            entry["top"] = min(entry["top"], top)
            entry["right"] = max(entry["right"], left + width)
            entry["bottom"] = max(entry["bottom"], top + height)
        matches = []
        for entry in lines.values():
            line_text = " ".join(entry["words"]).casefold()
            if line_text == wanted:
                matches.append((entry["left"], entry["top"], entry["right"], entry["bottom"]))
        return matches[0] if len(matches) == 1 else None
    except Exception:
        return None


def resolve_unique_edit_target(candidates: list[dict], label: str) -> dict | None:
    """Resolve one editable UIA field by exact or unique whole-word semantic label."""
    wanted = " ".join(str(label).casefold().split())
    if not wanted or not isinstance(candidates, list):
        return None
    exact, descriptive = [], []
    for item in candidates:
        if not isinstance(item, dict) or item.get("visible") is not True or item.get("enabled") is not True:
            continue
        if item.get("is_password") is True:
            continue
        names = [
            item.get("name", ""), item.get("help_text", ""),
            item.get("automation_id", ""), item.get("context", "")
        ]
        metadata_text = " ".join(str(value or "") for value in names)
        if SENSITIVE_INPUT.search(metadata_text):
            continue
        normalized = [" ".join(str(value or "").casefold().split()) for value in names if value]
        if wanted in normalized:
            exact.append(item)
        elif any(re.search(r"(?<![\w])" + re.escape(wanted) + r"(?![\w])", value) for value in normalized):
            descriptive.append(item)
    matches = exact if exact else descriptive
    return matches[0] if len(matches) == 1 else None


def resolve_unique_text_target(candidates: list[dict], label: str, context: str = "") -> dict | None:
    """Resolve one exact visible UIA label, optionally scoped to its named ancestor context."""
    wanted = " ".join(label.casefold().split())
    wanted_context = " ".join(context.casefold().split())
    if not wanted:
        return None
    matches = []
    allowed = {"Button", "Hyperlink", "TabItem", "MenuItem", "CheckBox", "RadioButton"}
    for item in candidates:
        name = " ".join(str(item.get("name", "")).casefold().split())
        candidate_context = " ".join(str(item.get("context", "")).casefold().split())
        if (item.get("control_type") in allowed and item.get("visible") is True and
                name == wanted and
                (not wanted_context or wanted_context in candidate_context)):
            matches.append(item)
    return matches[0] if len(matches) == 1 else None


def safe_relative_path(root: str, relative: str):
    """Resolve only a relative path below the approved root; reject traversal and symlink components."""
    from pathlib import Path
    base = Path(root).expanduser().resolve()
    raw_text = relative or "."
    if not isinstance(raw_text, str):
        raise ValueError("Approved workspace paths must be text")
    import unicodedata
    if any(
        ord(char) < 32 or ord(char) == 127 or
        (unicodedata.category(char) == "Cf" and char not in {"\\u200c", "\\u200d"})
        for char in raw_text
    ):
        raise ValueError("Control and deceptive formatting characters are not allowed in approved workspace paths")
    raw = Path(raw_text)
    if raw.is_absolute() or bool(raw.drive) or any(part == ".." for part in raw.parts) or ".shraddha-backups" in raw.parts:
        raise ValueError("Only relative paths inside the approved file root are allowed")
    if any(SENSITIVE_FILE_PATH.search(part) for part in raw.parts if part not in {"", "."}):
        raise ValueError("Sensitive-named files; sensitive-named paths are blocked from the remote workspace")
    candidate = base
    for part in raw.parts:
        if part in {"", "."}:
            continue
        candidate = candidate / part
        if candidate.is_symlink():
            raise ValueError("Symlinks are not allowed in the approved file workspace")
    resolved = candidate.resolve()
    if resolved != base and base not in resolved.parents:
        raise ValueError("Path escapes the approved file root")
    return base, resolved


def create_safe_folder(root: str, relative: str) -> dict:
    """Create one new folder strictly below the user's approved root."""
    base, candidate = safe_relative_path(root, relative)
    if candidate == base:
        raise ValueError("A named child folder is required")
    if SENSITIVE_FILE_PATH.search(candidate.name):
        raise ValueError("Sensitive-named folders cannot be created remotely")
    if not candidate.parent.exists() or not candidate.parent.is_dir():
        raise ValueError("Parent folder must already exist inside the approved root")
    if candidate.exists():
        raise FileExistsError("Folder already exists")
    candidate.mkdir()
    return {"status": "folder_created", "path": candidate.relative_to(base).as_posix()}


def manage_safe_file(root: str, operation: str, relative: str, destination: str = "") -> dict:
    """Copy regular files or rename/move/delete one item inside the approved root without overwriting or recursive deletion."""
    import shutil
    base, source = safe_relative_path(root, relative)
    if source == base or not source.exists() or source.is_symlink():
        raise ValueError("A real child file or folder inside the approved root is required")
    if SENSITIVE_FILE_PATH.search(source.name):
        raise ValueError("Sensitive-named files and folders cannot be managed remotely")
    if operation == "delete":
        if source.is_dir():
            source.rmdir()  # only empty folders; never recursively delete user data
        elif source.is_file():
            source.unlink()
        else:
            raise ValueError("Only regular files and empty folders can be deleted")
        if source.exists():
            raise OSError("Delete result could not be verified")
        return {"status": "deleted", "path": source.relative_to(base).as_posix(), "verified": True}
    if operation not in {"rename", "move", "copy"}:
        raise ValueError("Unsupported file operation")
    _, target = safe_relative_path(root, destination)
    if SENSITIVE_FILE_PATH.search(target.name):
        raise ValueError("Sensitive-named destinations are blocked")
    if target == base or target == source:
        raise ValueError("A different destination inside the approved root is required")
    if not target.parent.exists() or not target.parent.is_dir():
        raise ValueError("Destination folder must already exist")
    if target.exists() or target.is_symlink():
        raise FileExistsError("Destination already exists; overwrite is not allowed")
    if operation == "rename" and target.parent != source.parent:
        raise ValueError("Rename destination must stay in the same folder; use move to change folders")
    if operation == "copy":
        if not source.is_file():
            raise ValueError("Copy currently supports regular files only; folder copy is disabled to avoid recursive data duplication")
        source_stat = source.stat()
        if source_stat.st_size > 100 * 1024 * 1024:
            raise ValueError("Copy is limited to regular files up to 100 MB")
        # Exclusive creation closes the check-then-write race: an existing destination is never overwritten.
        created_destination = False
        digest = hashlib.sha256()
        copied = 0
        try:
            with source.open("rb") as source_stream, target.open("xb") as target_stream:
                created_destination = True
                while True:
                    chunk = source_stream.read(1024 * 1024)
                    if not chunk:
                        break
                    target_stream.write(chunk)
                    digest.update(chunk)
                    copied += len(chunk)
                target_stream.flush()
                os.fsync(target_stream.fileno())
            current_source = source.stat()
            expected_digest = digest.hexdigest()
            actual_digest = hashlib.sha256(target.read_bytes()).hexdigest()
            if (copied != source_stat.st_size or current_source.st_size != source_stat.st_size or
                    current_source.st_mtime_ns != source_stat.st_mtime_ns or
                    target.stat().st_size != copied or actual_digest != expected_digest):
                raise OSError("Copied file failed size or SHA-256 verification")
            shutil.copystat(source, target, follow_symlinks=False)
        except Exception:
            # Never remove a pre-existing destination when exclusive creation fails.
            if created_destination:
                try:
                    if target.is_file() and not target.is_symlink():
                        target.unlink()
                except OSError:
                    pass
            raise
        return {"status": "copied", "path": source.relative_to(base).as_posix(),
                "destination": target.relative_to(base).as_posix(), "bytes": copied,
                "sha256": expected_digest, "verified": True}
    os.rename(str(source), str(target))
    if not target.exists() or target.is_symlink() or source.exists():
        raise OSError("Move/rename result could not be verified")
    return {"status": operation + "d", "path": source.relative_to(base).as_posix(),
            "destination": target.relative_to(base).as_posix(), "verified": True}


def list_safe_files(root: str, relative: str = "") -> list[dict]:
    _, folder = safe_relative_path(root, relative or ".")
    if not folder.exists() or not folder.is_dir():
        raise ValueError("Folder does not exist")
    import heapq
    results = []
    # Keep memory bounded even if one approved folder contains a very large number of entries.
    for item in heapq.nsmallest(100, folder.iterdir(), key=lambda p: p.name.casefold()):
        if item.is_symlink() or item.name == ".shraddha-backups" or SENSITIVE_FILE_PATH.search(item.name):
            continue
        results.append({"name": item.name[:180], "type": "folder" if item.is_dir() else "file",
                        "size": item.stat().st_size if item.is_file() else 0})
    return results


def read_safe_text_file(root: str, relative: str) -> str:
    _, candidate = safe_relative_path(root, relative)
    if not candidate.is_file():
        raise ValueError("Only regular files can be read")
    if candidate.suffix.lower() not in {".txt", ".md", ".csv", ".json", ".log", ".py", ".js", ".kt", ".html", ".css", ".xml", ".yaml", ".yml"}:
        raise ValueError("File type is not allowed for text preview")
    if candidate.stat().st_size > 256_000:
        raise ValueError("File exceeds 256 KB preview limit")
    raw = candidate.read_text(encoding="utf-8", errors="replace")
    return redact_ocr_text(raw)[:256_000]


def write_safe_text_file(root: str, relative: str, content: str, overwrite: bool = False) -> dict:
    """Atomically create/update one approved text file; updates always keep a local backup."""
    import hashlib
    import os
    import shutil
    import tempfile
    from pathlib import Path

    if not isinstance(content, str) or len(content) > 256_000:
        raise ValueError("Text/code content must be at most 256 KB")
    base, candidate = safe_relative_path(root, relative)
    allowed = {".txt", ".md", ".csv", ".json", ".log", ".py", ".js", ".kt", ".html", ".css", ".xml", ".yaml", ".yml"}
    if candidate == base or candidate.suffix.lower() not in allowed:
        raise ValueError("Only named text/code files with an approved extension can be written")
    if SENSITIVE_FILE_PATH.search(candidate.name) or SENSITIVE_INPUT.search(content):
        raise ValueError("Sensitive-named files or credential-like content cannot be written remotely")
    if not candidate.parent.exists() or not candidate.parent.is_dir():
        raise ValueError("Parent folder must already exist inside the approved root")
    if candidate.exists() and not overwrite:
        raise FileExistsError("File already exists; explicit overwrite approval is required")
    if candidate.exists() and not candidate.is_file():
        raise ValueError("Only regular files can be replaced")
    if candidate.exists() and candidate.stat().st_size > 256_000:
        raise ValueError("Existing file exceeds the 256 KB safe-edit limit")

    backup_relative = ""
    if candidate.exists():
        backup_dir = base / ".shraddha-backups"
        if backup_dir.is_symlink():
            raise ValueError("Backup directory cannot be a symlink")
        backup_dir.mkdir(exist_ok=True)
        relative_key = candidate.relative_to(base).as_posix().encode("utf-8")
        stamp = time.strftime("%Y%m%d_%H%M%S")
        backup_name = hashlib.sha256(relative_key).hexdigest()[:16] + "_" + stamp + candidate.suffix + ".bak"
        backup_path = backup_dir / backup_name
        if backup_path.exists():
            backup_path = backup_dir / (hashlib.sha256(relative_key).hexdigest()[:16] + "_" + str(time.time_ns()) + candidate.suffix + ".bak")
        shutil.copy2(candidate, backup_path)
        backup_relative = backup_path.relative_to(base).as_posix()

    temp_path = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", newline="", delete=False,
                                         dir=str(candidate.parent), prefix=".shraddha-", suffix=".tmp") as handle:
            temp_path = Path(handle.name)
            handle.write(content)
            handle.flush()
            os.fsync(handle.fileno())
        if candidate.exists() and not overwrite:
            raise FileExistsError("File appeared during write; refusing to overwrite")
        os.replace(temp_path, candidate)
        temp_path = None
    finally:
        if temp_path is not None:
            try:
                temp_path.unlink(missing_ok=True)
            except OSError:
                pass
    return {"path": candidate.relative_to(base).as_posix(), "bytes": candidate.stat().st_size,
            "backup": backup_relative, "status": "file_written"}


def select_ocr_languages(available: list[str]) -> tuple[list[str], list[str]]:
    """Choose installed English/Hindi Tesseract packs and report missing languages."""
    installed = {str(item).strip().casefold() for item in available if isinstance(item, str)}
    requested = ["eng", "hin"]
    selected = [language for language in requested if language in installed]
    missing = [language for language in requested if language not in installed]
    return selected, missing


def redact_ocr_text(raw: str) -> str:
    """Redact likely credentials and long identifiers before OCR leaves the PC."""
    if not isinstance(raw, str):
        return ""
    sensitive = re.compile(
        r"(?i)password|passcode|one[ -]?time|otp|pin|cvv|security code|verification code|"
        r"account number|card number|expiry|expiration|secret key|recovery phrase|seed phrase|"
        r"पासवर्ड|ओटीपी|पिन|गुप्त कोड|सत्यापन कोड|खाता संख्या|कार्ड नंबर|यूपीआई|"
        r"बैंक|बँक|भुगतान|पेमेंट|खाता|खाते|कार्ड|वॉलेट|सुरक्षित|बँक खाते"
    )
    long_number = re.compile(r"(?<!\d)(?:\d[ -]?){4,}(?!\d)")
    output = []
    hide_next = 0
    for line in raw[:24000].splitlines()[:200]:
        value = line.strip()[:500]
        if not value:
            continue
        if sensitive.search(value):
            output.append("[संवेदनशील OCR पंक्ति छिपाई गई]")
            hide_next = 1
            continue
        if hide_next:
            output.append("[संवेदनशील जानकारी छिपाई गई]")
            hide_next -= 1
            continue
        value = long_number.sub("[अंक छिपाए गए]", value)
        output.append(value)
    return "\n".join(output)[:12000]


def search_safe_text_files(root: str, relative: str, query: str, limit: int = 20) -> list[dict]:
    """Search approved text files incrementally with traversal, depth, count and byte limits."""
    import os
    import stat
    from pathlib import Path

    base, folder = safe_relative_path(root, relative or ".")
    if not folder.exists() or not folder.is_dir():
        raise ValueError("Folder does not exist")
    if not isinstance(query, str):
        raise ValueError("Search query must be text")
    needle = query.strip().casefold()
    if not needle or len(needle) > 120:
        raise ValueError("Search query must be 1-120 characters")
    if not isinstance(limit, int) or isinstance(limit, bool) or not 1 <= limit <= 50:
        raise ValueError("Search result limit must be between 1 and 50")

    allowed = {".txt", ".md", ".csv", ".json", ".log", ".py", ".js", ".kt", ".html", ".css", ".xml", ".yaml", ".yml"}
    matches, visited, total_bytes = [], 0, 0
    stack = [(folder, 0)]
    while stack:
        current_path, depth = stack.pop()
        visited += 1
        if visited > 2_000:
            return matches
        try:
            with os.scandir(current_path) as entries:
                for entry in entries:
                    visited += 1
                    if visited > 2_000:
                        return matches
                    name = entry.name
                    if (name.startswith(".") or name == ".shraddha-backups" or
                            SENSITIVE_FILE_PATH.search(name) or entry.is_symlink()):
                        continue
                    try:
                        if entry.is_dir(follow_symlinks=False):
                            if depth < 3:
                                stack.append((Path(entry.path), depth + 1))
                            continue
                        if not entry.is_file(follow_symlinks=False):
                            continue
                        candidate = Path(entry.path)
                        if candidate.suffix.lower() not in allowed:
                            continue
                        resolved = candidate.resolve(strict=True)
                        resolved.relative_to(base)
                        file_stat = entry.stat(follow_symlinks=False)
                        if not stat.S_ISREG(file_stat.st_mode):
                            continue
                        size = file_stat.st_size
                        if size > 256_000 or total_bytes + size > 4_000_000:
                            continue
                        # Read a hard-capped byte range; a file growing after stat cannot bypass the limit.
                        with candidate.open("rb") as handle:
                            raw = handle.read(256_001)
                        if len(raw) > 256_000:
                            continue
                        total_bytes += len(raw)
                        content = redact_ocr_text(raw.decode("utf-8", errors="replace"))
                        index = content.casefold().find(needle)
                        if index >= 0:
                            start_index = max(0, index - 100)
                            end_index = min(len(content), index + len(needle) + 180)
                            matches.append({
                                "path": str(resolved.relative_to(base).as_posix())[:500],
                                "snippet": redact_ocr_text(content[start_index:end_index])[:400]
                            })
                            if len(matches) >= limit:
                                return matches
                    except (OSError, ValueError):
                        continue
        except OSError:
            continue
    return matches

def decode_screen_frame(packet: bytes) -> tuple[str, int, bytes]:
    """Reject the retired plaintext visual-frame protocol."""
    raise ValueError("Plaintext visual frames are disabled; use decode_encrypted_screen_frame")


def decode_encrypted_screen_frame(packet: bytes, peer_keys: dict, session_id: str,
                                  local_device_id: str, seen_sequences: dict) -> tuple[str, int, bytes]:
    """Authenticate and decrypt the relay's source-prefixed visual-frame v2 envelope."""
    import struct
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    if (not isinstance(session_id, str) or not E2E_SESSION_ID.fullmatch(session_id) or
            not isinstance(local_device_id, str) or not E2E_DEVICE_ID.fullmatch(local_device_id)):
        raise ValueError("Invalid visual-frame session or receiver identity")
    if (not isinstance(packet, (bytes, bytearray)) or
            len(packet) < 1 + 24 + 1 + 8 + 12 + 16 or
            len(packet) > 1 + 24 + 1 + 8 + 12 + 2_500_016):
        raise ValueError("Invalid, truncated or oversized encrypted visual frame")
    if not isinstance(peer_keys, dict) or not isinstance(seen_sequences, dict):
        raise ValueError("Invalid visual-frame peer or replay state")
    source_length = packet[0]
    if source_length != 24 or len(packet) < 1 + source_length + 1 + 8 + 12 + 16:
        raise ValueError("Invalid visual-frame source ID length")
    try:
        source_id = bytes(packet[1:1 + source_length]).decode("utf-8")
    except UnicodeDecodeError as exc:
        raise ValueError("Visual-frame source ID is invalid") from exc
    type_offset = 1 + source_length
    encoded_type = packet[type_offset]
    if encoded_type not in (0x81, 0x82):
        raise ValueError("Plaintext or unsupported visual frame type")
    frame_type = encoded_type & 0x7f
    sequence_offset = type_offset + 1
    sequence = struct.unpack_from(">Q", packet, sequence_offset)[0]
    if sequence < 1 or sequence > 0xffffffffffffffff:
        raise ValueError("Invalid visual-frame sequence")
    if not E2E_DEVICE_ID.fullmatch(source_id) or source_id == local_device_id:
        raise ValueError("Invalid visual-frame source identity")
    nonce_offset = sequence_offset + 8
    nonce = bytes(packet[nonce_offset:nonce_offset + 12])
    ciphertext = bytes(packet[nonce_offset + 12:])
    if len(ciphertext) < 16 or len(ciphertext) > 2_500_016:
        raise ValueError("Encrypted visual frame exceeds size limits")
    state = peer_keys.get(source_id)
    if not state or not state.get("local_confirmed") or not state.get("remote_confirmed"):
        raise ValueError("Visual-frame peer fingerprint is not mutually verified")
    sequence_key = (source_id, frame_type)
    if sequence <= seen_sequences.get(sequence_key, 0):
        raise ValueError("Replayed visual frame rejected")
    if not isinstance(state.get("key"), (bytes, bytearray)) or len(state["key"]) != 32:
        raise ValueError("Invalid visual-frame peer key")
    aad = f"{session_id}|{source_id}|{local_device_id}|visual_frame|{frame_type}|{sequence}".encode("utf-8")
    if len(aad) > 1_024:
        raise ValueError("Visual-frame associated data exceeds the supported size")
    jpeg = AESGCM(bytes(state["key"])).decrypt(nonce, ciphertext, aad)
    if len(jpeg) < 4 or len(jpeg) > 2_500_000 or jpeg[:2] != b"\xff\xd8" or jpeg[-2:] != b"\xff\xd9":
        raise ValueError("Decrypted visual frame is not a bounded JPEG")
    seen_sequences[sequence_key] = sequence
    return source_id, frame_type, jpeg


def show_phone_screen_frame(jpeg: bytes) -> None:
    """Display a received phone frame locally; requires the optional OpenCV package."""
    try:
        import cv2
        import numpy as np
    except ImportError as exc:
        raise RuntimeError("Install screen viewer dependency: python -m pip install -r requirements-qr.txt") from exc
    image = cv2.imdecode(np.frombuffer(jpeg, dtype=np.uint8), cv2.IMREAD_COLOR)
    if image is None:
        raise ValueError("Received screen JPEG could not be decoded")
    cv2.imshow("Shraddha AI - paired Android screen (Q to close preview)", image)
    cv2.waitKey(1)


def encode_screen_frame(jpeg: bytes, target_device_id: str = "") -> bytes:
    """Reject the retired plaintext sender protocol."""
    raise ValueError("Plaintext visual frames are disabled; use encode_encrypted_screen_frame")


def encode_encrypted_screen_frame(jpeg: bytes, target_device_id: str, peer_keys: dict,
                                  session_id: str, sender_device_id: str, sequence: int,
                                  frame_type: int = 1) -> bytes:
    """Create the relay's encrypted sender packet; the server only forwards opaque ciphertext."""
    import secrets
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    target = target_device_id.encode("utf-8") if isinstance(target_device_id, str) else b""
    if (not isinstance(jpeg, (bytes, bytearray)) or not jpeg or len(jpeg) > 2_500_000 or
            jpeg[:2] != b"\xff\xd8" or jpeg[-2:] != b"\xff\xd9" or
            not isinstance(target_device_id, str) or not E2E_DEVICE_ID.fullmatch(target_device_id) or
            not isinstance(session_id, str) or not E2E_SESSION_ID.fullmatch(session_id) or
            not isinstance(sender_device_id, str) or not E2E_DEVICE_ID.fullmatch(sender_device_id) or sender_device_id == target_device_id or
            not isinstance(sequence, int) or isinstance(sequence, bool) or not 1 <= sequence <= 0xffffffffffffffff or
            not isinstance(frame_type, int) or isinstance(frame_type, bool) or frame_type not in (1, 2)):
        raise ValueError("Invalid encrypted visual-frame fields")
    state = peer_keys.get(target_device_id)
    if not state or not state.get("local_confirmed") or not state.get("remote_confirmed"):
        raise RuntimeError("Visual sharing requires a mutually verified E2E peer")
    nonce = secrets.token_bytes(12)
    aad = f"{session_id}|{sender_device_id}|{target_device_id}|visual_frame|{frame_type}|{sequence}".encode("utf-8")
    if len(aad) > 1_024 or not isinstance(state.get("key"), (bytes, bytearray)) or len(state["key"]) != 32:
        raise ValueError("Invalid visual-frame AAD or peer key")
    ciphertext = AESGCM(bytes(state["key"])).encrypt(nonce, bytes(jpeg), aad)
    # Relay v2 frame wire format: source-id length, source id, typed-frame
    # marker, sequence, nonce, ciphertext. The receiver authenticates source.
    source = sender_device_id.encode("utf-8")
    return bytes((len(source),)) + source + bytes((0x80 | frame_type,)) + sequence.to_bytes(8, "big") + nonce + ciphertext


def _is_windows_host() -> bool:
    return os.name == "nt"


def _validated_window_rect(window) -> dict | None:
    """Validate platform-independent active-window title and geometry."""
    try:
        title = str(window.title or "").strip()
        if not title or is_sensitive_window(title) or bool(window.isMinimized):
            return None
        left, top = int(window.left), int(window.top)
        width, height = int(window.width), int(window.height)
        if width < 160 or height < 120 or width > 10000 or height > 10000:
            return None
        if left < 0 or top < 0:
            return None
        return {"left": left, "top": top, "width": width, "height": height}
    except Exception:
        return None


def safe_active_window_region(window) -> dict | None:
    """Return a bounded visible active-window rectangle; fail closed if unknown."""
    region = _validated_window_rect(window)
    if region is None:
        return None
    if not _is_windows_host():
        # Geometry is testable cross-platform; actual screen capture remains Windows-only.
        return region
    left, top, width, height = (region[key] for key in ("left", "top", "width", "height"))
    try:
        import ctypes
        from ctypes import wintypes
        class RECT(ctypes.Structure):
            _fields_ = [("left", wintypes.LONG), ("top", wintypes.LONG),
                        ("right", wintypes.LONG), ("bottom", wintypes.LONG)]
        class MONITORINFO(ctypes.Structure):
            _fields_ = [("cbSize", wintypes.DWORD), ("rcMonitor", RECT),
                        ("rcWork", RECT), ("dwFlags", wintypes.DWORD)]
        user32 = ctypes.WinDLL("user32", use_last_error=True)
        user32.MonitorFromWindow.argtypes = [wintypes.HWND, wintypes.DWORD]
        user32.MonitorFromWindow.restype = wintypes.HANDLE
        user32.GetMonitorInfoW.argtypes = [wintypes.HANDLE, ctypes.POINTER(MONITORINFO)]
        user32.GetMonitorInfoW.restype = wintypes.BOOL
        hwnd = wintypes.HWND(int(window._hWnd))
        monitor = user32.MonitorFromWindow(hwnd, 2)
        info = MONITORINFO()
        info.cbSize = ctypes.sizeof(info)
        if not monitor or not user32.GetMonitorInfoW(monitor, ctypes.byref(info)):
            return None
        bounds = info.rcMonitor
        if left < bounds.left or top < bounds.top or left + width > bounds.right or top + height > bounds.bottom:
            return None
        cloaked = wintypes.DWORD()
        dwm = ctypes.WinDLL("dwmapi")
        if dwm.DwmGetWindowAttribute(wintypes.HWND(int(window._hWnd)), 14,
                                     ctypes.byref(cloaked), ctypes.sizeof(cloaked)) == 0 and cloaked.value:
            return None
    except Exception:
        return None
    return region


def capture_screen_jpeg(max_width: int = 960, quality: int = 48) -> bytes | None:
    # Share only the active application window, never the entire desktop. If the
    # title/geometry cannot be read, stop sharing rather than guessing.
    try:
        import pygetwindow
        window = pygetwindow.getActiveWindow()
    except Exception:
        return None
    region = safe_active_window_region(window) if window else None
    if not region:
        return None
    import mss
    from PIL import Image
    try:
        with mss.mss() as capture:
            shot = capture.grab(region)
            image = Image.frombytes("RGB", shot.size, shot.rgb)
            image.thumbnail((max_width, 540))
            output = io.BytesIO()
            image.save(output, format="JPEG", quality=max(25, min(70, quality)), optimize=True)
            payload = output.getvalue()
            return payload if len(payload) <= 2_500_000 else None
    except Exception:
        return None


async def share_screen_loop(ws, fps: float, target_device_id: str, peer_keys: dict,
                           session_id: str, sender_device_id: str) -> None:
    interval = 1.0 / max(0.5, min(2.0, fps))
    sequence = 0
    while True:
        jpeg = await asyncio.to_thread(capture_screen_jpeg)
        state = peer_keys.get(target_device_id)
        if jpeg and state and state.get("local_confirmed") and state.get("remote_confirmed"):
            sequence += 1
            packet = encode_encrypted_screen_frame(
                jpeg, target_device_id, peer_keys, session_id, sender_device_id, sequence, frame_type=1
            )
            await ws.send(packet)
        await asyncio.sleep(interval)




FILE_CHUNK_BYTES = 48 * 1024
MAX_TRANSFER_BYTES = 100 * 1024 * 1024

def file_transfer_manifest(path: str) -> dict:
    from pathlib import Path
    import hashlib
    source = Path(path).expanduser().resolve()
    if source.is_symlink() or not source.is_file(): raise ValueError('Transfer source must be a regular file')
    size = source.stat().st_size
    if size < 1 or size > MAX_TRANSFER_BYTES: raise ValueError('File transfer is limited to 1 byte–100 MB')
    digest = hashlib.sha256()
    with source.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''): digest.update(block)
    return {'name': source.name[:120], 'size': size, 'sha256': digest.hexdigest(), 'chunkBytes': FILE_CHUNK_BYTES, 'chunks': (size + FILE_CHUNK_BYTES - 1) // FILE_CHUNK_BYTES}

def read_file_chunk(path: str, index: int) -> bytes:
    from pathlib import Path
    if not isinstance(index, int) or index < 0: raise ValueError('Invalid chunk index')
    source = Path(path).expanduser().resolve()
    if source.is_symlink() or not source.is_file() or source.stat().st_size > MAX_TRANSFER_BYTES: raise ValueError('Invalid transfer source')
    with source.open('rb') as stream:
        stream.seek(index * FILE_CHUNK_BYTES)
        data = stream.read(FILE_CHUNK_BYTES)
    if not data: raise ValueError('Chunk outside file')
    return data

def validate_missing_transfer_indexes(indexes, total: int) -> list[int]:
    if not isinstance(total, int) or isinstance(total, bool) or not 1 <= total <= 2200:
        raise ValueError('Invalid transfer chunk count')
    if not isinstance(indexes, list) or len(indexes) > total or len(indexes) > 2200:
        raise ValueError('Invalid resume index list')
    clean = []
    seen = set()
    for index in indexes:
        if not isinstance(index, int) or isinstance(index, bool) or not 0 <= index < total or index in seen:
            raise ValueError('Invalid or duplicate missing chunk index')
        seen.add(index)
        clean.append(index)
    return clean


def validate_transfer_chunk(index: int, total: int, encoded: str) -> bytes:
    import base64
    if not isinstance(index, int) or not isinstance(total, int) or total < 1 or total > 2200 or not 0 <= index < total: raise ValueError('Invalid chunk index')
    if not isinstance(encoded, str) or len(encoded) > 70000: raise ValueError('Chunk exceeds relay limit')
    try: data = base64.b64decode(encoded, validate=True)
    except Exception as exc: raise ValueError('Invalid base64 chunk') from exc
    if not data or len(data) > FILE_CHUNK_BYTES: raise ValueError('Invalid chunk size')
    return data
def windows_pick_file() -> str:
    import tkinter as tk
    from tkinter import filedialog
    root = tk.Tk(); root.withdraw(); root.attributes('-topmost', True)
    try: return filedialog.askopenfilename(title='Choose a file to send with Shraddha AI')
    finally: root.destroy()

def windows_save_file(name: str) -> str:
    import tkinter as tk
    from tkinter import filedialog
    root = tk.Tk(); root.withdraw(); root.attributes('-topmost', True)
    try: return filedialog.asksaveasfilename(title='Save incoming Shraddha AI file', initialfile=name, defaultextension='')
    finally: root.destroy()

def verify_transfer_file(path: str, expected_size: int, expected_sha256: str) -> bool:
    import hashlib
    from pathlib import Path
    source = Path(path)
    if not source.is_file() or source.stat().st_size != expected_size: return False
    digest = hashlib.sha256()
    with source.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''): digest.update(block)
    return digest.hexdigest() == expected_sha256.lower()

async def send_file_chunks(ws, target: str, transfer_id: str, path: str, indexes: list[int],
                           peer_keys: dict, session_id: str, sender_id: str) -> None:
    import base64
    paused = False
    try:
        import msvcrt
    except ImportError:
        msvcrt = None
    for position, index in enumerate(indexes):
        if msvcrt:
            while msvcrt.kbhit():
                if msvcrt.getwch().lower() == 'p': paused = not paused; print('File transfer', 'PAUSED' if paused else 'RESUMING')
            while paused:
                await asyncio.sleep(0.15)
                while msvcrt.kbhit():
                    if msvcrt.getwch().lower() == 'p': paused = not paused; print('File transfer', 'PAUSED' if paused else 'RESUMING')
        data = await asyncio.to_thread(read_file_chunk, path, index)
        await send_e2e_message(ws, peer_keys, session_id, sender_id, target, "file_transfer_chunk",
                               transfer_id, {"payload": base64.b64encode(data).decode('ascii')}, index=index)
        if position % 20 == 0: print(f"Sending file chunks: {position + 1}/{len(indexes)}")
        await asyncio.sleep(0.01)
    if msvcrt: print("Press P during transfer to pause/resume sending.")


def sanitize_clipboard_text(value: str) -> str:
    if not isinstance(value, str) or not value or len(value) > 20000: raise ValueError('Clipboard accepts 1–20,000 characters')
    if re.search(r'(?i)password|passcode|otp|one.time.code|cvv|pin|recovery phrase|seed phrase|पासवर्ड|ओटीपी|पिन|गुप्त कोड|बैंक|बँक|भुगतान|पेमेंट|यूपीआई|खाता|कार्ड|वॉलेट|सुरक्षित', value): raise ValueError('Sensitive clipboard content blocked')
    return value

def build_clipboard_payload(value: str) -> dict:
    import base64, hashlib
    clean = sanitize_clipboard_text(value)
    raw = clean.encode('utf-8')
    return {'payload': base64.b64encode(raw).decode('ascii'), 'sizeBytes': len(raw), 'sha256': hashlib.sha256(raw).hexdigest(), 'contentType': 'clipboard_text', 'fileName': 'clipboard.txt', 'mimeType': 'text/plain'}

def decode_clipboard_payload(message: dict) -> str:
    import base64, hashlib
    encoded = message.get('payload', '')
    if not isinstance(encoded, str) or len(encoded) > 30000: raise ValueError('Clipboard payload too large')
    raw = base64.b64decode(encoded, validate=True)
    if len(raw) != message.get('sizeBytes') or len(raw) > 20000: raise ValueError('Clipboard size mismatch')
    if hashlib.sha256(raw).hexdigest() != str(message.get('sha256', '')).lower(): raise ValueError('Clipboard integrity check failed')
    return sanitize_clipboard_text(raw.decode('utf-8'))

def parse_voice_device_command(transcript: str) -> dict:
    text = ' '.join(str(transcript or '').casefold().strip().split())
    commands = {'go back': {'kind': 'back'}, 'वापस जाओ': {'kind': 'back'}, 'go home': {'kind': 'home'}, 'होम खोलो': {'kind': 'home'}, 'scroll down': {'kind': 'scroll', 'amount': -3}, 'नीचे स्क्रॉल करो': {'kind': 'scroll', 'amount': -3}, 'scroll up': {'kind': 'scroll', 'amount': 3}, 'ऊपर स्क्रॉल करो': {'kind': 'scroll', 'amount': 3}}
    if text in commands: return commands[text]
    match = re.fullmatch(r'open app ([a-z0-9 ._-]{1,60})', text)
    if match: return {'kind': 'open_app', 'appName': match.group(1).strip()}
    match = re.fullmatch(r'ऐप खोलो ([\w .-]{1,60})', text)
    if match: return {'kind': 'open_app', 'appName': match.group(1).strip()}
    raise ValueError('Voice command not recognized; no action sent')

def reconnect_delay(attempt: int) -> float:
    return min(60.0, 2.0 ** max(0, min(6, int(attempt))))

def listen_voice_device_command(model_path: str) -> dict:
    if not model_path: raise RuntimeError('Offline voice control requires --vosk-model with a downloaded Vosk model folder')
    try:
        import sounddevice as sd
        from vosk import Model, KaldiRecognizer
    except ImportError as exc:
        raise RuntimeError('Install optional voice packages: pip install vosk sounddevice') from exc
    from pathlib import Path
    model_dir = Path(model_path).expanduser().resolve()
    if not model_dir.is_dir(): raise RuntimeError('Vosk model folder does not exist')
    model = Model(str(model_dir))
    recognizer = KaldiRecognizer(model, 16000)
    print('Speak one supported command: go back, go home, scroll up/down, open app Settings')
    audio = sd.rec(int(5 * 16000), samplerate=16000, channels=1, dtype='int16')
    sd.wait()
    if not recognizer.AcceptWaveform(audio.tobytes()): raise RuntimeError('Could not recognize a complete voice command')
    transcript = json.loads(recognizer.Result()).get('text', '')
    print('Recognized voice command:', transcript[:100])
    return parse_voice_device_command(transcript)

def build_phone_action(args) -> dict | None:
    """Build one bounded action for a paired Android phone; the phone still approves control."""
    target = str(getattr(args, "control_phone", "") or "").strip()
    if not target:
        return None
    kind = getattr(args, "phone_action", "back")
    if kind == "tap":
        x, y = float(args.phone_x), float(args.phone_y)
        if not (0 <= x <= 1 and 0 <= y <= 1):
            raise ValueError("Phone tap coordinates must be normalized between 0 and 1")
        return {"kind": "tap", "x": x, "y": y}
    if kind == "swipe":
        points = [float(args.phone_x1), float(args.phone_y1), float(args.phone_x2), float(args.phone_y2)]
        if not all(0 <= point <= 1 for point in points):
            raise ValueError("Phone swipe coordinates must be normalized between 0 and 1")
        return {"kind": "swipe", "x1": points[0], "y1": points[1], "x2": points[2], "y2": points[3]}
    if kind == "type":
        value = str(args.phone_text or "")
        if not value or len(value) > 500:
            raise ValueError("Phone text must contain 1-500 characters")
        return {"kind": "type", "text": value}
    if kind == "click_text":
        value = str(args.phone_text or "").strip()
        if not value or len(value) > 120:
            raise ValueError("Phone button label must contain 1-120 characters")
        return {"kind": "click_text", "text": value}
    if kind == "open_app":
        value = str(args.phone_app or "").strip()
        if not value or len(value) > 120:
            raise ValueError("Phone app name must contain 1-120 characters")
        return {"kind": "open_app", "appName": value}
    if kind == "scroll":
        amount = int(args.phone_scroll)
        if amount == 0 or not -10 <= amount <= 10:
            raise ValueError("Phone scroll amount must be between -10 and 10, excluding 0")
        return {"kind": "scroll", "amount": amount}
    if kind in {"back", "home"}:
        return {"kind": kind}
    raise ValueError("Unsupported Android phone action")


def parse_pairing_qr(payload: str) -> tuple[str, str]:
    """Validate a Shraddha pairing QR deep link without trusting its contents."""
    from urllib.parse import parse_qs, urlparse
    parsed = urlparse(str(payload or "").strip())
    values = parse_qs(parsed.query, strict_parsing=True)
    relay = values.get("relay", [""])[0].rstrip("/")
    code = values.get("code", [""])[0]
    if parsed.scheme != "shraddha" or parsed.netloc != "pair":
        raise ValueError("QR is not a Shraddha device-pairing invitation")
    if not relay.startswith("https://") or len(relay) > 300:
        raise ValueError("Pairing QR must contain a valid HTTPS relay URL")
    if not re.fullmatch(r"[0-9]{6}", code):
        raise ValueError("Pairing QR code is invalid or expired")
    return relay, code


def scan_pairing_qr(timeout_seconds: int = 60) -> tuple[str, str]:
    """Scan a QR only after a local PC user explicitly starts the camera scan."""
    if not confirm("Open the PC camera to scan a Shraddha pairing QR?"):
        raise RuntimeError("Pairing QR scan cancelled by PC user")
    try:
        import cv2
    except ImportError as exc:
        raise RuntimeError("Install QR scanner dependency: python -m pip install -r requirements-qr.txt") from exc
    camera = cv2.VideoCapture(0, cv2.CAP_DSHOW if sys.platform == "win32" else 0)
    if not camera.isOpened():
        camera.release()
        raise RuntimeError("Could not open a camera for QR scanning")
    detector = cv2.QRCodeDetector()
    deadline = time.monotonic() + max(5, min(180, timeout_seconds))
    try:
        while time.monotonic() < deadline:
            ok, frame = camera.read()
            if not ok:
                continue
            payload, _, _ = detector.detectAndDecode(frame)
            cv2.putText(frame, "Scan Shraddha pairing QR - ESC to cancel", (12, 28), cv2.FONT_HERSHEY_SIMPLEX, 0.55, (40, 230, 180), 2)
            cv2.imshow("Shraddha AI secure pairing", frame)
            if cv2.waitKey(1) & 0xFF == 27:
                raise RuntimeError("Pairing QR scan cancelled")
            if payload:
                return parse_pairing_qr(payload)
        raise RuntimeError("Pairing QR scan timed out")
    finally:
        camera.release()
        cv2.destroyAllWindows()


def join_device(base_url: str, pairing_code: str, device_name: str) -> dict:
    url = base_url.rstrip("/") + "/api/device/join"
    payload = json.dumps({"pairingCode": pairing_code.strip(), "deviceName": device_name[:48]}).encode()
    req = urllib.request.Request(url, data=payload, headers={"Content-Type": "application/json"}, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=15) as response:
            result = json.loads(response.read().decode("utf-8"))
    except HTTPError as exc:
        detail = exc.read().decode("utf-8", "replace")[:400]
        raise RuntimeError(f"Pairing failed (HTTP {exc.code}): {detail}") from exc
    except (URLError, TimeoutError) as exc:
        raise RuntimeError(f"Cannot reach Shraddha relay: {exc}") from exc
    for field in ("sessionId", "deviceId", "deviceToken"):
        if not result.get(field):
            raise RuntimeError("Relay returned incomplete pairing credentials.")
    return result


def confirm(prompt: str) -> bool:
    answer = input(prompt + " [y/N]: ").strip().lower()
    return answer in {"y", "yes"}


def control_grant_allows(approved: bool, expires_at: float, now: float,
                         approved_device_id: str, sender_device_id: str) -> bool:
    """A temporary local approval is bound to one paired requester, never the whole session."""
    return bool(approved and expires_at > now and approved_device_id
                and sender_device_id and approved_device_id == sender_device_id)


def claim_remote_action_id(seen: dict, sender_id: str, action_id: str, limit: int = 4096) -> bool:
    """Reject replayed action IDs within a live E2E session, with bounded memory."""
    if not sender_id or len(sender_id) > 80 or not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", action_id or ""):
        return False
    key = (sender_id, action_id)
    if key in seen:
        return False
    seen[key] = time.monotonic()
    while len(seen) > max(1, min(int(limit), 8192)):
        seen.pop(next(iter(seen)))
    return True


async def execute_action(action: dict, allow_typing: bool, allow_ocr: bool = False, file_root: str = "", offline_model=None, preapproved: bool = False) -> str:
    if not validate_action(action, allow_typing, allow_ocr, file_root, offline_model):
        return "blocked_unsupported_or_invalid_action"

    import pyautogui

    kind = action["kind"]
    if kind in {"tap", "double_click", "right_click", "swipe", "scroll", "key_press", "back", "home", "ocr_click", "ocr_double_click", "ocr_right_click", "ocr_drag"}:
        try:
            import pygetwindow
            active = pygetwindow.getActiveWindow()
            title = active.title if active else ""
        except Exception:
            title = ""
        if not active_window_allows_remote_input(title):
            return "blocked_unknown_or_sensitive_window"
    width, height = pyautogui.size()
    if kind in {"tap", "double_click", "right_click"}:
        x = round(normalize_point(action["x"]) * (width - 1))
        y = round(normalize_point(action["y"]) * (height - 1))
        if kind == "double_click":
            pyautogui.doubleClick(x, y, interval=0.12)
            return "double_click_executed"
        if kind == "right_click":
            pyautogui.rightClick(x, y)
            return "right_click_executed"
        pyautogui.click(x, y)
        return "tap_executed"
    if kind == "swipe":
        pyautogui.moveTo(round(normalize_point(action["x1"]) * (width - 1)), round(normalize_point(action["y1"]) * (height - 1)))
        pyautogui.dragTo(round(normalize_point(action["x2"]) * (width - 1)), round(normalize_point(action["y2"]) * (height - 1)), duration=0.35)
        return "swipe_executed"
    if kind == "scroll":
        try:
            from pywinauto import Desktop
            root = Desktop(backend="uia").get_active()
            scroll_patterns = []
            for control in root.descendants()[:1500]:
                try:
                    info = control.element_info
                    if not bool(info.visible) or not bool(info.enabled):
                        continue
                    pattern = control.iface_scroll
                    if bool(pattern.CurrentVerticallyScrollable):
                        scroll_patterns.append(pattern)
                except Exception:
                    continue
            if len(scroll_patterns) != 1:
                return "blocked_missing_or_ambiguous_scroll_container"
            amount = int(action.get("amount", -3))
            scroll_amount = 1 if amount > 0 else 4  # UIA SmallDecrement / SmallIncrement
            for _ in range(min(abs(amount), 5)):
                scroll_patterns[0].Scroll(scroll_amount, 2)  # vertical only
            return "scroll_executed"
        except Exception:
            return "scroll_unavailable_or_uia_error"
    if kind == "key_press":
        if action["chord"] == "alt+f4":
            if not await asyncio.to_thread(confirm, "Close the active window? Save any unsaved work first."):
                return "window_close_rejected_by_pc_user"
        keys = action["chord"].split("+")
        if len(keys) == 1:
            pyautogui.press(keys[0])
        else:
            pyautogui.hotkey(*keys)
        return "key_press_sent:" + action["chord"]
    if kind == "back":
        pyautogui.hotkey("alt", "left")
        return "back_executed"
    if kind == "home":
        pyautogui.hotkey("win", "d")
        return "desktop_shown"
    if kind == "open_app":
        aliases = {
            "notepad": ["notepad.exe"], "calculator": ["calc.exe"], "paint": ["mspaint.exe"],
            "file explorer": ["explorer.exe"], "explorer": ["explorer.exe"],
            "task manager": ["taskmgr.exe"], "edge": ["msedge.exe"],
            "chrome": ["chrome.exe"], "powershell": ["powershell.exe"],
            "terminal": ["wt.exe"]
        }
        name = str(action.get("name", action.get("appName", ""))).strip().casefold()
        if name == "settings":
            try:
                os.startfile("ms-settings:")
                return "settings_open_requested"
            except Exception as exc:
                return "app_launch_failed:" + type(exc).__name__
        executable = aliases.get(name)
        if not executable:
            return "blocked_app_not_allowlisted"
        try:
            subprocess.Popen(executable, close_fds=True)
            return "app_launch_requested:" + name
        except Exception as exc:
            return "app_launch_failed:" + type(exc).__name__
    if kind == "hardware_status":
        try:
            import platform
            import psutil
            memory = psutil.virtual_memory()
            disk = psutil.disk_usage(str(Path.home().anchor or Path.home()))
            return json.dumps({
                "status": "hardware_status",
                "os": platform.system(),
                "osVersion": platform.version()[:100],
                "architecture": platform.machine()[:40],
                "logicalCpuCount": os.cpu_count() or 0,
                "memoryTotalBytes": int(memory.total),
                "memoryAvailableBytes": int(memory.available),
                "diskTotalBytes": int(disk.total),
                "diskFreeBytes": int(disk.free)
            }, ensure_ascii=False)
        except Exception as exc:
            return "hardware_status_unavailable:" + type(exc).__name__
    if kind == "media_control":
        keys = {"play_pause": "playpause", "next": "nexttrack", "previous": "prevtrack",
                "volume_up": "volumeup", "volume_down": "volumedown", "mute": "volumemute"}
        pyautogui.press(keys[action["command"]])
        return "media_control_sent:" + action["command"]
    if kind == "system_control":
        command = action["command"]
        if command == "lock":
            try:
                import ctypes
                ctypes.windll.user32.LockWorkStation()
                return "workstation_lock_requested"
            except Exception as exc:
                return "lock_failed:" + type(exc).__name__
        if command in {"volume_up", "volume_down", "mute"}:
            key = {"volume_up": "volumeup", "volume_down": "volumedown", "mute": "volumemute"}[command]
            pyautogui.press(key)
            return "system_volume_control_sent:" + command
        if command == "set_volume":
            try:
                from ctypes import POINTER, cast
                from comtypes import CLSCTX_ALL
                from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume
                device = AudioUtilities.GetSpeakers()
                interface = device.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None)
                endpoint = cast(interface, POINTER(IAudioEndpointVolume))
                endpoint.SetMasterVolumeLevelScalar(action["value"] / 100.0, None)
                return "system_volume_set:" + str(action["value"])
            except Exception as exc:
                return "system_volume_unavailable:" + type(exc).__name__
        if command in {"shutdown", "restart"}:
            verb = "shut down" if command == "shutdown" else "restart"
            if not await asyncio.to_thread(confirm, f"Confirm local Windows PC {verb}? Save all open work first."):
                return "power_action_rejected_by_pc_user"
            try:
                args = ["shutdown.exe", "/s" if command == "shutdown" else "/r", "/t", "0"]
                subprocess.Popen(args, close_fds=True)
                return command + "_requested"
            except Exception as exc:
                return "power_action_failed:" + type(exc).__name__
        settings = {
            "wifi_settings": "ms-settings:network-wifi",
            "bluetooth_settings": "ms-settings:bluetooth",
            "network_settings": "ms-settings:network-status",
            "airplane_mode_settings": "ms-settings:network-airplanemode"
        }
        if command in settings:
            try:
                os.startfile(settings[command])
                return "settings_open_requested:" + command
            except Exception as exc:
                return "settings_open_failed:" + type(exc).__name__
        if command not in {"brightness_up", "brightness_down", "set_brightness"}:
            return "blocked_unsupported_system_control"
        try:
            import screen_brightness_control as sbc
            current = sbc.get_brightness()
            current = int(current[0] if isinstance(current, (list, tuple)) else current)
            value = action["value"] if command == "set_brightness" else max(0, min(100, current + (10 if command == "brightness_up" else -10)))
            sbc.set_brightness(value)
            return "brightness_set:" + str(value)
        except Exception as exc:
            return "brightness_unavailable:" + type(exc).__name__
    if kind == "screenshot":
        try:
            import pygetwindow
            active = pygetwindow.getActiveWindow()
            title = active.title if active else ""
        except Exception:
            active, title = None, ""
        if not active or is_sensitive_window(title):
            return "blocked_unknown_or_sensitive_window"
        jpeg = await asyncio.to_thread(capture_screen_jpeg, 1600, 75)
        if not jpeg:
            return "screenshot_capture_unavailable"
        try:
            from PIL import Image
            folder = Path.home() / "Pictures" / "Shraddha AI Screenshots"
            folder.mkdir(parents=True, exist_ok=True)
            stamp = time.strftime("%Y%m%d_%H%M%S")
            path = folder / f"shraddha_{stamp}.jpg"
            Image.open(io.BytesIO(jpeg)).save(path, format="JPEG", quality=90)
            return json.dumps({"status": "screenshot_saved", "path": str(path), "window": title[:120]}, ensure_ascii=False)
        except Exception as exc:
            return "screenshot_save_failed:" + type(exc).__name__
    if kind == "clipboard_transform":
        try:
            import pyperclip
            source = pyperclip.paste()
            if not isinstance(source, str) or not source.strip():
                return "clipboard_empty_or_not_text"
            safe = sanitize_clipboard_text(source)
            operation = action["operation"]
            transformed = {
                "trim": lambda value: value.strip(),
                "uppercase": lambda value: value.upper(),
                "lowercase": lambda value: value.lower(),
                "collapse_whitespace": lambda value: re.sub(r"\s+", " ", value).strip(),
                "remove_blank_lines": lambda value: "\n".join(line for line in value.splitlines() if line.strip())
            }[operation](safe)
            if not await asyncio.to_thread(confirm, f"Return transformed clipboard text to the paired phone? {transformed[:120]!r}"):
                return "clipboard_transform_rejected_by_pc_user"
            return json.dumps({"status": "clipboard_transformed", "operation": operation, "text": transformed[:20000]}, ensure_ascii=False)
        except Exception as exc:
            return "clipboard_transform_unavailable:" + type(exc).__name__
    if kind == "browser_open":
        target_url = action["url"]
        if not await asyncio.to_thread(confirm, f"Open this public HTTPS page in the default browser? {target_url[:240]}"):
            return "browser_open_rejected_by_pc_user"
        try:
            import webbrowser
            opened = await asyncio.to_thread(webbrowser.open_new_tab, target_url)
            return "browser_open_requested" if opened else "browser_open_failed"
        except Exception as exc:
            return "browser_open_failed:" + type(exc).__name__
    if kind == "web_search":
        query = action["query"].strip()
        try:
            request = urllib.request.Request(
                "https://html.duckduckgo.com/html/?q=" + quote(query),
                headers={"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) ShraddhaAI/1.0"}
            )
            with urllib.request.urlopen(request, timeout=12) as response:
                page = response.read(1_500_000).decode("utf-8", "replace")
            anchors = re.findall(r'<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>', page, re.I | re.S)
            results = []
            for url, title in anchors[:5]:
                clean_title = re.sub(r"<[^>]+>", "", title)
                results.append({"title": html.unescape(clean_title)[:180], "url": html.unescape(url)[:1000]})
            return json.dumps({"status": "web_search_complete" if results else "no_results", "query": query, "results": results}, ensure_ascii=False)
        except Exception as exc:
            return "web_search_unavailable:" + type(exc).__name__
    if kind == "browser_choice":
        label, control_kind, choice = action["label"], action["control"], action["choice"]
        try:
            import pygetwindow
            active = pygetwindow.getActiveWindow()
            title = active.title if active else ""
        except Exception:
            active, title = None, ""
        if not active or is_sensitive_window(title) or not re.search(r"(?i)chrome|edge|firefox|brave|opera", title):
            return "browser_choice_blocked_unknown_or_sensitive_window"
        try:
            from pywinauto import Desktop
            root = Desktop(backend="uia").get_active()
            expected_type = {"dropdown": "ComboBox", "checkbox": "CheckBox", "radio": "RadioButton"}[control_kind]
            def matching_choices():
                candidates = []
                for control in root.descendants()[:1500]:
                    try:
                        info = control.element_info
                        if str(info.control_type or "") != expected_type:
                            continue
                        parent_name = ""
                        try:
                            parent_name = str(control.parent().element_info.name or "")
                        except Exception:
                            pass
                        candidates.append({
                            "control": control, "control_kind": control_kind,
                            "name": getattr(info, "name", ""),
                            "help_text": getattr(info, "help_text", ""),
                            "automation_id": getattr(info, "automation_id", ""),
                            "context": parent_name,
                            "visible": bool(info.visible), "enabled": bool(info.enabled)
                        })
                    except Exception:
                        continue
                match = resolve_unique_choice_target(candidates, label, control_kind)
                return [match["control"]] if match is not None else []
            targets = matching_choices()
            if len(targets) != 1:
                return "browser_choice_blocked_missing_or_ambiguous_control"
            prompt = f"Set the unique browser {control_kind} {label!r} to {choice!r} in {title!r}? The companion will not click Submit; the website may react or auto-submit."
            if not await asyncio.to_thread(confirm, prompt):
                return "browser_choice_rejected_by_pc_user"
            targets = matching_choices()
            if len(targets) != 1:
                return "browser_choice_blocked_ui_changed_or_ambiguous"
            target = targets[0]
            if control_kind == "dropdown":
                target.select(choice)
                observed = target.selected_text()
                if observed != choice:
                    return "browser_choice_unverified_dropdown_selection"
            elif control_kind == "checkbox":
                target.check() if choice == "check" else target.uncheck()
                if bool(target.get_toggle_state()) is not (choice == "check"):
                    return "browser_choice_unverified_checkbox_state"
            else:
                target.check()
                if int(target.get_check_state()) != 1:
                    return "browser_choice_unverified_radio_state"
            return "browser_choice_verified_without_submit_click"
        except Exception:
            return "browser_choice_unavailable_or_control_not_supported"
    if kind == "browser_fill":
        label, value = action["label"], action["value"]
        try:
            import pygetwindow
            active = pygetwindow.getActiveWindow()
            title = active.title if active else ""
        except Exception:
            active, title = None, ""
        if not active or is_sensitive_window(title) or not re.search(r"(?i)chrome|edge|firefox|brave|opera", title):
            return "browser_fill_blocked_unknown_or_sensitive_window"
        try:
            from pywinauto import Desktop
            root = Desktop(backend="uia").get_active()
            def matching_edits():
                candidates = []
                for control in root.descendants()[:1500]:
                    try:
                        info = control.element_info
                        if str(info.control_type or "") != "Edit":
                            continue
                        parent_name = ""
                        try:
                            parent_name = str(control.parent().element_info.name or "")
                        except Exception:
                            pass
                        candidates.append({
                            "control": control,
                            "name": getattr(info, "name", ""),
                            "help_text": getattr(info, "help_text", ""),
                            "automation_id": getattr(info, "automation_id", ""),
                            "context": parent_name,
                            "visible": bool(info.visible),
                            "enabled": bool(info.enabled),
                            "is_password": bool(getattr(info, "is_password", False)),
                        })
                    except Exception:
                        continue
                match = resolve_unique_edit_target(candidates, label)
                return [match["control"]] if match is not None else []
            targets = matching_edits()
            if len(targets) != 1:
                return "browser_fill_blocked_missing_or_ambiguous_field"
            preview = redact_ocr_text(value)[:120]
            if not await asyncio.to_thread(confirm, f"Fill the unique browser field {label!r} in {title!r} with {preview!r}? Typing permission must be enabled."):
                return "browser_fill_rejected_by_pc_user"
            # Resolve again immediately before the write to avoid stale or redirected UI targets.
            targets = matching_edits()
            if len(targets) != 1:
                return "browser_fill_blocked_ui_changed_or_ambiguous"
            target = targets[0]
            try:
                target.set_edit_text(value)
                # Verify only the exact value just entered, locally in the browser
                # process; it is never sent to the model, relay, or task journal.
                observed = target.get_value()
                if observed != value:
                    return "browser_fill_unverified_value_readback_mismatch"
            except Exception:
                return "browser_fill_unverified_control_rejected_value"
            return "browser_fill_verified_exact_value"
        except Exception:
            return "browser_fill_unavailable_or_field_not_editable"
    if kind == "click_text":
        label = action.get("label", action.get("text", ""))
        try:
            import pygetwindow
            active = pygetwindow.getActiveWindow()
            title = active.title if active else ""
        except Exception:
            active, title = None, ""
        if not active or is_sensitive_window(title):
            return "blocked_unknown_or_sensitive_window"
        try:
            from pywinauto import Desktop
            root = Desktop(backend="uia").get_active()
            candidates = []
            controls = root.descendants()
            for control in controls[:1500]:
                try:
                    info = control.element_info
                    context_names = []
                    parent = control
                    for _ in range(5):
                        try:
                            parent = parent.parent()
                            parent_info = parent.element_info
                            parent_name = str(parent_info.name or "").strip()
                            if parent_name:
                                context_names.append(parent_name)
                        except Exception:
                            break
                    candidates.append({
                        "name": str(info.name or ""),
                        "control_type": str(info.control_type or ""),
                        "visible": bool(info.visible and info.enabled),
                        "context": " ".join(context_names)
                    })
                except Exception:
                    continue
            target = resolve_unique_text_target(candidates, label, str(action.get("requiredContextText", "")))
            if target is None:
                return "blocked_missing_or_ambiguous_text"
            if not preapproved and not await asyncio.to_thread(confirm, f"Click the unique PC control labelled {label!r} in {title!r}?"):
                return "text_click_rejected_by_pc_user"
            # Re-resolve immediately before acting so a changed UI cannot redirect the click.
            fresh = root.descendants()
            live = []
            for control in fresh[:1500]:
                try:
                    info = control.element_info
                    context_names = []
                    parent = control
                    for _ in range(5):
                        try:
                            parent = parent.parent()
                            parent_info = parent.element_info
                            parent_name = str(parent_info.name or "").strip()
                            if parent_name:
                                context_names.append(parent_name)
                        except Exception:
                            break
                    live.append((control, {
                        "name": str(info.name or ""),
                        "control_type": str(info.control_type or ""),
                        "visible": bool(info.visible and info.enabled),
                        "context": " ".join(context_names)
                    }))
                except Exception:
                    continue
            current = resolve_unique_text_target([item for _, item in live], label, str(action.get("requiredContextText", "")))
            if current is None:
                return "blocked_ui_changed_or_ambiguous"
            for control, item in live:
                if item == current:
                    control.click_input()
                    return "unique_text_click_executed_after_confirmation"
            return "blocked_ui_target_disappeared"
        except Exception:
            return "blocked_ui_automation_unavailable"
    if kind in {"offline_chat", "code_assistant"}:
        prompt = action["prompt"].strip()
        if kind == "code_assistant" and action.get("path"):
            if not await asyncio.to_thread(confirm, f"Read approved project file {action['path']!r} into the local offline code assistant?"):
                return "code_context_read_rejected_by_pc_user"
            try:
                file_context = await asyncio.to_thread(read_safe_text_file, file_root, action["path"])
            except Exception as exc:
                return "code_context_read_failed: " + str(exc)[:180]
            prompt += "\n\nCURRENT APPROVED PROJECT FILE (read-only context; do not assume it has been changed):\n"
            prompt += file_context[:12000]
            if len(file_context) > 12000:
                prompt += "\n[File context truncated at 12,000 characters.]"
        if not await asyncio.to_thread(confirm, "Run this prompt on the local offline PC model? " + prompt[:160]):
            return "offline_ai_request_rejected_by_pc_user"
        system_prompt = (
            "You are Shraddha AI Code Assistant running locally on this PC without network access. "
            "Explain, write and debug code carefully. If a current file is supplied, preserve its intent and return a complete revised file or a minimal patch as requested. "
            "State assumptions and risks. Never claim to have changed files or run tests unless tools actually did so. "
            "Your response is a proposal only; file changes require a separate approved file_write action."
            if kind == "code_assistant" else
            "You are Shraddha AI running locally on this PC without network access. Be accurate, concise, and state uncertainty. Never claim to have performed external actions."
        )
        try:
            result = await asyncio.to_thread(
                offline_model.create_chat_completion,
                messages=[
                    {"role": "system", "content": system_prompt},
                    {"role": "user", "content": prompt}
                ],
                temperature=0.3,
                max_tokens=1800 if kind == "code_assistant" else 600
            )
            answer = result.get("choices", [{}])[0].get("message", {}).get("content", "")
            if not isinstance(answer, str) or not answer.strip():
                return "offline_ai_returned_no_answer"
            status = "code_assistant_complete" if kind == "code_assistant" else "offline_inference_complete"
            return json.dumps({"status": status, "answer": answer[:10000]}, ensure_ascii=False)
        except Exception as exc:
            return "offline_inference_failed: " + str(exc)[:180]
    if kind in {"ocr", "ocr_click", "ocr_double_click", "ocr_right_click", "ocr_drag", "file_list", "file_read", "file_search", "file_write", "file_open", "folder_create", "folder_open", "file_manage"}:
        if kind in {"ocr_click", "ocr_double_click", "ocr_right_click"}:
            try:
                import pygetwindow
                active = pygetwindow.getActiveWindow()
                title = active.title if active else ""
                region = safe_active_window_region(active) if active else None
            except Exception:
                active, title, region = None, "", None
            if not active or not region or is_sensitive_window(title):
                return "blocked_unknown_or_sensitive_window"
            if region["width"] > 4000 or region["height"] > 3000:
                return "ocr_click_window_too_large"
            label = action.get("label", "")
            if kind == "ocr_drag":
                source_label, target_label = action["source_label"], action["target_label"]
                approval = f"Drag the unique visible item {source_label!r} to {target_label!r} in active window {title!r}?"
            else:
                verb = {"ocr_click": "click", "ocr_double_click": "double-click", "ocr_right_click": "right-click"}[kind]
                approval = f"Find and {verb} the exact visible text {label!r} in active window {title!r}? Only one unique OCR line will be targeted."
            if not await asyncio.to_thread(confirm, approval):

                return "ocr_click_rejected_by_pc_user"
            try:
                import pytesseract
                from PIL import Image
                import mss
                try:
                    installed_languages = await asyncio.to_thread(pytesseract.get_languages, config="")
                except Exception as exc:
                    return "ocr_unavailable_install_tesseract_and_pytesseract: " + str(exc)[:180]
                selected_languages, missing_languages = select_ocr_languages(installed_languages)
                if not selected_languages:
                    return "ocr_unavailable_install_tesseract_language_data: install eng and/or hin traineddata"
                with mss.mss() as capture:
                    shot = capture.grab(region)
                    image = Image.frombytes("RGB", shot.size, shot.rgb)
                data = await asyncio.to_thread(
                    pytesseract.image_to_data, image, lang="+".join(selected_languages),
                    output_type=pytesseract.Output.DICT
                )
                if kind == "ocr_drag":
                    source_bounds = resolve_unique_ocr_line(data, source_label)
                    target_bounds = resolve_unique_ocr_line(data, target_label)
                    if source_bounds is None or target_bounds is None:
                        return "ocr_drag_target_missing_or_ambiguous"
                    sl, st, sr, sb = source_bounds
                    tl, tt, tr, tb = target_bounds
                    source_xy = (region["left"] + (sl + sr) // 2, region["top"] + (st + sb) // 2)
                    target_xy = (region["left"] + (tl + tr) // 2, region["top"] + (tt + tb) // 2)
                    pyautogui.moveTo(*source_xy)
                    pyautogui.dragTo(*target_xy, duration=0.45)
                    return json.dumps({"status": "ocr_drag_executed", "window": title[:120], "source": redact_ocr_text(source_label)[:100], "target": redact_ocr_text(target_label)[:100]}, ensure_ascii=False)
                bounds = resolve_unique_ocr_line(data, label)
                if bounds is None:
                    return "ocr_click_target_missing_or_ambiguous"
                left, top, right, bottom = bounds
                x = region["left"] + (left + right) // 2
                y = region["top"] + (top + bottom) // 2
                if kind == "ocr_double_click":
                    pyautogui.doubleClick(x, y, interval=0.12)
                elif kind == "ocr_right_click":
                    pyautogui.rightClick(x, y)
                else:
                    pyautogui.click(x, y)
                return json.dumps({
                    "status": kind + "_executed",
                    "window": title[:120],
                    "label": redact_ocr_text(label)[:100],
                    "languagesUsed": selected_languages,
                    "languagesMissing": missing_languages
                }, ensure_ascii=False)
            except Exception as exc:
                return kind + "_unavailable: " + str(exc)[:180]
        if kind == "ocr":
            try:
                import pygetwindow
                active = pygetwindow.getActiveWindow()
                title = active.title if active else ""
            except Exception:
                active, title = None, ""
            if not active or is_sensitive_window(title):
                return "blocked_unknown_or_sensitive_window"
            if not await asyncio.to_thread(confirm, f"Read visible text from active PC window {title!r}?"):
                return "ocr_rejected_by_pc_user"
            jpeg = await asyncio.to_thread(capture_screen_jpeg)
            if not jpeg:
                return "ocr_capture_unavailable"
            try:
                import pytesseract
                from PIL import Image
                image = Image.open(io.BytesIO(jpeg))
                try:
                    installed_languages = await asyncio.to_thread(pytesseract.get_languages, config="")
                except Exception as exc:
                    return "ocr_unavailable_install_tesseract_and_pytesseract: " + str(exc)[:180]
                selected_languages, missing_languages = select_ocr_languages(installed_languages)
                if not selected_languages:
                    return "ocr_unavailable_install_tesseract_language_data: install eng and/or hin traineddata"
                text = await asyncio.to_thread(
                    pytesseract.image_to_string, image, lang="+".join(selected_languages)
                )
                safe_text = redact_ocr_text(text)
                status = "ocr_complete" if not missing_languages else "ocr_partial_language_support"
                return json.dumps({
                    "status": status,
                    "window": title[:120],
                    "languagesUsed": selected_languages,
                    "languagesMissing": missing_languages,
                    "text": safe_text
                }, ensure_ascii=False)
            except Exception as exc:
                return "ocr_unavailable_install_tesseract_and_pytesseract: " + str(exc)[:180]
        try:
            if kind == "file_open":
                relative = action["path"]
                _, target = safe_relative_path(file_root, relative)
                if target.is_symlink() or not target.exists() or not target.is_file():
                    return "file_open_blocked: regular file does not exist"
                if not await asyncio.to_thread(confirm, f"Open file {relative!r} with its default Windows application?"):
                    return "file_open_rejected_by_pc_user"
                os.startfile(str(target))
                return json.dumps({"status": "file_open_requested", "path": target.relative_to(Path(file_root).expanduser().resolve()).as_posix()}, ensure_ascii=False)
            if kind == "folder_create":
                folder_path = action["path"]
                if not await asyncio.to_thread(confirm, f"Create folder {folder_path!r} inside approved root {file_root!r}?"):
                    return "folder_create_rejected_by_pc_user"
                return json.dumps(create_safe_folder(file_root, folder_path), ensure_ascii=False)
            if kind == "folder_open":
                folder_path = action["path"]
                _, folder = safe_relative_path(file_root, folder_path)
                if not folder.exists() or not folder.is_dir():
                    return "folder_open_blocked: folder does not exist"
                if not await asyncio.to_thread(confirm, f"Open folder {folder_path!r} in File Explorer?"):
                    return "folder_open_rejected_by_pc_user"
                os.startfile(str(folder))
                return json.dumps({"status": "folder_open_requested", "path": folder.relative_to(Path(file_root).expanduser().resolve()).as_posix()}, ensure_ascii=False)
            if kind == "file_manage":
                operation, source = action["operation"], action["path"]
                destination = action.get("destination", "")
                detail = f"{operation.upper()} {source!r}" + (f" -> {destination!r}" if destination else "")
                if not await asyncio.to_thread(confirm, f"Confirm file operation inside approved root: {detail}. No overwrite; folder deletion is empty-only and folder copy is disabled."):
                    return "file_manage_rejected_by_pc_user"
                return json.dumps(manage_safe_file(file_root, operation, source, destination), ensure_ascii=False)
            if not await asyncio.to_thread(confirm, f"Allow {kind} within approved folder {file_root!r}?"):
                return "file_access_rejected_by_pc_user"
            if kind == "file_list":
                return json.dumps({"status": "file_list", "items": list_safe_files(file_root, action.get("path", ""))}, ensure_ascii=False)
            if kind == "file_search":
                return json.dumps({"status": "file_search", "matches": search_safe_text_files(file_root, action.get("path", ""), action["query"], action.get("limit", 20))}, ensure_ascii=False)
            if kind == "file_write":
                preview = action["content"][:400].replace("\n", " ")
                if not await asyncio.to_thread(confirm, f"Create/update {action['path']!r} under approved root? overwrite={action.get('overwrite', False)}. Backup is created before overwrite. Preview: {preview!r}"):
                    return "file_write_rejected_by_pc_user"
                result = write_safe_text_file(file_root, action["path"], action["content"], action.get("overwrite", False))
                return json.dumps(result, ensure_ascii=False)
            return json.dumps({"status": "file_read", "path": action["path"], "text": read_safe_text_file(file_root, action["path"])}, ensure_ascii=False)
        except Exception as exc:
            return "file_access_blocked: " + str(exc)[:180]
    if kind == "type":
        title = capture_active_window_title()
        if not active_window_allows_remote_input(title):
            return "blocked_unknown_or_sensitive_window"
        label, text = action.get("target", ""), action.get("text", "")
        try:
            from pywinauto import Desktop
            root = Desktop(backend="uia").get_active()
            def matching_edits():
                candidates = []
                for control in root.descendants()[:1500]:
                    try:
                        info = control.element_info
                        if str(info.control_type or "") != "Edit":
                            continue
                        parent_name = ""
                        try:
                            parent_name = str(control.parent().element_info.name or "")
                        except Exception:
                            pass
                        candidates.append({
                            "control": control,
                            "name": str(info.name or ""),
                            "help_text": str(getattr(info, "help_text", "") or ""),
                            "automation_id": str(getattr(info, "automation_id", "") or ""),
                            "context": parent_name,
                            "visible": bool(info.visible),
                            "enabled": bool(info.enabled),
                            "is_password": bool(getattr(info, "is_password", False)),
                        })
                    except Exception:
                        continue
                match = resolve_unique_edit_target(candidates, label)
                return [match["control"]] if match is not None else []
            targets = matching_edits()
            if len(targets) != 1:
                return "typing_blocked_missing_or_ambiguous_field"
            preview = redact_ocr_text(text)[:120]
            if not preapproved and not await asyncio.to_thread(confirm, f"Fill the exact PC field {label!r} in {title!r} with {preview!r}?"):
                return "typing_rejected_by_pc_user"
            targets = matching_edits()
            if len(targets) != 1:
                return "typing_blocked_ui_changed_or_ambiguous_field"
            target = targets[0]
            target.set_edit_text(text)
            if target.get_value() != text:
                return "typing_unverified_value_readback_mismatch"
            return "typing_verified_exact_field_value"
        except Exception:
            return "typing_unavailable_or_field_not_editable"
    return "blocked_unsupported_action"


def load_saved_pairing():
    try:
        import keyring
        raw = keyring.get_password("shraddha-pc-companion", "device-pairing")
        return json.loads(raw) if raw else None
    except Exception as exc:
        raise RuntimeError(f"Windows Credential Manager unavailable: {exc}") from exc


def save_pairing(pair: dict, base_url: str) -> None:
    try:
        import keyring
        keyring.set_password("shraddha-pc-companion", "device-pairing", json.dumps({
            "baseUrl": base_url.rstrip("/"),
            "sessionId": pair["sessionId"],
            "deviceId": pair["deviceId"],
            "deviceToken": pair["deviceToken"]
        }))
    except Exception as exc:
        raise RuntimeError(f"Could not store pairing securely in Windows Credential Manager: {exc}") from exc


async def run_once(args) -> None:
    try:
        import websockets
    except ImportError as exc:
        raise RuntimeError("Install requirements first: python -m pip install -r requirements.txt") from exc

    qr_invite = await asyncio.to_thread(scan_pairing_qr) if args.scan_pairing_qr else None
    pairing_code = args.pairing_code or (qr_invite[1] if qr_invite else "")
    saved = load_saved_pairing() if not pairing_code else None
    base_url = (args.base_url or (qr_invite[0] if qr_invite else "") or (saved or {}).get("baseUrl") or "").rstrip("/")
    if not base_url.startswith("https://"):
        raise RuntimeError("Use --base-url or scan a Shraddha HTTPS pairing QR.")
    if pairing_code:
        pair = await asyncio.to_thread(join_device, base_url, pairing_code, args.device_name)
        save_pairing(pair, base_url)
        print("Pairing credentials saved in Windows Credential Manager.")
        session_id, device_id, device_token = pair["sessionId"], pair["deviceId"], pair["deviceToken"]
    elif saved:
        session_id, device_id, device_token = saved["sessionId"], saved["deviceId"], saved["deviceToken"]
    else:
        raise RuntimeError("First run requires --pairing-code. Later runs reuse Windows Credential Manager.")
    ws_base = base_url.replace("https://", "wss://", 1)
    url = f"{ws_base}/ws?sessionId={quote(session_id)}&deviceId={quote(device_id)}"
    headers = {"Authorization": "Bearer " + device_token}
    e2e_private, e2e_public_b64 = create_e2e_identity()
    peer_keys = {}

    print(f"Paired PC device ID: {device_id}")
    offline_model = None
    if args.offline_model:
        from pathlib import Path
        model_path = Path(args.offline_model).expanduser().resolve()
        if not model_path.is_file() or model_path.suffix.lower() != ".gguf" or model_path.stat().st_size < 1_000_000:
            raise RuntimeError("--offline-model must point to a valid local .gguf model file")
        try:
            from llama_cpp import Llama
        except ImportError as exc:
            raise RuntimeError("Install optional offline dependencies: python -m pip install -r requirements-offline.txt") from exc
        import os
        print("Loading local GGUF model; first startup may take time…")
        offline_model = await asyncio.to_thread(
            Llama, model_path=str(model_path), n_ctx=4096,
            n_threads=max(1, min(os.cpu_count() or 2, 8)), verbose=False
        )
        print("Local offline inference is ready. No cloud AI provider is used for offline_chat.")

    if args.voice_control_phone:
        args.control_phone = args.voice_control_phone
        args.phone_action_payload = await asyncio.to_thread(listen_voice_device_command, args.vosk_model)
    phone_action = getattr(args, 'phone_action_payload', None) or build_phone_action(args)
    clipboard_send = None
    file_send = None
    if args.send_file_to:
        import secrets
        selected_path = args.send_file or await asyncio.to_thread(windows_pick_file)
        if not selected_path: print('File picker cancelled; no file sent.')
        else:
            manifest = await asyncio.to_thread(file_transfer_manifest, selected_path)
            request_id = secrets.token_urlsafe(18)
            transfer_id = secrets.token_urlsafe(18)
            file_send = {'path': selected_path, 'manifest': manifest, 'requestId': request_id, 'transferId': transfer_id, 'target': args.send_file_to}
    if args.send_clipboard_to:
        import pyperclip, secrets
        request_id = secrets.token_urlsafe(18)
        clipboard_send = (request_id, build_clipboard_payload(await asyncio.to_thread(pyperclip.paste)))
    if phone_action and not await asyncio.to_thread(confirm, f"Ask the selected Android phone for permission to run {phone_action['kind']}?"):
        phone_action = None
    phone_action_sent = False
    allow_control = await asyncio.to_thread(confirm, "Allow this paired phone to request temporary control of this PC?")
    allow_file_receive = bool(args.allow_file_receive and await asyncio.to_thread(confirm, "Allow this paired phone to request one-time file receive approval? Each transfer still needs your confirmation."))
    share_screen = bool(args.share_screen and await asyncio.to_thread(confirm, "Share this PC screen with paired Shraddha devices? Sensitive active windows will pause sharing."))
    incoming_transfer = None
    from pathlib import Path
    transfer_state_dir = Path.home() / ".shraddha-ai" / "transfers"
    transfer_state_dir.mkdir(parents=True, exist_ok=True)
    transfer_state_file = transfer_state_dir / "incoming-transfer.json"
    if transfer_state_file.is_file():
        try:
            saved = json.loads(transfer_state_file.read_text(encoding="utf-8"))
            if Path(saved["temp"]).is_file():
                saved["stream"] = open(saved["temp"], "r+b")
                saved["received"] = set(saved.get("received", []))
                incoming_transfer = saved
                print("Restored interrupted incoming transfer; missing chunks will be requested after reconnect.")
        except Exception as exc: print("Could not restore previous transfer:", str(exc)[:160])
    async with websockets.connect(url, extra_headers=headers, ping_interval=20, max_size=3 * 2**20) as ws:
        await ws.send(json.dumps({"type": "permission_update", "permissions": {"remote_control": allow_control, "screen": share_screen, "documents": allow_file_receive, "media": allow_file_receive}}))
        print("Relay connected. Remote control:", "ON" if allow_control else "OFF", "| Screen share:", "ON" if share_screen else "OFF")
        if phone_action:
            await ws.send(json.dumps({"type": "control_request", "targetDeviceId": args.control_phone, "minutes": 2}))
            print("Waiting for the Android phone owner to approve remote control…")
        if clipboard_send:
            await ws.send(json.dumps({"type": "data_share_request", "targetDeviceId": args.send_clipboard_to, "category": "clipboard", "requestId": clipboard_send[0], "itemLabel": "Clipboard text"}))
            print("Waiting for the Android device owner to approve clipboard sync…")
        if file_send:
            await ws.send(json.dumps({"type": "data_share_request", "targetDeviceId": file_send["target"], "category": "documents", "requestId": file_send["requestId"], "itemLabel": file_send["manifest"]["name"]}))
            print("Waiting for Android receiver to approve this file transfer…")
        proactive_task = (
            asyncio.create_task(
                proactive_presence_monitor(args, ws, peer_keys, session_id, device_id),
                name="shraddha-proactive-presence",
            )
            if (args.proactive_presence or args.share_presence_activity) else None
        )
        approved_until = 0.0
        approved_device_id = ""
        # Persist remote action claims across reconnects and process restarts. A claimed
        # action is never replayed after an uncertain outcome.
        action_journal = PcActionJournal(default_pc_action_journal_path())
        command_endpoint = UniversalCommandEndpoint(
            default_pc_action_journal_path().with_name("universal_command_endpoint.sqlite3")
        )
        startup_health = inspect_pc_startup_health(action_journal, command_endpoint, args.file_root)
        for item in startup_health:
            level = "OK" if item["healthy"] else "BLOCKED"
            print(f"Startup health [{level}] {item['component']}: {item['detail']}")
        critical_health = [
            item for item in startup_health
            if item["component"] in CRITICAL_STARTUP_HEALTH_COMPONENTS and not item["healthy"]
        ]
        if critical_health:
            raise RuntimeError("PC startup health failed; remote actions are withheld. Preserve the journals for recovery.")
        file_root_health = next(item for item in startup_health if item["component"] == "approved-file-root")
        if not file_root_health["healthy"]:
            args.file_root = ""
            print("Approved-root file actions are disabled until the user selects a valid folder.")
        seen_visual_sequences = {}
        screen_task = asyncio.create_task(share_screen_loop(ws, args.screen_fps, args.screen_target, peer_keys, session_id, device_id)) if share_screen else None
        try:
            async for raw in ws:
                if isinstance(raw, bytes):
                    if args.view_phone_screen:
                        try:
                            source_id, frame_type, jpeg = decode_encrypted_screen_frame(raw, peer_keys, session_id, device_id, seen_visual_sequences)
                            if frame_type == 1:
                                show_phone_screen_frame(jpeg)
                            else:
                                print("Ignored remote camera frame from", source_id, "(screen viewer only).")
                        except Exception as exc:
                            print("Phone screen frame:", str(exc)[:200])
                    continue
                try:
                    message = json.loads(raw)
                except json.JSONDecodeError:
                    continue
                kind = message.get("type")
                encrypted_transport = kind == "e2e_message"
                if kind == "e2e_key_offer":
                    peer_id = str(message.get("fromDeviceId", ""))
                    try:
                        key, fingerprint = derive_e2e_peer_key(e2e_private, str(message.get("publicKey", "")), session_id, device_id, peer_id)
                        trusted = await asyncio.to_thread(confirm,
                            f"Verify Android peer {peer_id}. Compare this fingerprint with the Android screen over a separate trusted channel:\n{fingerprint}\n\nDo both devices show exactly the same fingerprint?")
                        # Store mutable key bytes so disconnect/revocation can overwrite
                        # the live session material before dropping the peer state.
                        peer_key = bytearray(key)
                        del key
                        # A fresh offer starts a new key epoch; wipe any previous
                        # mutable key before replacing the peer state.
                        clear_peer_key(peer_keys, peer_id)
                        peer_keys[peer_id] = {"key": peer_key, "fingerprint": fingerprint,
                                              "local_confirmed": bool(trusted), "remote_confirmed": False}
                        if trusted:
                            await ws.send(json.dumps({"type": "e2e_key_confirm", "targetDeviceId": peer_id, "fingerprint": fingerprint}))
                        else:
                            print("E2E peer was not trusted; encrypted actions and transfers remain blocked.")
                    except Exception as exc:
                        print("Rejected invalid E2E key offer:", str(exc)[:160])
                elif kind == "e2e_key_confirm":
                    peer_id = str(message.get("fromDeviceId", ""))
                    state = peer_keys.get(peer_id)
                    if state and state["fingerprint"] == str(message.get("fingerprint", "")):
                        state["remote_confirmed"] = True
                        print("End-to-end encryption verified with", peer_id)
                    else:
                        if state: state["remote_confirmed"] = False
                        print("E2E fingerprint mismatch; peer is NOT trusted.")
                elif kind == "e2e_message":
                    try:
                        message = decrypt_e2e_message(message, peer_keys, session_id, device_id)
                        kind = message.get("type")
                    except Exception as exc:
                        print("Blocked invalid/untrusted encrypted peer message:", str(exc)[:160])
                        continue
                if kind == "connected":
                    print("Connected to Shraddha AI device session.")
                    for peer in message.get("devices") or []:
                        peer_id = str(peer.get("id", ""))
                        if peer_id and peer_id != device_id:
                            await ws.send(json.dumps({"type": "e2e_key_offer", "targetDeviceId": peer_id, "publicKey": e2e_public_b64}))
                    if incoming_transfer:
                        missing = [index for index in range(incoming_transfer["chunks"]) if index not in incoming_transfer["received"]]
                        await ws.send(json.dumps({"type": "file_transfer_resume", "targetDeviceId": incoming_transfer["source"],
                                                  "transferId": incoming_transfer["id"], "chunkCount": incoming_transfer["chunks"],
                                                  "missingIndexes": missing}))
                elif kind == "control_request":
                    requester_id = str(message.get("fromDeviceId", ""))
                    requester_valid = bool(requester_id) and len(requester_id) <= 80
                    if not allow_control or not requester_valid:
                        approved = False
                    else:
                        approved = await asyncio.to_thread(
                            confirm,
                            f"Allow {message.get('requesterName', 'paired phone')} ({requester_id}) to control this PC for up to {message.get('requestedMinutes', 5)} minutes?"
                        )
                    approved_device_id = requester_id if approved else ""
                    approved_until = time.time() + min(5, max(1, int(message.get("requestedMinutes", 5)))) * 60 if approved else 0
                    await ws.send(json.dumps({
                        "type": "control_response",
                        "requesterDeviceId": requester_id,
                        "approved": approved,
                        "minutes": 5 if approved else 0
                    }))
                    print("PC control", "approved for " + requester_id if approved else "denied")
                elif kind == "remote_action":
                    if not encrypted_transport:
                        print("Blocked plaintext remote action; E2E encryption is mandatory.")
                        continue
                    sender_id = str(message.get("fromDeviceId", ""))
                    action_id = str(message.get("actionId", ""))
                    action = message.get("action") or {}
                    if not isinstance(action, dict):
                        print("Blocked remote action: malformed action payload.")
                        continue
                    try:
                        action_claimed = (
                            message.get("requiresPerActionApproval") is True and
                            action_journal.claim(sender_id, action_id, str(action.get("kind", "unknown"))[:32])
                        )
                    except Exception as exc:
                        print("Blocked remote action: PC action journal unavailable; no desktop action was dispatched:", type(exc).__name__)
                        continue
                    if not action_claimed:
                        print("Blocked remote action: invalid or durably replayed action ID, or missing per-action approval requirement.")
                        continue
                    if not control_grant_allows(allow_control, approved_until, time.time(), approved_device_id, sender_id):
                        print("Blocked remote action: no active grant for this exact paired requester.")
                        continue
                    action_kind = str(action.get("kind", "unknown"))[:32]
                    approval_summary = remote_action_approval_summary(action)
                    shared_request = message.get("universalCommandRequest")
                    requested_confirmation = (
                        bool(shared_request.get("requiresUserConfirmation", True))
                        if isinstance(shared_request, dict) else True
                    )
                    approval_required = remote_action_requires_local_approval(
                        action, requested_confirmation=requested_confirmation
                    )
                    approval_started_at = time.monotonic()
                    locally_confirmed = (
                        await asyncio.to_thread(
                            confirm,
                            f"Review this exact remote action from paired device {sender_id}:\\n\\n{approval_summary}\\n\\nApprove only this one action?"
                        )
                        if approval_required else False
                    )
                    approval_fresh = remote_action_approval_is_fresh(approval_started_at) if approval_required else False
                    approval_expired = locally_confirmed and not approval_fresh
                    grant_still_valid = control_grant_allows(
                        allow_control, approved_until, time.time(), approved_device_id, sender_id
                    )
                    grant_expired = locally_confirmed and approval_fresh and not grant_still_valid
                    if approval_expired or grant_expired:
                        locally_confirmed = False
                    protocol_response = None
                    if isinstance(shared_request, dict):
                        result_holder = {}
                        before_state_holder = {"value": None}
                        async def dispatch_shared(_request):
                            # Capture the exact foreground UIA state immediately before
                            # non-launch actions. If it cannot be observed, do not dispatch.
                            if action_kind != "open_app":
                                before_state = await asyncio.to_thread(capture_windows_accessibility_state, action)
                                if before_state is None:
                                    result_holder["value"] = "blocked_pre_action_uia_observation_unavailable"
                                    return False
                                before_state_holder["value"] = before_state
                            try:
                                dispatched_result = await execute_action(
                                    action, args.allow_typing, args.allow_ocr, args.file_root, offline_model,
                                    preapproved=True
                                )
                            except Exception as exc:
                                dispatched_result = "action_error:" + type(exc).__name__
                            result_holder["value"] = dispatched_result
                            # A user-declined action is a definitive no-dispatch
                            # result; ambiguous post-effect failures remain unverified.
                            return not pc_dispatch_result_is_definite_rejection(dispatched_result)
                        async def verify_shared(_request):
                            if action_kind == "open_app":
                                # App launch is asynchronous. Re-observe the foreground window
                                # for a bounded period instead of checking only the instant that
                                # CreateProcess returned.
                                deadline = asyncio.get_running_loop().time() + 10.0
                                while True:
                                    title = await asyncio.to_thread(capture_active_window_title)
                                    evidence = verify_windows_command_postcondition(_request, title)
                                    if evidence:
                                        return evidence
                                    if asyncio.get_running_loop().time() >= deadline:
                                        return ()
                                    await asyncio.sleep(0.25)
                            after_state = await asyncio.to_thread(capture_windows_accessibility_state, action)
                            return verify_windows_command_postcondition(
                                _request,
                                before_state=before_state_holder["value"],
                                after_state=after_state,
                            )
                        protocol_response = await command_endpoint.handle_async(
                            shared_request, dispatch_shared, verify_shared,
                            user_confirmed=bool(locally_confirmed)
                        )
                        result = result_holder.get(
                            "value",
                            "local_approval_expired" if approval_expired else
                            "remote_control_grant_expired" if grant_expired else
                            "denied_by_local_user" if not locally_confirmed else
                            "shared_endpoint_did_not_dispatch"
                        )
                    elif not locally_confirmed:
                        result = (
                            "local_approval_expired" if approval_expired else
                            "remote_control_grant_expired" if grant_expired else
                            "denied_by_local_user"
                        )
                    else:
                        try:
                            result = await execute_action(action, args.allow_typing, args.allow_ocr, args.file_root, offline_model)
                        except Exception as exc:
                            result = "action_error:" + type(exc).__name__
                    print("Remote action:", action_kind, "=>", result[:500])
                    result_payload = build_remote_action_result_payload(action_kind, result)
                    if not isinstance(protocol_response, dict):
                        protocol_response = CommandResponse(
                            action_id, "UNKNOWN", "shared_command_response_unavailable"
                        ).to_wire()
                    result_payload = merge_remote_action_protocol_response(
                        result_payload, protocol_response, action_id, action_kind
                    )
                    # Persist only a bounded outcome code; never persist message contents.
                    protocol_outcome = result_payload.get("outcome", "")
                    outcome_code = pc_action_journal_outcome(
                        protocol_outcome, result_payload.get("ok")
                    )
                    try:
                        journal_finished = await asyncio.to_thread(
                            action_journal.finish, sender_id, action_id, outcome_code
                        )
                    except Exception as exc:
                        journal_finished = False
                        print("PC action journal completion failed; outcome remains uncertain:", type(exc).__name__)
                    if not journal_finished:
                        # The external action may have happened, but durable completion
                        # could not be recorded. Report uncertainty, never success.
                        result_payload = {
                            "ok": False,
                            "action_kind": action_kind,
                            "result": "outcome_uncertain_journal_write_failed_do_not_retry"
                        }
                        if isinstance(shared_request, dict):
                            result_payload.update({
                                "protocolVersion": 1, "commandId": action_id,
                                "outcome": "UNKNOWN",
                                "reason": "outcome_uncertain_journal_write_failed_do_not_retry",
                                "evidence": []
                            })
                    await send_e2e_message(ws, peer_keys, session_id, device_id, sender_id,
                                           "remote_action_result", action_id, result_payload,
                                           action_kind=action_kind)
                elif kind == "control_result":
                    if phone_action and message.get("targetDeviceId") == args.control_phone and message.get("approved") is True:
                        action_id = __import__("secrets").token_urlsafe(18)
                        shared_request = legacy_pc_action_to_request(
                            action_id, phone_action, target="android.accessibility"
                        )
                        await send_e2e_message(ws, peer_keys, session_id, device_id, args.control_phone,
                                               "remote_action", action_id, shared_request,
                                               action_kind=str(phone_action.get("kind", "unknown")))
                        phone_action_sent = True
                        print("Android owner approved. Sending one locally-confirmed action…")
                    elif phone_action:
                        print("Android remote-control request was denied or expired:", str(message.get("reason", "not approved"))[:240])
                        break
                elif kind == "remote_action_result":
                    if not encrypted_transport:
                        print("Blocked plaintext remote action result; E2E encryption is mandatory.")
                        continue
                    if phone_action_sent and message.get("fromDeviceId") == args.control_phone:
                        print("Android action result:", str(message.get("result", "no result"))[:1000])
                        break
                elif kind == "task_handoff":
                    if not encrypted_transport:
                        print("Blocked plaintext task handoff; E2E encryption is mandatory.")
                        continue
                    sender_id = str(message.get("fromDeviceId", ""))
                    task_id = str(message.get("requestId", ""))
                    task = message.get("task")
                    expires_at = message.get("expiresAt")
                    if (not re.fullmatch(r"[A-Za-z0-9_-]{12,64}", task_id) or
                        not isinstance(task, dict) or not isinstance(expires_at, (int, float)) or
                        isinstance(expires_at, bool) or not time.time() * 1000 < expires_at <= time.time() * 1000 + 15 * 60_000 or
                        not isinstance(task.get("title"), str) or not task["title"].strip() or
                        not isinstance(task.get("description"), str) or not task["description"].strip()):
                        print("Rejected expired or malformed task handoff.")
                        continue
                    steps = task.get("steps", [])
                    if not isinstance(steps, list) or len(steps) > 12 or any(not isinstance(step, str) or len(step) > 300 for step in steps):
                        print("Rejected malformed task steps.")
                        continue
                    summary = (f"Task from paired Android device {sender_id}:\\n"
                               f"{task['title'][:120]}\\n{task['description'][:3000]}\\n" +
                               "\\n".join(f"{i + 1}. {step}" for i, step in enumerate(steps)))
                    accepted = await asyncio.to_thread(confirm, summary + "\\n\\nAccept this task handoff? No task will execute automatically.")
                    await send_e2e_message(
                        ws, peer_keys, session_id, device_id, sender_id,
                        "task_handoff_response", task_id,
                        {"accepted": bool(accepted), "note": "Reviewed and accepted" if accepted else "Declined by PC user"}
                    )
                    print("Task handoff", "accepted" if accepted else "declined", "by local PC user.")
                elif kind == "task_handoff_response":
                    if not encrypted_transport:
                        print("Blocked plaintext task handoff response; E2E encryption is mandatory.")
                        continue
                    accepted = message.get("accepted") is True
                    print("Android task handoff response:", "accepted" if accepted else "declined",
                          str(message.get("note", ""))[:300])
                elif kind == "data_share_request":
                    requester_id = str(message.get("fromDeviceId", ""))
                    category = str(message.get("category", ""))
                    request_id = str(message.get("requestId", ""))
                    allowed = (category in {"documents", "media"} and allow_file_receive) or (category == "clipboard" and allow_control)
                    approved = bool(allowed and await asyncio.to_thread(confirm, f"Allow one-time {category} share request from paired device {requester_id}?"))
                    await ws.send(json.dumps({"type": "data_share_response", "requesterDeviceId": requester_id, "category": category, "requestId": request_id, "approved": approved, "minutes": 5 if approved else 0}))
                elif kind == "data_share_result" and clipboard_send and message.get("requestId") == clipboard_send[0]:
                    if message.get("approved") is True and message.get("category") == "clipboard":
                        await send_e2e_message(ws, peer_keys, session_id, device_id, args.send_clipboard_to,
                                               "clipboard_payload", clipboard_send[0], clipboard_send[1])
                        print("Clipboard text sent with end-to-end encryption after explicit device approval.")
                    else: print("Clipboard sync was denied.")
                elif kind == "data_share_result" and file_send and message.get("requestId") == file_send["requestId"]:
                    if message.get("approved") is True and message.get("category") == "documents":
                        manifest = file_send["manifest"]
                        await ws.send(json.dumps({"type": "file_transfer_start", "targetDeviceId": file_send["target"], "requestId": file_send["requestId"], "transferId": file_send["transferId"], "fileName": manifest["name"], "sizeBytes": manifest["size"], "chunkCount": manifest["chunks"], "sha256": manifest["sha256"]}))
                        print("Receiver approved. Manifest sent; waiting for the receiver to choose a save destination…")
                    else: print("File transfer permission denied.")
                elif kind == "file_transfer_start":
                    source_id = str(message.get("fromDeviceId", ""))
                    transfer_id = str(message.get("transferId", ""))
                    name = str(message.get("fileName", "incoming-file"))[:120]
                    size = int(message.get("sizeBytes", 0)); chunks = int(message.get("chunkCount", 0)); digest = str(message.get("sha256", ""))
                    if not allow_file_receive or size < 1 or size > MAX_TRANSFER_BYTES or chunks < 1 or chunks > 2200 or not re.fullmatch(r"[a-f0-9]{64}", digest):
                        await ws.send(json.dumps({"type": "file_transfer_cancel", "targetDeviceId": source_id, "transferId": transfer_id, "reason": "invalid_manifest_or_permission"}))
                        continue
                    approved = await asyncio.to_thread(confirm, f"Receive {name} ({size} bytes) from {source_id}?")
                    destination = await asyncio.to_thread(windows_save_file, name) if approved else ""
                    if not destination:
                        await ws.send(json.dumps({"type": "file_transfer_cancel", "targetDeviceId": source_id, "transferId": transfer_id, "reason": "receiver_cancelled"}))
                        continue
                    temporary = destination + ".shraddha-part"
                    stream = open(temporary, "w+b"); stream.truncate(size)
                    incoming_transfer = {"id": transfer_id, "source": source_id, "name": name, "size": size, "chunks": chunks, "sha256": digest, "path": destination, "temp": temporary, "stream": stream, "received": set()}
                    transfer_state_file.write_text(json.dumps({"id": transfer_id, "source": source_id, "name": name, "size": size, "chunks": chunks, "sha256": digest, "path": destination, "temp": temporary, "received": []}), encoding="utf-8")
                    await ws.send(json.dumps({"type": "file_transfer_ack", "targetDeviceId": source_id, "transferId": transfer_id, "index": -1, "complete": False, "ok": True}))
                    print(f"Receiving {name}: 0/{chunks} chunks (0%).")
                elif kind == "file_transfer_chunk" and incoming_transfer and message.get("transferId") == incoming_transfer["id"]:
                    if not encrypted_transport:
                        print("Blocked plaintext file chunk; E2E encryption is mandatory.")
                        continue
                    try:
                        import base64
                        index = int(message.get("index", -1)); data = validate_transfer_chunk(index, incoming_transfer["chunks"], str(message.get("payload", "")))
                        expected = incoming_transfer["size"] - index * FILE_CHUNK_BYTES if index == incoming_transfer["chunks"] - 1 else FILE_CHUNK_BYTES
                        if len(data) != expected: raise ValueError("Chunk size mismatch")
                        if index not in incoming_transfer["received"]:
                            incoming_transfer["stream"].seek(index * FILE_CHUNK_BYTES); incoming_transfer["stream"].write(data); incoming_transfer["received"].add(index)
                        await ws.send(json.dumps({"type": "file_transfer_ack", "targetDeviceId": incoming_transfer["source"], "transferId": incoming_transfer["id"], "index": index, "complete": False, "ok": True}))
                        count = len(incoming_transfer["received"]); total = incoming_transfer["chunks"]
                        transfer_state_file.write_text(json.dumps({"id": incoming_transfer["id"], "source": incoming_transfer["source"], "name": incoming_transfer["name"], "size": incoming_transfer["size"], "chunks": total, "sha256": incoming_transfer["sha256"], "path": incoming_transfer["path"], "temp": incoming_transfer["temp"], "received": sorted(incoming_transfer["received"])}), encoding="utf-8")
                        received_name = incoming_transfer["name"]
                        print(f"Receiving {received_name}: {count}/{total} chunks ({count*100//total}%).", end="\\r", flush=True)
                        if count == total:
                            incoming_transfer["stream"].flush(); incoming_transfer["stream"].close()
                            if not verify_transfer_file(incoming_transfer["temp"], incoming_transfer["size"], incoming_transfer["sha256"]):
                                import os
                                os.remove(incoming_transfer["temp"]); raise ValueError("Final SHA-256 verification failed")
                            import os
                            os.replace(incoming_transfer["temp"], incoming_transfer["path"])
                            await ws.send(json.dumps({"type": "file_transfer_ack", "targetDeviceId": incoming_transfer["source"], "transferId": incoming_transfer["id"], "index": -1, "complete": True, "ok": True}))
                            saved_path = incoming_transfer["path"]
                            print(f"\\nSaved and SHA-256 verified: {saved_path}")
                            incoming_transfer = None
                            transfer_state_file.unlink(missing_ok=True)
                    except Exception as exc: print("File receive error:", str(exc)[:200])
                elif kind == "file_transfer_resume" and file_send and message.get("transferId") == file_send["transferId"]:
                    if (message.get("fromDeviceId") != file_send["target"] or
                        message.get("chunkCount") != file_send["manifest"]["chunks"]):
                        print("Rejected resume request: paired peer or transfer manifest mismatch.")
                        continue
                    try:
                        safe_missing = validate_missing_transfer_indexes(message.get("missingIndexes"), file_send["manifest"]["chunks"])
                    except ValueError as exc:
                        print("Rejected resume request:", str(exc))
                        continue
                    print(f"Resume requested: retransmitting {len(safe_missing)} missing chunks.")
                    await send_file_chunks(ws, file_send["target"], file_send["transferId"], file_send["path"], safe_missing, peer_keys, session_id, device_id)
                elif kind == "file_transfer_ack" and file_send and message.get("transferId") == file_send["transferId"]:
                    if message.get("complete"): print("Receiver confirmed file save and SHA-256 verification.")
                    elif message.get("index") == -1 and message.get("ok") is True:
                        manifest = file_send["manifest"]
                        print("Receiver selected a save location. Starting transfer…")
                        await send_file_chunks(ws, file_send["target"], file_send["transferId"], file_send["path"], list(range(manifest["chunks"])), peer_keys, session_id, device_id)
                elif kind == "file_transfer_cancel":
                    if incoming_transfer and message.get("transferId") == incoming_transfer["id"]:
                        try: incoming_transfer["stream"].close()
                        except Exception: pass
                        print("Incoming transfer cancelled by peer.")
                        incoming_transfer = None
                        transfer_state_file.unlink(missing_ok=True)
                elif kind == "data_share_payload" and message.get("category") == "clipboard" and message.get("contentType") == "clipboard_text":
                    text_value = decode_clipboard_payload(message)
                    if await asyncio.to_thread(confirm, "Copy approved paired-device clipboard text onto this Windows PC?"):
                        import pyperclip
                        await asyncio.to_thread(pyperclip.copy, text_value)
                        print("Clipboard text copied locally.")
                elif kind == "data_share_payload":
                    try:
                        import base64, hashlib, tempfile
                        temp_path = None
                        category = str(message.get("category", ""))
                        if category not in {"media", "documents"}:
                            raise ValueError("Unsupported shared-file category")
                        if str(message.get("contentType", "")) != "file":
                            raise ValueError("Unsupported shared attachment content type")
                        mime_type = str(message.get("mimeType", ""))
                        if not mime_type or len(mime_type) > 100 or any(ord(ch) < 32 for ch in mime_type):
                            raise ValueError("Invalid shared attachment MIME type")
                        size = int(message.get("sizeBytes", -1))
                        if size < 1 or size > 650_000:
                            raise ValueError("Shared attachment exceeds the 650 KB quick-share limit")
                        encoded = str(message.get("payload", ""))
                        raw = base64.b64decode(encoded, validate=True)
                        if len(raw) != size:
                            raise ValueError("Shared attachment byte length mismatch")
                        expected = str(message.get("sha256", "")).lower()
                        if not re.fullmatch(r"[a-f0-9]{64}", expected) or hashlib.sha256(raw).hexdigest() != expected:
                            raise ValueError("Shared attachment SHA-256 verification failed")
                        supplied_name = str(message.get("fileName", "shared-file"))[:120]
                        safe_name = re.sub(r"[^A-Za-z0-9._ -]", "_", Path(supplied_name).name).strip(" .") or "shared-file"
                        if safe_name.split(".")[0].upper() in {"CON", "PRN", "AUX", "NUL", *(f"COM{i}" for i in range(1, 10)), *(f"LPT{i}" for i in range(1, 10))}:
                            safe_name = "_" + safe_name
                        if not await asyncio.to_thread(confirm, f"Save verified {category} attachment '{safe_name}' to Downloads/Shraddha Transfers?"):
                            print("Shared attachment declined by PC user.")
                        else:
                            destination_dir = Path.home() / "Downloads" / "Shraddha Transfers"
                            destination_dir.mkdir(parents=True, exist_ok=True)
                            destination = destination_dir / safe_name
                            stem, suffix = destination.stem, destination.suffix
                            counter = 1
                            while destination.exists():
                                destination = destination_dir / f"{stem} ({counter}){suffix}"
                                counter += 1
                            with tempfile.NamedTemporaryFile(prefix=".shraddha-", suffix=".part", dir=destination_dir, delete=False) as temp_file:
                                temp_path = Path(temp_file.name)
                                temp_file.write(raw)
                                temp_file.flush()
                                os.fsync(temp_file.fileno())
                            os.replace(temp_path, destination)
                            temp_path = None
                            print(f"Saved SHA-256 verified attachment: {destination}")
                    except Exception as exc:
                        if temp_path is not None:
                            try: temp_path.unlink(missing_ok=True)
                            except Exception: pass
                        print("Shared attachment rejected:", str(exc)[:200])
                elif kind == "device_revoked":
                    peer_id = str(message.get("deviceId", ""))
                    clear_peer_key(peer_keys, peer_id)
                    print("Paired device revoked; its ephemeral E2E key was discarded:", peer_id)
                elif kind == "peer_status":
                    peer_id = str(message.get("deviceId", ""))
                    if message.get("online") is True and peer_id and peer_id != device_id and peer_id not in peer_keys:
                        await ws.send(json.dumps({"type": "e2e_key_offer", "targetDeviceId": peer_id, "publicKey": e2e_public_b64}))
                    elif message.get("online") is not True:
                        clear_peer_key(peer_keys, peer_id)
                    print("Paired device", message.get("name"), "online" if message.get("online") else "offline")
        finally:
            if proactive_task:
                proactive_task.cancel()
                try:
                    await proactive_task
                except asyncio.CancelledError:
                    pass
            if screen_task:
                screen_task.cancel()
                try:
                    await screen_task
                except asyncio.CancelledError:
                    pass
            # Stop every task that can use a peer key before wiping this
            # connection's derived keys and starting a fresh reconnect epoch.
            for peer_id in list(peer_keys):
                clear_peer_key(peer_keys, peer_id)
            if args.view_phone_screen:
                try:
                    import cv2
                    cv2.destroyAllWindows()
                except Exception:
                    pass



async def run(args) -> None:
    attempt = 0
    while True:
        try:
            await run_once(args)
            if args.control_phone or args.voice_control_phone: return
            attempt = 0
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            if args.no_auto_reconnect: raise
            print('Relay connection interrupted:', str(exc)[:200])
        if args.no_auto_reconnect: return
        delay = reconnect_delay(attempt)
        attempt += 1
        print(f'Retrying secure relay in {delay:.0f}s. Press Ctrl+C to stop.')
        await asyncio.sleep(delay)

async def proactive_presence_monitor(args, ws, peer_keys, session_id: str, device_id: str) -> None:
    """Run local, opt-in presence checks without inspecting private user content."""
    from proactive_presence import (
        PresenceStore, build_proactive_return_payload, default_state_path,
        is_quiet_hours, show_presence_notification, windows_fullscreen_focus,
        windows_meeting_app_active, windows_idle_seconds,
    )

    target_id = str(args.proactive_return_to or "")
    if target_id and not re.fullmatch(r"[A-Za-z0-9_-]{8,128}", target_id):
        raise ValueError("The proactive-return target must be a valid paired Android device ID.")
    store = PresenceStore(default_state_path())
    if args.proactive_presence:
        store.configure(True)
    pending_payload = None
    pending_deadline = 0.0
    last_activity_sent = {}
    print(
        "Shraddha proactive monitor is running. "
        "Local reminders and paired-device activity sharing follow their separate opt-ins."
    )
    while True:
        # Never send to an unverified/offline peer. Keep a return suggestion briefly
        # pending so a peer that finishes E2E verification on a later poll can receive it.
        peer_state = peer_keys.get(target_id) if target_id else None
        relay_ready = bool(
            peer_state and peer_state.get("local_confirmed")
            and peer_state.get("remote_confirmed")
        )
        idle_seconds = await asyncio.to_thread(windows_idle_seconds)
        # Read settings on every poll so pause, snooze and threshold changes take
        # effect immediately without restarting the companion.
        settings = store.get_settings()
        away_after_seconds = (
            settings["away_after_seconds"]
            if args.presence_away_after_seconds == 120 else args.presence_away_after_seconds
        )
        long_absence_hours = (
            settings["long_absence_hours"]
            if args.presence_long_absence_hours == 48 else args.presence_long_absence_hours
        )
        cooldown_seconds = (
            settings["cooldown_seconds"]
            if args.presence_cooldown_seconds == 3600 else args.presence_cooldown_seconds
        )
        daily_limit = (
            settings["daily_limit"]
            if args.presence_daily_limit == 3 else args.presence_daily_limit
        )
        quiet_start = settings["quiet_start"] if args.presence_quiet_start == "22:00" else args.presence_quiet_start
        quiet_end = settings["quiet_end"] if args.presence_quiet_end == "08:00" else args.presence_quiet_end
        quiet = is_quiet_hours(start=quiet_start, end=quiet_end)
        if settings["share_activity"]:
            # The PC sends only a coarse timestamp while recently active. It never
            # sends input events, window titles, content, screenshots or audio.
            if idle_seconds is not None and idle_seconds < away_after_seconds:
                import time
                observed_at = int(time.time() * 1000)
                for peer_id, peer_state in list(peer_keys.items()):
                    if not (peer_state.get("local_confirmed") and peer_state.get("remote_confirmed")):
                        continue
                    if time.monotonic() - last_activity_sent.get(peer_id, 0.0) < 30:
                        continue
                    try:
                        await send_e2e_message(
                            ws, peer_keys, session_id, device_id, peer_id,
                            "presence_activity", "", {"observedAt": observed_at},
                        )
                        last_activity_sent[peer_id] = time.monotonic()
                    except Exception as exc:
                        print("Paired activity heartbeat will retry:", str(exc)[:160])

        decision = None
        if args.proactive_presence:
            decision = store.evaluate(
                idle_seconds=idle_seconds,
                away_after_seconds=away_after_seconds,
                long_absence_seconds=long_absence_hours * 3600,
                cooldown_seconds=cooldown_seconds,
                daily_limit=daily_limit,
                quiet_hours=quiet,
                focus_suppressed=(
                    args.presence_focus_suppressed
                    or settings["focus_suppressed"]
                    or await asyncio.to_thread(windows_fullscreen_focus)
                    or await asyncio.to_thread(windows_meeting_app_active)
                ),
            )
        if decision is not None and decision.should_notify:
            message = (
                "Welcome back. आप वापस आ गए हैं। Take a moment to settle in."
                if decision.reason == "long_absence_return"
                else "Welcome back. आपका PC फिर active है।"
            )
            await asyncio.to_thread(show_presence_notification, message)
            if target_id:
                import time
                pending_payload = build_proactive_return_payload(int(time.time() * 1000))
                pending_deadline = time.monotonic() + 15 * 60

        if pending_payload is not None:
            import time
            if time.monotonic() >= pending_deadline:
                pending_payload = None
                print("Pending proactive return suggestion expired before peer verification.")
            elif relay_ready:
                try:
                    await send_e2e_message(
                        ws, peer_keys, session_id, device_id, target_id,
                        "proactive_return", pending_payload["requestId"], pending_payload,
                    )
                    pending_payload = None
                    print("Encrypted return suggestion sent to the selected paired Android device.")
                except Exception as exc:
                    # Retain the same request ID for bounded retry while the peer is verified.
                    print("Proactive return relay send will retry:", str(exc)[:180])
        await asyncio.sleep(args.presence_poll_seconds)


def hash_operator_evidence_file(path_value: str) -> str:
    """Hash a bounded, regular local evidence file selected by the PC operator."""
    if not isinstance(path_value, str) or not path_value.strip():
        raise ValueError("An evidence file path is required.")
    path = Path(path_value).expanduser()
    if any(part.is_symlink() for part in (path, *path.parents)) or not path.is_file():
        raise ValueError("Evidence must be a regular file reached without symbolic-link path components.")
    size = path.stat().st_size
    if size <= 0 or size > 5 * 1024 * 1024:
        raise ValueError("Evidence file must be between 1 byte and 5 MiB.")
    digest = hashlib.sha256()
    total = 0
    with path.open("rb") as handle:
        while True:
            chunk = handle.read(64 * 1024)
            if not chunk:
                break
            total += len(chunk)
            if total > 5 * 1024 * 1024:
                raise ValueError("Evidence file exceeds the 5 MiB limit.")
            digest.update(chunk)
    if total != size:
        raise ValueError("Evidence file changed while being read; retry with a stable file.")
    return digest.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description="Consent-gated Shraddha AI Windows PC companion")
    parser.add_argument("--list-pc-action-recovery", action="store_true", help="List interrupted PC actions requiring local operator review, then exit")
    parser.add_argument("--reconcile-pc-action", nargs=2, metavar=("SENDER_ID", "ACTION_ID"), help="Record the operator-observed result for one interrupted action; never replays it")
    parser.add_argument("--pc-action-outcome", choices=["observed_completed", "observed_failed"], help="Observed outcome required with --reconcile-pc-action")
    parser.add_argument("--pc-action-evidence", default="", help="Path to a local screenshot or other evidence file (max 5 MiB)")
    parser.add_argument("--operator-confirmed-target-inspected", action="store_true", help="Confirm you personally inspected the target app/device and evidence matches this exact action")
    parser.add_argument("--base-url", default="", help="HTTPS URL of your Shraddha relay (saved after pairing)")
    parser.add_argument("--pairing-code", default=os.environ.get("SHRADDHA_PAIRING_CODE", ""), help="Six-digit code shown by the Android owner device (first run or re-pair); environment is supported for MYRA handoff")
    parser.add_argument("--scan-pairing-qr", action="store_true", help="Use the PC camera to scan a Shraddha pairing QR; requires requirements-qr.txt")
    parser.add_argument("--control-phone", default="", help="Paired Android device ID to control after its owner approves")
    parser.add_argument("--voice-control-phone", default="", help="Listen for one allowlisted offline voice command for this paired Android device")
    parser.add_argument("--send-clipboard-to", default="", help="Request one-time permission then send current Windows clipboard text to this paired device")
    parser.add_argument("--send-file-to", default="", help="Choose a Windows file and request one-time Documents permission before sending it")
    parser.add_argument("--send-file", default="", help="Optional exact source path used with --send-file-to; otherwise open a Windows file picker")
    parser.add_argument("--allow-file-receive", action="store_true", help="Offer Windows file receive permission; each incoming file still requires confirmation and a save picker")
    parser.add_argument("--vosk-model", default="", help="Local Vosk model folder used for offline voice commands")
    parser.add_argument("--no-auto-reconnect", action="store_true", help="Exit instead of retrying after relay disconnection")
    parser.add_argument("--phone-action", choices=["tap", "swipe", "type", "click_text", "open_app", "scroll", "back", "home"], default="back")
    parser.add_argument("--phone-x", type=float, default=0.5); parser.add_argument("--phone-y", type=float, default=0.5)
    parser.add_argument("--phone-x1", type=float, default=0.5); parser.add_argument("--phone-y1", type=float, default=0.8)
    parser.add_argument("--phone-x2", type=float, default=0.5); parser.add_argument("--phone-y2", type=float, default=0.2)
    parser.add_argument("--phone-text", default="", help="Text or exact visible button label for the selected Android action")
    parser.add_argument("--phone-app", default="", help="Installed Android app name for open_app")
    parser.add_argument("--phone-scroll", type=int, default=-3)
    parser.add_argument("--device-name", default="My Windows PC")
    parser.add_argument("--allow-typing", action="store_true", help="Enable text paste; each paste still asks PC user")
    parser.add_argument("--allow-ocr", action="store_true", help="Enable active-window OCR and unique text clicks; each request asks PC user")
    parser.add_argument("--file-root", default="", help="Optional approved workspace root for bounded file/folder operations; each request asks PC user")
    parser.add_argument("--offline-model", default="", help="Local GGUF model file for private offline inference on this PC")
    parser.add_argument("--share-screen", action="store_true", help="Offer optional live PC screen sharing; still requires a separate local confirmation")
    parser.add_argument("--view-phone-screen", action="store_true", help="Display targeted Android screen frames on this PC; install requirements-qr.txt")
    parser.add_argument("--screen-fps", type=float, default=1.0, help="PC screen share frame rate, clamped to 0.5–2 FPS")
    parser.add_argument("--screen-target", default="", help="Optional paired device ID; blank broadcasts to paired devices")
    parser.add_argument("--browser-workspace", action="store_true", help="Open the general user-controlled HTTPS browser workspace instead of starting the paired relay")
    parser.add_argument("--browser-start-url", default="https://github.com", help="Initial public HTTPS page for --browser-workspace")
    parser.add_argument("--forget-pairing", action="store_true", help="Delete saved PC pairing from Windows Credential Manager and exit")
    parser.add_argument("--proactive-presence", action="store_true", help="Opt in to local idle/return reminders; asks for confirmation and stores only coarse timestamps")
    parser.add_argument("--presence-settings", action="store_true", help="Open the local Proactive Companion settings window and exit")
    parser.add_argument("--proactive-return-to", default="", help="Optional exact paired Android device ID for encrypted return suggestions; requires --proactive-presence and mutual E2E verification")
    parser.add_argument("--disable-proactive-presence", action="store_true", help="Disable and pause saved local proactive-presence settings")
    parser.add_argument("--clear-presence-data", action="store_true", help="Erase locally stored proactive-presence state and opt out")
    parser.add_argument("--presence-away-after-seconds", type=int, default=120, help="Idle duration before marking the PC away (minimum 60)")
    parser.add_argument("--presence-long-absence-hours", type=int, default=48, help="Classify a return as long absence after this many hours")
    parser.add_argument("--presence-poll-seconds", type=int, default=30, help="Local idle polling interval (10–300 seconds)")
    parser.add_argument("--presence-cooldown-seconds", type=int, default=3600, help="Minimum time between proactive reminders")
    parser.add_argument("--presence-daily-limit", type=int, default=3, help="Maximum proactive reminders per local day")
    parser.add_argument("--presence-quiet-start", default="22:00", help="Local quiet-hours start in 24-hour HH:MM format")
    parser.add_argument("--presence-quiet-end", default="08:00", help="Local quiet-hours end in 24-hour HH:MM format")
    parser.add_argument("--presence-focus-suppressed", action="store_true", help="Suppress all proactive reminders for this run (manual focus mode)")
    args = parser.parse_args()
    if args.list_pc_action_recovery or args.reconcile_pc_action:
        try:
            journal = PcActionJournal(default_pc_action_journal_path())
            if args.list_pc_action_recovery:
                pending = journal.list_uncertain()
                if not pending:
                    print("No interrupted PC actions require review.")
                else:
                    print("Interrupted actions (inspect the target app/device manually; do not retry them):")
                    for item in pending:
                        print(
                            f"sender={item['sender_id']} action_id={item['action_id']} "
                            f"kind={item['action_kind']} created_at={item['created_at']}"
                        )
                return 0
            if not args.pc_action_outcome or not args.pc_action_evidence:
                parser.error("--reconcile-pc-action requires --pc-action-outcome and --pc-action-evidence")
            if not args.operator_confirmed_target_inspected:
                parser.error("Before reconciliation, inspect the real target and pass --operator-confirmed-target-inspected")
            sender_id, action_id = args.reconcile_pc_action
            record = journal.get(sender_id, action_id)
            if record is None or record["state"] != "uncertain":
                print("Refused: action is missing or is not in uncertain state.", file=sys.stderr)
                return 2
            evidence_hash = hash_operator_evidence_file(args.pc_action_evidence)
            if not journal.reconcile(sender_id, action_id, args.pc_action_outcome, evidence_hash):
                print("Reconciliation was not recorded; preserve the journal and investigate.", file=sys.stderr)
                return 2
            print(
                f"Recorded {args.pc_action_outcome} for {action_id}. "
                f"Evidence SHA-256: {evidence_hash}. No action was executed or replayed."
            )
            print("This records operator attestation and file integrity, not independent proof that the observation is truthful.")
            return 0
        except Exception as exc:
            print("PC action recovery failed:", str(exc)[:240], file=sys.stderr)
            return 1
    from proactive_presence import PresenceStore, default_state_path
    args.share_presence_activity = PresenceStore(default_state_path()).get_settings()["share_activity"]
    if args.presence_settings:
        try:
            from proactive_presence import PresenceStore, default_state_path, show_presence_settings_dialog
            show_presence_settings_dialog(PresenceStore(default_state_path()))
            return 0
        except Exception as exc:
            print("Proactive Companion settings could not open:", str(exc)[:240], file=sys.stderr)
            return 1
    if args.disable_proactive_presence or args.clear_presence_data:
        from proactive_presence import PresenceStore, default_state_path
        store = PresenceStore(default_state_path())
        if args.clear_presence_data:
            store.clear()
            print("Proactive-presence data erased and opt-in disabled.")
        else:
            store.configure(False)
            print("Proactive presence disabled.")
        return 0
    if args.proactive_return_to and not args.proactive_presence:
        parser.error("--proactive-return-to requires --proactive-presence and its explicit local consent prompt.")
    if args.proactive_presence:
        from proactive_presence import is_quiet_hours
        if args.presence_away_after_seconds < 60 or args.presence_long_absence_hours < 1:
            parser.error("Presence thresholds must be at least 60 seconds and 1 hour.")
        if not 10 <= args.presence_poll_seconds <= 300:
            parser.error("Presence polling interval must be between 10 and 300 seconds.")
        if args.presence_cooldown_seconds < 0 or not 1 <= args.presence_daily_limit <= 24:
            parser.error("Presence cooldown must be non-negative and daily limit must be 1–24.")
        try:
            is_quiet_hours(start=args.presence_quiet_start, end=args.presence_quiet_end)
        except ValueError as exc:
            parser.error(str(exc))
        if not confirm(
            "Enable local proactive presence reminders? Only coarse idle timestamps and "
            "notification counters are stored; no keystrokes, window titles, screen, "
            "camera, microphone, or cloud upload are used."
        ):
            args.proactive_presence = False
            print("Proactive presence remains off.")
    if args.browser_workspace:
        try:
            from urllib.parse import urlsplit
            parsed_start = urlsplit(args.browser_start_url)
            if parsed_start.scheme != "https" or not parsed_start.hostname or parsed_start.username or parsed_start.password:
                raise ValueError("Browser workspace start URL must be a public HTTPS URL without embedded credentials.")
            import tkinter as tk
            from pc_companion.general_browser_ui import GeneralBrowserWindow
            root = tk.Tk()
            root.withdraw()
            GeneralBrowserWindow(root, initial_url=args.browser_start_url, close_parent_on_exit=True)
            root.mainloop()
            return 0
        except Exception as exc:
            print("Browser workspace could not start:", str(exc)[:240], file=sys.stderr)
            return 1
    if args.forget_pairing:
        try:
            import keyring
            keyring.delete_password("shraddha-pc-companion", "device-pairing")
            print("Saved PC pairing deleted.")
            return 0
        except Exception as exc:
            print("Could not remove saved pairing:", exc)
            return 1
    try:
        asyncio.run(run(args))
        return 0
    except KeyboardInterrupt:
        print("PC companion stopped.")
        return 0
    except Exception as exc:
        print("PC companion error:", exc, file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
