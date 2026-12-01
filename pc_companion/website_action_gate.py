"""One-use approval gate for website/account mutations.

This module does not automate websites by itself. A caller must first show the
exact action/resource/payload to the local user, receive an explicit approval,
then invoke a narrowly allow-listed adapter through execute_once().
"""
from __future__ import annotations

import hashlib
import json
import secrets
import time
from dataclasses import dataclass
from typing import Any, Callable
from urllib.parse import urlparse

MUTATING_ACTIONS = {
    "create_issue", "comment", "create_pull_request", "merge_pull_request",
    "deploy", "promote_deployment", "rollback_deployment", "change_setting",
    "upload", "publish", "delete", "send_message", "submit_form",
}
ALLOWED_HOSTS = {"github.com", "www.github.com", "vercel.com", "www.vercel.com",
                 "docs.github.com", "docs.vercel.com"}
SECRET_KEYS = {"password", "passwd", "token", "access_token", "refresh_token",
               "api_key", "apikey", "secret", "otp", "pin", "authorization"}


def validate_public_target(url: str) -> str:
    parsed = urlparse(str(url or "").strip())
    host = (parsed.hostname or "").casefold().rstrip(".")
    if parsed.scheme != "https" or not host or parsed.username or parsed.password:
        raise ValueError("केवल credentials-विहीन HTTPS target स्वीकार है।")
    if parsed.port not in (None, 443):
        raise ValueError("Non-standard port अस्वीकार है।")
    if not any(host == allowed or host.endswith("." + allowed) for allowed in ALLOWED_HOSTS):
        raise ValueError("Website इस reviewed workflow में allow-listed नहीं है।")
    return parsed.geturl()


def _safe_payload(value: Any, depth: int = 0) -> Any:
    if depth > 8:
        raise ValueError("Action payload बहुत nested है।")
    if isinstance(value, dict):
        clean = {}
        for key, item in value.items():
            name = str(key).casefold().replace("-", "_")
            if name in SECRET_KEYS or any(secret in name for secret in ("password", "token", "secret", "apikey")):
                raise ValueError("Passwords, OTPs और API secrets workflow payload में नहीं भेजे जा सकते।")
            clean[str(key)[:100]] = _safe_payload(item, depth + 1)
        return clean
    if isinstance(value, list):
        if len(value) > 100:
            raise ValueError("Action payload list बहुत बड़ी है।")
        return [_safe_payload(item, depth + 1) for item in value]
    if isinstance(value, str):
        if len(value) > 20_000:
            raise ValueError("Action text 20,000 characters से अधिक नहीं हो सकता।")
        return value
    if value is None or isinstance(value, (bool, int, float)):
        return value
    raise ValueError("Unsupported action payload value.")


@dataclass(frozen=True)
class ApprovalPreview:
    approval_id: str
    action: str
    target_url: str
    summary: str
    payload_sha256: str
    expires_in_seconds: int
    requires_local_approval: bool = True


class WebsiteActionApprovalGate:
    """Short-lived, single-use, payload-bound approvals held only in memory."""
    def __init__(self):
        self._pending: dict[str, tuple[str, str, str, dict[str, Any], float]] = {}

    def preview(self, action: str, target_url: str, summary: str,
                payload: dict[str, Any]) -> ApprovalPreview:
        if action not in MUTATING_ACTIONS:
            raise ValueError("Action इस mutation approval gate में supported नहीं है।")
        target = validate_public_target(target_url)
        if not isinstance(summary, str) or not summary.strip() or len(summary) > 1000:
            raise ValueError("User review के लिए स्पष्ट action summary आवश्यक है।")
        clean = _safe_payload(payload)
        canonical = json.dumps(clean, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
        digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
        approval_id = secrets.token_urlsafe(24)
        self._pending[approval_id] = (action, target, digest, clean, time.monotonic() + 120)
        return ApprovalPreview(approval_id, action, target, summary.strip(),
                               digest, 120, True)

    def discard(self, approval_id: str) -> None:
        """Invalidate a pending approval when dispatch cannot even begin."""
        self._pending.pop(str(approval_id), None)

    def execute_once(self, approval_id: str, *, approved: bool,
                     adapter: Callable[[str, str, dict[str, Any]], Any]) -> Any:
        record = self._pending.pop(str(approval_id), None)
        if record is None:
            raise PermissionError("Approval अमान्य, expire या पहले इस्तेमाल हो चुका है।")
        action, target, digest, payload, expires = record
        if time.monotonic() > expires:
            raise PermissionError("Approval expire हो गया; नया preview आवश्यक है।")
        if not approved:
            return {"ok": False, "cancelled": True}
        # Re-check the destination and exact payload immediately before adapter dispatch.
        target = validate_public_target(target)
        current = hashlib.sha256(
            json.dumps(payload, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
        ).hexdigest()
        if current != digest:
            raise PermissionError("Approved payload बदल गया; action रोक दी गई।")
        result = adapter(action, target, payload)
        return {"ok": True, "action": action, "target": target, "result": result}
