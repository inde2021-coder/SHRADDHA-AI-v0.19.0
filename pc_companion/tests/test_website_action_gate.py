import unittest
from unittest.mock import patch

from pc_companion.website_action_gate import WebsiteActionApprovalGate


class WebsiteActionApprovalGateTests(unittest.TestCase):
    def setUp(self):
        self.gate = WebsiteActionApprovalGate()

    def test_preview_binds_exact_payload_and_target(self):
        preview = self.gate.preview(
            "create_issue", "https://api.github.com/repos/acme/demo/issues",
            "Create reviewed issue", {"title": "Hello", "body": "World"},
        )
        calls = []
        result = self.gate.execute_once(
            preview.approval_id, approved=True,
            adapter=lambda action, target, payload: calls.append((action, target, payload)) or {"id": 7},
        )
        self.assertTrue(result["ok"])
        self.assertEqual(calls[0][0], "create_issue")
        self.assertEqual(calls[0][1], "https://api.github.com/repos/acme/demo/issues")
        self.assertEqual(calls[0][2], {"title": "Hello", "body": "World"})

    def test_approval_is_one_use(self):
        preview = self.gate.preview(
            "comment", "https://api.github.com/repos/acme/demo/issues/1/comments",
            "Post reviewed comment", {"body": "Approved"},
        )
        adapter = lambda *_: {"ok": True}
        self.gate.execute_once(preview.approval_id, approved=True, adapter=adapter)
        with self.assertRaises(PermissionError):
            self.gate.execute_once(preview.approval_id, approved=True, adapter=adapter)

    def test_cancel_does_not_call_adapter_and_consumes_approval(self):
        preview = self.gate.preview(
            "create_issue", "https://api.github.com/repos/acme/demo/issues",
            "Create issue", {"title": "No"},
        )
        calls = []
        result = self.gate.execute_once(
            preview.approval_id, approved=False,
            adapter=lambda *_: calls.append(True),
        )
        self.assertEqual(result, {"ok": False, "cancelled": True})
        self.assertEqual(calls, [])
        with self.assertRaises(PermissionError):
            self.gate.execute_once(preview.approval_id, approved=True, adapter=lambda *_: None)

    def test_expired_approval_is_rejected(self):
        with patch("pc_companion.website_action_gate.time.monotonic", side_effect=[100.0, 221.0]):
            preview = self.gate.preview(
                "create_issue", "https://api.github.com/repos/acme/demo/issues",
                "Create issue", {"title": "Expired"},
            )
            with self.assertRaises(PermissionError):
                self.gate.execute_once(preview.approval_id, approved=True, adapter=lambda *_: None)

    def test_payload_tampering_is_rejected_before_adapter(self):
        preview = self.gate.preview(
            "create_issue", "https://api.github.com/repos/acme/demo/issues",
            "Create issue", {"title": "Original"},
        )
        record = self.gate._pending[preview.approval_id]
        self.gate._pending[preview.approval_id] = (
            record[0], record[1], record[2], {"title": "Tampered"}, record[4]
        )
        calls = []
        with self.assertRaises(PermissionError):
            self.gate.execute_once(
                preview.approval_id, approved=True,
                adapter=lambda *_: calls.append(True),
            )
        self.assertEqual(calls, [])

    def test_rejects_unapproved_host_credentials_and_secret_payloads(self):
        invalid = (
            ("https://evil.example/path", {"title": "x"}),
            ("https://user:pass@github.com/path", {"title": "x"}),
            ("https://github.com/path", {"access_token": "secret"}),
            ("https://github.com/path", {"nested": {"otp": "123456"}}),
        )
        for target, payload in invalid:
            with self.subTest(target=target, payload=payload), self.assertRaises(ValueError):
                self.gate.preview("create_issue", target, "Review", payload)


if __name__ == "__main__":
    unittest.main()
