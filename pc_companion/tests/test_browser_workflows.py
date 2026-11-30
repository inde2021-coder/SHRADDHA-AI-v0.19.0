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

    def test_rejects_malformed_and_duplicate_approved_dns_hosts(self):
        for hosts in (["example..com"], ["-bad.example"], ["example.com", "example.com"],
                      ["localhost"], ["127.0.0.1"], ["example.c"]):
            with self.subTest(hosts=hosts), self.assertRaises(ValueError):
                validate_browser_plan({
                    "hosts": hosts,
                    "steps": [{"op": "navigate", "url": "https://example.com"}],
                })

    def test_redacts_sensitive_page_lines_and_long_numbers(self):
        text = "Account overview\nOTP: 123456\n1234567890\nPublic status: Active"
        redacted = _redact_visible_text(text)
        self.assertNotIn("123456", redacted)
        self.assertIn("[sensitive page content redacted]", redacted)
        self.assertIn("Public status: Active", redacted)

    def test_extract_cannot_target_authentication_or_payment_fields(self):
        for label in ("Password", "OTP", "UPI PIN", "CVV"):
            with self.subTest(label=label), self.assertRaises(ValueError):
                validate_browser_plan({
                    "hosts": ["example.com"],
                    "steps": [{"op": "navigate", "url": "https://example.com"}, {"op": "extract", "label": label}],
                })

    def test_browser_fill_values_reject_credential_markers_and_long_secret_numbers(self):
        for value in ("OTP: 123456", "password is abc123", "123456789012"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                validate_browser_plan({
                    "hosts": ["example.com"],
                    "steps": [
                        {"op": "navigate", "url": "https://example.com"},
                        {"op": "fill", "label": "Search", "value": value},
                    ],
                })

    def test_browser_plan_rejects_forward_step_references(self):
        invalid_plans = [
            {
                "hosts": ["example.com"],
                "steps": [
                    {"op": "navigate", "url": "https://example.com"},
                    {"op": "fill", "label": "Search query", "value": "@step:3"},
                    {"op": "extract", "label": "Reference"},
                ],
            },
            {
                "hosts": ["example.com"],
                "steps": [
                    {"op": "navigate", "url": "@step:2"},
                    {"op": "extract", "label": "Next URL"},
                ],
            },
        ]
        for plan in invalid_plans:
            with self.subTest(plan=plan), self.assertRaises(ValueError):
                validate_browser_plan(plan)

    def test_supports_dropdown_selection_waits_and_cross_site_link_extraction(self):
        plan = {
            "hosts": ["example.com", "docs.example.org"],
            "steps": [
                {"op": "navigate", "url": "https://example.com/start"},
                {"op": "wait_for", "text": "Results loaded", "timeout_ms": 5000},
                {"op": "select", "label": "Category", "option": "Reports"},
                {"op": "extract_link", "text": "Open documentation"},
                {"op": "navigate", "url": "@step:4"},
            ],
        }
        validated = validate_browser_plan(plan)
        self.assertEqual([step["op"] for step in validated["steps"]],
                         ["navigate", "wait_for", "select", "extract_link", "navigate"])

    def test_rejects_invalid_wait_timeout_and_sensitive_dropdown_fields(self):
        base = {"hosts": ["example.com"], "steps": [
            {"op": "navigate", "url": "https://example.com"}
        ]}
        invalid_steps = [
            {"op": "wait_for", "text": "Ready", "timeout_ms": 0},
            {"op": "wait_for", "text": "Ready", "timeout_ms": 15001},
            {"op": "wait_for", "text": "OTP entered", "timeout_ms": 1000},
            {"op": "select", "label": "Password", "option": "Visible"},
            {"op": "select", "label": "Category", "option": "UPI PIN"},
            {"op": "extract_link", "text": "Password reset"},
        ]
        for step in invalid_steps:
            with self.subTest(step=step), self.assertRaises(ValueError):
                validate_browser_plan({**base, "steps": [*base["steps"], step]})

    def test_rejects_sensitive_fields_and_control_text(self):
        for label in ("Password", "OTP code", "UPI PIN", "CAPTCHA", "सत्यापन कोड"):
            plan = {"hosts": ["example.com"], "steps": [{"op": "navigate", "url": "https://example.com"}, {"op": "fill", "label": label, "value": "123456"}]}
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
                "a" * 64, 4, 3, "paused",
                {"step_1": "Page one", "step_2": "Extracted title", "step_3": "Filled reviewed query"},
                1234.5, "https://example.com/reports/current",
            )
            journal.save(checkpoint)
            self.assertEqual(journal.load(), checkpoint)

    def test_initial_plan_snapshot_revision_zero_is_valid(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = BrowserWorkflowJournal(Path(directory) / "workflow.json")
            checkpoint = WorkflowCheckpoint("e" * 64, 0, 0, "running", {}, 100.0)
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


class _FakeLocator:
    def __init__(self, text="Visible page text", value="current"):
        self.text = text
        self.value = value
        self.clicked = False
        self.filled = None
        self.selected = None
        self.waited = False

    def inner_text(self, **kwargs):
        return self.text

    def count(self):
        return 1

    def click(self):
        self.clicked = True

    def fill(self, value):
        self.filled = value

    def input_value(self):
        return self.value

    def select_option(self, label):
        self.selected = label

    def wait_for(self, **kwargs):
        self.waited = True

    def get_attribute(self, name):
        return "https://docs.example.org/target" if name == "href" else None


class _FakePage:
    url = "https://example.com/start"

    def __init__(self):
        self.body = _FakeLocator("Page heading\\nPublic status: Active")
        self.label = _FakeLocator(value="Extracted value")
        self.url_label = _FakeLocator(value="https://docs.example.org/target")
        self.text = _FakeLocator(text="Search")
        self.wait_text = _FakeLocator(text="Results loaded")
        self.select = _FakeLocator()
        self.link = _FakeLocator()

    def goto(self, url, **kwargs):
        self.url = url

    def locator(self, selector):
        return self.body

    def get_by_label(self, label, exact=True):
        if label == "Next URL":
            return self.url_label
        if label == "Category":
            return self.select
        return self.label

    def get_by_text(self, text, exact=True):
        return self.wait_text if text == "Results loaded" else self.text

    def get_by_role(self, role, name, exact=True):
        return self.link


class BrowserWorkflowExecutionTests(unittest.TestCase):
    @patch("pc_companion.browser_workflows._public_https_url", side_effect=lambda url, hosts: url)
    def test_ordered_steps_checkpoint_outputs_and_require_local_approval(self, _guard):
        from pc_companion.browser_workflows import MultiSiteBrowserWorkflow
        with tempfile.TemporaryDirectory() as directory:
            journal = BrowserWorkflowJournal(Path(directory) / "run.json")
            approvals = []
            events = []
            runner = MultiSiteBrowserWorkflow(
                Path(directory) / "profile", journal,
                lambda summary: approvals.append(summary) or True,
                lambda event, payload: events.append((event, payload)),
            )
            runner._page = _FakePage()
            plan = {
                "hosts": ["example.com"],
                "steps": [
                    {"op": "navigate", "url": "https://example.com/start"},
                    {"op": "inspect"},
                    {"op": "extract", "label": "Reference"},
                    {"op": "fill", "label": "Search query", "value": "@step:3"},
                    {"op": "click", "text": "Search"},
                ],
            }
            result = runner.run(plan)
            self.assertEqual(result.status, "completed")
            self.assertEqual(result.next_step, 5)
            self.assertEqual(result.outputs["step_3"], "Extracted value")
            self.assertEqual(runner._page.label.filled, "Extracted value")
            self.assertEqual(len(approvals), 2)
            self.assertEqual(journal.load(), result)
            self.assertEqual(
                ["PLAN_SNAPSHOT", "STEP_STARTED", "STEP_RESULT", "STEP_STARTED",
                 "STEP_RESULT", "STEP_STARTED", "STEP_RESULT", "STEP_STARTED",
                 "STEP_RESULT", "STEP_STARTED", "STEP_RESULT", "CHECKPOINT"],
                [event for event, _payload in events],
            )
            self.assertEqual(64, len(events[0][1]["run_id"]))

    @patch("pc_companion.browser_workflows._public_https_url", side_effect=lambda url, hosts: url)
    def test_extracted_destination_url_can_drive_a_later_site_navigation(self, _guard):
        from pc_companion.browser_workflows import MultiSiteBrowserWorkflow
        with tempfile.TemporaryDirectory() as directory:
            runner = MultiSiteBrowserWorkflow(
                Path(directory) / "profile",
                BrowserWorkflowJournal(Path(directory) / "run.json"),
                lambda _summary: True,
            )
            runner._page = _FakePage()
            plan = {
                "hosts": ["example.com", "docs.example.org"],
                "steps": [
                    {"op": "navigate", "url": "https://example.com/start"},
                    {"op": "extract", "label": "Next URL"},
                    {"op": "navigate", "url": "@step:2"},
                    {"op": "inspect"},
                ],
            }
            result = runner.run(plan)
            self.assertEqual(result.status, "completed")
            self.assertEqual(runner._page.url, "https://docs.example.org/target")

    @patch("pc_companion.browser_workflows._public_https_url", side_effect=lambda url, hosts: url)
    def test_executes_wait_select_and_extracts_approved_cross_site_link(self, _guard):
        from pc_companion.browser_workflows import MultiSiteBrowserWorkflow
        with tempfile.TemporaryDirectory() as directory:
            runner = MultiSiteBrowserWorkflow(
                Path(directory) / "profile",
                BrowserWorkflowJournal(Path(directory) / "run.json"),
                lambda _summary: True,
            )
            runner._page = _FakePage()
            plan = {
                "hosts": ["example.com", "docs.example.org"],
                "steps": [
                    {"op": "navigate", "url": "https://example.com/start"},
                    {"op": "wait_for", "text": "Results loaded", "timeout_ms": 5000},
                    {"op": "select", "label": "Category", "option": "Reports"},
                    {"op": "extract_link", "text": "Open documentation"},
                    {"op": "navigate", "url": "@step:4"},
                ],
            }
            result = runner.run(plan)
            self.assertEqual(result.status, "completed")
            self.assertTrue(runner._page.wait_text.waited)
            self.assertEqual(runner._page.select.selected, "Reports")
            self.assertEqual(result.outputs["step_4"], "https://docs.example.org/target")
            self.assertEqual(runner._page.url, "https://docs.example.org/target")

    @patch("pc_companion.browser_workflows._public_https_url", side_effect=lambda url, hosts: url)
    def test_pause_and_resume_starts_at_uncompleted_step(self, _guard):
        from pc_companion.browser_workflows import MultiSiteBrowserWorkflow
        with tempfile.TemporaryDirectory() as directory:
            journal = BrowserWorkflowJournal(Path(directory) / "run.json")
            page = _FakePage()
            plan = {
                "hosts": ["example.com"],
                "steps": [
                    {"op": "navigate", "url": "https://example.com/start"},
                    {"op": "inspect"},
                    {"op": "click", "text": "Continue"},
                ],
            }
            paused_runner = MultiSiteBrowserWorkflow(
                Path(directory) / "profile", journal, lambda _summary: False
            )
            paused_runner._page = page
            paused = paused_runner.run(plan)
            self.assertEqual(paused.status, "paused")
            self.assertEqual(paused.next_step, 2)

            resumed_runner = MultiSiteBrowserWorkflow(
                Path(directory) / "profile", journal, lambda _summary: True
            )
            resumed_runner._page = page
            resumed = resumed_runner.run(plan, resume=journal.load())
            self.assertEqual(resumed.status, "completed")
            self.assertEqual(resumed.next_step, 3)


if __name__ == "__main__":
    unittest.main()
