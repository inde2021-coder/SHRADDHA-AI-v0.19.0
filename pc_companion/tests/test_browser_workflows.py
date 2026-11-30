import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from pc_companion.browser_workflows import (
    BrowserWorkflowJournal, WorkflowCheckpoint, validate_browser_plan,
    _public_https_url, _redact_visible_text,
)


class BrowserWorkflowPlanTests(unittest.TestCase):
    def test_accepts_ordered_multi_site_plan_and_exact_step_shapes(self):
        plan = {
            "hosts": ["example.com", "docs.example.org"],
            "steps": [
                {"op": "navigate", "url": "https://example.com/start"},
                {"op": "inspect"},
                {"op": "navigate", "url": "https://docs.example.org/help"},
                {"op": "extract", "label": "Reference"},
                {"op": "fill", "label": "Search query", "value": "reviewed query"},
                {"op": "click", "text": "Search"},
            ],
        }
        result = validate_browser_plan(plan)
        self.assertEqual(result["hosts"], ["example.com", "docs.example.org"])
        self.assertEqual(len(result["steps"]), 6)

    def test_rejects_unapproved_hosts_and_non_https_urls(self):
        for url in (
            "http://example.com",
            "https://evil.example/path",
            "https://user:pass@example.com",
            "https://example.com:444",
        ):
            with self.subTest(url=url), self.assertRaises(ValueError):
                validate_browser_plan({"hosts": ["example.com"], "steps": [{"op": "navigate", "url": url}]})

    def test_rejects_arbitrary_code_unknown_fields_and_oversized_plans(self):
        invalid = [
            {"hosts": ["example.com"], "steps": [{"op": "script", "code": "alert(1)"}]},
            {"hosts": ["example.com"], "steps": [{"op": "inspect", "javascript": "alert(1)"}]},
            {"hosts": ["example.com"], "steps": [{"op": "click", "text": "Save", "force": True}]},
            {"hosts": ["example.com"], "steps": [{"op": "navigate", "url": "https://example.com"}] * 51},
        ]
        for plan in invalid:
            with self.subTest(plan=str(plan)[:60]), self.assertRaises(ValueError):
                validate_browser_plan(plan)

    def test_redacts_sensitive_page_lines_and_long_numbers(self):
        text = "Account overview\\nOTP: 123456\\n1234567890\\nPublic status: Active"
        redacted = _redact_visible_text(text)
        self.assertNotIn("123456", redacted)
        self.assertIn("[sensitive page content redacted]", redacted)
        self.assertIn("Public status: Active", redacted)

    def test_extract_cannot_target_authentication_or_payment_fields(self):
        for label in ("Password", "OTP", "UPI PIN", "CVV"):
            with self.subTest(label=label), self.assertRaises(ValueError):
                validate_browser_plan({
                    "hosts": ["example.com"],
                    "steps": [{"op": "extract", "label": label}],
                })

    def test_rejects_sensitive_fields_and_control_text(self):
        for label in ("Password", "OTP code", "UPI PIN", "CAPTCHA", "सत्यापन कोड"):
            plan = {"hosts": ["example.com"], "steps": [{"op": "fill", "label": label, "value": "123456"}]}
            with self.subTest(label=label), self.assertRaises(ValueError):
                validate_browser_plan(plan)
        plan = {"hosts": ["example.com"], "steps": [{"op": "fill", "label": "Name", "value": "bad\x00value"}]}
        with self.assertRaises(ValueError):
            validate_browser_plan(plan)

    @patch("pc_companion.browser_workflows.socket.getaddrinfo")
    def test_url_guard_rejects_private_or_loopback_resolution(self, getaddrinfo):
        getaddrinfo.return_value = [(None, None, None, None, ("127.0.0.1", 443))]
        with self.assertRaises(ValueError):
            _public_https_url("https://example.com", {"example.com"})

    @patch("pc_companion.browser_workflows.socket.getaddrinfo")
    def test_url_guard_accepts_public_approved_host(self, getaddrinfo):
        getaddrinfo.return_value = [(None, None, None, None, ("93.184.216.34", 443))]
        self.assertEqual(_public_https_url("https://example.com", {"example.com"}), "https://example.com")


class BrowserWorkflowJournalTests(unittest.TestCase):
    def test_checkpoint_round_trips_and_resume_position_is_preserved(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = BrowserWorkflowJournal(Path(directory) / "workflow.json")
            checkpoint = WorkflowCheckpoint(
                "a" * 32, 4, 3, "paused",
                {"step_1": "Page one", "step_2": "Extracted title", "step_3": "Filled reviewed query"},
                1234.5,
            )
            journal.save(checkpoint)
            self.assertEqual(journal.load(), checkpoint)

    def test_journal_rejects_invalid_identity_status_and_unbounded_output(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = BrowserWorkflowJournal(Path(directory) / "workflow.json")
            invalid = [
                WorkflowCheckpoint("../bad", 1, 0, "running", {}, 1.0),
                WorkflowCheckpoint("b" * 32, 0, 0, "running", {}, 1.0),
                WorkflowCheckpoint("c" * 32, 1, 0, "unknown", {}, 1.0),
                WorkflowCheckpoint("d" * 32, 1, 0, "running", {"step_1": "x" * 12001}, 1.0),
            ]
            for checkpoint in invalid:
                with self.subTest(checkpoint=checkpoint.run_id), self.assertRaises(ValueError):
                    journal.save(checkpoint)

    def test_missing_journal_returns_none(self):
        with tempfile.TemporaryDirectory() as directory:
            self.assertIsNone(BrowserWorkflowJournal(Path(directory) / "missing.json").load())


if __name__ == "__main__":
    unittest.main()
