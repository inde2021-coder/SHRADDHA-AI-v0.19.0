import unittest

from pc_companion.whatsapp_web_adapter import WhatsAppWebAdapter


class Locator:
    def __init__(self, count=1, visible=True, enabled=True):
        self._count = count
        self._visible = visible
        self._enabled = enabled

    def count(self):
        return self._count

    def is_visible(self):
        return self._visible

    def is_enabled(self):
        return self._enabled


class FakePage:
    url = "https://web.whatsapp.com/"

    def __init__(self, recipient_count=1, heading_count=1):
        self.recipient_count = recipient_count
        self.heading_count = heading_count

    def get_by_text(self, message, exact=False):
        return Locator(0)

    def get_by_role(self, role, name=None, exact=False):
        if role == "gridcell":
            return Locator(self.recipient_count)
        if role == "heading":
            return Locator(self.heading_count)
        return Locator(0)


class WhatsAppWebAdapterTests(unittest.TestCase):
    def test_adapter_registers_only_messaging_capability(self):
        adapter = WhatsAppWebAdapter(FakePage())
        self.assertEqual(adapter.name, "whatsapp_web")
        self.assertEqual(adapter.capabilities, {"whatsapp.messaging"})

    def test_observe_requires_official_https_whatsapp_origin(self):
        page = FakePage()
        page.url = "https://example.com/"
        with self.assertRaises(PermissionError):
            WhatsAppWebAdapter(page).observe({
                "action": "send_message",
                "target": "Rahul",
                "arguments": {"message": "Namaste"},
            })

    def test_observe_rejects_unsupported_actions(self):
        with self.assertRaises(ValueError):
            WhatsAppWebAdapter(FakePage()).observe({"action": "delete_chat"})

    def test_observe_rejects_empty_or_oversized_recipient_and_message(self):
        adapter = WhatsAppWebAdapter(FakePage())
        for recipient, message in [("", "hello"), ("x" * 121, "hello"), ("Rahul", ""), ("Rahul", "x" * 1001)]:
            with self.subTest(recipient_length=len(recipient), message_length=len(message)):
                with self.assertRaises(ValueError):
                    adapter.observe({
                        "action": "send_message",
                        "target": recipient,
                        "arguments": {"message": message},
                    })

    def test_observe_fails_closed_when_recipient_is_missing_or_ambiguous(self):
        for count in (0, 2):
            with self.subTest(count=count):
                adapter = WhatsAppWebAdapter(FakePage(recipient_count=count))
                with self.assertRaises(LookupError):
                    adapter.observe({
                        "action": "send_message",
                        "target": "Rahul",
                        "arguments": {"message": "Namaste"},
                    })

    def test_observe_reports_active_chat_only_for_exact_unique_heading(self):
        adapter = WhatsAppWebAdapter(FakePage(heading_count=1))
        result = adapter.observe({
            "action": "send_message",
            "target": "Rahul",
            "arguments": {"message": "Namaste"},
        })
        self.assertTrue(result["active_chat"])
        self.assertEqual(result["chat_row_count"], 1)

        ambiguous = WhatsAppWebAdapter(FakePage(heading_count=2)).observe({
            "action": "send_message",
            "target": "Rahul",
            "arguments": {"message": "Namaste"},
        })
        self.assertFalse(ambiguous["active_chat"])

    def test_verify_requires_new_message_sent_indicator_and_empty_composer(self):
        adapter = WhatsAppWebAdapter(FakePage())
        step = {"target": "Rahul"}
        before = {"message_count": 2}
        good = {
            "recipient": "Rahul",
            "message_count_after": 3,
            "sent_indicator_count": 1,
            "composer_empty": True,
        }
        self.assertTrue(adapter.verify(step, before, good))
        for changed in (
            {**good, "message_count_after": 2},
            {**good, "sent_indicator_count": 0},
            {**good, "composer_empty": False},
            {**good, "recipient": "Other"},
        ):
            with self.subTest(result=changed):
                self.assertFalse(adapter.verify(step, before, changed))


if __name__ == "__main__":
    unittest.main()
