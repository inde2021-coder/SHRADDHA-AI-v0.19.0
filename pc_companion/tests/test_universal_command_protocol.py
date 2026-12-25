import unittest
import json
import sqlite3
import tempfile
import time
from pathlib import Path

from pc_companion.universal_command_protocol import (
    BrowserProtocolClient, CommandEvidence, CommandRequest, CommandResponse,
    browser_click_postcondition, browser_social_postcondition, browser_social_evidence,
    has_fresh_matched_evidence,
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
            observedAtEpochMs=time.time_ns() // 1_000_000,
            packageOrOrigin="https://example.com",
            postcondition="details heading visible after click",
            matched=matched,
        )

    def test_browser_link_requires_navigation_not_arbitrary_page_text_change(self):
        self.assertEqual(
            browser_click_postcondition("link", "https://example.com/a", "https://example.com/b"),
            "browser navigated after exact link activation",
        )
        self.assertIsNone(
            browser_click_postcondition("link", "https://example.com/a", "https://example.com/a")
        )

    def test_browser_button_navigation_is_a_valid_postcondition(self):
        self.assertEqual(
            browser_click_postcondition(
                "button", "https://example.com/form", "https://example.com/complete"
            ),
            "browser navigated after exact button activation",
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

    def test_fresh_evidence_rejects_invalid_or_future_dispatch_timestamps(self):
        now = time.time_ns() // 1_000_000
        evidence = CommandEvidence(
            source="fresh_browser_dom_snapshot",
            observedAtEpochMs=now,
            packageOrOrigin="https://example.com",
            postcondition="target state changed",
            matched=True,
        )
        self.assertTrue(has_fresh_matched_evidence(evidence, now - 1, now))
        self.assertFalse(has_fresh_matched_evidence(evidence, True, now))
        self.assertFalse(has_fresh_matched_evidence(evidence, 0, now))
        self.assertFalse(has_fresh_matched_evidence(evidence, now + 10_000, now))
        self.assertFalse(has_fresh_matched_evidence(evidence, now - 1, True))
        self.assertFalse(has_fresh_matched_evidence(evidence, now - 1, 0))

    def test_mutation_requires_per_action_confirmation(self):
        client = self.client()
        calls = []
        response = client.execute(
            self.request(), lambda req: calls.append("dispatch") or True,
            lambda req: self.evidence(), user_confirmed=False,
        )
        self.assertEqual(response.outcome, "REJECTED")
        self.assertEqual(calls, [])

    def test_send_without_unique_recipient_proof_is_rejected_even_if_flag_is_false(self):
        client = self.client()
        calls = []
        request = self.request(
            action="SEND", requiresUserConfirmation=False,
            payload='{"recipient":"Rahul","message":"Namaste","explicitlyAuthorizedByUser":true}',
        )
        response = client.execute(
            request, lambda req: calls.append("dispatch") or True,
            lambda req: self.evidence(), user_confirmed=False,
        )
        self.assertEqual(response.outcome, "REJECTED")
        self.assertEqual(calls, [])

    def test_send_broadcast_is_rejected_without_confirmation(self):
        client = self.client()
        calls = []
        request = self.request(
            action="SEND", requiresUserConfirmation=False,
            payload='{"recipient":"Everyone","message":"Namaste","explicitlyAuthorizedByUser":true,"recipientUnique":true,"broadcast":true}',
        )
        response = client.execute(
            request, lambda req: calls.append("dispatch") or True,
            lambda req: self.evidence(), user_confirmed=False,
        )
        self.assertEqual(response.outcome, "REJECTED")
        self.assertEqual(calls, [])

    def test_generic_windows_hindi_send_click_requires_local_approval(self):
        client = self.client()
        for label in ("भेजिए", "भेज दो", "भेज दीजिए", "सेंड मैसेज"):
            with self.subTest(label=label):
                calls = []
                request = self.request(
                    action="CLICK", requiresUserConfirmation=False,
                    payload=json.dumps({"kind":"click_text","text":label,
                        "explicitlyAuthorizedByUser":True,"requiredContextText":"Rahul",
                        "expectedMessageText":"Namaste","expectedVisibleText":"Namaste"}),
                )
                response = client.execute(
                    request, lambda req: calls.append("dispatch") or True,
                    lambda req: self.evidence(), user_confirmed=False,
                )
                self.assertEqual(response.outcome, "REJECTED")
                self.assertEqual(calls, [])

    def test_generic_endpoint_requires_local_approval_for_send_without_pre_dispatch_verifier(self):
        client = self.client()
        calls = []
        request = self.request(
            action="SEND",
            requiresUserConfirmation=False,
            payload='{"recipient":"Rahul","message":"मैं 10 मिनट में पहुँच रहा हूँ","explicitlyAuthorizedByUser":true,"recipientUnique":true}',
        )
        response = client.execute(
            request, lambda req: calls.append(req.action) or True,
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

    def test_corrupt_persisted_receipt_is_downgraded_to_unknown_and_never_replayed(self):
        client = self.client()
        first = client.execute(
            self.request(), lambda req: True, lambda req: self.evidence(),
            user_confirmed=True,
        )
        self.assertEqual(first.outcome, "VERIFIED")
        with sqlite3.connect(self.journal) as db:
            db.execute(
                "UPDATE browser_command_receipts SET outcome = ? WHERE idempotency_key = ?",
                ("SUCCESS", "browser_idem_0001"),
            )
        replay_calls = []
        replay = client.execute(
            self.request(),
            lambda req: replay_calls.append("dispatch") or True,
            lambda req: self.evidence(),
            user_confirmed=True,
        )
        self.assertEqual(replay.outcome, "UNKNOWN")
        self.assertEqual(replay.reason, "journal_receipt_corrupt")
        self.assertEqual(replay_calls, [])

    def test_response_wire_round_trip_and_strict_decoder(self):
        response = CommandResponse(
            "browser_cmd_0001", "VERIFIED", "fresh_postcondition_matched",
            (self.evidence(),),
        )
        decoded = CommandResponse.from_wire(response.to_wire())
        self.assertTrue(decoded.may_report_success())
        self.assertEqual(decoded, response)
        with self.assertRaises(ValueError):
            CommandResponse.from_wire(response.to_wire() | {"extra": True})
        with self.assertRaises(ValueError):
            CommandResponse.from_wire(response.to_wire() | {"outcome": "SUCCESS"})
        with self.assertRaises(ValueError):
            CommandResponse.from_wire(response.to_wire() | {"outcome": ["VERIFIED"]})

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


class BrowserSocialPostconditionTests(unittest.TestCase):
    def base(self):
        return {
            "target_id": "instagram:post:abc123",
            "provider_origin": "https://www.instagram.com",
            "unique_context": True,
            "observed_at_ms": 1764650000000,
        }

    def test_like_requires_same_target_fresh_false_to_true_transition(self):
        before = self.base() | {"liked": False}
        after = self.base() | {"observed_at_ms": 1764650000001, "liked": True}
        self.assertEqual(
            browser_social_postcondition("LIKE", before, after),
            "target post changed from not-liked to liked",
        )
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before, self.base() | {"observed_at_ms": 1764650000001, "liked": False}
        ))

    def test_social_policy_emits_protocol_evidence_only_for_matched_transition(self):
        before = self.base() | {"liked": False}
        after = self.base() | {"observed_at_ms": 1764650000001, "liked": True}
        evidence = browser_social_evidence("LIKE", before, after)
        self.assertIsNotNone(evidence)
        self.assertTrue(evidence.valid())
        self.assertTrue(evidence.matched)
        self.assertEqual(evidence.source, "browser.dom_snapshot")
        self.assertEqual(evidence.packageOrOrigin, "instagram:post:abc123")
        self.assertIsNone(browser_social_evidence("LIKE", before, before))

    def test_follow_requires_same_profile_false_to_true_transition(self):
        before = self.base() | {"following": False}
        after = self.base() | {"observed_at_ms": 1764650000001, "following": True}
        self.assertEqual(
            browser_social_postcondition("FOLLOW", before, after),
            "target profile changed from not-following to following",
        )
        self.assertIsNone(browser_social_postcondition(
            "FOLLOW", before, self.base() | {"observed_at_ms": 1764650000001, "following": False}
        ))

    def test_comment_requires_exact_new_own_comment_on_same_post(self):
        before = self.base() | {"expected_comment": "Namaste", "own_comments": []}
        after = self.base() | {
            "observed_at_ms": 1764650000001, "expected_comment": "Namaste",
            "own_comments": ["Namaste"],
        }
        self.assertEqual(
            browser_social_postcondition("COMMENT", before, after),
            "exact new comment is visible once on the same target",
        )
        duplicate = after | {"own_comments": ["Namaste", "Namaste"]}
        self.assertIsNone(browser_social_postcondition("COMMENT", before, duplicate))

    def test_share_requires_new_receipt_for_same_target(self):
        before = self.base() | {"share_receipt_id": None}
        after = self.base() | {
            "observed_at_ms": 1764650000001, "share_receipt_id": "receipt-42",
            "share_target_id": "instagram:post:abc123", "share_confirmed": True,
        }
        self.assertEqual(
            browser_social_postcondition("SHARE", before, after),
            "new share receipt confirms the same target",
        )
        self.assertIsNone(browser_social_postcondition(
            "SHARE", before, after | {"share_target_id": "instagram:post:other"}
        ))

    def test_provider_origin_and_unique_context_are_required(self):
        before = self.base() | {"liked": False}
        after = self.base() | {"observed_at_ms": 1764650000001, "liked": True}
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before | {"provider_origin": "https://evil.example"}, after | {"provider_origin": "https://evil.example"}
        ))
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before | {"target_id": "facebook:post:abc"}, after
        ))
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before | {"unique_context": False}, after
        ))
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before | {"provider_origin": "http://www.instagram.com"},
            after | {"provider_origin": "http://www.instagram.com"}
        ))

    def test_facebook_provider_origin_is_supported_only_for_facebook_targets(self):
        before = self.base() | {
            "target_id": "facebook:post:fb123",
            "provider_origin": "https://www.facebook.com",
            "liked": False,
        }
        after = before | {"observed_at_ms": 1764650000001, "liked": True}
        self.assertEqual(
            browser_social_postcondition("LIKE", before, after),
            "target post changed from not-liked to liked",
        )
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before, after | {"target_id": "instagram:post:abc123"}
        ))

    def test_social_verifier_fails_closed_for_stale_wrong_target_or_toast_only(self):
        before = self.base() | {"liked": False}
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before, before | {"liked": True}
        ))
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before, self.base() | {"observed_at_ms": 1764650000001,
                                          "target_id": "instagram:post:other", "liked": True}
        ))
        self.assertIsNone(browser_social_postcondition(
            "LIKE", before, self.base() | {"observed_at_ms": 1764650000001,
                                          "toast": "Liked"}
        ))


if __name__ == "__main__":
    unittest.main()
