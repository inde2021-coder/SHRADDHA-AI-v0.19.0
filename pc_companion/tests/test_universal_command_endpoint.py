import json
import tempfile
import unittest
import asyncio
import time
import sqlite3
from pathlib import Path

from pc_companion.universal_command_endpoint import (
    UniversalCommandEndpoint, legacy_pc_action_to_request, parse_shared_pc_action,
    windows_accessibility_command_response,
)
from pc_companion.universal_command_protocol import CommandEvidence


class UniversalCommandEndpointTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.endpoint = UniversalCommandEndpoint(Path(self.tmp.name) / "endpoint.sqlite3")

    def tearDown(self):
        self.tmp.cleanup()

    def request(self):
        return {
            "protocolVersion": 1, "commandId": "pc_action_0001",
            "idempotencyKey": "pc_action_0001", "target": "windows.desktop",
            "action": "CLICK", "payload": "{\"kind\":\"click_text\",\"label\":\"Open\"}",
            "requiresUserConfirmation": True,
        }

    def test_windows_uia_response_requires_fresh_action_bound_postcondition(self):
        dispatched = time.time_ns() // 1_000_000
        fresh = {
            "source": "windows_accessibility",
            "action_id": "windows_action_0001",
            "action_kind": "open_app",
            "target_application": "windows.desktop",
            "observed_at_epoch_ms": dispatched + 2,
            "target_window": "Notepad",
            "kind": "APP_LAUNCH_CONFIRMED",
        }
        verified = windows_accessibility_command_response(
            "windows_action_0001", True, fresh, dispatched, dispatched + 3, "open_app"
        )
        self.assertEqual(verified["outcome"], "VERIFIED")
        self.assertEqual(verified["evidence"][0]["packageOrOrigin"], "Notepad")
        self.assertTrue(verified["evidence"][0]["matched"])

        wrong_action = windows_accessibility_command_response(
            "windows_action_0001", True,
            fresh | {"action_kind": "click_text", "kind": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_CLICK_TEXT"},
            dispatched, dispatched + 3, "open_app"
        )
        self.assertEqual(wrong_action["outcome"], "EXECUTED_UNVERIFIED")

        wrong_target = windows_accessibility_command_response(
            "windows_action_0001", True,
            fresh | {"target_application": "windows.browser"},
            dispatched, dispatched + 3, "open_app"
        )
        self.assertEqual(wrong_target["outcome"], "EXECUTED_UNVERIFIED")

        wrong_command = windows_accessibility_command_response(
            "windows_action_0002", True, fresh, dispatched, dispatched + 3, "open_app"
        )
        self.assertEqual(wrong_command["outcome"], "EXECUTED_UNVERIFIED")

        missing = windows_accessibility_command_response(
            "windows_action_0002", True, None, dispatched, dispatched + 3
        )
        self.assertEqual(missing["outcome"], "EXECUTED_UNVERIFIED")
        self.assertEqual(missing["evidence"], [])

        stale = dict(fresh, observed_at_epoch_ms=dispatched - 1)
        rejected_evidence = windows_accessibility_command_response(
            "windows_action_0003", True, stale | {"action_id": "windows_action_0003"}, dispatched, dispatched + 3, "open_app"
        )
        self.assertEqual(rejected_evidence["outcome"], "EXECUTED_UNVERIFIED")

        failed = windows_accessibility_command_response(
            "windows_action_0004", False, fresh | {"action_id": "windows_action_0004"}, dispatched, dispatched + 3, "open_app"
        )
        self.assertEqual(failed["outcome"], "UNKNOWN")
        self.assertEqual(failed["reason"], "windows_action_result_uncertain_do_not_retry")

    def test_click_scroll_and_type_require_their_own_fresh_uia_postconditions(self):
        dispatched = time.time_ns() // 1_000_000
        cases = (
            ("click_text", "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_CLICK_TEXT"),
            ("scroll", "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_SCROLL"),
            ("type", "EXACT_TEXT_PRESENT_IN_PLANNED_EDIT_FIELD"),
        )
        for index, (action_kind, postcondition) in enumerate(cases, start=1):
            action_id = "windows_action_verified_%02d" % index
            evidence = {
                "source": "windows_accessibility",
                "action_id": action_id,
                "action_kind": action_kind,
                "target_application": "windows.desktop",
                "observed_at_epoch_ms": dispatched + 2,
                "target_window": "Chrome",
                "kind": postcondition,
            }
            response = windows_accessibility_command_response(
                action_id, True, evidence, dispatched, dispatched + 3, action_kind
            )
            self.assertEqual(response["outcome"], "VERIFIED", action_kind)
            self.assertEqual(response["evidence"][0]["postcondition"], postcondition)

            mismatched = windows_accessibility_command_response(
                action_id, True, evidence | {"kind": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_BACK"},
                dispatched, dispatched + 3, action_kind
            )
            self.assertEqual(mismatched["outcome"], "EXECUTED_UNVERIFIED", action_kind)

    def test_failed_windows_action_with_success_looking_evidence_stays_uncertain(self):
        dispatched = time.time_ns() // 1_000_000
        evidence = {
            "source": "windows_accessibility",
            "action_id": "windows_action_0005",
            "action_kind": "open_app",
            "target_application": "windows.desktop",
            "observed_at_epoch_ms": dispatched + 2,
            "target_window": "Notepad",
            "kind": "APP_LAUNCH_CONFIRMED",
        }
        response = windows_accessibility_command_response(
            "windows_action_0005", False, evidence, dispatched, dispatched + 3, "open_app"
        )
        self.assertEqual(response["outcome"], "UNKNOWN")
        self.assertEqual(response["evidence"], [])

    def test_back_action_requires_fresh_action_bound_postcondition(self):
        dispatched = time.time_ns() // 1_000_000
        fresh = {
            "source": "windows_accessibility",
            "action_id": "windows_back_0001",
            "action_kind": "back",
            "target_application": "windows.desktop",
            "observed_at_epoch_ms": dispatched + 2,
            "target_window": "Chrome",
            "kind": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_BACK",
        }
        verified = windows_accessibility_command_response(
            "windows_back_0001", True, fresh, dispatched, dispatched + 3, "back"
        )
        self.assertEqual(verified["outcome"], "VERIFIED")
        self.assertEqual(verified["evidence"][0]["postcondition"], "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_BACK")

        wrong_kind = windows_accessibility_command_response(
            "windows_back_0001", True,
            fresh | {"kind": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_SCROLL"},
            dispatched, dispatched + 3, "back"
        )
        self.assertEqual(wrong_kind["outcome"], "EXECUTED_UNVERIFIED")

    def test_home_action_requires_fresh_desktop_postcondition(self):
        dispatched = time.time_ns() // 1_000_000
        fresh = {
            "source": "windows_accessibility",
            "action_id": "windows_home_0001",
            "action_kind": "home",
            "target_application": "windows.desktop",
            "observed_at_epoch_ms": dispatched + 2,
            "target_window": "Program Manager",
            "kind": "WINDOWS_DESKTOP_SHOWN_WITH_EXPECTED_TEXT",
        }
        verified = windows_accessibility_command_response(
            "windows_home_0001", True, fresh, dispatched, dispatched + 3, "home"
        )
        self.assertEqual(verified["outcome"], "VERIFIED")

        wrong_kind = windows_accessibility_command_response(
            "windows_home_0001", True,
            fresh | {"kind": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_BACK"},
            dispatched, dispatched + 3, "home"
        )
        self.assertEqual(wrong_kind["outcome"], "EXECUTED_UNVERIFIED")

    def test_swipe_action_requires_fresh_action_bound_postcondition(self):
        dispatched = time.time_ns() // 1_000_000
        fresh = {
            "source": "windows_accessibility",
            "action_id": "windows_swipe_0001",
            "action_kind": "swipe",
            "target_application": "windows.desktop",
            "observed_at_epoch_ms": dispatched + 2,
            "target_window": "Chrome",
            "kind": "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_SWIPE",
        }
        verified = windows_accessibility_command_response(
            "windows_swipe_0001", True, fresh, dispatched, dispatched + 3, "swipe"
        )
        self.assertEqual(verified["outcome"], "VERIFIED")

        wrong_action = windows_accessibility_command_response(
            "windows_swipe_0001", True,
            fresh | {"action_kind": "scroll"},
            dispatched, dispatched + 3, "swipe"
        )
        self.assertEqual(wrong_action["outcome"], "EXECUTED_UNVERIFIED")

    def test_common_wire_contract_requires_fresh_verification(self):
        calls = []
        response = self.endpoint.handle(
            self.request(), lambda req: calls.append("dispatch") or True,
            lambda req: CommandEvidence("windows_ui_snapshot", time.time_ns() // 1_000_000,
                                       "windows.desktop", "target state changed", True),
            user_confirmed=True,
        )
        self.assertEqual(response["protocolVersion"], 1)
        self.assertEqual(response["outcome"], "VERIFIED")
        self.assertEqual(calls, ["dispatch"])

    def test_transport_ack_without_verifier_is_never_verified(self):
        response = self.endpoint.handle(
            self.request(), lambda req: True, lambda req: None, user_confirmed=True,
        )
        self.assertEqual(response["outcome"], "EXECUTED_UNVERIFIED")

    def test_false_dispatch_result_is_uncertain_and_never_replayed(self):
        calls = []
        first = self.endpoint.handle(
            self.request(), lambda req: calls.append("dispatch") or False,
            lambda req: None, user_confirmed=True,
        )
        second = self.endpoint.handle(
            self.request(), lambda req: calls.append("retry") or True,
            lambda req: None, user_confirmed=True,
        )
        self.assertEqual(first["outcome"], "UNKNOWN")
        self.assertEqual(first["reason"], "dispatch_result_uncertain_do_not_retry")
        self.assertEqual(second["outcome"], "UNKNOWN")
        self.assertEqual(calls, ["dispatch"])

    def test_verified_receipt_without_matched_evidence_is_treated_as_corrupt(self):
        request = self.request()
        with sqlite3.connect(self.endpoint._client.journal_path) as db:
            db.execute(
                "INSERT INTO browser_command_receipts "
                "(idempotency_key, command_id, outcome, reason, evidence_json) "
                "VALUES (?, ?, 'VERIFIED', 'tampered', '[]')",
                (request["idempotencyKey"], request["commandId"]),
            )
        calls = []
        response = self.endpoint.handle(
            request, lambda req: calls.append("dispatch") or True,
            lambda req: None, user_confirmed=True,
        )
        self.assertEqual(response["outcome"], "UNKNOWN")
        self.assertEqual(response["reason"], "journal_receipt_corrupt")
        self.assertEqual(calls, [])

    def test_duplicate_uncertain_action_is_not_dispatched_twice(self):
        calls = []
        first = self.endpoint.handle(
            self.request(), lambda req: calls.append("dispatch") or True,
            lambda req: (_ for _ in ()).throw(RuntimeError("verification unavailable")),
            user_confirmed=True,
        )
        second = self.endpoint.handle(
            self.request(), lambda req: calls.append("retry") or True,
            lambda req: None, user_confirmed=True,
        )
        self.assertEqual(first["outcome"], "UNKNOWN")
        self.assertEqual(second["outcome"], "UNKNOWN")
        self.assertEqual(calls, ["dispatch"])

    def test_mutation_requires_confirmation_before_dispatch(self):
        calls = []
        response = self.endpoint.handle(
            self.request(), lambda req: calls.append("dispatch") or True,
            lambda req: None, user_confirmed=False,
        )
        self.assertEqual(response["outcome"], "REJECTED")
        self.assertEqual(calls, [])

    def test_mutation_cannot_bypass_local_approval_by_clearing_wire_flag(self):
        calls = []
        request = self.request() | {
            "requiresUserConfirmation": False,
            "payload": '{"kind":"click_text","text":"Delete"}',
        }
        response = self.endpoint.handle(
            request, lambda req: calls.append("dispatch") or True,
            lambda req: None, user_confirmed=False,
        )
        self.assertEqual(response["outcome"], "REJECTED")
        self.assertEqual(calls, [])

    def test_async_mutation_cannot_bypass_local_approval_by_clearing_wire_flag(self):
        async def scenario():
            calls = []
            request = self.request() | {
                "requiresUserConfirmation": False,
                "payload": '{"kind":"click_text","text":"Delete"}',
            }
            response = await self.endpoint.handle_async(
                request, lambda req: calls.append("dispatch") or True,
                lambda req: None, user_confirmed=False,
            )
            self.assertEqual(response["outcome"], "REJECTED")
            self.assertEqual(calls, [])
        asyncio.run(scenario())

    def test_low_risk_text_entry_does_not_need_a_redundant_local_prompt(self):
        request = self.request() | {
            "action": "TYPE", "requiresUserConfirmation": False,
            "payload": '{"kind":"type","target":"Search","text":"weather in Jabalpur"}',
        }
        response = self.endpoint.handle(
            request, lambda req: True,
            lambda req: CommandEvidence(
                "windows_ui_snapshot", time.time_ns() // 1_000_000,
                "windows.desktop", "requested search text is present", True,
            ), user_confirmed=False,
        )
        self.assertEqual(response["outcome"], "VERIFIED")

    def test_coordinate_click_requires_local_approval_without_semantic_target(self):
        request = self.request() | {
            "requiresUserConfirmation": False,
            "payload": '{"kind":"tap","x":0.5,"y":0.5}',
        }
        calls = []
        response = self.endpoint.handle(
            request, lambda req: calls.append("dispatch") or True,
            lambda req: None, user_confirmed=False,
        )
        self.assertEqual(response["outcome"], "REJECTED")
        self.assertEqual(calls, [])

    def test_generic_windows_send_click_requires_local_approval_even_with_intent_metadata(self):
        request = self.request() | {
            "requiresUserConfirmation": False,
            "payload": '{"kind":"click_text","text":"Send","explicitlyAuthorizedByUser":true,'
                       '"requiredContextText":"Rahul","expectedMessageText":"Namaste",'
                       '"expectedVisibleText":"Namaste"}',
        }
        calls = []
        response = self.endpoint.handle(
            request, lambda req: calls.append("dispatch") or True,
            lambda req: None, user_confirmed=False,
        )
        self.assertEqual(response["outcome"], "REJECTED")
        self.assertEqual(calls, [])

    def test_send_without_unique_recipient_proof_is_rejected(self):
        calls = []
        request = self.request() | {
            "action": "SEND", "requiresUserConfirmation": False,
            "payload": '{"recipient":"Rahul","message":"Namaste","explicitlyAuthorizedByUser":true}',
        }
        response = self.endpoint.handle(
            request, lambda req: calls.append(req.action) or True,
            lambda req: CommandEvidence(
                "windows_message_state", time.time_ns() // 1_000_000,
                "windows.desktop", "message visible in Sent state", True,
            ), user_confirmed=False,
        )
        self.assertEqual(response["outcome"], "REJECTED")
        self.assertEqual(calls, [])

    def test_generic_windows_send_requires_local_approval_without_pre_dispatch_verifier(self):
        calls = []
        request = self.request() | {
            "action": "SEND",
            "requiresUserConfirmation": False,
            "payload": '{"recipient":"Rahul","message":"मैं 10 मिनट में पहुँच रहा हूँ","explicitlyAuthorizedByUser":true,"recipientUnique":true}',
        }
        response = self.endpoint.handle(
            request, lambda req: calls.append(req.action) or True,
            lambda req: CommandEvidence(
                "windows_message_state", time.time_ns() // 1_000_000,
                "windows.desktop", "exact message visible in Sent state", True,
            ),
            user_confirmed=False,
        )
        self.assertEqual(response["outcome"], "REJECTED")
        self.assertEqual(calls, [])

    def test_legacy_windows_action_normalizes_to_shared_android_wire_shape(self):
        request = legacy_pc_action_to_request(
            "remote_action_0001", {"kind": "click_text", "label": "Save"}
        )
        self.assertEqual(set(request), {
            "protocolVersion", "commandId", "idempotencyKey", "target",
            "action", "payload", "requiresUserConfirmation",
        })
        self.assertEqual(request["action"], "CLICK")
        self.assertTrue(request["requiresUserConfirmation"])

    def test_shared_request_can_target_android_accessibility_endpoint(self):
        request = legacy_pc_action_to_request(
            "remote_action_0003", {"kind": "tap", "x": 0.5, "y": 0.5},
            target="android.accessibility",
        )
        self.assertEqual(request["target"], "android.accessibility")
        self.assertEqual(request["action"], "CLICK")

    def test_unsupported_legacy_action_fails_closed(self):
        with self.assertRaises(ValueError):
            legacy_pc_action_to_request("remote_action_0002", {"kind": "not_a_real_action"})

    def test_shared_v1_envelope_decodes_to_the_exact_bound_pc_action(self):
        action_id = "0123456789abcdef01234567"
        action = {"kind": "open_app", "appName": "Notepad"}
        request = legacy_pc_action_to_request(
            action_id, action, requires_user_confirmation=False
        )
        parsed_request, parsed_action = parse_shared_pc_action(
            request, action_id, "open_app"
        )
        self.assertEqual(parsed_request.commandId, action_id)
        self.assertEqual(parsed_action, action)
        self.assertFalse(parsed_request.requiresUserConfirmation)

    def test_shared_click_type_and_scroll_envelopes_preserve_exact_action_payloads(self):
        cases = (
            (
                "click_text",
                "CLICK",
                {
                    "kind": "click_text", "text": "Continue",
                    "expectedVisibleText": "Welcome", "requiredContextText": "",
                    "expectedMessageText": "", "explicitlyAuthorizedByUser": False,
                },
            ),
            ("type", "TYPE", {"kind": "type", "target": "Search", "text": "weather"}),
            (
                "scroll", "SCROLL",
                {"kind": "scroll", "amount": -3, "expectedVisibleText": "Next results"},
            ),
        )
        for index, (kind, expected_action, action) in enumerate(cases, start=1):
            action_id = "0123456789abcdef012345%02d" % (70 + index)
            request = legacy_pc_action_to_request(action_id, action)
            parsed_request, parsed_action = parse_shared_pc_action(request, action_id, kind)
            self.assertEqual(parsed_request.action, expected_action)
            self.assertEqual(parsed_action, action)

    def test_shared_windows_terminal_and_run_dialog_typing_is_rejected(self):
        for index, target in enumerate(
            ("Terminal", "PowerShell", "Command Prompt", "cmd", "Open", "Run"), start=1
        ):
            action_id = "0123456789abcdef012346%02d" % index
            action = {"kind": "type", "target": target, "text": "Get-Process"}
            request = legacy_pc_action_to_request(action_id, action)
            with self.assertRaisesRegex(ValueError, "windows_terminal_typing_not_supported"):
                parse_shared_pc_action(request, action_id, "type")

    def test_shared_windows_like_click_is_rejected_without_post_context_verifier(self):
        action_id = "0123456789abcdef01234579"
        action = {
            "kind": "click_text",
            "text": "Like",
            "expectedVisibleText": "Liked",
            "requiredContextText": "first Reel by Rahul",
            "expectedMessageText": "",
            "explicitlyAuthorizedByUser": True,
        }
        request = legacy_pc_action_to_request(action_id, action)
        with self.assertRaisesRegex(ValueError, "windows_like_requires_verified_post_context"):
            parse_shared_pc_action(request, action_id, "click_text")

    def test_shared_home_envelope_preserves_the_exact_postcondition(self):
        action_id = "0123456789abcdef01234569"
        action = {"kind": "home", "expectedVisibleText": "Recycle Bin"}
        request = legacy_pc_action_to_request(action_id, action)
        parsed_request, parsed_action = parse_shared_pc_action(request, action_id, "home")
        self.assertEqual(parsed_request.action, "HOME")
        self.assertEqual(parsed_action, action)

    def test_shared_back_envelope_preserves_the_exact_postcondition(self):
        action_id = "0123456789abcdef01234568"
        action = {"kind": "back", "expectedVisibleText": "Previous page"}
        request = legacy_pc_action_to_request(action_id, action)
        parsed_request, parsed_action = parse_shared_pc_action(request, action_id, "back")
        self.assertEqual(parsed_request.action, "BACK")
        self.assertEqual(parsed_action, action)

    def test_shared_swipe_envelope_preserves_the_exact_postcondition(self):
        action_id = "0123456789abcdef01234567"
        action = {
            "kind": "swipe", "x1": 0.78, "y1": 0.5, "x2": 0.22, "y2": 0.5,
            "expectedVisibleText": "Next page",
        }
        request = legacy_pc_action_to_request(action_id, action)
        parsed_request, parsed_action = parse_shared_pc_action(request, action_id, "swipe")
        self.assertEqual(parsed_request.action, "SWIPE")
        self.assertEqual(parsed_action, action)

    def test_shared_v1_envelope_rejects_wrong_correlation_target_and_semantic_action(self):
        action_id = "0123456789abcdef01234567"
        request = legacy_pc_action_to_request(
            action_id, {"kind": "open_app", "appName": "Notepad"}
        )
        with self.assertRaises(ValueError):
            parse_shared_pc_action(request, "1123456789abcdef01234567", "open_app")
        wrong_target = dict(request, target="android.phone")
        with self.assertRaises(ValueError):
            parse_shared_pc_action(wrong_target, action_id, "open_app")
        wrong_action = dict(request, action="CLICK")
        with self.assertRaises(ValueError):
            parse_shared_pc_action(wrong_action, action_id, "open_app")
        with self.assertRaises(ValueError):
            parse_shared_pc_action(request, action_id, "browser_read")

    def test_unknown_legacy_action_fails_closed_without_semantic_aliasing(self):
        with self.assertRaises(ValueError):
            legacy_pc_action_to_request("remote_action_0004", {"kind": "not_a_real_action"})

    def test_legacy_action_normalization_keeps_exact_semantic_mapping(self):
        expected = {
            "open_app": "OPEN", "open_folder": "OPEN", "click_text": "CLICK", "tap": "CLICK",
            "type": "TYPE", "scroll": "SCROLL", "back": "BACK",
            "home": "HOME", "swipe": "SWIPE", "key_press": "KEY_PRESS",
            "browser_workspace": "OPEN", "browser_open": "OPEN",
            "browser_fill": "TYPE", "browser_read": "READ",
            "browser_extract": "READ", "workspace_list": "READ",
            "workspace_read": "READ", "workspace_create": "CREATE",
            "file_manage": "DESKTOP_ACTION", "hardware_status": "READ",
            "akkps_open": "OPEN", "akkps_runner": "OPEN",
            "akkps_module": "OPEN", "akkps_inspect": "READ",
            "akkps_workflow": "DESKTOP_ACTION", "web_search": "READ",
        }
        for kind, action in expected.items():
            with self.subTest(kind=kind):
                request = legacy_pc_action_to_request(
                    "remote_action_0005", {"kind": kind}
                )
                self.assertEqual(request["action"], action)

    def test_android_remote_plan_requires_verified_single_step_execution(self):
        from pc_companion.universal_command_endpoint import validate_android_remote_plan
        self.assertTrue(validate_android_remote_plan([{"kind": "tap", "x": 0.5, "y": 0.5}]))
        with self.assertRaisesRegex(ValueError, "multistep_requires_verified_postconditions"):
            validate_android_remote_plan([
                {"kind": "tap", "x": 0.5, "y": 0.5},
                {"kind": "back"},
            ])
        with self.assertRaisesRegex(ValueError, "unsupported_android_accessibility_action_schema"):
            validate_android_remote_plan([{"kind": "browser_read"}])

    def test_android_accessibility_target_rejects_pc_only_and_mismatched_action_schemas(self):
        tap = {"kind": "tap", "x": 0.25, "y": 0.75}
        request = legacy_pc_action_to_request(
            "remote_action_0005", tap, target="android.accessibility"
        )
        self.assertEqual(request["action"], "CLICK")
        self.assertEqual(request["target"], "android.accessibility")
        scroll_up = legacy_pc_action_to_request(
            "remote_action_0008", {"kind": "scroll", "amount": 5},
            target="android.accessibility"
        )
        self.assertEqual(json.loads(scroll_up["payload"])["amount"], 5)
        scroll_down = legacy_pc_action_to_request(
            "remote_action_0009", {"kind": "scroll", "amount": -5},
            target="android.accessibility"
        )
        self.assertEqual(json.loads(scroll_down["payload"])["amount"], -5)

        for unsupported in (
            {"kind": "folder_open", "path": "Documents"},
            {"kind": "open_folder", "path": "Documents"},
            {"kind": "power", "operation": "shutdown"},
            {"kind": "type", "target": "Message", "text": "hello"},
            {"kind": "click_text", "text": "Continue", "expectedVisibleText": "Done"},
        ):
            with self.subTest(action=unsupported):
                with self.assertRaises(ValueError):
                    legacy_pc_action_to_request(
                        "remote_action_0006", unsupported,
                        target="android.accessibility"
                    )

        for unsupported_android_action in (
            {"kind": "browser_workspace", "url": "https://example.com"},
            {"kind": "browser_read"},
            {"kind": "browser_extract", "topics": ["summary"]},
            {"kind": "browser_fill", "label": "Title", "value": "Text"},
            {"kind": "workspace_list", "path": "Downloads"},
            {"kind": "workspace_read", "path": "Documents/a.txt"},
            {"kind": "workspace_create", "path": "Documents/a.txt", "content": "text"},
        ):
            with self.subTest(action=unsupported_android_action):
                with self.assertRaises(ValueError):
                    legacy_pc_action_to_request(
                        "remote_action_0010", unsupported_android_action,
                        target="android.accessibility"
                    )

        for invalid_android_action in (
            {"kind": "tap", "x": 2, "y": 0.5},
            {"kind": "tap", "x": 10 ** 1000, "y": 0.5},
            {"kind": "swipe", "x1": 0.1, "y1": 0.2, "x2": float("nan"), "y2": 0.8},
            {"kind": "scroll", "amount": 10 ** 1000},
            {"kind": "type", "text": "OTP 123456"},
            {"kind": "type", "text": "x" * 2001},
            {"kind": "click_text", "text": "x" * 121},
            {"kind": "open_app", "appName": "../secret"},
            {"kind": "scroll", "amount": 6},
            {"kind": "scroll", "amount": 0},
            {"kind": "scroll", "amount": 1.5},
        ):
            with self.subTest(action=invalid_android_action):
                with self.assertRaises(ValueError):
                    legacy_pc_action_to_request(
                        "remote_action_0011", invalid_android_action,
                        target="android.accessibility"
                    )

        # These names remain valid for the Windows companion, whose receiver
        # implements a different protocol surface.
        self.assertEqual(
            legacy_pc_action_to_request(
                "remote_action_0007", {"kind": "folder_open", "path": "Documents"}
            )["action"],
            "OPEN",
        )

    def test_async_live_transport_endpoint_awaits_dispatch_and_verification(self):
        async def scenario():
            order = []
            async def dispatch(request):
                order.append("dispatch")
                return True
            async def verify(request):
                order.append("verify")
                return CommandEvidence("windows_accessibility", time.time_ns() // 1_000_000,
                                       "windows.desktop", "new state observed", True)
            response = await self.endpoint.handle_async(
                self.request(), dispatch, verify, user_confirmed=True
            )
            self.assertEqual(response["outcome"], "VERIFIED")
            self.assertEqual(order, ["dispatch", "verify"])
        asyncio.run(scenario())

    def test_async_endpoint_requires_confirmation_for_mutating_actions(self):
        async def scenario():
            for action in ("CLICK", "SWIPE", "KEY_PRESS", "CREATE", "DESKTOP_ACTION"):
                request = self.request() | {"action": action}
                calls = []
                response = await self.endpoint.handle_async(
                    request, lambda req: calls.append("dispatch") or True,
                    lambda req: None, user_confirmed=False
                )
                self.assertEqual(response["outcome"], "REJECTED", action)
                self.assertEqual(calls, [], action)
        asyncio.run(scenario())

    def test_async_endpoint_allows_read_only_open_without_extra_confirmation(self):
        async def scenario():
            request = self.request() | {
                "action": "OPEN", "requiresUserConfirmation": False,
            }
            calls = []
            response = await self.endpoint.handle_async(
                request, lambda req: calls.append("dispatch") or True,
                lambda req: CommandEvidence(
                    "windows_ui_snapshot", time.time_ns() // 1_000_000,
                    "windows.desktop", "requested application became active", True,
                ), user_confirmed=False
            )
            self.assertEqual(response["outcome"], "VERIFIED")
            self.assertEqual(calls, ["dispatch"])
        asyncio.run(scenario())

    def test_sync_endpoint_rejects_evidence_captured_before_dispatch(self):
        stale = CommandEvidence(
            "windows_ui_snapshot", 1,
            "windows.desktop", "target state changed", True,
        )
        response = self.endpoint.handle(
            self.request(),
            lambda req: time.sleep(0.02) or True,
            lambda req: stale,
            user_confirmed=True,
        )
        self.assertEqual(response["outcome"], "EXECUTED_UNVERIFIED")

    def test_async_endpoint_rejects_evidence_captured_before_dispatch(self):
        async def scenario():
            stale = CommandEvidence(
                "windows_ui_snapshot", 1,
                "windows.desktop", "target state changed", True,
            )
            async def dispatch(request):
                await asyncio.sleep(0.02)
                return True
            response = await self.endpoint.handle_async(
                self.request(), dispatch, lambda req: stale, user_confirmed=True,
            )
            self.assertEqual(response["outcome"], "EXECUTED_UNVERIFIED")
        asyncio.run(scenario())

    def test_async_false_dispatch_result_is_uncertain_and_never_replayed(self):
        async def scenario():
            calls = []
            first = await self.endpoint.handle_async(
                self.request(), lambda req: calls.append("dispatch") or asyncio.sleep(0, result=False),
                lambda req: None, user_confirmed=True,
            )
            second = await self.endpoint.handle_async(
                self.request(), lambda req: calls.append("retry") or asyncio.sleep(0, result=True),
                lambda req: None, user_confirmed=True,
            )
            self.assertEqual(first["outcome"], "UNKNOWN")
            self.assertEqual(first["reason"], "dispatch_result_uncertain_do_not_retry")
            self.assertEqual(second["outcome"], "UNKNOWN")
            self.assertEqual(calls, ["dispatch"])
        asyncio.run(scenario())

    def test_async_endpoint_does_not_report_success_on_transport_ack(self):
        async def scenario():
            response = await self.endpoint.handle_async(
                self.request(), lambda request: asyncio.sleep(0, result=True),
                lambda request: asyncio.sleep(0, result=None), user_confirmed=True
            )
            self.assertEqual(response["outcome"], "EXECUTED_UNVERIFIED")
        asyncio.run(scenario())


if __name__ == "__main__":
    unittest.main()
