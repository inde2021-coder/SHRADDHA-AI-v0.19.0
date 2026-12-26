"""Guarded Playwright adapter for the visible General Website Workspace.

The adapter never handles credentials, hidden page data, downloads, uploads, or
high-impact buttons. It acts only on one exact visible accessible target.
"""
from __future__ import annotations

import re
from urllib.parse import urlsplit

try:
    from .web_page_reader import validate_page_url, inspect_page
    from .general_browser_ui import is_safe_click_label
except ImportError:
    from web_page_reader import validate_page_url, inspect_page
    from general_browser_ui import is_safe_click_label


_SENSITIVE_FIELD = re.compile(
    r"(?i)\b(password|passcode|otp|pin|cvv|secret|token|captcha|payment|bank|card|"
    r"authorization|credential|recovery|security|verification)\b|पासवर्ड|ओटीपी|पिन|कैप्चा|भुगतान|बैंक|कार्ड"
)


class PlaywrightBrowserAdapter:
    """Adapter over an already-open, user-visible Playwright page."""
    name = "visible_general_browser"
    capabilities = {"browser.navigation", "browser.page"}

    def __init__(self, page):
        if page is None:
            raise ValueError("active_browser_page_required")
        self.page = page

    @staticmethod
    def _exact_locator(page, label):
        if not isinstance(label, str) or not label or len(label) > 120:
            raise ValueError("invalid_exact_target")
        candidates = []
        for role in ("button", "link"):
            locator = page.get_by_role(role, name=label, exact=True)
            count = locator.count()
            if count:
                candidates.append((role, locator, count))
        total = sum(item[2] for item in candidates)
        if total != 1:
            raise LookupError("target_not_unique_or_not_found")
        role, locator, _ = candidates[0]
        if not locator.is_visible() or not locator.is_enabled():
            raise LookupError("target_not_visible_or_disabled")
        return role, locator

    @staticmethod
    def _require_text_field(locator, label):
        if locator.count() != 1 or not locator.is_visible() or not locator.is_enabled():
            raise LookupError("field_not_unique_visible_and_enabled")
        metadata = locator.evaluate("""el => ({
            tag: el.tagName.toLowerCase(),
            type: (el.getAttribute('type') || 'text').toLowerCase(),
            readOnly: !!el.readOnly,
            disabled: !!el.disabled,
            editable: !!el.isContentEditable,
            role: (el.getAttribute('role') || '').toLowerCase()
        })""")
        allowed = (
            (metadata["tag"] == "input" and metadata["type"] in {"text", "search", "email", "url", "tel", "number"})
            or metadata["tag"] == "textarea"
            or metadata["editable"] is True
            or metadata["role"] == "textbox"
        )
        if not allowed or metadata["readOnly"] or metadata["disabled"]:
            raise PermissionError("only_visible_non_sensitive_text_fields_can_be_filled")
        return metadata

    def observe(self, step):
        action = step.get("action")
        if action == "open_url":
            target = step.get("arguments", {}).get("url")
            parsed = validate_page_url(target, resolve_host=True)
            current = urlsplit(self.page.url)
            if parsed.hostname != current.hostname or (parsed.port or 443) != (current.port or 443):
                raise ValueError("Open a different website with the workspace Open Website control so its HTTPS origin can be safely pinned.")
            return {"url": self.page.url, "target_url": target}
        if action == "read_current":
            return {"url": self.page.url, "title": self.page.title()}
        if action == "click_exact":
            label = step.get("target", "")
            if not is_safe_click_label(label):
                raise PermissionError("high_impact_or_sensitive_click_blocked")
            role, locator = self._exact_locator(self.page, label)
            return {
                "url": self.page.url, "role": role,
                "pressed": locator.get_attribute("aria-pressed"),
                "label": label,
            }
        if action == "fill_exact":
            label = step.get("target", "")
            if (not label or len(label) > 100 or _SENSITIVE_FIELD.search(label)
                   ):
                raise PermissionError("sensitive_or_invalid_field_blocked")
            locator = self.page.get_by_label(label, exact=True)
            metadata = self._require_text_field(locator, label)
            return {"url": self.page.url, "label": label, "field_type": metadata["type"]}
        raise ValueError("unsupported_browser_action")

    def execute(self, step, observation):
        action = step.get("action")
        args = step.get("arguments", {})
        if action == "open_url":
            target = args.get("url")
            validate_page_url(target, resolve_host=True)
            self.page.goto(target, wait_until="domcontentloaded", timeout=45000)
            return {"url": self.page.url}
        if action == "read_current":
            # Reuse the workspace's visibility and secret-redaction policy.
            snapshot = inspect_page(self.page)
            return {"url": self.page.url, "snapshot": snapshot}
        if action == "click_exact":
            role, locator = self._exact_locator(self.page, step.get("target", ""))
            locator.click(timeout=10000)
            return {"url": self.page.url, "pressed": locator.get_attribute("aria-pressed")}
        if action == "fill_exact":
            label = step.get("target", "")
            value = args.get("value")
            if not isinstance(value, str) or not value or len(value) > 2000 or _SENSITIVE_FIELD.search(value):
                raise PermissionError("sensitive_or_invalid_field_value_blocked")
            locator = self.page.get_by_label(label, exact=True)
            self._require_text_field(locator, label)
            locator.fill(value, timeout=10000)
            return {"filled": True, "label": label}
        raise ValueError("unsupported_browser_action")

    def verify(self, step, before, execution):
        action = step.get("action")
        if not isinstance(execution, dict):
            return False
        if action == "open_url":
            target = urlsplit(step["arguments"]["url"])
            actual = urlsplit(self.page.url)
            return (
                actual.scheme == "https" and actual.hostname == target.hostname
                and (actual.port or 443) == (target.port or 443)
                and actual.path == (target.path or "/")
            )
        if action == "read_current":
            snapshot = execution.get("snapshot")
            return (
                execution.get("url") == self.page.url
                and isinstance(snapshot, dict)
                and bool(snapshot.get("title") or snapshot.get("text") or snapshot.get("headings"))
            )
        if action == "click_exact":
            return (
                execution.get("url") != before.get("url")
                or (execution.get("pressed") == "true" and before.get("pressed") != "true")
            )
        if action == "fill_exact":
            # Read back only in memory; never return or journal the entered value.
            locator = self.page.get_by_label(step["target"], exact=True)
            expected = step["arguments"]["value"]
            try:
                return locator.count() == 1 and locator.input_value(timeout=5000) == expected
            except Exception:
                return False
        return False
