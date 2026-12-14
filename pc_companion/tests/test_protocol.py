import math
import unittest
import time

from pc_companion.protocol import valid_pairing_ids, validate_remote_action, validate_remote_action_envelope, remote_action_approval_summary, claim_remote_action_id, claim_remote_action_id_for_key_epoch, valid_remote_action_evidence, remote_action_requires_uncertain_recovery, remote_action_requires_local_approval


class ProtocolTests(unittest.TestCase):
    def test_pairing_ids_match_relay_format(self):
        self.assertTrue(valid_pairing_ids("a" * 24, "b" * 24))
        self.assertTrue(valid_pairing_ids("a_b-cD123456789012", "0123456789abcdef01234567"))
        self.assertFalse(valid_pairing_ids("short", "b" * 24))
        self.assertFalse(valid_pairing_ids("a" * 24, "not-a-device-id"))
        self.assertFalse(valid_pairing_ids(None, "b" * 24))

    def test_local_approval_policy_only_skips_explicit_verified_one_to_one_send(self):
        from pc_companion.protocol import remote_action_requires_local_approval
        direct_send = {
            "kind": "click_text", "text": "Send",
            "explicitlyAuthorizedByUser": True,
            "requiredContextText": "Rahul",
            "expectedMessageText": "I will reach in ten minutes",
            "expectedVisibleText": "I will reach in ten minutes",
        }
        self.assertFalse(remote_action_requires_local_approval(direct_send, False))
        self.assertTrue(remote_action_requires_local_approval(direct_send, True))
        for invalid in (
            {**direct_send, "requiredContextText": "Everyone"},
            {**direct_send, "explicitlyAuthorizedByUser": False},
            {**direct_send, "expectedVisibleText": "Sent"},
            {**direct_send, "requiredContextText": "Rahul and Sita"},
            {**direct_send, "requiredContextText": "राधा आणि मोहन"},
            {**direct_send, "requiredContextText": "Rahul / Sita"},
        ):
            self.assertTrue(remote_action_requires_local_approval(invalid, False))
        self.assertTrue(remote_action_requires_local_approval({"kind": "click_text", "text": "Delete"}, False))
        self.assertFalse(remote_action_requires_local_approval({"kind": "open_app", "appName": "Notepad"}, False))

    def test_remote_action_result_payload_binds_exact_envelope_kind(self):
        from pc_companion.protocol import remote_action_result_kind_matches
        self.assertTrue(remote_action_result_kind_matches({"action_kind": "akkps_workflow"}, "akkps_workflow"))
        self.assertFalse(remote_action_result_kind_matches({"action_kind": "open_app"}, "akkps_workflow"))
        self.assertFalse(remote_action_result_kind_matches({}, "akkps_workflow"))
        self.assertFalse(remote_action_result_kind_matches({"action_kind": "akkps_workflow"}, ""))
        self.assertFalse(remote_action_result_kind_matches([], "akkps_workflow"))

    def test_remote_workflow_result_must_match_peer_and_exact_step(self):
        from pc_companion.protocol import remote_workflow_result_matches
        plan = {
            "peer_id": "phone-1",
            "next_index": 1,
            "in_flight_action_id": "action_123456",
            "actions": [{"kind": "browser_read"}, {"kind": "copy_file"}],
        }
        result = {
            "ok": True, "result": "Copied", "action_kind": "copy_file",
            "commandId": "action_123456"
        }
        self.assertTrue(remote_workflow_result_matches(
            plan, "phone-1", "copy_file", result, "action_123456"
        ))
        self.assertFalse(remote_workflow_result_matches(
            plan, "phone-1", "copy_file", result, "action_other"
        ))
        self.assertFalse(remote_workflow_result_matches(
            plan, "phone-1", "copy_file",
            {**result, "commandId": "action_other"}, "action_123456"
        ))
        self.assertFalse(remote_workflow_result_matches(plan, "phone-2", "copy_file", result))
        self.assertFalse(remote_workflow_result_matches(plan, "phone-1", "move_file", result))
        self.assertFalse(remote_workflow_result_matches(plan, "phone-1", "copy_file", {
            "ok": True, "result": "Copied", "action_kind": "browser_read"
        }))
        self.assertFalse(remote_workflow_result_matches(
            {"peer_id": "phone-1", "next_index": 4, "actions": plan["actions"]},
            "phone-1", "copy_file", result
        ))
        self.assertFalse(remote_workflow_result_matches(plan, "phone-1", "copy_file", []))

    def test_windows_remote_result_normalization_always_emits_strict_shared_v1(self):
        from pc_companion.protocol import normalize_remote_action_result
        with self.assertRaisesRegex(ValueError, "action_kind_mismatch"):
            normalize_remote_action_result(
                "action_123456", "tap",
                {"ok": True, "action_kind": "open_app", "result": "mismatched"}
            )
        rejected = normalize_remote_action_result(
            "action_123456", "tap", {"ok": False, "reason": "No local approval"}
        )
        self.assertEqual(rejected["protocolVersion"], 1)
        self.assertEqual(rejected["commandId"], "action_123456")
        self.assertEqual(rejected["outcome"], "REJECTED")
        self.assertFalse(rejected["ok"])
        self.assertEqual(rejected["result"], "No local approval")
        self.assertEqual(rejected["action_kind"], "tap")

        malformed_outcome = normalize_remote_action_result(
            "action_123456", "tap",
            {"ok": False, "outcome": ["UNKNOWN"], "result": "Malformed status"}
        )
        self.assertEqual(malformed_outcome["outcome"], "REJECTED")
        malformed_shared = normalize_remote_action_result(
            "action_123456", "tap", {
                "ok": True, "result": "Dispatched",
                "protocolVersion": 1, "commandId": "action_123456",
                "outcome": "NOT_A_REAL_OUTCOME", "reason": "bad", "evidence": []
            }
        )
        self.assertEqual(malformed_shared["outcome"], "EXECUTED_UNVERIFIED")
        self.assertFalse(malformed_shared["ok"])
        uncertain = normalize_remote_action_result(
            "action_123456", "tap",
            {"ok": False, "outcome": "uncertain", "result": "Inspect before retry"}
        )
        self.assertEqual(uncertain["outcome"], "UNKNOWN")
        self.assertFalse(uncertain["ok"])

        unverified = normalize_remote_action_result(
            "action_123456", "tap",
            {"ok": True, "result": "Action dispatched"}
        )
        self.assertEqual(unverified["outcome"], "EXECUTED_UNVERIFIED")
        self.assertFalse(unverified["ok"])

        verified = normalize_remote_action_result(
            "action_123456", "tap", {
                "protocolVersion": 1, "commandId": "action_123456",
                "outcome": "VERIFIED", "reason": "Target observed",
                "evidence": [{
                    "source": "windows_accessibility", "observedAtEpochMs": 1000,
                    "packageOrOrigin": "windows.desktop",
                    "postcondition": "expected target visible", "matched": True
                }],
                "ok": True, "result": "Verified"
            }
        )
        self.assertEqual(verified["outcome"], "VERIFIED")
        self.assertTrue(verified["ok"])
        self.assertFalse(normalize_remote_action_result(
            "action_123456", "tap",
            {"protocolVersion": 1, "commandId": "action_other",
             "outcome": "VERIFIED", "reason": "wrong id", "evidence": [],
             "ok": True, "result": "bad"}
        )["ok"])

    def test_remote_action_approval_expires_before_android_result_timeout(self):
        from pc_companion.protocol import remote_action_approval_is_fresh
        self.assertTrue(remote_action_approval_is_fresh(10.0, 49.9))
        self.assertTrue(remote_action_approval_is_fresh(10.0, 50.0))
        self.assertFalse(remote_action_approval_is_fresh(10.0, 50.1))
        self.assertFalse(remote_action_approval_is_fresh(10.0, 9.9))
        self.assertFalse(remote_action_approval_is_fresh(float("nan"), 20.0))

    def test_android_phone_result_accepts_legacy_and_bound_shared_v1_payloads(self):
        from pc_companion.protocol import valid_phone_remote_action_result
        valid = {"ok": True, "result": "VISIBLE_UI_CHANGE_DETECTED", "action_kind": "tap"}
        self.assertTrue(valid_phone_remote_action_result(valid, "tap"))
        self.assertFalse(valid_phone_remote_action_result(valid, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result({**valid, "extra": "ignored"}, "tap"))
        self.assertFalse(valid_phone_remote_action_result({**valid, "ok": 1}, "tap"))
        self.assertFalse(valid_phone_remote_action_result({**valid, "result": ""}, "tap"))
        self.assertFalse(valid_phone_remote_action_result({**valid, "result": "x" * 14001}, "tap"))
        self.assertFalse(valid_phone_remote_action_result({**valid, "action_kind": "back"}, "tap"))
        self.assertFalse(valid_phone_remote_action_result([], "tap"))

        shared = {
            **valid, "protocolVersion": 1, "commandId": "action_123456",
            "outcome": "EXECUTED_UNVERIFIED", "reason": "Action dispatched",
            "evidence": [],
        }
        # A dispatch without independent target evidence is not a workflow success.
        unverified = {**shared, "ok": False, "result": "EXECUTED_UNVERIFIED: tap dispatched"}
        self.assertTrue(valid_phone_remote_action_result(unverified, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result(
            {**unverified, "ok": True}, "tap", "action_123456"
        ))
        self.assertFalse(valid_phone_remote_action_result(shared, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result(shared, "tap", "action_other"))
        self.assertFalse(valid_phone_remote_action_result({**shared, "protocolVersion": True}, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result({**shared, "outcome": "REJECTED"}, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result({**shared, "outcome": ["VERIFIED"]}, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result({**shared, "outcome": "UNKNOWN"}, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result({**shared, "outcome": "ACCEPTED"}, "tap", "action_123456"))
        self.assertTrue(valid_phone_remote_action_result({**shared, "ok": False}, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result({**shared, "untrusted": True}, "tap", "action_123456"))
        verified = {
            **shared, "outcome": "VERIFIED",
            "evidence": [{
                "source": "accessibility", "observedAtEpochMs": 1000,
                "packageOrOrigin": "app.package", "postcondition": "target visible",
                "matched": True,
            }],
        }
        self.assertTrue(valid_phone_remote_action_result(verified, "tap", "action_123456"))
        self.assertFalse(valid_phone_remote_action_result(
            {**verified, "ok": False}, "tap", "action_123456"
        ))
        self.assertFalse(valid_phone_remote_action_result(
            {**verified, "evidence": [{**verified["evidence"][0], "matched": False}]},
            "tap", "action_123456"
        ))

    def test_remote_action_replay_guard_rejects_unsafe_peer_identifiers(self):
        for peer in ("", " ", "peer:admin", "../peer", "peer\\\\name", "peer with spaces"):
            receipts = {}
            self.assertFalse(claim_remote_action_id(receipts, peer, "action_valid_01", 100.0))
            self.assertEqual(receipts, {})
        receipts = {}
        self.assertTrue(claim_remote_action_id(receipts, "peer_01-A", "action_valid_01", 100.0))

    def test_remote_action_replay_guard_fails_closed_at_capacity(self):
        receipts = {("peer", f"action_{index:06d}"): 100.0 for index in range(3)}
        self.assertTrue(claim_remote_action_id(receipts, "peer", "action_fresh_01", 101.0, ttl_seconds=600, max_entries=4))
        self.assertFalse(claim_remote_action_id(receipts, "peer", "action_new_0002", 102.0, ttl_seconds=600, max_entries=4))
        self.assertIn(("peer", "action_000000"), receipts)
        self.assertFalse(claim_remote_action_id(receipts, "peer", "action_fresh_01", 103.0, ttl_seconds=600, max_entries=4))
        self.assertTrue(claim_remote_action_id(receipts, "peer", "action_new_0002", 701.0, ttl_seconds=600, max_entries=4))

    def test_valid_normalized_tap(self):
        self.assertEqual(validate_remote_action({"kind": "tap", "x": 0.5, "y": 1}), {"kind": "tap", "x": 0.5, "y": 1.0})

    def test_rejects_out_of_range_and_non_finite_coordinates(self):
        self.assertIsNone(validate_remote_action({"kind": "tap", "x": 1.1, "y": 0.5}))
        self.assertIsNone(validate_remote_action({"kind": "tap", "x": math.nan, "y": 0.5}))

    def test_swipe_requires_four_normalized_coordinates(self):
        self.assertIsNotNone(validate_remote_action({"kind": "swipe", "x1": 0, "y1": 0, "x2": 1, "y2": 1}))
        self.assertIsNone(validate_remote_action({"kind": "swipe", "x1": 0, "y1": 0, "x2": 2, "y2": 1}))

    def test_text_is_bounded(self):
        self.assertIsNotNone(validate_remote_action({"kind": "type", "target": "Message", "text": "hello"}))
        self.assertIsNotNone(validate_remote_action({"kind": "type", "target": "Search", "text": "shipping updates"}))
        self.assertIsNotNone(validate_remote_action({"kind": "type", "target": "Search", "text": "shopping list"}))
        self.assertIsNone(validate_remote_action({"kind": "type", "target": "Message", "text": "x" * 2001}))
        self.assertIsNone(validate_remote_action({"kind": "click_text", "text": "x" * 121}))
        self.assertEqual(
            validate_remote_action({"kind": "click_text", "text": "Search", "expectedVisibleText": "Search results"}),
            {"kind": "click_text", "text": "Search", "expectedVisibleText": "Search results"},
        )
        self.assertIsNone(validate_remote_action({"kind": "type", "text": "hello"}))
        self.assertIsNone(validate_remote_action({"kind": "type", "target": "Password", "text": "hello"}))

    def test_click_text_send_metadata_is_validated_and_preserved(self):
        action = {
            "kind": "click_text", "text": "Send",
            "expectedVisibleText": "Namaste",
            "requiredContextText": "Rahul",
            "expectedMessageText": "Namaste",
            "explicitlyAuthorizedByUser": True,
        }
        self.assertEqual(validate_remote_action(action), action)
        self.assertIsNone(validate_remote_action({
            **action, "requiredContextText": "Everyone"
        } | {"unexpected": "field"}))
        self.assertIsNone(validate_remote_action({
            **action, "expectedMessageText": "password 123456"
        }))

    def test_type_rejects_password_otp_pin_and_cvv_content(self):
        for text in (
            "Password: example123",
            "OTP 123456",
            "UPI PIN 1234",
            "CVV 123",
            "यह ओटीपी 654321 है",
            "पासवर्ड बदलें",
            "CAPTCHA 123456",
            "security code 123456",
            "verification code 654321",
            "secret key abcdef",
            "API key abcdef",
            "access token abcdef",
            "private key abcdef",
            "bank payment account",
            "wallet details",
            "गुप्त कुंजी",
            "बैंक भुगतान",
            "वॉलेट विवरण",
            "यह कैप्चा 123456 है",
            "o\u200btp 123456",
            "o t p 123456",
            "p a s s w o r d example",
            "U P I PIN 1234"
        ):
            self.assertIsNone(validate_remote_action({"kind": "type", "target": "Message", "text": text}))

    def test_open_app_rejects_paths_and_shell_fragments(self):
        self.assertIsNotNone(validate_remote_action({"kind": "open_app", "appName": "Notepad"}))
        self.assertIsNone(validate_remote_action({"kind": "open_app", "appName": "..\\evil.exe"}))
        self.assertIsNone(validate_remote_action({"kind": "open_app", "appName": "cmd /c"}))

    def test_workspace_actions_are_scoped_and_bounded(self):
        self.assertEqual(
            validate_remote_action({"kind": "workspace_list", "path": "Downloads"}),
            {"kind": "workspace_list", "path": "Downloads"}
        )
        self.assertEqual(
            validate_remote_action({"kind": "workspace_read", "path": "Documents/notes.txt"}),
            {"kind": "workspace_read", "path": "Documents/notes.txt"}
        )
        self.assertEqual(
            validate_remote_action({"kind": "workspace_create", "path": "Documents/new.txt", "content": "hello"}),
            {"kind": "workspace_create", "path": "Documents/new.txt", "content": "hello"}
        )
        for path in ("../secret.txt", "C:/Windows/win.ini", "Network/share", "Documents/../outside.txt", "Documents/..\\outside.txt", "Documents\\..\\outside.txt"):
            self.assertIsNone(validate_remote_action({"kind": "workspace_read", "path": path}))
        self.assertIsNotNone(validate_remote_action({"kind": "workspace_create", "path": "Documents/new.txt", "content": "x" * 3000}))
        self.assertIsNone(validate_remote_action({"kind": "workspace_create", "path": "Documents/new.txt", "content": "x" * 3001}))
        self.assertIsNone(validate_remote_action({"kind": "workspace_create", "path": "Documents/new.txt", "content": "न" * 1001}))

    def test_copy_move_paths_are_confined_to_approved_roots(self):
        action = {"kind": "copy_file", "source": "Downloads/a.pdf", "destination": "Documents/a.pdf"}
        self.assertEqual(validate_remote_action(action), action)
        self.assertIsNone(validate_remote_action({"kind": "move_file", "source": "../a.pdf", "destination": "Documents/a.pdf"}))
        self.assertIsNone(validate_remote_action({"kind": "copy_file", "source": "Downloads/a.pdf", "destination": "C:/a.pdf"}))

    def test_browser_extract_requires_allowlisted_topics(self):
        self.assertEqual(validate_remote_action({"kind": "browser_extract", "topics": ["price", "date", "summary"]}), {"kind": "browser_extract", "topics": ["price", "date", "summary"]})
        self.assertIsNone(validate_remote_action({"kind": "browser_extract", "topics": ["password"]}))
        self.assertIsNone(validate_remote_action({"kind": "browser_extract", "topics": "price"}))
        self.assertIsNone(validate_remote_action({"kind": "browser_extract", "topics": ["price", "price"]}))

    def test_browser_fill_accepts_only_bounded_non_sensitive_text_fields(self):
        valid = {"kind": "browser_fill", "label": "Title", "value": "Release notes"}
        self.assertEqual(validate_remote_action(valid), valid)
        self.assertIsNone(validate_remote_action({"kind": "browser_fill", "label": "Password", "value": "secret"}))
        for label in ("Code", "Verification code", "Security token", "Bank reference"):
            with self.subTest(label=label):
                self.assertIsNone(validate_remote_action({"kind": "browser_fill", "label": label, "value": "123456"}))
        self.assertIsNone(validate_remote_action({"kind": "browser_fill", "label": "Title", "value": "OTP 123456"}))
        self.assertIsNone(validate_remote_action({"kind": "browser_fill", "label": "Title", "value": "x" * 2001}))
        self.assertIsNone(validate_remote_action({"kind": "browser_fill", "label": "Title", "value": "hello", "script": "x"}))

    def test_browser_read_action_is_read_only_and_has_no_payload(self):
        self.assertEqual(validate_remote_action({"kind": "browser_read"}), {"kind": "browser_read"})
        self.assertIsNone(validate_remote_action({"kind": "browser_read", "script": "anything"}))

    def test_browser_workspace_requires_public_https_url(self):
        self.assertEqual(
            validate_remote_action({"kind": "browser_workspace", "url": "https://github.com"}),
            {"kind": "browser_workspace", "url": "https://github.com"}
        )
        for url in ("http://github.com", "https://user:pass@example.com",
                    "https://127.0.0.1", "https://[::1]", "https://localhost", "https://localhost.",
                    "https://printer.local.", "https://example.local",
                    "https://intranet.localhost", "https://2130706433", "https://127.1",
                    "https://0x7f000001", "https://0177.0.0.1",
                    "https://github.com/?access_token=secret", "https://github.com/?code=secret",
                    "https://github.com/?session=secret", "https://github.com:8443",
                    "https://github.com:", "https://github.com:invalid",
                    "https://github.com\\\\@127.0.0.1"):
            self.assertIsNone(validate_remote_action({"kind": "browser_workspace", "url": url}))
        self.assertIsNone(validate_remote_action({"kind": "browser_workspace", "url": "https://github.com", "script": "evil"}))

    def test_browser_address_bar_shortcut_is_allowlisted(self):
        self.assertEqual(validate_remote_action({"kind": "key_press", "chord": "ctrl+l"}),
                         {"kind": "key_press", "chord": "ctrl+l"})
        self.assertEqual(validate_remote_action({"kind": "key_press", "chord": "enter"}),
                         {"kind": "key_press", "chord": "enter"})
        self.assertIsNone(validate_remote_action({"kind": "key_press", "chord": "ctrl+alt+delete"}))

    def test_scroll_is_bounded_and_can_require_a_visible_postcondition(self):
        self.assertEqual(validate_remote_action({"kind": "scroll", "amount": -5}), {"kind": "scroll", "amount": -5})
        self.assertEqual(
            validate_remote_action({"kind": "scroll", "amount": -3, "expectedVisibleText": "Next results"}),
            {"kind": "scroll", "amount": -3, "expectedVisibleText": "Next results"}
        )
        self.assertIsNone(validate_remote_action({"kind": "scroll", "amount": 1000}))
        self.assertIsNone(validate_remote_action({"kind": "scroll", "amount": -3, "expectedVisibleText": "OTP"}))
        self.assertIsNone(validate_remote_action({"kind": "scroll", "amount": -3, "unexpected": "field"}))

    def test_android_direct_action_payload_is_accepted(self):
        action = {"kind": "tap", "x": 0.5, "y": 0.5}
        self.assertEqual(validate_remote_action_envelope(action, "tap"), action)
        self.assertEqual(validate_remote_action_envelope({"action": action}, "tap"), action)

    def test_remote_action_kind_binding_is_enforced(self):
        self.assertIsNone(validate_remote_action_envelope({"kind": "home"}, "tap"))
        self.assertIsNone(validate_remote_action_envelope({"kind": "exec"}, "exec"))

    def test_ocr_is_allowlisted_without_client_supplied_payload(self):
        self.assertEqual(validate_remote_action({"kind": "ocr"}), {"kind": "ocr"})
        self.assertIsNone(validate_remote_action({"kind": "ocr", "script": "arbitrary"}))
        self.assertIsNone(validate_remote_action({"kind": "ocr", "command": "calc.exe"}))
        self.assertEqual(validate_remote_action_envelope({"kind": "ocr"}, "ocr"), {"kind": "ocr"})

    def test_click_text_requires_bounded_exact_label(self):
        self.assertEqual(validate_remote_action({"kind": "click_text", "text": "Save", "explicitlyAuthorizedByUser": False}), {"kind": "click_text", "text": "Save", "explicitlyAuthorizedByUser": False})
        self.assertIsNone(validate_remote_action({"kind": "click_text", "text": " "}))
        self.assertIsNone(validate_remote_action({"kind": "click_text", "text": "x" * 121}))

    def test_hardware_status_is_allowlisted_without_parameters(self):
        self.assertEqual(validate_remote_action({"kind": "hardware_status"}), {"kind": "hardware_status"})

    def test_volume_and_brightness_percentages_are_bounded(self):
        self.assertEqual(validate_remote_action({"kind": "set_volume", "percent": 50}),
                         {"kind": "set_volume", "percent": 50})
        self.assertEqual(validate_remote_action({"kind": "set_brightness", "percent": 0}),
                         {"kind": "set_brightness", "percent": 0})
        for action in (
            {"kind": "set_volume", "percent": 101},
            {"kind": "set_volume", "percent": True},
            {"kind": "set_brightness", "percent": -1},
            {"kind": "set_brightness", "percent": 50.5},
        ):
            self.assertIsNone(validate_remote_action(action))

    def test_power_actions_are_strictly_allowlisted(self):
        for operation in ("shutdown", "restart", "sleep"):
            self.assertEqual(validate_remote_action({"kind": "power", "operation": operation}),
                             {"kind": "power", "operation": operation})
        self.assertIsNone(validate_remote_action({"kind": "power", "operation": "format_disk"}))

    def test_extended_destructive_and_public_action_labels_require_approval(self):
        for label in ("Delete chat", "Transfer now", "Publish post", "Share with group",
                      "पोस्ट करें", "संदेश हटाएं", "खाता हटाओ"):
            with self.subTest(label=label):
                self.assertTrue(remote_action_requires_local_approval(
                    {"kind":"click_text","text":label}, False
                ))

    def test_money_transfer_labels_always_require_local_approval(self):
        for label in ("send money", "send payment", "money transfer", "पैसे भेजें", "पैसे भेजो", "राशि भेजें"):
            with self.subTest(label=label):
                self.assertTrue(remote_action_requires_local_approval(
                    {"kind":"click_text","text":label,"explicitlyAuthorizedByUser":True,
                     "requiredContextText":"Rahul","expectedMessageText":"Namaste",
                     "expectedVisibleText":"Namaste"}, False
                ))

    def test_hindi_send_button_variants_require_local_approval(self):
        for label in ("भेजिए", "भेज दो", "भेज दीजिए", "भेज देना", "सेंड मैसेज"):
            with self.subTest(label=label):
                self.assertFalse(remote_action_requires_local_approval(
                    {"kind":"click_text","text":label,"explicitlyAuthorizedByUser":True,
                     "requiredContextText":"Rahul","expectedMessageText":"Namaste",
                     "expectedVisibleText":"Namaste"}, False
                ))
                self.assertTrue(remote_action_requires_local_approval(
                    {"kind":"click_text","text":label,"explicitlyAuthorizedByUser":False,
                     "requiredContextText":"Rahul","expectedMessageText":"Namaste",
                     "expectedVisibleText":"Namaste"}, False
                ))

    def test_remote_action_approval_summary_shows_exact_validated_operation(self):
        summary = remote_action_approval_summary(
            "0123456789abcdef01234567",
            {"kind": "type", "target": "Message", "text": "Send this exact approved text"}
        )
        self.assertIn("0123456789abcdef01234567", summary)
        self.assertIn('"kind": "type"', summary)
        self.assertIn('"text": "Send this exact approved text"', summary)
        self.assertIsNone(remote_action_approval_summary("", {"kind": "home"}))
        self.assertIsNone(remote_action_approval_summary("peer", {"kind": "exec"}))

    def test_unimplemented_remote_kinds_are_rejected(self):
        self.assertIsNone(validate_remote_action({"kind": "screenshot"}))
        self.assertIsNone(validate_remote_action({"kind": "web_search", "query": "AKKPS"}))

    def test_unknown_action_is_rejected(self):
        self.assertIsNone(validate_remote_action({"kind": "exec", "command": "calc.exe"}))


    def test_open_file_and_folder_actions_accept_only_safe_relative_paths(self):
        self.assertEqual(validate_remote_action({"kind": "open_file", "path": "Reports/summary.pdf"}),
                         {"kind": "open_file", "path": "Reports/summary.pdf"})
        self.assertEqual(validate_remote_action({"kind": "open_folder", "path": "Projects"}),
                         {"kind": "open_folder", "path": "Projects"})
        self.assertEqual(validate_remote_action({"kind": "folder_open", "path": "Projects"}),
                         {"kind": "folder_open", "path": "Projects"})
        for path in ("../secret.txt", "/etc/passwd", "C:/Windows/win.ini", "Reports/../../secret"):
            self.assertIsNone(validate_remote_action({"kind": "open_file", "path": path}))
        self.assertIsNone(validate_remote_action({"kind": "open_folder", "path": "Projects", "command": "cmd.exe"}))


class AkkpsProtocolTests(unittest.TestCase):
    def test_akkps_module_actions_are_exactly_allowlisted(self):
        from pc_companion.protocol import validate_remote_action
        for module in ("farmers", "plots", "awd reports", "profile", "data sync"):
            self.assertEqual(validate_remote_action({"kind": "akkps_module", "module": module}),
                             {"kind": "akkps_module", "module": module})
        self.assertIsNone(validate_remote_action({"kind": "akkps_module", "module": "admin"}))
        self.assertIsNone(validate_remote_action({"kind": "akkps_module", "module": "farmers", "url": "https://evil.example"}))

    def test_akkps_workflow_awd_payloads_are_strictly_allowlisted(self):
        valid = [
            {"kind": "akkps_workflow", "operation": "inspect_map"},
            {"kind": "akkps_workflow", "operation": "verify_map_layers"},
            {"kind": "akkps_workflow", "operation": "add_awd_row", "section": "drying events", "button": "Add row"},
            {"kind": "akkps_workflow", "operation": "fill_awd_row", "values": {"Start date": "2026-11-28"}},
            {"kind": "akkps_workflow", "operation": "autocomplete", "field": "Village", "query": "Jabalpur", "option": "Jabalpur"},
            {"kind": "akkps_workflow", "operation": "activate_map_tool", "tool": "draw", "button": "Draw polygon"},
            {"kind": "akkps_workflow", "operation": "attach_document", "field": "Farmer photo"},
            {"kind": "akkps_workflow", "operation": "upload_document", "button": "Upload document"},
            {"kind": "akkps_workflow", "operation": "attach_boundary_kml", "field": "Plot boundary KML"},
            {"kind": "akkps_workflow", "operation": "upload_boundary_kml", "button": "Upload boundary"},
            {"kind": "akkps_workflow", "operation": "reopen_plot_after_boundary_upload", "record_id": "BOUNDARY-101"},
            {"kind": "akkps_workflow", "operation": "reopen_plot_after_boundary_upload", "record_id": "BOUNDARY-PIN-101"},
        ]
        for action in valid:
            self.assertEqual(validate_remote_action(action), action)
        invalid = [
            {"kind": "akkps_workflow", "operation": "execute_script", "script": "alert(1)"},
            {"kind": "akkps_workflow", "operation": ["inspect_map"]},
            {"kind": "akkps_workflow", "operation": "activate_map_tool", "tool": [], "button": "Draw polygon"},
            {"kind": [], "operation": "inspect_map"},
            {"kind": "akkps_workflow", "operation": "add_awd_row", "section": "drying events"},
            {"kind": "akkps_workflow", "operation": "fill_awd_row", "values": {"OTP": "123456"}},
            {"kind": "akkps_workflow", "operation": "fill_awd_row", "values": {"Date": "x" * 2001}},
            {"kind": "akkps_workflow", "operation": "fill_awd_row", "values": {"Date": "one", " Date ": "two"}},
            {"kind": "akkps_workflow", "operation": "fill_awd_row", "values": {f"Field {i}": "x" * 2000 for i in range(5)}},
            {"kind": "akkps_workflow", "operation": "autocomplete", "field": "Village", "query": "J", "option": "Village"},
            {"kind": "akkps_workflow", "operation": "activate_map_tool", "tool": "delete", "button": "Delete polygon"},
            {"kind": "akkps_workflow", "operation": "attach_document", "field": "Password"},
            {"kind": "akkps_workflow", "operation": "upload_document", "button": "Submit record"},
            {"kind": "akkps_workflow", "operation": "inspect_map", "path": "C:/secret"},
            {"kind": "akkps_workflow", "operation": "inspect_map", "button": "Upload"},
            {"kind": "akkps_workflow", "operation": "autocomplete", "field": "Village", "query": "Jabalpur", "option": "Jabalpur", "record_id": "PLOT-1"},
            {"kind": "akkps_workflow", "operation": "reopen_plot_after_boundary_upload", "record_id": "../PLOT-101"},
        ]
        for action in invalid:
            self.assertIsNone(validate_remote_action(action))

    def test_remote_approval_summary_shows_exact_akkps_workflow_payload(self):
        action = {
            "kind": "akkps_workflow", "operation": "autocomplete",
            "field": "Village", "query": "Jabalpur", "option": "Jabalpur"
        }
        summary = remote_action_approval_summary("0123456789abcdef01234567", action)
        self.assertIn('"operation": "autocomplete"', summary)
        self.assertIn('"field": "Village"', summary)
        self.assertIn('"option": "Jabalpur"', summary)

    def test_akkps_workflow_envelope_binds_exact_kind(self):
        action = {"kind": "akkps_workflow", "operation": "inspect_map"}
        self.assertEqual(validate_remote_action_envelope(action, "akkps_workflow"), action)
        self.assertIsNone(validate_remote_action_envelope(action, "akkps_module"))

    def test_akkps_actions_are_argument_free_and_allowlisted(self):
        from pc_companion.protocol import validate_remote_action
        for kind in ("akkps_open", "akkps_runner", "akkps_inspect"):
            self.assertEqual(validate_remote_action({"kind": kind}), {"kind": kind})
            self.assertIsNone(validate_remote_action({"kind": kind, "script": "bad"}))



    def test_remote_action_evidence_contract_binds_target_and_action(self):
        evidence = {
            "contract_version": 1, "action_id": "0123456789abcdef01234567",
            "action_kind": "akkps_workflow",
            "target_application": "https://www.akkps.ngo/runner/plots/123",
            "target_window": "AKKPS Runner Plot 123",
            "source": "windows_browser_dom", "kind": "POST_RELOAD_STATE_CONFIRMED",
            "observed_at_epoch_ms": int(time.time() * 1000),
            "before_fingerprint": "a" * 64, "after_fingerprint": "a" * 64,
            "state_summary": "Same Plot route reopened; matching visible geometry fingerprint.",
            "record_id": "boundary-456", "parent_record_id": "123"
        }
        self.assertTrue(valid_remote_action_evidence(evidence, "0123456789abcdef01234567", "akkps_workflow"))
        self.assertFalse(valid_remote_action_evidence(evidence, "1123456789abcdef01234567", "akkps_workflow"))
        self.assertFalse(valid_remote_action_evidence(evidence, "0123456789abcdef01234567", "other"))

    def test_remote_action_evidence_rejects_extra_fields_coercions_and_unsafe_urls(self):
        base = {
            "contract_version": 1, "action_id": "0123456789abcdef01234567",
            "action_kind": "akkps_workflow",
            "target_application": "https://www.akkps.ngo/runner/plots/123",
            "target_window": "AKKPS Runner Plot 123",
            "source": "windows_browser_dom", "kind": "POST_RELOAD_STATE_CONFIRMED",
            "observed_at_epoch_ms": int(time.time() * 1000),
            "before_fingerprint": "a" * 64, "after_fingerprint": "a" * 64,
            "state_summary": "Same Plot route reopened; matching visible geometry fingerprint.",
            "record_id": "boundary-456", "parent_record_id": "123"
        }
        self.assertTrue(valid_remote_action_evidence(base, base["action_id"], "akkps_workflow"))
        cases = [
            base | {"trusted": True},
            base | {"contract_version": True},
            base | {"kind": ["POST_RELOAD_STATE_CONFIRMED"]},
            base | {"observed_at_epoch_ms": float(base["observed_at_epoch_ms"])},
            base | {"target_application": "https://www.akkps.ngo/runner/plots/123?token=x"},
            base | {"target_application": "https://www.akkps.ngo/runner/plots/123#fragment"},
            base | {"target_application": "https://www.akkps.ngo@evil.example/runner/plots/123"},
            base | {"target_application": "https://www.akkps.ngo/runner/%2e%2e/plots/123"},
            base | {"target_application": "https://www.akkps.ngo/runner/"},
        ]
        for evidence in cases:
            with self.subTest(evidence=evidence):
                self.assertFalse(valid_remote_action_evidence(
                    evidence, base["action_id"], "akkps_workflow"
                ))

    def test_remote_action_evidence_matches_android_utf16_and_control_text_rules(self):
        base = {
            "contract_version": 1, "action_id": "0123456789abcdef01234567",
            "action_kind": "akkps_workflow",
            "target_application": "https://www.akkps.ngo/runner/plots/123",
            "target_window": "AKKPS Runner Plot 123",
            "source": "windows_browser_dom", "kind": "POST_RELOAD_STATE_CONFIRMED",
            "observed_at_epoch_ms": int(time.time() * 1000),
            "before_fingerprint": "a" * 64, "after_fingerprint": "a" * 64,
            "state_summary": "Same Plot route reopened; matching visible geometry fingerprint.",
            "record_id": "boundary-456", "parent_record_id": "123"
        }
        for changed in (
            base | {"target_application": "https://www.akkps.ngo/runner/\u200bplots/123"},
            base | {"target_window": "A\u202eB"},
            base | {"target_window": "😀" * 121},
            base | {"state_summary": "😀" * 501},
            base | {"record_id": "record\n456"},
        ):
            with self.subTest(evidence=changed):
                self.assertFalse(valid_remote_action_evidence(
                    changed, base["action_id"], "akkps_workflow"
                ))

    def test_remote_action_evidence_rejects_relay_ack_and_bad_state_hashes(self):
        evidence = {
            "contract_version": 1, "action_id": "0123456789abcdef01234567",
            "action_kind": "akkps_workflow", "target_application": "https://www.akkps.ngo/runner",
            "target_window": "AKKPS Runner", "source": "relay_ack",
            "kind": "POST_RELOAD_STATE_CONFIRMED", "observed_at_epoch_ms": int(time.time() * 1000),
            "before_fingerprint": "a" * 64, "after_fingerprint": "b" * 64,
            "state_summary": "Companion acknowledged action.", "record_id": "", "parent_record_id": ""
        }
        self.assertFalse(valid_remote_action_evidence(evidence, "0123456789abcdef01234567", "akkps_workflow"))
        evidence["source"] = "windows_browser_dom"
        evidence["after_fingerprint"] = "invalid"
        self.assertFalse(valid_remote_action_evidence(evidence, "0123456789abcdef01234567", "akkps_workflow"))


    def test_remote_action_evidence_rejects_unapproved_target_origins(self):
        evidence = {
            "contract_version": 1, "action_id": "0123456789abcdef01234567",
            "action_kind": "akkps_workflow",
            "target_application": "https://evil.example/runner/plots/123",
            "target_window": "AKKPS Runner", "source": "windows_browser_dom",
            "kind": "VISIBLE_STATE_CHANGED", "observed_at_epoch_ms": int(time.time() * 1000),
            "before_fingerprint": "a" * 64, "after_fingerprint": "b" * 64,
            "state_summary": "Target state changed.", "record_id": "", "parent_record_id": ""
        }
        self.assertFalse(valid_remote_action_evidence(evidence, "0123456789abcdef01234567", "akkps_workflow"))
        evidence["target_application"] = "http://www.akkps.ngo/runner/plots/123"
        self.assertFalse(valid_remote_action_evidence(evidence, "0123456789abcdef01234567", "akkps_workflow"))
        evidence["target_application"] = "https://www.akkps.ngo/admin"
        self.assertFalse(valid_remote_action_evidence(evidence, "0123456789abcdef01234567", "akkps_workflow"))



    def test_remote_action_evidence_requires_absolute_runner_url_not_host_only(self):
        evidence = {
            "contract_version": 1, "action_id": "0123456789abcdef01234567",
            "action_kind": "akkps_workflow", "target_application": "akkps.ngo",
            "target_window": "AKKPS Runner", "source": "windows_browser_dom",
            "kind": "VISIBLE_STATE_CHANGED", "observed_at_epoch_ms": int(time.time() * 1000),
            "before_fingerprint": "a" * 64, "after_fingerprint": "b" * 64,
            "state_summary": "Draw tool became active.", "record_id": "", "parent_record_id": ""
        }
        self.assertFalse(valid_remote_action_evidence(evidence, "0123456789abcdef01234567", "akkps_workflow"))


    def test_remote_action_evidence_rejects_stale_and_future_timestamps(self):
        evidence = {
            "contract_version": 1, "action_id": "0123456789abcdef01234567",
            "action_kind": "akkps_workflow", "target_application": "https://www.akkps.ngo/runner/plots/123",
            "target_window": "AKKPS Runner Plot 123", "source": "windows_browser_dom",
            "kind": "VISIBLE_STATE_CHANGED", "observed_at_epoch_ms": int(time.time() * 1000),
            "before_fingerprint": "a" * 64, "after_fingerprint": "b" * 64,
            "state_summary": "Target state changed.", "record_id": "", "parent_record_id": ""
        }
        evidence["observed_at_epoch_ms"] = int(time.time() * 1000) - 11 * 60 * 1000
        self.assertFalse(valid_remote_action_evidence(evidence, evidence["action_id"], "akkps_workflow"))
        evidence["observed_at_epoch_ms"] = int(time.time() * 1000) + 3 * 60 * 1000
        self.assertFalse(valid_remote_action_evidence(evidence, evidence["action_id"], "akkps_workflow"))
        evidence["observed_at_epoch_ms"] = True
        self.assertFalse(valid_remote_action_evidence(evidence, evidence["action_id"], "akkps_workflow"))


    def test_akkps_map_activation_is_uncertain_after_interrupted_dispatch(self):
        self.assertTrue(remote_action_requires_uncertain_recovery("akkps_workflow", "activate_map_tool"))
        self.assertTrue(remote_action_requires_uncertain_recovery("akkps_workflow", "upload_boundary_kml"))
        self.assertFalse(remote_action_requires_uncertain_recovery("akkps_workflow", "inspect_map"))
        self.assertFalse(remote_action_requires_uncertain_recovery("other", "activate_map_tool"))


if __name__ == "__main__":
    unittest.main()
