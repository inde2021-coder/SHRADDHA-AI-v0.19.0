"""Visible Gmail Web adapter for one explicit recipient email send.

The user authenticates manually in the visible browser. The adapter sends only to
one syntactically valid address and requires Gmail's own post-send confirmation.
"""
from __future__ import annotations

import re
from urllib.parse import urlsplit


_EMAIL = re.compile(r"^[A-Z0-9.!#$%&'*+/=?^_{|}~-]+@[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?(?:\.[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?)+$", re.I)
_SENSITIVE = re.compile(r"(?i)\b(password|passcode|otp|pin|cvv|secret|token|captcha)\b|पासवर्ड|ओटीपी|पिन|कैप्चा")


class GmailWebAdapter:
    name = "gmail_web"
    capabilities = {"email.send"}

    def __init__(self, page):
        if page is None:
            raise ValueError("active_browser_page_required")
        self.page = page

    def _require_origin(self):
        parsed = urlsplit(self.page.url)
        if parsed.scheme != "https" or parsed.hostname not in {"mail.google.com"}:
            raise PermissionError("Gmail must be open on its official HTTPS origin.")

    @staticmethod
    def _one_visible(locator, reason):
        if locator.count() != 1 or not locator.is_visible() or not locator.is_enabled():
            raise LookupError(reason)
        return locator

    def _compose_button(self):
        return self._one_visible(
            self.page.get_by_role("button", name="Compose", exact=True),
            "gmail_compose_button_not_unique_visible_and_enabled",
        )

    def _field(self, name):
        return self._one_visible(
            self.page.get_by_role("textbox", name=name, exact=True),
            "gmail_" + name.casefold().replace(" ", "_") + "_field_not_unique",
        )

    def observe(self, step):
        self._require_origin()
        if step.get("action") != "send_email":
            raise ValueError("unsupported_gmail_action")
        recipient = step.get("target")
        args = step.get("arguments", {})
        subject, body = args.get("subject"), args.get("body")
        if not isinstance(recipient, str) or not _EMAIL.fullmatch(recipient.strip()):
            raise ValueError("gmail_requires_one_exact_email_address")
        if (not isinstance(subject, str) or not subject.strip() or len(subject) > 200
                or not isinstance(body, str) or not body.strip() or len(body) > 5000
                or _SENSITIVE.search(subject) or _SENSITIVE.search(body)):
            raise ValueError("invalid_or_sensitive_email_content")
        return {
            "origin": self.page.url,
            "compose_count": self.page.get_by_role("button", name="Compose", exact=True).count(),
            "recipient": recipient.strip().casefold(),
            "toast_count_before": self.page.get_by_text("Message sent", exact=True).count(),
        }

    def execute(self, step, observation):
        self._require_origin()
        recipient = step["target"].strip()
        args = step["arguments"]
        self._compose_button().click(timeout=10000)
        to_field = self._field("To recipients")
        to_field.fill(recipient, timeout=10000)
        to_field.press("Enter", timeout=5000)
        recipient_chip = self.page.get_by_text(recipient, exact=True)
        if recipient_chip.count() != 1 or not recipient_chip.is_visible():
            raise RuntimeError("gmail_recipient_chip_not_resolved_uniquely")
        subject_field = self._field("Subject")
        subject_field.fill(args["subject"], timeout=10000)
        body_field = self._field("Message Body")
        body_field.fill(args["body"], timeout=10000)
        if (recipient_chip.count() != 1
                or subject_field.input_value(timeout=5000) != args["subject"]
                or body_field.input_value(timeout=5000) != args["body"]):
            raise RuntimeError("gmail_composed_fields_did_not_match_exact_request")
        send_button = self._one_visible(
            self.page.get_by_role("button", name="Send", exact=True),
            "gmail_send_button_not_unique_visible_and_enabled",
        )
        send_button.click(timeout=10000)
        return {
            "recipient": recipient.casefold(),
            "subject": args["subject"],
            "message_sent_toast_count": self.page.get_by_text("Message sent", exact=True).count(),
            "compose_count_after": self.page.get_by_role("button", name="Send", exact=True).count(),
        }

    def verify(self, step, before, execution):
        self._require_origin()
        return (
            isinstance(execution, dict)
            and execution.get("recipient") == step["target"].strip().casefold()
            and execution.get("subject") == step["arguments"].get("subject")
            and type(execution.get("message_sent_toast_count")) is int
            and execution["message_sent_toast_count"] > before.get("toast_count_before", 0)
            and execution.get("compose_count_after") == 0
        )
