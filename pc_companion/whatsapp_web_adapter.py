"""Explicit-recipient WhatsApp Web adapter with sent-state verification.

The user signs in manually in the visible Edge workspace. The adapter never reads
credentials, guesses recipients, or retries a message whose outcome is uncertain.
"""
from urllib.parse import urlsplit


class WhatsAppWebAdapter:
    name = "whatsapp_web"
    capabilities = {"whatsapp.messaging"}

    def __init__(self, page):
        self.page = page

    def _require_origin(self):
        parsed = urlsplit(self.page.url)
        if parsed.scheme != "https" or parsed.hostname != "web.whatsapp.com":
            raise PermissionError("WhatsApp Web must be open on its official HTTPS origin.")

    def _chat_row(self, recipient):
        locator = self.page.get_by_role("gridcell", name=recipient, exact=True)
        if locator.count() != 1 or not locator.is_visible():
            raise LookupError("recipient_not_unique_in_visible_chat_list")
        return locator

    def _active_chat_matches(self, recipient):
        heading = self.page.get_by_role("heading", name=recipient, exact=True)
        return heading.count() == 1 and heading.is_visible()

    def _composer(self):
        composer = self.page.get_by_role("textbox", name="Type a message", exact=True)
        if composer.count() != 1:
            composer = self.page.locator('[data-testid="conversation-compose-box-input"]')
        if composer.count() != 1 or not composer.is_visible() or not composer.is_enabled():
            raise LookupError("whatsapp_message_composer_not_unique_visible_and_enabled")
        return composer

    def _message_count(self, message):
        return self.page.get_by_text(message, exact=True).count()

    def _sent_indicator_count(self, message):
        text = self.page.get_by_text(message, exact=True)
        if text.count() < 1:
            return 0
        container = text.last.locator("xpath=ancestor::*[@data-testid='msg-container'][1]")
        if container.count() != 1:
            return 0
        return container.locator(
            "[data-testid='msg-check'],[data-testid='msg-dblcheck'],[aria-label*='Sent']"
        ).count()

    def observe(self, step):
        self._require_origin()
        if step.get("action") != "send_message":
            raise ValueError("unsupported_whatsapp_action")
        recipient = step.get("target")
        message = step.get("arguments", {}).get("message")
        if (not isinstance(recipient, str) or not recipient.strip() or len(recipient) > 120
                or not isinstance(message, str) or not message.strip() or len(message) > 1000):
            raise ValueError("invalid_whatsapp_send_request")
        row = self._chat_row(recipient)
        return {
            "recipient": recipient,
            "message_count": self._message_count(message),
            "active_chat": self._active_chat_matches(recipient),
            "chat_row_count": row.count(),
        }

    def execute(self, step, observation):
        self._require_origin()
        recipient = step["target"]
        message = step["arguments"]["message"]
        if observation.get("active_chat") is not True:
            self._chat_row(recipient).click(timeout=10000)
        if not self._active_chat_matches(recipient):
            raise LookupError("selected_chat_header_did_not_match_exact_recipient")
        composer = self._composer()
        composer.fill(message, timeout=10000)
        if composer.inner_text(timeout=5000) != message:
            raise RuntimeError("whatsapp_composer_value_did_not_match_exact_message")
        send_button = self.page.get_by_role("button", name="Send", exact=True)
        if send_button.count() != 1 or not send_button.is_visible() or not send_button.is_enabled():
            raise LookupError("whatsapp_send_button_not_unique_visible_and_enabled")
        send_button.click(timeout=10000)
        return {
            "recipient": recipient,
            "message_count_after": self._message_count(message),
            "sent_indicator_count": self._sent_indicator_count(message),
            "composer_empty": composer.inner_text(timeout=5000).strip() == "",
        }

    def verify(self, step, before, execution):
        # The count must increase after this dispatch and the composer must clear.
        # A lost/ambiguous result is UNKNOWN; callers must inspect before retrying.
        return (
            isinstance(execution, dict)
            and execution.get("recipient") == step.get("target")
            and execution.get("composer_empty") is True
            and type(execution.get("message_count_after")) is int
            and execution["message_count_after"] > before.get("message_count", 0)
            and type(execution.get("sent_indicator_count")) is int
            and execution["sent_indicator_count"] > 0
        )
