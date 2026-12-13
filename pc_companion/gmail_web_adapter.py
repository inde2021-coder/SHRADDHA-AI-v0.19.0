"""Visible Gmail Web adapter for explicit compose, reply and forward actions.

The user authenticates manually in the visible browser. The adapter sends only to
one exact address and requires a new Gmail sent confirmation after dispatch.
"""
from __future__ import annotations

import re
from pathlib import Path
from urllib.parse import urlsplit

try:
    from .approved_paths import resolve_user_path
except ImportError:
    from approved_paths import resolve_user_path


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
        if parsed.scheme != "https" or parsed.hostname != "mail.google.com":
            raise PermissionError("Gmail must be open on its official HTTPS origin.")

    @staticmethod
    def _one_visible(locator, reason):
        if locator.count() != 1 or not locator.is_visible() or not locator.is_enabled():
            raise LookupError(reason)
        return locator

    def _button(self, name):
        return self._one_visible(
            self.page.get_by_role("button", name=name, exact=True),
            "gmail_" + name.casefold() + "_button_not_unique_visible_and_enabled",
        )

    def _field(self, name):
        return self._one_visible(
            self.page.get_by_role("textbox", name=name, exact=True),
            "gmail_" + name.casefold().replace(" ", "_") + "_field_not_unique",
        )

    @staticmethod
    def _read_text(locator):
        try:
            return locator.input_value(timeout=5000)
        except Exception:
            return locator.inner_text(timeout=5000)

    def _toast_count(self):
        return self.page.get_by_text("Message sent", exact=True).count()

    @staticmethod
    def _attachment_path(relative_path):
        if not isinstance(relative_path, str) or not relative_path.strip() or len(relative_path) > 260:
            raise ValueError("invalid_gmail_attachment_path")
        path = resolve_user_path(relative_path, "file")
        if re.search(r"(?i)(password|secret|token|credential|api[_ -]?key|private[_ -]?key|\.env)", str(path)):
            raise ValueError("sensitive_gmail_attachment_blocked")
        if path.stat().st_size > 25 * 1024 * 1024:
            raise ValueError("gmail_attachment_exceeds_25mb")
        return path
    def observe(self, step):
        self._require_origin()
        action = step.get("action")
        target = step.get("target")
        args = step.get("arguments", {})
        if action == "send_email":
            if not isinstance(target, str) or not _EMAIL.fullmatch(target.strip()):
                raise ValueError("gmail_requires_one_exact_email_address")
            subject, body = args.get("subject"), args.get("body")
            if (not isinstance(subject, str) or not subject.strip() or len(subject) > 200
                    or not isinstance(body, str) or not body.strip() or len(body) > 5000
                    or _SENSITIVE.search(subject) or _SENSITIVE.search(body)):
                raise ValueError("invalid_or_sensitive_email_content")
            if args.get("attachment") is not None:
                self._attachment_path(args["attachment"])
            self._button("Compose")
        elif action == "reply_email":
            if not isinstance(target, str) or not _EMAIL.fullmatch(target.strip()):
                raise ValueError("gmail_requires_one_exact_sender_address")
            body = args.get("body")
            if not isinstance(body, str) or not body.strip() or len(body) > 5000 or _SENSITIVE.search(body):
                raise ValueError("invalid_or_sensitive_email_reply")
            sender = self.page.get_by_text(target.strip(), exact=True)
            if sender.count() != 1 or not sender.is_visible():
                raise LookupError("open_email_with_one_exact_matching_sender_first")
            self._button("Reply")
        elif action == "forward_email":
            if not isinstance(target, str) or not _EMAIL.fullmatch(target.strip()):
                raise ValueError("gmail_requires_one_exact_forward_recipient")
            self._button("Forward")
        else:
            raise ValueError("unsupported_gmail_action")
        return {
            "origin": self.page.url,
            "action": action,
            "target": target.strip().casefold(),
            "toast_count_before": self._toast_count(),
        }

    def _enter_recipient(self, recipient):
        field = self._field("To recipients")
        field.fill(recipient, timeout=10000)
        field.press("Enter", timeout=5000)
        chip = self.page.get_by_text(recipient, exact=True)
        if chip.count() != 1 or not chip.is_visible():
            raise RuntimeError("gmail_recipient_chip_not_resolved_uniquely")
        return chip

    def _send_and_collect(self, recipient, action):
        self._button("Send").click(timeout=10000)
        return {
            "recipient": recipient.strip().casefold(),
            "action": action,
            "message_sent_toast_count": self._toast_count(),
            "send_button_count_after": self.page.get_by_role("button", name="Send", exact=True).count(),
        }

    def execute(self, step, observation):
        self._require_origin()
        action = step["action"]
        target = step["target"].strip()
        args = step["arguments"]
        if action == "send_email":
            self._button("Compose").click(timeout=10000)
            self._enter_recipient(target)
            subject = self._field("Subject")
            subject.fill(args["subject"], timeout=10000)
            body = self._field("Message Body")
            body.fill(args["body"], timeout=10000)
            if (self._read_text(subject) != args["subject"]
                    or self._read_text(body) != args["body"]):
                raise RuntimeError("gmail_composed_fields_did_not_match_exact_request")
            attachment_name = None
            if args.get("attachment") is not None:
                path = self._attachment_path(args["attachment"])
                file_input = self.page.locator('input[type="file"]')
                if file_input.count() != 1:
                    raise LookupError("gmail_attachment_input_not_unique")
                file_input.set_input_files(str(path), timeout=15000)
                chip = self.page.get_by_text(path.name, exact=True)
                if chip.count() != 1 or not chip.is_visible():
                    raise RuntimeError("gmail_attachment_chip_not_observed")
                attachment_name = path.name
            result = self._send_and_collect(target, action)
            result["attachment_name"] = attachment_name
            return result
        if action == "reply_email":
            self._button("Reply").click(timeout=10000)
            body = self._field("Message Body")
            body.fill(args["body"], timeout=10000)
            if body.input_value(timeout=5000) != args["body"]:
                raise RuntimeError("gmail_reply_body_did_not_match_exact_request")
            return self._send_and_collect(target, action)
        if action == "forward_email":
            self._button("Forward").click(timeout=10000)
            self._enter_recipient(target)
            # Preserve the original forwarded message; never replace its body.
            body = self._field("Message Body")
            if not body.input_value(timeout=5000).strip():
                raise RuntimeError("gmail_forwarded_original_body_not_present")
            return self._send_and_collect(target, action)
        raise ValueError("unsupported_gmail_action")

    def verify(self, step, before, execution):
        self._require_origin()
        return (
            isinstance(execution, dict)
            and execution.get("recipient") == step["target"].strip().casefold()
            and execution.get("action") == step.get("action")
            and execution.get("attachment_name") == (
                Path(self._attachment_path(step["arguments"]["attachment"])).name
                if step.get("arguments", {}).get("attachment") is not None else None
            )
            and type(execution.get("message_sent_toast_count")) is int
            and execution["message_sent_toast_count"] > before.get("toast_count_before", 0)
            and execution.get("send_button_count_after") == 0
        )
