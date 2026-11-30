"""Per-action approval gate for visible website buttons.

Every click is reviewed locally. Mutating/high-impact labels and submit controls
require a second typed confirmation. Actions are never retried automatically.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Callable
from urllib.parse import urlparse
import hashlib
import secrets
import time

try:
    from .universal_website_reader import validate_public_https_url
except ImportError:
    from universal_website_reader import validate_public_https_url


_HIGH_IMPACT = (
    "create", "save", "submit", "merge", "deploy", "publish", "release",
    "delete", "remove", "revoke", "transfer", "invite", "send", "payment",
    "billing", "confirm", "apply", "approve", "reject", "archive",
    "बनाएं", "बनाओ", "जमा", "भेजें", "भेजो", "हटाएं", "मिटाएं",
    "तैनात", "प्रकाशित", "भुगतान", "स्वीकृत", "अस्वीकृत"
)
_BLOCKED_TYPES = {"reset", "image"}
_MAX_LABEL = 120


@dataclass
class PendingWebsiteAction:
    token: str
    url: str
    label: str
    button_index: int
    button_type: str
    high_impact: bool
    created_at: float


class WebsiteActionApprovalGate:
    def __init__(self, reader):
        self.reader = reader
        self._pending: dict[str, PendingWebsiteAction] = {}

    def _page(self):
        page = getattr(self.reader, "_page", None)
        if page is None:
            raise RuntimeError("Open a website in the visible browser first.")
        validate_public_https_url(page.url)
        return page

    @staticmethod
    def _matches(page, label: str) -> list[dict[str, Any]]:
        return page.locator("button,[role=button]").evaluate_all(
            """(items, wanted) => items.map((e, index) => {
              const visible = !!(e.getClientRects().length &&
                getComputedStyle(e).display !== 'none' &&
                getComputedStyle(e).visibility !== 'hidden');
              const text = String(e.innerText || e.getAttribute('aria-label') ||
                e.getAttribute('title') || '').replace(/\\s+/g, ' ').trim();
              const form = e.form || e.closest('form');
              return {index, text, visible, disabled: !!e.disabled || e.getAttribute('aria-disabled') === 'true',
                type: String(e.getAttribute('type') || '').toLowerCase(),
                formPresent: !!form,
                formMethod: form ? String(form.method || 'get').toLowerCase() : '',
                formAction: form ? String(form.action || location.href) : ''};
            }).filter(x => x.text === wanted && x.visible && !x.disabled)""",
            label,
        )

    def preview_button(self, exact_label: str) -> dict[str, Any]:
        label = " ".join(str(exact_label or "").split())
        if not label or len(label) > _MAX_LABEL:
            raise ValueError("Provide the exact visible button label (1–120 characters).")
        page = self._page()
        matches = self._matches(page, label)
        if len(matches) != 1:
            raise RuntimeError(
                "No exact visible button matched." if not matches else
                "More than one visible button has that label; refusing ambiguous action."
            )
        item = matches[0]
        button_type = item["type"]
        if button_type in _BLOCKED_TYPES:
            raise ValueError("Reset and image controls are blocked.")
        form_action = str(item.get("formAction") or "")
        if form_action:
            parsed_action = urlparse(form_action)
            parsed_page = urlparse(page.url)
            if parsed_action.scheme != "https" or parsed_action.hostname != parsed_page.hostname:
                raise ValueError("Cross-origin or non-HTTPS form submissions are blocked.")
        high_impact = button_type == "submit" or item["formPresent"] or any(
            word in label.casefold() for word in _HIGH_IMPACT
        )
        token = secrets.token_urlsafe(24)
        pending = PendingWebsiteAction(
            token=token, url=page.url, label=label,
            button_index=int(item["index"]), button_type=button_type,
            high_impact=high_impact, created_at=time.monotonic(),
        )
        self._pending[token] = pending
        return {
            "approval_token": token,
            "website": page.url,
            "page_title": str(page.title() or "")[:240],
            "action": "click_exact_visible_button",
            "button_label": label,
            "button_type": button_type or "unspecified",
            "form_present": bool(item["formPresent"]),
            "form_method": str(item.get("formMethod") or ""),
            "risk_level": "high" if high_impact else "standard",
            "confirmation_phrase": ("CONFIRM " + label) if high_impact else None,
            "note": "Preview only. No click has occurred. The action will not be retried automatically.",
        }

    def execute(self, approval_token: str,
                approve: Callable[[dict[str, Any]], bool],
                typed_confirmation: str = "") -> dict[str, Any]:
        pending = self._pending.pop(str(approval_token or ""), None)
        if pending is None or time.monotonic() - pending.created_at > 180:
            raise ValueError("Website action approval is missing, expired or already used. Preview again.")
        page = self._page()
        if page.url != pending.url:
            raise RuntimeError("The website page changed after preview. Inspect and preview the action again.")
        matches = self._matches(page, pending.label)
        if len(matches) != 1 or int(matches[0]["index"]) != pending.button_index:
            raise RuntimeError("The exact button changed or became ambiguous after preview.")
        item = matches[0]
        if item["type"] in _BLOCKED_TYPES or item["disabled"]:
            raise RuntimeError("The target button is no longer eligible.")
        details = {
            "website": pending.url,
            "page_title": str(page.title() or "")[:240],
            "button_label": pending.label,
            "risk_level": "high" if pending.high_impact else "standard",
            "form_present": bool(item["formPresent"]),
            "form_method": str(item.get("formMethod") or ""),
        }
        if not approve(details):
            return {"status": "cancelled_by_user", "clicked": False, "automatic_retry": False}
        if pending.high_impact and str(typed_confirmation or "").strip() != "CONFIRM " + pending.label:
            return {"status": "second_confirmation_not_matched", "clicked": False, "automatic_retry": False}
        before = hashlib.sha256(
            (page.url + "\n" + str(page.title() or "") + "\n" + page.locator("body").inner_text()[:12000]).encode("utf-8")
        ).hexdigest()
        try:
            page.locator("button,[role=button]").nth(pending.button_index).click(timeout=7000)
            page.wait_for_timeout(400)
        except Exception as exc:
            # The click may have reached the site before a timeout/navigation error.
            return {
                "status": "outcome_uncertain",
                "clicked": "unknown",
                "automatic_retry": False,
                "error": str(exc)[:240],
                "note": "Check the website manually before attempting this action again.",
            }
        try:
            after_state = page.url + "\n" + str(page.title() or "") + "\n" + page.locator("body").inner_text()[:12000]
        except Exception:
            after_state = page.url + "\n" + str(page.title() or "")
        after = hashlib.sha256(after_state.encode("utf-8")).hexdigest()
        return {
            "status": "click_dispatched",
            "clicked": True,
            "visible_page_changed": before != after,
            "url_after": str(page.url)[:2048],
            "title_after": str(page.title() or "")[:240],
            "automatic_retry": False,
            "note": "A click was dispatched, but page change alone is not proof that a remote operation succeeded. Verify the result on the website.",
        }
