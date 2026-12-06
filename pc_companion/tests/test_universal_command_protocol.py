import unittest
import tempfile
import time
from pathlib import Path

from pc_companion.universal_command_protocol import (
    BrowserProtocolClient, CommandEvidence, CommandRequest, CommandResponse,
    browser_click_postcondition,
)


class UniversalCommandProtocolTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.journal = Path(self.temp_dir.name) / "browser-journal.sqlite3"

    def tearDown(self):
        self.temp_dir.cleanup()

    def client(self):
        return BrowserProtocolClient(self.journal)

    def request(self, **overrides):
        value = {
            "protocolVersion": 1,
            "commandId": "browser_cmd_0001",
            "idempotencyKey": "browser_idem_0001",
            "target": "https://example.com",
            "action": "CLICK",
            "payload": "Open details",
            "requiresUserConfirmation": True,
        }
        value.update(overrides)
        return value

    def evidence(self, matched=True):
        return CommandEvidence(
            source="fresh_browser_dom_snapshot",
            observedAtEpochMs=int(time.time() * 1000),
            packageOrOrigin="https://example.com",
            postcondition="details heading visible after click",
            matched=matched,
        )

    def test_browser_link_requires_navigation_to_the_exact_selected_destination(self):
        before = "https://example.com/a"
        expected = "https://example.com/b"
        self.assertEqual(
            browser_click_postcondition(
                "link", before, expected, expected_url=expected
            ),
            "browser reached the exact selected link destination",
        )
        self.assertIsNone(
            browser_click_postcondition(
                "link", before, "https://example.com/unrelated", expected_url=expected
            )
        )
        self.assertIsNone(
            browser_click_postcondition(
                "link", before, before, expected_url=expected
            )
        )
        self.assertIsNone(
            browser_click_postcondition("link", before, expected)
        )

    def test_browser_button_requires_new_pressed_state(self):
        self.assertEqual(
            browser_click_postcondition("button", "https://example.com", "https://example.com",
                                        "false", "true"),
            "button aria-pressed changed to true after activation",
        )
        self.assertIsNone(
            browser_click_postcondition("button", "https://example.com", "https://example.com",
                                        None, None)
        )
        self.assertIsNone(
            browser_click_postcondition("button", "https://example.com", "https://example.com",
                                        "true", "true")
        )

    def test_wire_request_matches_android_camel_case_contract(self):
        request = CommandRequest.from_wire(self.request())
        self.assertEqual(request.commandId, "browser_cmd_0001")
        self.assertEqual(request.action, "CLICK")

    def test_rejects_wrong_version_unknown_fields_and_malformed_values(self):
        invalid = [
            self.request(protocolVersion=2),
            self.request(extra="ignored"),
            self.request(commandId="../bad"),
            self.request(action=[]),
            self.request(requiresUserConfirmation=1),
            self.request(payload="x" * 4001),
            self.request(target=" " * 257),
        ]
        for value in invalid:
            with self.subTest(value=str(value)[:100]), self.assertRaises((TypeError, ValueError)):
                CommandRequest.from_wire(value)

    def test_acknowledgement_alone_never_reports_success(self):
        response = CommandResponse("browser_cmd_0001", "ACCEPTED", "queued")
        self.assertFalse(response.may_report_success())
        unverified = CommandResponse("browser_cmd_0001", "EXECUTED_UNVERIFIED", "clicked")
        self.assertFalse(unverified.may_report_success())

    def test_verified_response_requires_fresh_matched_evidence(self):
        valid = CommandResponse("browser_cmd_0001", "VERIFIED", "ok", (self.evidence(),))
        self.assertTrue(valid.may_report_success())
        self.assertFalse(CommandResponse(
            "browser_cmd_0001", "VERIFIED", "ok", (self.evidence(False),)
        ).may_report_success())
        self.assertFalse(CommandResponse(
            "browser_cmd_0001", "VERIFIED", "ok", ()
        ).may_report_success())
        self.assertFalse(CommandResponse(
            "browser_cmd_0001", "VERIFIED", "", (self.evidence(),)
        ).may_report_success())
        self.assertFalse(CommandResponse(
            "browser_cmd_0001", "VERIFIED", "ok", (self.evidence(),),
            protocolVersion=True
        ).may_report_success())

    def test_mutation_requires_per_action_confirmation(self):
        client = self.client()
        calls = []
        response = client.execute(
            self.request(), lambda req: calls.append("dispatch") or True,
            lambda req: self.evidence(), user_confirmed=False,
        )
        self.assertEqual(response.outcome, "REJECTED")
        self.assertEqual(calls, [])

    def test_success_requires_verifier_evidence_after_dispatch(self):
        client = self.client()
        order = []
        response = client.execute(
            self.request(),
            lambda req: order.append("dispatch") or True,
            lambda req: order.append("verify") or self.evidence(),
            user_confirmed=True,
        )
        self.assertEqual(order, ["dispatch", "verify"])
        self.assertTrue(response.may_report_success())

    def test_stale_or_future_verifier_evidence_never_marks_dispatch_verified(self):
        client = self.client()
        now = int(time.time() * 1000)
        for observed_at in (now - 120_001, now + 60_000):
            response = client.execute(
                self.request(idempotencyKey=f"browser_idem_{observed_at}"),
                lambda req: True,
                lambda req: CommandEvidence(
                    source="fresh_browser_dom_snapshot",
                    observedAtEpochMs=observed_at,
                    packageOrOrigin="https://example.com",
                    postcondition="page state",
                    matched=True,
                ),
                user_confirmed=True,
            )
            self.assertEqual(response.outcome, "EXECUTED_UNVERIFIED")

    def test_uncertain_attempt_is_not_dispatched_again(self):
        client = self.client()
        calls = []
        first = client.execute(
            self.request(),
            lambda req: calls.append("dispatch") or True,
            lambda req: (_ for _ in ()).throw(RuntimeError("browser disconnected")),
            user_confirmed=True,
        )
        second = client.execute(
            self.request(),
            lambda req: calls.append("retry") or True,
            lambda req: self.evidence(),
            user_confirmed=True,
        )
        self.assertEqual(first.outcome, "UNKNOWN")
        self.assertEqual(second.outcome, "UNKNOWN")
        self.assertEqual(calls, ["dispatch"])

    def test_replay_receipt_survives_client_restart(self):
        calls = []
        first_client = self.client()
        first = first_client.execute(
            self.request(),
            lambda req: calls.append("dispatch") or True,
            lambda req: self.evidence(),
            user_confirmed=True,
        )
        restarted_client = BrowserProtocolClient(self.journal)
        second = restarted_client.execute(
            self.request(),
            lambda req: calls.append("replayed") or True,
            lambda req: self.evidence(),
            user_confirmed=True,
        )
        self.assertEqual(first.outcome, "VERIFIED")
        self.assertEqual(second.outcome, "VERIFIED")
        self.assertEqual(calls, ["dispatch"])

    def test_idempotency_key_cannot_be_reused_for_a_different_command_id(self):
        client = self.client()
        first = client.execute(
            self.request(),
            lambda req: True,
            lambda req: self.evidence(),
            user_confirmed=True,
        )
        changed = self.request(commandId="different_command_0002")
        second = client.execute(
            changed,
            lambda req: self.fail("must not dispatch"),
            lambda req: self.evidence(),
            user_confirmed=True,
        )
        self.assertEqual(first.outcome, "VERIFIED")
        self.assertEqual(second.outcome, "REJECTED")
        self.assertEqual(second.reason, "idempotency_key_command_id_mismatch")

    @unittest.skipIf(__import__("os").name == "nt", "POSIX symlink behavior is platform-specific")
    def test_browser_journal_rejects_symlink_database(self):
        real_path = Path(self.temp_dir.name) / "real-journal.sqlite3"
        BrowserProtocolClient(real_path)
        linked_path = Path(self.temp_dir.name) / "linked-journal.sqlite3"
        linked_path.symlink_to(real_path)
        with self.assertRaisesRegex(ValueError, "cannot be a symbolic link"):
            BrowserProtocolClient(linked_path)

    def test_duplicate_verified_idempotency_key_returns_prior_result(self):
        client = self.client()
        calls = []
        dispatch = lambda req: calls.append("dispatch") or True
        verify = lambda req: self.evidence()
        first = client.execute(self.request(), dispatch, verify, user_confirmed=True)
        second = client.execute(self.request(), dispatch, verify, user_confirmed=True)
        self.assertEqual(first.outcome, "VERIFIED")
        self.assertEqual(second.outcome, "VERIFIED")
        self.assertEqual(calls, ["dispatch"])


if __name__ == "__main__":
    unittest.main()
