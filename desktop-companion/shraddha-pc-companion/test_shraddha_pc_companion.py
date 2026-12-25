import unittest
from contextlib import closing, contextmanager
import sqlite3
import tempfile
from pathlib import Path
from unittest.mock import patch
from types import SimpleNamespace
@contextmanager
def _closed_sqlite_connection(path):
    connection = sqlite3.connect(path)
    try:
        with connection:
            yield connection
    finally:
        connection.close()


from shraddha_pc_companion import build_clipboard_payload, decode_clipboard_payload, clear_peer_key, file_transfer_manifest, read_file_chunk, validate_transfer_chunk, sanitize_clipboard_text, parse_voice_device_command, reconnect_delay, normalize_point, is_sensitive_window, active_window_allows_remote_input, validate_action, has_valid_desktop_action_shape, validate_public_https_url, encode_screen_frame, encode_encrypted_screen_frame, decode_encrypted_screen_frame, safe_active_window_region, _validated_window_rect, resolve_unique_text_target, safe_relative_path, resolve_unique_ocr_line, list_safe_files, read_safe_text_file, write_safe_text_file, create_safe_folder, manage_safe_file, redact_ocr_text, search_safe_text_files, validate_missing_transfer_indexes, control_grant_allows, claim_remote_action_id, parse_pairing_qr, build_phone_action, decode_screen_frame, remote_action_approval_summary, build_remote_action_result_payload, merge_remote_action_protocol_response, PcActionJournal, pc_action_journal_outcome, pc_dispatch_result_is_definite_rejection, hash_operator_evidence_file, inspect_pc_startup_health, verify_windows_command_postcondition, resolve_unique_edit_target, resolve_unique_choice_target, CRITICAL_STARTUP_HEALTH_COMPONENTS


class DesktopActionSchemaTests(unittest.TestCase):
    def test_rejects_unknown_fields_before_action_validation(self):
        self.assertTrue(validate_action({"kind": "hardware_status"}))
        self.assertFalse(validate_action({"kind": "hardware_status", "shell": "whoami"}))
        self.assertFalse(has_valid_desktop_action_shape({"kind": ["hardware_status"]}))
        self.assertFalse(validate_action({"kind": "screenshot", "path": "C:/secret.txt"}))
        malformed = {"kind": "browser_choice", "label": "Mode",
                     "control": "dropdown", "choice": "Safe", "script": "arbitrary"}
        self.assertFalse(has_valid_desktop_action_shape(malformed))
        self.assertFalse(validate_action(malformed))

    def test_accepts_exact_optional_desktop_action_fields(self):
        self.assertTrue(has_valid_desktop_action_shape({"kind": "open_app", "appName": "Notepad"}))
        self.assertFalse(has_valid_desktop_action_shape({"kind": "open_app", "name": "Notepad", "appName": "Calculator"}))
        self.assertFalse(has_valid_desktop_action_shape({"kind": "click_text", "label": "Save", "text": "Cancel"}))
        self.assertTrue(validate_action({"kind": "file_search", "path": "", "query": "invoice",
                                         "limit": 10}, file_root="C:/Approved"))
        self.assertTrue(validate_action({"kind": "hardware_status"}))


class PcStartupHealthTests(unittest.TestCase):
    def test_uncertain_pc_action_recovery_is_a_critical_startup_gate(self):
        self.assertIn("pc-action-recovery", CRITICAL_STARTUP_HEALTH_COMPONENTS)
        self.assertIn("pc-action-journal", CRITICAL_STARTUP_HEALTH_COMPONENTS)
        self.assertIn("universal-command-journal", CRITICAL_STARTUP_HEALTH_COMPONENTS)

    def test_healthy_journals_and_approved_root_are_reported(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "approved"
            root.mkdir()
            action_journal = PcActionJournal(Path(temp) / "actions.sqlite3")
            endpoint_path = Path(temp) / "endpoint.sqlite3"
            with _closed_sqlite_connection(endpoint_path) as db:
                db.execute("CREATE TABLE browser_command_receipts (idempotency_key TEXT PRIMARY KEY)")
            endpoint = SimpleNamespace(_client=SimpleNamespace(journal_path=str(endpoint_path)))
            results = inspect_pc_startup_health(action_journal, endpoint, str(root))
            self.assertTrue(next(item for item in results if item["component"] == "pc-action-journal")["healthy"])
            self.assertTrue(next(item for item in results if item["component"] == "universal-command-journal")["healthy"])
            self.assertTrue(next(item for item in results if item["component"] == "approved-file-root")["healthy"])

    def test_corrupt_journal_is_reported_unhealthy_without_repair(self):
        with tempfile.TemporaryDirectory() as temp:
            broken = Path(temp) / "broken.sqlite3"
            broken.write_text("not a sqlite database", encoding="utf-8")
            action_journal = SimpleNamespace(path=str(broken))
            endpoint_path = Path(temp) / "endpoint.sqlite3"
            with _closed_sqlite_connection(endpoint_path) as db:
                db.execute("CREATE TABLE browser_command_receipts (idempotency_key TEXT PRIMARY KEY)")
            endpoint = SimpleNamespace(_client=SimpleNamespace(journal_path=str(endpoint_path)))
            results = inspect_pc_startup_health(action_journal, endpoint, "")
            self.assertFalse(next(item for item in results if item["component"] == "pc-action-journal")["healthy"])
            self.assertTrue(next(item for item in results if item["component"] == "approved-file-root")["healthy"])
            self.assertEqual(broken.read_text(encoding="utf-8"), "not a sqlite database")

class WindowsHostValidationTestCase(unittest.TestCase):
    """Exercise Windows-only validation rules deterministically on any CI host."""
    def setUp(self):
        host = patch("shraddha_pc_companion.platform.system", return_value="Windows")
        host.start()
        self.addCleanup(host.stop)


class WindowsHardwareAndAudioPolicyTests(WindowsHostValidationTestCase):
    def test_windows_only_controls_fail_closed_on_other_platforms(self):
        with patch("shraddha_pc_companion.platform.system", return_value="Linux"):
            self.assertFalse(validate_action({"kind": "system_control", "command": "set_volume", "value": 40}))
            self.assertFalse(validate_action({"kind": "browser_choice", "control": "dropdown", "label": "Country", "choice": "India"}, allow_typing=True))
            self.assertFalse(validate_action({"kind": "open_app", "appName": "notepad"}))
            self.assertTrue(validate_action({"kind": "hardware_status"}))

    def test_hardware_status_and_percentage_volume_are_allowlisted(self):
        self.assertTrue(validate_action({"kind": "hardware_status"}))
        self.assertTrue(validate_action({"kind": "system_control", "command": "set_volume", "value": 40}))
        self.assertFalse(validate_action({"kind": "system_control", "command": "set_volume", "value": 101}))
        self.assertFalse(validate_action({"kind": "system_control", "command": "set_volume", "value": True}))


class WindowsSemanticBrowserFieldResolutionTests(unittest.TestCase):
    def test_unique_descriptive_field_label_resolves(self):
        target = {"name": "Enter your work email", "help_text": "", "automation_id": "work_email",
                  "context": "Contact details", "visible": True, "enabled": True, "is_password": False}
        self.assertIs(resolve_unique_edit_target([target], "email"), target)

    def test_ambiguous_descriptive_labels_are_rejected(self):
        first = {"name": "Work email", "visible": True, "enabled": True}
        second = {"name": "Confirm email", "visible": True, "enabled": True}
        self.assertIsNone(resolve_unique_edit_target([first, second], "email"))

    def test_exact_label_has_priority_over_descriptive_match(self):
        exact = {"name": "Email", "visible": True, "enabled": True}
        descriptive = {"name": "Enter your email address", "visible": True, "enabled": True}
        self.assertIs(resolve_unique_edit_target([descriptive, exact], "email"), exact)

    def test_sensitive_help_text_and_context_are_never_resolved(self):
        sensitive = {
            "name": "Email", "help_text": "verification code field",
            "context": "Account security", "visible": True, "enabled": True,
            "is_password": False
        }
        self.assertIsNone(resolve_unique_edit_target([sensitive], "email"))

    def test_hidden_disabled_and_password_controls_are_never_resolved(self):
        blocked = [
            {"name": "Email", "visible": False, "enabled": True},
            {"name": "Email", "visible": True, "enabled": False},
            {"name": "Email", "visible": True, "enabled": True, "is_password": True},
        ]
        self.assertIsNone(resolve_unique_edit_target(blocked, "email"))


class WindowsBrowserOpenPolicyTests(WindowsHostValidationTestCase):
    def test_browser_open_requires_public_https_and_local_confirmation_summary(self):
        from unittest.mock import patch
        public_dns = [(2, 1, 6, "", ("93.184.216.34", 443))]
        with patch("socket.getaddrinfo", return_value=public_dns):
            self.assertTrue(validate_public_https_url("https://example.com/path"))
            self.assertTrue(validate_action({"kind": "browser_open", "url": "https://example.com/path"}))
        self.assertFalse(validate_public_https_url("http://example.com"))
        self.assertFalse(validate_public_https_url("https://localhost"))
        self.assertFalse(validate_public_https_url("https://127.0.0.1"))
        self.assertFalse(validate_public_https_url("https://user:pass@example.com"))
        with patch("socket.getaddrinfo", return_value=[(2, 1, 6, "", ("192.168.1.10", 443))]):
            self.assertFalse(validate_public_https_url("https://internal.example"))
        summary = remote_action_approval_summary({"kind": "browser_open", "url": "https://example.com"})
        self.assertIn("https://example.com", summary)

    def test_browser_choice_requires_typing_permission_and_exact_safe_schema(self):
        action = {"kind": "browser_choice", "label": "Email updates", "control": "checkbox", "choice": "check"}
        self.assertFalse(validate_action(action, allow_typing=False))
        self.assertTrue(validate_action(action, allow_typing=True))
        self.assertFalse(validate_action({**action, "label": "Verification code"}, allow_typing=True))
        self.assertFalse(validate_action({**action, "choice": "OTP 123456"}, allow_typing=True))
        self.assertFalse(validate_action({**action, "choice": "toggle"}, allow_typing=True))
        self.assertTrue(validate_action({**action, "control": "dropdown", "choice": "Weekly"}, allow_typing=True))
        self.assertTrue(validate_action({**action, "control": "radio", "choice": "select"}, allow_typing=True))
        self.assertFalse(validate_action({**action, "control": "script"}, allow_typing=True))
        self.assertFalse(validate_action({**action, "label": "Email\nupdates"}, allow_typing=True))
        self.assertFalse(validate_action({**action, "choice": "Weekly\u200b"}, allow_typing=True))

    def test_browser_choice_resolver_requires_unique_visible_safe_control(self):
        candidates = [
            {"control": "one", "control_kind": "dropdown", "name": "Country", "help_text": "",
             "automation_id": "country", "context": "Profile", "visible": True, "enabled": True}
        ]
        self.assertEqual(resolve_unique_choice_target(candidates, "Country", "dropdown")["control"], "one")
        self.assertIsNone(resolve_unique_choice_target(candidates, "Country", "checkbox"))
        self.assertIsNone(resolve_unique_choice_target(candidates + candidates, "Country", "dropdown"))
        secret = [{**candidates[0], "help_text": "verification code"}]
        self.assertIsNone(resolve_unique_choice_target(secret, "Country", "dropdown"))
        hidden = [{**candidates[0], "visible": False}]
        self.assertIsNone(resolve_unique_choice_target(hidden, "Country", "dropdown"))

    def test_browser_fill_requires_typing_permission_and_rejects_sensitive_fields(self):
        action = {"kind": "browser_fill", "label": "Project title", "value": "Deployment notes"}
        self.assertFalse(validate_action(action, allow_typing=False))
        self.assertTrue(validate_action(action, allow_typing=True))
        self.assertFalse(validate_action({**action, "label": "Password"}, allow_typing=True))
        self.assertFalse(validate_action({**action, "label": "OTP"}, allow_typing=True))
        self.assertFalse(validate_action({**action, "value": "OTP 123456"}, allow_typing=True))
        summary = remote_action_approval_summary(action)
        self.assertIn("Project title", summary)
        self.assertIn("Deployment notes", summary)


class WindowsTypingPolicyTests(WindowsHostValidationTestCase):
    def test_pc_typing_requires_opt_in_and_rejects_credential_terms(self):
        self.assertTrue(validate_action({"kind": "type", "text": "Hello from Shraddha"}, allow_typing=True))
        self.assertFalse(validate_action({"kind": "type", "text": "Hello from Shraddha"}, allow_typing=False))
        for text in ("Enter OTP 123456", "password is secret", "मेरा पिन 1234 है", "CVV 123"):
            self.assertFalse(validate_action({"kind": "type", "text": text}, allow_typing=True))


class WindowsOcrTargetResolutionTests(unittest.TestCase):
    def _data(self, lines):
        data = {key: [] for key in ("text", "conf", "left", "top", "width", "height", "block_num", "par_num", "line_num")}
        for line_number, words in enumerate(lines, start=1):
            for word_index, word in enumerate(words):
                data["text"].append(word)
                data["conf"].append("92")
                data["left"].append(20 + word_index * 60)
                data["top"].append(line_number * 40)
                data["width"].append(50)
                data["height"].append(20)
                data["block_num"].append(1)
                data["par_num"].append(1)
                data["line_num"].append(line_number)
        return data

    def test_exact_unique_ocr_line_returns_combined_bounds(self):
        bounds = resolve_unique_ocr_line(self._data([["Open", "Settings"], ["Cancel"]]), "Open Settings")
        self.assertEqual(bounds, (20, 40, 130, 60))

    def test_missing_or_duplicate_ocr_lines_fail_closed(self):
        self.assertIsNone(resolve_unique_ocr_line(self._data([["Open"], ["Cancel"]]), "Settings"))
        self.assertIsNone(resolve_unique_ocr_line(self._data([["Open"], ["Open"]]), "Open"))

    def test_ocr_drag_requires_opt_in_distinct_bounded_labels(self):
        action = {"kind": "ocr_drag", "source_label": "File A", "target_label": "Folder B"}
        self.assertFalse(validate_action(action, allow_ocr=False))
        self.assertTrue(validate_action(action, allow_ocr=True))
        self.assertFalse(validate_action({**action, "target_label": "File A"}, allow_ocr=True))
        self.assertFalse(validate_action({**action, "source_label": "x" * 101}, allow_ocr=True))
        self.assertFalse(validate_action({**action, "source_label": "password"}, allow_ocr=True))
        self.assertFalse(validate_action({**action, "target_label": "OTP"}, allow_ocr=True))

    def test_ocr_double_and_right_click_require_opt_in_and_exact_safe_labels(self):
        for kind in ("ocr_double_click", "ocr_right_click"):
            action = {"kind": kind, "label": "Open Settings"}
            self.assertFalse(validate_action(action, allow_ocr=False))
            self.assertTrue(validate_action(action, allow_ocr=True))
            self.assertFalse(validate_action({**action, "label": " "}, allow_ocr=True))
            self.assertFalse(validate_action({**action, "label": "x" * 101}, allow_ocr=True))
            self.assertFalse(validate_action({**action, "label": "OTP"}, allow_ocr=True))

    def test_low_confidence_ocr_words_are_not_click_targets(self):
        data = self._data([["Delete"]])
        data["conf"][0] = "20"
        self.assertIsNone(resolve_unique_ocr_line(data, "Delete"))

    def test_ocr_click_requires_opt_in_and_a_bounded_exact_label(self):
        action = {"kind": "ocr_click", "label": "Open Settings"}
        self.assertFalse(validate_action(action, allow_ocr=False))
        self.assertTrue(validate_action(action, allow_ocr=True))
        self.assertFalse(validate_action({**action, "label": " "}, allow_ocr=True))
        self.assertFalse(validate_action({**action, "label": "x" * 101}, allow_ocr=True))


class WindowsSystemControlValidationTests(WindowsHostValidationTestCase):
    def test_shutdown_restart_and_settings_handoffs_are_allowlisted(self):
        for command in ("shutdown", "restart", "wifi_settings", "bluetooth_settings", "network_settings", "airplane_mode_settings"):
            self.assertTrue(validate_action({"kind": "system_control", "command": command}), command)
        self.assertFalse(validate_action({"kind": "system_control", "command": "run_shell"}))
        self.assertTrue(validate_action({"kind": "system_control", "command": "set_brightness", "value": 65}))
        self.assertFalse(validate_action({"kind": "system_control", "command": "set_brightness", "value": 101}))


class WindowsPostconditionVerificationTests(unittest.TestCase):
    def test_open_app_requires_matching_active_window_evidence(self):
        request = SimpleNamespace(action="OPEN", commandId="open-1",
                                  payload='{"kind":"open_app","appName":"Chrome"}')
        evidence = verify_windows_command_postcondition(
            request, "Documentation - Google Chrome", observed_at_epoch_ms=123456
        )
        self.assertEqual(len(evidence), 1)
        self.assertTrue(evidence[0].valid())
        self.assertTrue(evidence[0].matched)
        self.assertEqual(evidence[0].source, "windows.active_window")
        self.assertEqual(evidence[0].observedAtEpochMs, 123456)

    def test_open_app_does_not_verify_wrong_or_unknown_foreground_window(self):
        request = SimpleNamespace(action="OPEN", commandId="open-2",
                                  payload='{"kind":"open_app","name":"Notepad"}')
        self.assertEqual(verify_windows_command_postcondition(request, "Chrome"), ())
        self.assertEqual(verify_windows_command_postcondition(request, ""), ())

    def test_generic_mutations_never_receive_app_launch_evidence(self):
        request = SimpleNamespace(action="CLICK", commandId="click-1",
                                  payload='{"kind":"click_text","label":"Like"}')
        self.assertEqual(verify_windows_command_postcondition(request, "Instagram"), ())

    def test_malformed_payload_fails_closed(self):
        request = SimpleNamespace(action="OPEN", commandId="open-3", payload="{")
        self.assertEqual(verify_windows_command_postcondition(request, "Notepad"), ())

    def test_click_text_requires_a_new_visible_state_in_the_same_window_and_context(self):
        request = SimpleNamespace(
            action="CLICK", commandId="click-1234567890",
            payload='{"kind":"click_text","text":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel by Alice","expectedMessageText":"","explicitlyAuthorizedByUser":false}'
        )
        before = {"window_title": "Instagram", "window_handle": 10,
                  "labels": ["Reel by Alice", "Like"], "edit_fields": [],
                  "observed_at_epoch_ms": 100}
        after = {"window_title": "Instagram", "window_handle": 10,
                 "labels": ["Reel by Alice", "Unlike"], "edit_fields": [],
                 "observed_at_epoch_ms": 200}
        evidence = verify_windows_command_postcondition(
            request, before_state=before, after_state=after
        )
        self.assertEqual(len(evidence), 1)
        self.assertEqual(evidence[0].source, "windows_accessibility")
        self.assertEqual(evidence[0].postcondition,
                         "EXPECTED_VISIBLE_TEXT_APPEARED_AFTER_CLICK_TEXT")
        self.assertEqual(verify_windows_command_postcondition(
            request, before_state=before,
            after_state={**after, "labels": ["Reel by Alice", "Like"]}
        ), ())
        self.assertEqual(verify_windows_command_postcondition(
            request, before_state=before,
            after_state={**after, "labels": ["Different reel", "Unlike"]}
        ), ())

    def test_send_click_requires_recipient_message_and_cleared_composer(self):
        request = SimpleNamespace(
            action="CLICK", commandId="send-1234567890",
            payload='{"kind":"click_text","text":"Send","expectedVisibleText":"Hello Rahul","requiredContextText":"Rahul","expectedMessageText":"Hello Rahul","explicitlyAuthorizedByUser":true}'
        )
        before = {"window_title": "WhatsApp", "window_handle": 20,
                  "labels": ["Rahul"], "edit_fields": [
                      {"name": "Message", "automation_id": "composer", "value": "Hello Rahul"}
                  ], "observed_at_epoch_ms": 100}
        sent = {"window_title": "WhatsApp", "window_handle": 20,
                "labels": ["Rahul", "Hello Rahul"], "edit_fields": [
                    {"name": "Message", "automation_id": "composer", "value": ""}
                ], "observed_at_epoch_ms": 200}
        self.assertEqual(len(verify_windows_command_postcondition(
            request, before_state=before, after_state=sent
        )), 1)
        still_composing = {**sent, "edit_fields": [
            {"name": "Message", "automation_id": "composer", "value": "Hello Rahul"}
        ]}
        self.assertEqual(verify_windows_command_postcondition(
            request, before_state=before, after_state=still_composing
        ), ())

    def test_post_comment_requires_new_success_state_and_exact_noneditable_body(self):
        request = SimpleNamespace(
            action="CLICK", commandId="post-1234567890",
            payload='{"kind":"click_text","text":"Post","expectedVisibleText":"Comment posted","requiredContextText":"Target post: sunset","expectedMessageText":"Great work","explicitlyAuthorizedByUser":true}'
        )
        before = {"window_title": "Instagram", "window_handle": 25,
                  "labels": ["Target post: sunset"], "edit_fields": [
                      {"name": "Comment field", "automation_id": "comment", "value": "Great work"}
                  ], "observed_at_epoch_ms": 100}
        posted = {"window_title": "Instagram", "window_handle": 25,
                  "labels": ["Target post: sunset", "Comment posted", "Great work"],
                  "edit_fields": [
                      {"name": "Comment field", "automation_id": "comment", "value": ""}
                  ], "observed_at_epoch_ms": 200}
        self.assertEqual(len(verify_windows_command_postcondition(
            request, before_state=before, after_state=posted
        )), 1)
        toast_only = {**posted, "labels": ["Target post: sunset", "Comment posted"]}
        self.assertEqual(verify_windows_command_postcondition(
            request, before_state=before, after_state=toast_only
        ), ())

    def test_type_requires_exact_non_sensitive_field_readback(self):
        request = SimpleNamespace(
            action="TYPE", commandId="type-1234567890",
            payload='{"kind":"type","target":"Search","text":"weather"}'
        )
        before = {"window_title": "Chrome", "window_handle": 30,
                  "labels": ["Search"], "edit_fields": [
                      {"name": "Search", "automation_id": "search-box",
                       "control_type": "Edit", "value": ""}
                  ], "observed_at_epoch_ms": 100}
        after = {"window_title": "Chrome", "window_handle": 30,
                 "labels": ["Search"], "edit_fields": [
                     {"name": "Search", "automation_id": "search-box",
                      "control_type": "Edit", "value": "weather"}
                 ], "observed_at_epoch_ms": 200}
        evidence = verify_windows_command_postcondition(
            request, before_state=before, after_state=after
        )
        self.assertEqual(len(evidence), 1)
        self.assertEqual(evidence[0].postcondition,
                         "EXACT_TEXT_PRESENT_IN_PLANNED_EDIT_FIELD")
        self.assertEqual(verify_windows_command_postcondition(
            request, before_state=before,
            after_state={**after, "edit_fields": [
                {"name": "Search", "automation_id": "search-box",
                 "control_type": "Edit", "value": "weather forecast"}
            ]}
        ), ())

    def test_scroll_back_and_home_need_new_visible_postconditions(self):
        scroll = SimpleNamespace(
            action="SCROLL", commandId="scroll-1234567890",
            payload='{"kind":"scroll","amount":-3,"expectedVisibleText":"Next results"}'
        )
        before = {"window_title": "Chrome", "window_handle": 40,
                  "labels": ["Older results"], "edit_fields": [],
                  "observed_at_epoch_ms": 100}
        after = {"window_title": "Chrome", "window_handle": 40,
                 "labels": ["Older results", "Next results"], "edit_fields": [],
                 "observed_at_epoch_ms": 200}
        self.assertEqual(len(verify_windows_command_postcondition(
            scroll, before_state=before, after_state=after
        )), 1)
        back = SimpleNamespace(
            action="BACK", commandId="back-1234567890",
            payload='{"kind":"back","expectedVisibleText":"Previous page"}'
        )
        back_after = {**after, "labels": ["Previous page"]}
        self.assertEqual(len(verify_windows_command_postcondition(
            back, before_state=before, after_state=back_after
        )), 1)
        home = SimpleNamespace(
            action="HOME", commandId="home-1234567890",
            payload='{"kind":"home","expectedVisibleText":"Desktop"}'
        )
        desktop = {"window_title": "Program Manager", "window_handle": 41,
                   "labels": ["Desktop"], "edit_fields": [],
                   "observed_at_epoch_ms": 200}
        self.assertEqual(len(verify_windows_command_postcondition(
            home, before_state=before, after_state=desktop
        )), 1)


class RemoteInputWindowSafetyTests(WindowsHostValidationTestCase):
    def test_remote_pointer_and_keyboard_input_fails_closed_for_unknown_or_sensitive_windows(self):
        self.assertFalse(active_window_allows_remote_input(""))
        self.assertFalse(active_window_allows_remote_input("Bank - secure payment"))
        self.assertFalse(active_window_allows_remote_input("Enter OTP"))
        self.assertFalse(active_window_allows_remote_input("Password Manager"))
        self.assertFalse(active_window_allows_remote_input("बैंक भुगतान • यूपीआई"))
        self.assertFalse(active_window_allows_remote_input("पासवर्ड दर्ज करें"))
        self.assertFalse(active_window_allows_remote_input("ओटीपी सत्यापन"))
        self.assertFalse(active_window_allows_remote_input("बँक पेमेंट"))
        self.assertTrue(active_window_allows_remote_input("Notepad"))
        self.assertTrue(active_window_allows_remote_input("Chrome - documentation"))

    def test_remote_open_app_accepts_android_app_name_and_legacy_name(self):
        allowed = {"notepad", "calculator", "paint", "file explorer", "explorer", "task manager", "settings", "edge", "chrome", "powershell", "terminal"}
        for name in allowed:
            with self.subTest(name=name):
                self.assertTrue(validate_action({"kind": "open_app", "appName": name}))
                self.assertTrue(validate_action({"kind": "open_app", "name": name}))
        self.assertFalse(validate_action({"kind": "open_app", "appName": "unknown executable"}))

    def test_remote_action_approval_summary_shows_details_and_redacts_secrets(self):
        typed = remote_action_approval_summary({
            "kind": "type", "target": "Search field", "text": "Enter OTP: 123456"
        })
        self.assertIn("Action: type", typed)
        self.assertIn("Target field: Search field", typed)
        self.assertNotIn("123456", typed)
        self.assertIn("संवेदनशील OCR", typed)

        click = remote_action_approval_summary({
            "kind": "click_text", "text": "Send", "requiredContextText": "Rahul",
            "expectedMessageText": "Hello Rahul"
        })
        self.assertIn("Visible control label: Send", click)
        self.assertIn("context: Rahul", click)
        self.assertIn("message: Hello Rahul", click)

        write = remote_action_approval_summary({
            "kind": "file_write", "path": "notes.txt", "content": "UPI PIN 4321", "overwrite": True
        })
        self.assertIn("notes.txt", write)
        self.assertIn("overwrite=True", write)
        self.assertNotIn("4321", write)

        shutdown = remote_action_approval_summary({"kind": "system_control", "command": "shutdown"})
        self.assertIn("Shut down this Windows PC", shutdown)
        self.assertIn("local confirmation required", shutdown)
        wifi = remote_action_approval_summary({"kind": "system_control", "command": "wifi_settings"})
        self.assertIn("Wi-Fi settings", wifi)
        close_window = remote_action_approval_summary({"kind": "key_press", "chord": "alt+f4"})
        self.assertIn("Close the active window", close_window)
        self.assertIn("local confirmation required", close_window)
        folder = remote_action_approval_summary({"kind": "folder_create", "path": "Projects/Notes"})
        self.assertIn("Projects/Notes", folder)
        managed = remote_action_approval_summary({"kind": "file_manage", "operation": "move", "path": "a.txt", "destination": "Archive/a.txt"})
        self.assertIn("Archive/a.txt", managed)
        ocr_click = remote_action_approval_summary({"kind": "ocr_click", "label": "Open Settings"})
        self.assertIn("Open Settings", ocr_click)
        opened = remote_action_approval_summary({"kind": "folder_open", "path": "Projects"})
        self.assertIn("File Explorer", opened)
        file_open = remote_action_approval_summary({"kind": "file_open", "path": "Reports/summary.pdf"})
        self.assertIn("Reports/summary.pdf", file_open)
        copied = remote_action_approval_summary({"kind": "file_manage", "operation": "copy", "path": "a.txt", "destination": "Backup/a.txt"})
        self.assertIn("copy", copied.lower())
        self.assertIn("Backup/a.txt", copied)

    def test_remote_action_protocol_merge_never_confuses_dispatch_with_verification(self):
        from pc_companion.universal_command_protocol import CommandResponse, CommandEvidence
        base = build_remote_action_result_payload("tap", "Mouse click completed.")
        unverified = CommandResponse(
            "action_123456", "EXECUTED_UNVERIFIED", "postcondition_not_verified", ()
        ).to_wire()
        merged = merge_remote_action_protocol_response(
            base, unverified, "action_123456", "tap"
        )
        self.assertFalse(merged["ok"])
        self.assertEqual(merged["outcome"], "EXECUTED_UNVERIFIED")
        self.assertEqual(merged["action_kind"], "tap")

        evidence = CommandEvidence(
            "windows_accessibility", 1000, "windows.desktop", "target visible", True
        )
        verified = CommandResponse(
            "action_123456", "VERIFIED", "postcondition_matched", (evidence,)
        ).to_wire()
        merged_verified = merge_remote_action_protocol_response(
            base, verified, "action_123456", "tap"
        )
        self.assertTrue(merged_verified["ok"])
        self.assertEqual(merged_verified["outcome"], "VERIFIED")

        unsubstantiated = CommandResponse(
            "action_123456", "VERIFIED", "missing evidence", ()
        ).to_wire()
        downgraded = merge_remote_action_protocol_response(
            base, unsubstantiated, "action_123456", "tap"
        )
        self.assertFalse(downgraded["ok"])
        self.assertEqual(downgraded["outcome"], "EXECUTED_UNVERIFIED")

        with self.assertRaisesRegex(ValueError, "command_id_mismatch"):
            merge_remote_action_protocol_response(
                base, {**unverified, "commandId": "action_other"},
                "action_123456", "tap"
            )
        with self.assertRaisesRegex(ValueError, "command_id_mismatch"):
            merge_remote_action_protocol_response(
                base, {**unverified, "outcome": "INVALID"},
                "action_123456", "tap"
            )

    def test_clear_peer_key_wipes_mutable_derived_key_and_peer_state(self):
        from shraddha_pc_companion import clear_peer_key
        key = bytearray(b"k" * 32)
        peer_keys = {"peer": {"key": key, "fingerprint": "ABCD", "send_sequence": 7}}
        self.assertTrue(clear_peer_key(peer_keys, "peer"))
        self.assertEqual(key, bytearray(32))
        self.assertNotIn("peer", peer_keys)
        self.assertFalse(clear_peer_key(peer_keys, "peer"))

    def test_remote_action_result_payload_matches_android_authenticated_contract(self):
        success = build_remote_action_result_payload("tap", "Mouse click completed.")
        self.assertTrue(success["ok"])
        self.assertEqual(success["outcome"], "ACCEPTED")
        self.assertNotEqual(success["outcome"], "VERIFIED")
        self.assertEqual(success["action_kind"], "tap")
        self.assertEqual(success["result"], "Mouse click completed.")

        blocked = build_remote_action_result_payload("type", "blocked_unknown_or_sensitive_window")
        self.assertFalse(blocked["ok"])
        self.assertEqual(blocked["outcome"], "REJECTED")
        self.assertEqual(blocked["action_kind"], "type")
        failed_launch = build_remote_action_result_payload("open_app", "app_launch_failed:OSError")
        self.assertFalse(failed_launch["ok"])
        denied_typing = build_remote_action_result_payload("type", "typing_rejected_by_pc_user")
        self.assertFalse(denied_typing["ok"])


class DeviceE2ECryptoTests(unittest.TestCase):
    E2E_SESSION_ID = "session_123456789012"
    ANDROID_DEVICE_ID = "a" * 24
    WINDOWS_DEVICE_ID = "b" * 24

    def test_shared_v1_remote_command_roundtrips_through_e2e_decrypt(self):
        import base64, json
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from shraddha_pc_companion import decrypt_e2e_message, e2e_associated_data
        from pc_companion.universal_command_endpoint import legacy_pc_action_to_request

        key = b"q" * 32
        action_id = "0123456789abcdef0123456789abcdef"
        request = legacy_pc_action_to_request(
            action_id, {"kind": "click_text", "text": "Open"}, target="windows.desktop"
        )
        nonce = b"r" * 12
        aad = e2e_associated_data(self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID, "remote_action", action_id)
        ciphertext = AESGCM(key).encrypt(nonce, json.dumps(request, separators=(",", ":")).encode(), aad)
        envelope = {
            "fromDeviceId": self.ANDROID_DEVICE_ID, "messageKind": "remote_action",
            "actionId": action_id, "actionKind": "click_text",
            "nonce": base64.b64encode(nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(ciphertext).decode().rstrip("="),
        }
        decoded = decrypt_e2e_message(
            envelope, {self.ANDROID_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
            self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID
        )
        self.assertEqual(decoded["action"], {"kind": "click_text", "text": "Open"})
        self.assertEqual(decoded["universalCommandRequest"], request)


    def test_shared_v1_remote_action_rejects_protocol_payload_semantic_mismatch(self):
        import base64, json
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from shraddha_pc_companion import decrypt_e2e_message, e2e_associated_data
        from pc_companion.universal_command_endpoint import legacy_pc_action_to_request

        key = b"m" * 32
        action_id = "0123456789abcdef0123456789abcdef"
        request = legacy_pc_action_to_request(
            action_id, {"kind": "swipe", "x1": 0.5, "y1": 0.8, "x2": 0.5, "y2": 0.2},
            target="windows.desktop"
        )
        request["action"] = "CLICK"
        nonce = b"n" * 12
        aad = e2e_associated_data(self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID, "remote_action", action_id)
        ciphertext = AESGCM(key).encrypt(nonce, json.dumps(request).encode(), aad)
        envelope = {
            "fromDeviceId": self.ANDROID_DEVICE_ID, "messageKind": "remote_action",
            "actionId": action_id, "actionKind": "swipe",
            "nonce": base64.b64encode(nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(ciphertext).decode().rstrip("="),
        }
        with self.assertRaises(ValueError):
            decrypt_e2e_message(
                envelope, {self.ANDROID_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
                self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID
            )

    def test_legacy_remote_action_payload_without_shared_protocol_is_rejected(self):
        import base64, json
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from shraddha_pc_companion import decrypt_e2e_message, e2e_associated_data

        key = b"u" * 32
        action_id = "legacy_action_123456"
        nonce = b"v" * 12
        aad = e2e_associated_data(self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID, "remote_action", action_id)
        ciphertext = AESGCM(key).encrypt(nonce, json.dumps({"kind": "back"}).encode(), aad)
        envelope = {
            "fromDeviceId": self.ANDROID_DEVICE_ID, "messageKind": "remote_action",
            "actionId": action_id, "actionKind": "back",
            "nonce": base64.b64encode(nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(ciphertext).decode().rstrip("="),
        }
        with self.assertRaises(ValueError):
            decrypt_e2e_message(
                envelope, {self.ANDROID_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
                self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID
            )

    def test_shared_v1_remote_result_is_validated_after_e2e_decrypt(self):
        import base64, json
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from shraddha_pc_companion import decrypt_e2e_message, e2e_associated_data
        from pc_companion.universal_command_protocol import CommandResponse

        key = b"s" * 32
        action_id = "0123456789abcdef0123456789abcdef"
        response = CommandResponse(
            action_id, "EXECUTED_UNVERIFIED", "postcondition_not_verified", ()
        ).to_wire()
        payload = {"ok": False, "result": "UI action dispatched", "action_kind": "click_text", **response}
        nonce = b"t" * 12
        aad = e2e_associated_data(self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID, self.ANDROID_DEVICE_ID, "remote_action_result", action_id)
        ciphertext = AESGCM(key).encrypt(nonce, json.dumps(payload, separators=(",", ":")).encode(), aad)
        envelope = {
            "fromDeviceId": self.WINDOWS_DEVICE_ID, "messageKind": "remote_action_result",
            "actionId": action_id, "actionKind": "click_text",
            "nonce": base64.b64encode(nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(ciphertext).decode().rstrip("="),
        }
        decoded = decrypt_e2e_message(
            envelope, {self.WINDOWS_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
            self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID
        )
        self.assertEqual(decoded["universalCommandResponse"]["outcome"], "EXECUTED_UNVERIFIED")

        inconsistent_payload = {**payload, "ok": True}
        bad_nonce = b"u" * 12
        bad_ciphertext = AESGCM(key).encrypt(
            bad_nonce, json.dumps(inconsistent_payload, separators=(",", ":")).encode(), aad
        )
        bad_envelope = {
            **envelope,
            "nonce": base64.b64encode(bad_nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(bad_ciphertext).decode().rstrip("="),
        }
        with self.assertRaisesRegex(ValueError, "success contract mismatch"):
            decrypt_e2e_message(
                bad_envelope,
                {self.WINDOWS_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
                self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID
            )

        extra_field_payload = {**payload, "unexpected": True}
        extra_nonce = b"w" * 12
        extra_ciphertext = AESGCM(key).encrypt(
            extra_nonce, json.dumps(extra_field_payload, separators=(",", ":")).encode(), aad
        )
        extra_envelope = {
            **envelope,
            "nonce": base64.b64encode(extra_nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(extra_ciphertext).decode().rstrip("="),
        }
        with self.assertRaisesRegex(ValueError, "fields are invalid"):
            decrypt_e2e_message(
                extra_envelope,
                {self.WINDOWS_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
                self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID
            )

        false_verified_payload = {
            **payload, "outcome": "VERIFIED", "ok": False, "evidence": []
        }
        false_verified_nonce = b"x" * 12
        false_verified_ciphertext = AESGCM(key).encrypt(
            false_verified_nonce,
            json.dumps(false_verified_payload, separators=(",", ":")).encode(), aad
        )
        false_verified_envelope = {
            **envelope,
            "nonce": base64.b64encode(false_verified_nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(false_verified_ciphertext).decode().rstrip("="),
        }
        with self.assertRaisesRegex(ValueError, "success contract mismatch"):
            decrypt_e2e_message(
                false_verified_envelope,
                {self.WINDOWS_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
                self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID
            )

        malformed_payload = {**payload, "outcome": "INVALID"}
        malformed_nonce = b"v" * 12
        malformed_ciphertext = AESGCM(key).encrypt(
            malformed_nonce, json.dumps(malformed_payload, separators=(",", ":")).encode(), aad
        )
        malformed_envelope = {
            **envelope,
            "nonce": base64.b64encode(malformed_nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(malformed_ciphertext).decode().rstrip("="),
        }
        with self.assertRaisesRegex(ValueError, "correlation or success contract mismatch"):
            decrypt_e2e_message(
                malformed_envelope,
                {self.WINDOWS_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
                self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID
            )

    def test_live_relay_transport_matches_android_kdf_and_aad(self):
        import base64, json
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from shraddha_pc_companion import create_e2e_identity, derive_e2e_peer_key, e2e_associated_data, decrypt_e2e_message
        from pc_companion.universal_command_endpoint import legacy_pc_action_to_request
        android_private, android_public = create_e2e_identity()
        windows_private, windows_public = create_e2e_identity()
        android_key, android_fp = derive_e2e_peer_key(android_private, windows_public, self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID)
        windows_key, windows_fp = derive_e2e_peer_key(windows_private, android_public, self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID, self.ANDROID_DEVICE_ID)
        self.assertEqual(android_key, windows_key)
        self.assertEqual(android_fp, windows_fp)
        self.assertRegex(android_fp, r"^(?:[A-F0-9]{4}-){7}[A-F0-9]{4}$")
        action_id = "action1234567890"
        shared_request = legacy_pc_action_to_request(
            action_id, {"kind": "back"}, target="windows.desktop"
        )
        aad = e2e_associated_data(self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID, "remote_action", action_id)
        nonce = bytes([1]) * 12
        encrypted = AESGCM(android_key).encrypt(
            nonce, json.dumps(shared_request, separators=(",", ":")).encode(), aad
        )
        self.assertEqual(json.loads(AESGCM(windows_key).decrypt(nonce, encrypted, aad)), shared_request)
        envelope = {"fromDeviceId": self.ANDROID_DEVICE_ID, "messageKind": "remote_action", "actionId": "action1234567890",
                    "actionKind": "back", "nonce": base64.b64encode(nonce).decode("ascii").rstrip("="),
                    "ciphertext": base64.b64encode(encrypted).decode("ascii").rstrip("=")}
        decoded = decrypt_e2e_message(envelope, {self.ANDROID_DEVICE_ID: {"key": windows_key, "local_confirmed": True, "remote_confirmed": True}},
                                     self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID)
        self.assertEqual(decoded["action"]["kind"], "back")
        clipboard_aad = e2e_associated_data(self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID, "clipboard_payload", "request123456789")
        clipboard_bytes = b'{"payload":"YWJj","sizeBytes":3,"sha256":"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad","contentType":"clipboard_text"}'
        clipboard_cipher = AESGCM(android_key).encrypt(nonce, clipboard_bytes, clipboard_aad)
        clipboard_message = {"fromDeviceId": self.ANDROID_DEVICE_ID, "messageKind": "clipboard_payload",
                             "requestId": "request123456789", "nonce": base64.b64encode(nonce).decode("ascii").rstrip("="),
                             "ciphertext": base64.b64encode(clipboard_cipher).decode("ascii").rstrip("=")}
        clipboard_decoded = decrypt_e2e_message(clipboard_message,
            {self.ANDROID_DEVICE_ID: {"key": windows_key, "local_confirmed": True, "remote_confirmed": True}},
            self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID)
        self.assertEqual(clipboard_decoded["type"], "data_share_payload")
        self.assertEqual(clipboard_decoded["category"], "clipboard")
        with self.assertRaises(Exception):
            AESGCM(windows_key).decrypt(nonce, encrypted, aad + b"tampered")

    def test_task_handoff_and_response_use_request_id_bound_e2e_encryption(self):
        import base64, json
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from shraddha_pc_companion import decrypt_e2e_message, e2e_associated_data

        key = b"k" * 32
        task_id = "taskhandoff1234567890"
        payload = {"task": {"id": task_id, "title": "Review report", "description": "Check the report"},
                   "expiresAt": 1_900_000_000_000}
        nonce = bytes([9]) * 12
        aad = e2e_associated_data(self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID, "task_handoff", task_id)
        ciphertext = AESGCM(key).encrypt(nonce, json.dumps(payload, separators=(",", ":")).encode(), aad)
        envelope = {"fromDeviceId": self.ANDROID_DEVICE_ID, "messageKind": "task_handoff", "requestId": task_id,
                    "nonce": base64.b64encode(nonce).decode().rstrip("="),
                    "ciphertext": base64.b64encode(ciphertext).decode().rstrip("=")}
        peer = {self.ANDROID_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}}
        decoded = decrypt_e2e_message(envelope, peer, self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID)
        self.assertEqual(decoded["type"], "task_handoff")
        self.assertEqual(decoded["task"]["id"], task_id)
        self.assertEqual(decoded["expiresAt"], payload["expiresAt"])

        response_payload = {"accepted": True, "note": "Reviewed"}
        response_aad = e2e_associated_data(self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID, self.ANDROID_DEVICE_ID, "task_handoff_response", task_id)
        response_nonce = bytes([10]) * 12
        response_cipher = AESGCM(key).encrypt(response_nonce, json.dumps(response_payload, separators=(",", ":")).encode(), response_aad)
        response_envelope = {"fromDeviceId": self.WINDOWS_DEVICE_ID, "messageKind": "task_handoff_response",
                             "requestId": task_id, "nonce": base64.b64encode(response_nonce).decode().rstrip("="),
                             "ciphertext": base64.b64encode(response_cipher).decode().rstrip("=")}
        response = decrypt_e2e_message(response_envelope,
            {self.WINDOWS_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
            self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID)
        self.assertEqual(response["type"], "task_handoff_response")
        self.assertTrue(response["accepted"])

    def test_peer_ephemeral_key_is_discarded_on_disconnect_or_revocation(self):
        from shraddha_pc_companion import clear_peer_key
        mutable_key = bytearray(b"k" * 32)
        peers = {"peer-1": {"key": mutable_key, "local_confirmed": True, "remote_confirmed": True}}
        self.assertTrue(clear_peer_key(peers, "peer-1"))
        self.assertEqual(mutable_key, bytearray(32))
        self.assertNotIn("peer-1", peers)
        self.assertFalse(clear_peer_key(peers, "peer-1"))

    def test_e2e_peer_keys_are_bound_to_the_relay_session(self):
        from shraddha_pc_companion import create_e2e_identity, derive_e2e_peer_key
        alice_private, alice_public = create_e2e_identity()
        bob_private, bob_public = create_e2e_identity()
        alice_key, alice_fingerprint = derive_e2e_peer_key(
            alice_private, bob_public, "session_one_123456", "c" * 24, "d" * 24
        )
        bob_key, bob_fingerprint = derive_e2e_peer_key(
            bob_private, alice_public, "session_one_123456", "d" * 24, "c" * 24
        )
        other_session_key, other_fingerprint = derive_e2e_peer_key(
            alice_private, bob_public, "session_two_123456", "c" * 24, "d" * 24
        )
        self.assertEqual(alice_key, bob_key)
        self.assertEqual(alice_fingerprint, bob_fingerprint)
        self.assertNotEqual(alice_key, other_session_key)
        self.assertNotEqual(alice_fingerprint, other_fingerprint)

    def test_encrypted_small_file_share_binds_one_time_request_and_category(self):
        import base64, json
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from shraddha_pc_companion import create_e2e_identity, derive_e2e_peer_key, e2e_associated_data, decrypt_e2e_message
        android_private, android_public = create_e2e_identity()
        windows_private, windows_public = create_e2e_identity()
        android_key, _ = derive_e2e_peer_key(android_private, windows_public, self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID)
        windows_key, _ = derive_e2e_peer_key(windows_private, android_public, self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID, self.ANDROID_DEVICE_ID)
        request_id = "shareRequest123456"
        category = "media"
        payload = {"fileName": "photo.jpg", "mimeType": "image/jpeg", "contentType": "file",
                   "sizeBytes": 4, "sha256": "a" * 64, "payload": "/////w=="}
        aad = e2e_associated_data(self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID, "data_share_payload", request_id + "|" + category)
        nonce = bytes([7]) * 12
        encrypted = AESGCM(android_key).encrypt(nonce, json.dumps(payload, separators=(",", ":")).encode(), aad)
        message = {"fromDeviceId": self.ANDROID_DEVICE_ID, "messageKind": "data_share_payload", "requestId": request_id,
                   "category": category, "nonce": base64.b64encode(nonce).decode().rstrip("="),
                   "ciphertext": base64.b64encode(encrypted).decode().rstrip("=")}
        decoded = decrypt_e2e_message(message, {self.ANDROID_DEVICE_ID: {"key": windows_key, "local_confirmed": True, "remote_confirmed": True}},
                                     self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID)
        self.assertEqual(decoded["type"], "data_share_payload")
        self.assertEqual(decoded["category"], "media")
        self.assertEqual(decoded["requestId"], request_id)
        self.assertEqual(decoded["fileName"], "photo.jpg")
        tampered = dict(message, category="documents")
        with self.assertRaises(Exception):
            decrypt_e2e_message(tampered, {self.ANDROID_DEVICE_ID: {"key": windows_key, "local_confirmed": True, "remote_confirmed": True}},
                                self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID)

    def test_canonical_session_peer_and_correlation_binding_rejects_injection(self):
        from shraddha_pc_companion import create_e2e_identity, derive_e2e_peer_key, e2e_associated_data
        private, public = create_e2e_identity()
        valid_peer = create_e2e_identity()[1]
        for session, local_id, peer_id in (
            ("short", self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID),
            ("session_123456789012|other", self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID),
            (self.E2E_SESSION_ID, "A" * 24, self.WINDOWS_DEVICE_ID),
            (self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.ANDROID_DEVICE_ID),
        ):
            with self.subTest(session=session, local_id=local_id, peer_id=peer_id), self.assertRaises(ValueError):
                derive_e2e_peer_key(private, valid_peer, session, local_id, peer_id)

        valid_presence_aad = e2e_associated_data(
            self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID,
            "presence_activity", ""
        )
        self.assertTrue(valid_presence_aad)
        self.assertTrue(e2e_associated_data(
            self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID,
            "file_transfer_chunk", "t" * 64 + ":1000000"
        ))
        self.assertTrue(e2e_associated_data(
            self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID,
            "data_share_payload", "r" * 64 + "|device_status"
        ))
        with self.assertRaises(ValueError):
            e2e_associated_data(
                self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID,
                "remote_action", "action123456|injected"
            )
        with self.assertRaises(ValueError):
            e2e_associated_data(
                self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID,
                "data_share_payload", "request123456|unknown_category"
            )

    def test_encrypted_presence_heartbeat_accepts_empty_correlation_and_validates_timestamp(self):
        import base64, json, time
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        from shraddha_pc_companion import decrypt_e2e_message, e2e_associated_data
        key = b"p" * 32
        observed_at = int(time.time() * 1000)
        aad = e2e_associated_data(
            self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID,
            "presence_activity", ""
        )
        nonce = b"z" * 12
        ciphertext = AESGCM(key).encrypt(nonce, json.dumps({"observedAt": observed_at}).encode(), aad)
        message = {
            "fromDeviceId": self.ANDROID_DEVICE_ID,
            "messageKind": "presence_activity",
            "nonce": base64.b64encode(nonce).decode().rstrip("="),
            "ciphertext": base64.b64encode(ciphertext).decode().rstrip("="),
        }
        decoded = decrypt_e2e_message(
            message,
            {self.ANDROID_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
            self.E2E_SESSION_ID,
            self.WINDOWS_DEVICE_ID,
        )
        self.assertEqual(decoded["type"], "presence_activity")
        self.assertEqual(decoded["observedAt"], observed_at)

        tampered = dict(message)
        invalid_cipher = AESGCM(key).encrypt(
            nonce, json.dumps({"observedAt": True}).encode(), aad
        )
        tampered["ciphertext"] = base64.b64encode(invalid_cipher).decode().rstrip("=")
        with self.assertRaises(ValueError):
            decrypt_e2e_message(
                tampered,
                {self.ANDROID_DEVICE_ID: {"key": key, "local_confirmed": True, "remote_confirmed": True}},
                self.E2E_SESSION_ID,
                self.WINDOWS_DEVICE_ID,
            )

    def test_e2e_rejects_oversized_encoded_ciphertext_before_base64_decode(self):
        from shraddha_pc_companion import decrypt_e2e_message
        action_id = "0123456789abcdef0123456789abcdef"
        message = {
            "fromDeviceId": self.ANDROID_DEVICE_ID,
            "messageKind": "remote_action",
            "actionId": action_id,
            "nonce": "A" * 16,
            "ciphertext": "A" * 3_333_357,
        }
        peers = {
            self.ANDROID_DEVICE_ID: {
                "key": b"k" * 32,
                "local_confirmed": True,
                "remote_confirmed": True,
            }
        }
        with self.assertRaises(ValueError):
            decrypt_e2e_message(message, peers, self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID)

    def test_encrypted_visual_frame_uses_canonical_binding_and_replay_protection(self):
        from shraddha_pc_companion import encode_encrypted_screen_frame, decode_encrypted_screen_frame
        jpeg = b"\xff\xd8test-frame\xff\xd9"
        key = b"v" * 32
        sender_peers = {
            self.WINDOWS_DEVICE_ID: {
                "key": key, "local_confirmed": True, "remote_confirmed": True
            }
        }
        receiver_peers = {
            self.ANDROID_DEVICE_ID: {
                "key": key, "local_confirmed": True, "remote_confirmed": True
            }
        }
        packet = encode_encrypted_screen_frame(
            jpeg, self.WINDOWS_DEVICE_ID, sender_peers, self.E2E_SESSION_ID,
            self.ANDROID_DEVICE_ID, 1, frame_type=1
        )
        seen = {}
        source, frame_type, decoded = decode_encrypted_screen_frame(
            packet, receiver_peers, self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID, seen
        )
        self.assertEqual((source, frame_type, decoded), (self.ANDROID_DEVICE_ID, 1, jpeg))
        with self.assertRaises(ValueError):
            decode_encrypted_screen_frame(
                packet, receiver_peers, self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID, seen
            )
        with self.assertRaises(ValueError):
            encode_encrypted_screen_frame(
                jpeg, self.WINDOWS_DEVICE_ID, sender_peers, "short",
                self.ANDROID_DEVICE_ID, 2, frame_type=1
            )
        oversized_packet = (
            bytes([24]) + self.ANDROID_DEVICE_ID.encode("ascii") + bytes([0x81]) +
            bytes(8 + 12 + 2_500_017)
        )
        with self.assertRaises(ValueError):
            decode_encrypted_screen_frame(
                oversized_packet, receiver_peers, self.E2E_SESSION_ID,
                self.WINDOWS_DEVICE_ID, {}
            )

    def test_p256_key_agreement_and_aes_gcm_roundtrip(self):
        from e2e_crypto import DeviceE2ECrypto
        alice = DeviceE2ECrypto()
        bob = DeviceE2ECrypto()
        alice_key, alice_fingerprint = alice.derive_peer_key(bob.public_key_base64, self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID)
        bob_key, bob_fingerprint = bob.derive_peer_key(alice.public_key_base64, self.E2E_SESSION_ID, self.WINDOWS_DEVICE_ID, self.ANDROID_DEVICE_ID)
        self.assertEqual(alice_key, bob_key)
        self.assertEqual(alice_fingerprint, bob_fingerprint)
        sealed = DeviceE2ECrypto.encrypt(alice_key, b"approved remote command", b"android-device|windows-device|remote_action")
        opened = DeviceE2ECrypto.decrypt(bob_key, sealed["nonce"], sealed["ciphertext"], b"android-device|windows-device|remote_action")
        self.assertEqual(opened, b"approved remote command")
        with self.assertRaises(Exception):
            DeviceE2ECrypto.decrypt(bob_key, sealed["nonce"], sealed["ciphertext"], b"wrong-associated-data")

    def test_e2e_rejects_invalid_peer_and_payload_bounds(self):
        from e2e_crypto import DeviceE2ECrypto
        alice = DeviceE2ECrypto()
        peer = DeviceE2ECrypto()
        with self.assertRaises(ValueError):
            alice.derive_peer_key("%%%invalid%%%", self.E2E_SESSION_ID, self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID)
        with self.assertRaises(ValueError):
            alice.derive_peer_key(peer.public_key_base64, "short", self.ANDROID_DEVICE_ID, self.WINDOWS_DEVICE_ID)
        with self.assertRaises(ValueError):
            alice.derive_peer_key(peer.public_key_base64, self.E2E_SESSION_ID, "A" * 24, self.WINDOWS_DEVICE_ID)
        with self.assertRaises(ValueError):
            DeviceE2ECrypto.encrypt(b"x" * 31, b"hello", b"aad")
        key = b"x" * 32
        with self.assertRaises(ValueError):
            DeviceE2ECrypto.encrypt(key, b"hello", b"a" * 1_025)
        sealed = DeviceE2ECrypto.encrypt(key, b"hello", b"aad")
        with self.assertRaises(ValueError):
            DeviceE2ECrypto.decrypt(key, sealed["nonce"] + "=", sealed["ciphertext"], b"aad")
        with self.assertRaises(ValueError):
            DeviceE2ECrypto.decrypt(key, sealed["nonce"], "A" * 3_333_357, b"aad")


class PcCompanionPolicyTests(WindowsHostValidationTestCase):
    def test_clipboard_payload_roundtrip_and_integrity(self):
        payload = build_clipboard_payload('Namaste Shraddha')
        message = dict(payload, sizeBytes=payload['sizeBytes'], sha256=payload['sha256'])
        self.assertEqual(decode_clipboard_payload(message), 'Namaste Shraddha')
        message['sha256'] = '0' * 64
        with self.assertRaises(ValueError): decode_clipboard_payload(message)

    def test_file_transfer_manifest_and_chunk_bounds(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'sample.bin'
            path.write_bytes(b'x' * 50000)
            manifest = file_transfer_manifest(str(path))
            self.assertEqual(manifest['size'], 50000)
            self.assertEqual(manifest['chunks'], 2)
            self.assertEqual(len(read_file_chunk(str(path), 0)), 48 * 1024)
            with self.assertRaises(ValueError): read_file_chunk(str(path), 2)

    def test_resume_manifest_requires_unique_bounded_indexes(self):
        self.assertEqual(validate_missing_transfer_indexes([0, 2, 4], 5), [0, 2, 4])
        self.assertEqual(validate_missing_transfer_indexes([], 5), [])
        for indexes, total in [([0, 0], 5), ([-1], 5), ([5], 5), ([True], 5), (list(range(2201)), 2201)]:
            with self.assertRaises(ValueError):
                validate_missing_transfer_indexes(indexes, total)

    def test_folder_create_stays_inside_approved_root_and_rejects_existing_or_traversal(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root:
            created = create_safe_folder(root, "Projects")
            self.assertEqual(created, {"status": "folder_created", "path": "Projects"})
            self.assertTrue((Path(root) / "Projects").is_dir())
            with self.assertRaises(FileExistsError):
                create_safe_folder(root, "Projects")
            with self.assertRaises(ValueError):
                create_safe_folder(root, "../outside")
            with self.assertRaises(ValueError):
                create_safe_folder(root, "bad\nfolder")

    def test_file_manage_rename_move_and_delete_are_confined_and_non_recursive(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root:
            (Path(root) / "a").mkdir()
            (Path(root) / "b").mkdir()
            (Path(root) / "a" / "one.txt").write_text("hello", encoding="utf-8")
            renamed = manage_safe_file(root, "rename", "a/one.txt", "a/two.txt")
            self.assertEqual(renamed["status"], "renamed")
            self.assertTrue((Path(root) / "a" / "two.txt").is_file())
            moved = manage_safe_file(root, "move", "a/two.txt", "b/two.txt")
            self.assertEqual(moved["status"], "moved")
            self.assertTrue((Path(root) / "b" / "two.txt").is_file())
            copied = manage_safe_file(root, "copy", "b/two.txt", "a/copy.txt")
            self.assertEqual(copied["status"], "copied")
            self.assertEqual((Path(root) / "a" / "copy.txt").read_text(encoding="utf-8"), "hello")
            self.assertTrue((Path(root) / "b" / "two.txt").is_file())
            with self.assertRaises(FileExistsError):
                manage_safe_file(root, "copy", "b/two.txt", "a/copy.txt")
            self.assertEqual((Path(root) / "a" / "copy.txt").read_text(encoding="utf-8"), "hello")
            with self.assertRaises(ValueError):
                manage_safe_file(root, "copy", "b", "a/b-copy")
            deleted_copy = manage_safe_file(root, "delete", "a/copy.txt")
            self.assertEqual(deleted_copy["status"], "deleted")
            deleted = manage_safe_file(root, "delete", "b/two.txt")
            self.assertEqual(deleted["status"], "deleted")
            (Path(root) / "b" / "not-empty.txt").write_text("keep", encoding="utf-8")
            with self.assertRaises(OSError):
                manage_safe_file(root, "delete", "b")
            self.assertTrue((Path(root) / "b" / "not-empty.txt").exists())
            with self.assertRaises(ValueError):
                manage_safe_file(root, "delete", "../outside.txt")

    def test_file_manage_action_requires_safe_parameters_and_approved_root(self):
        action = {"kind": "file_manage", "operation": "rename", "path": "old.txt", "destination": "new.txt"}
        self.assertFalse(validate_action(action))
        self.assertTrue(validate_action(action, file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "operation": "execute"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "destination": "../outside"}, file_root="C:/Approved"))
        self.assertTrue(validate_action({"kind": "file_manage", "operation": "delete", "path": "old.txt"}, file_root="C:/Approved"))
        copy_action = {"kind": "file_manage", "operation": "copy", "path": "old.txt", "destination": "Backup/old.txt"}
        self.assertFalse(validate_action(copy_action))
        self.assertTrue(validate_action(copy_action, file_root="C:/Approved"))
        self.assertFalse(validate_action({**copy_action, "destination": "../outside/old.txt"}, file_root="C:/Approved"))

    def test_file_open_requires_approved_root_and_bounded_relative_path(self):
        action = {"kind": "file_open", "path": "Reports/summary.pdf"}
        self.assertFalse(validate_action(action))
        self.assertTrue(validate_action(action, file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "path": "../outside.txt"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "path": "x" * 501}, file_root="C:/Approved"))

    def test_folder_actions_require_approved_root_and_bounded_relative_path(self):
        self.assertFalse(validate_action({"kind": "folder_create", "path": "Docs"}))
        self.assertTrue(validate_action({"kind": "folder_create", "path": "Docs"}, file_root="C:/Approved"))
        self.assertTrue(validate_action({"kind": "folder_open", "path": "Docs"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "folder_open", "path": "../outside"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "folder_create", "path": "x" * 501}, file_root="C:/Approved"))

    def test_file_write_is_atomic_requires_overwrite_and_keeps_backup(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root:
            folder = Path(root) / "project"
            folder.mkdir()
            created = write_safe_text_file(root, "project/notes.md", "first version")
            self.assertEqual(created["status"], "file_written")
            self.assertEqual((folder / "notes.md").read_text(encoding="utf-8"), "first version")
            with self.assertRaises(FileExistsError):
                write_safe_text_file(root, "project/notes.md", "replacement", overwrite=False)
            updated = write_safe_text_file(root, "project/notes.md", "replacement", overwrite=True)
            self.assertEqual((folder / "notes.md").read_text(encoding="utf-8"), "replacement")
            backup = Path(root) / updated["backup"]
            self.assertTrue(backup.is_file())
            self.assertEqual(backup.read_text(encoding="utf-8"), "first version")

    def test_file_write_rejects_unsafe_paths_and_file_types(self):
        import tempfile
        with tempfile.TemporaryDirectory() as root:
            with self.assertRaises(ValueError):
                write_safe_text_file(root, "../outside.py", "bad")
            with self.assertRaises(ValueError):
                write_safe_text_file(root, "payload.exe", "not executable")
            with self.assertRaises(ValueError):
                write_safe_text_file(root, "large.txt", "x" * 256_001)

    def test_file_write_action_requires_root_bounded_content_and_boolean_overwrite(self):
        action = {"kind": "file_write", "path": "notes.md", "content": "hello", "overwrite": False}
        self.assertFalse(validate_action(action, file_root=""))
        self.assertTrue(validate_action(action, file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "overwrite": "yes"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "content": "x" * 256_001}, file_root="C:/Approved"))

    def test_clipboard_sensitive_text_is_blocked(self):
        self.assertEqual(sanitize_clipboard_text('hello'), 'hello')
        with self.assertRaises(ValueError): sanitize_clipboard_text('OTP: 123456')
        with self.assertRaises(ValueError): sanitize_clipboard_text('बैंक खाता 123456')
        with self.assertRaises(ValueError): sanitize_clipboard_text('बँक पेमेंट विवरण')

    def test_voice_command_parser_is_allowlisted(self):
        self.assertEqual(parse_voice_device_command('go back'), {'kind': 'back'})
        self.assertEqual(parse_voice_device_command('ऐप खोलो settings'), {'kind': 'open_app', 'appName': 'settings'})
        with self.assertRaises(ValueError): parse_voice_device_command('send all passwords')

    def test_remote_action_ids_are_single_use_per_peer_and_bounded(self):
        seen = {}
        action_id = "action_1234567890"
        self.assertTrue(claim_remote_action_id(seen, "android-device-1", action_id))
        self.assertFalse(claim_remote_action_id(seen, "android-device-1", action_id))
        self.assertTrue(claim_remote_action_id(seen, "android-device-2", action_id))
        self.assertFalse(claim_remote_action_id(seen, "android-device-1", "bad"))
        self.assertFalse(claim_remote_action_id(seen, "", "action_1234567890"))
        for index in range(20):
            self.assertTrue(claim_remote_action_id(seen, "peer", f"action_{index:08d}", limit=8))
        self.assertLessEqual(len(seen), 8)

    def test_ocr_language_selection_uses_available_english_and_hindi_packs(self):
        from shraddha_pc_companion import select_ocr_languages
        self.assertEqual(select_ocr_languages(["eng", "hin"]), (["eng", "hin"], []))
        self.assertEqual(select_ocr_languages(["eng"]), (["eng"], ["hin"]))
        self.assertEqual(select_ocr_languages(["hin"]), (["hin"], ["eng"]))
        self.assertEqual(select_ocr_languages(["osd"]), ([], ["eng", "hin"]))
        self.assertEqual(select_ocr_languages(["ENG", "hin", "fra"]), (["eng", "hin"], []))

    def test_reconnect_backoff_is_bounded(self):
        self.assertEqual(reconnect_delay(0), 1.0)
        self.assertEqual(reconnect_delay(6), 60.0)
        self.assertEqual(reconnect_delay(99), 60.0)


    def test_plaintext_android_screen_frames_are_rejected(self):
        packet = bytes([6]) + b"phone1" + bytes([1, 255, 216]) + b"jpeg"
        with self.assertRaises(ValueError):
            decode_screen_frame(packet)
        with self.assertRaises(ValueError):
            decode_screen_frame(b"\\x00")


    def test_windows_can_build_bounded_actions_for_an_approved_android_phone(self):
        from types import SimpleNamespace
        args = SimpleNamespace(control_phone="android-1", phone_action="tap", phone_x=0.4, phone_y=0.6)
        self.assertEqual(build_phone_action(args), {"kind": "tap", "x": 0.4, "y": 0.6})
        args.phone_action = "type"
        args.phone_text = "hello"
        self.assertEqual(build_phone_action(args), {"kind": "type", "text": "hello"})
        args.phone_action = "open_app"
        args.phone_app = "Settings"
        self.assertEqual(build_phone_action(args), {"kind": "open_app", "appName": "Settings"})
        args.phone_action = "tap"
        args.phone_x = 1.5
        with self.assertRaises(ValueError):
            build_phone_action(args)


    def test_pairing_qr_parser_validates_scheme_relay_and_code(self):
        relay, code = parse_pairing_qr("shraddha://pair?relay=https%3A%2F%2Frelay.example&code=123456")
        self.assertEqual(relay, "https://relay.example")
        self.assertEqual(code, "123456")
        for payload in (
            "https://evil.example/?relay=https%3A%2F%2Frelay.example&code=123456",
            "shraddha://pair?relay=http%3A%2F%2Frelay.example&code=123456",
            "shraddha://pair?relay=https%3A%2F%2Frelay.example&code=abc123",
        ):
            with self.assertRaises(ValueError):
                parse_pairing_qr(payload)

    def test_normalize_point_clamps_coordinates(self):
        self.assertEqual(normalize_point(-1), 0.0)
        self.assertEqual(normalize_point(2), 1.0)
        self.assertEqual(normalize_point("0.5"), 0.5)

    def test_sensitive_windows_are_detected(self):
        self.assertTrue(is_sensitive_window("Online Banking - Login"))
        self.assertTrue(is_sensitive_window("Enter OTP"))
        self.assertFalse(is_sensitive_window("Notepad"))

    def test_type_is_disabled_by_default(self):
        self.assertFalse(validate_action({"kind": "type", "text": "hello"}))
        self.assertTrue(validate_action({"kind": "type", "text": "hello"}, allow_typing=True))

    def test_remote_keyboard_shortcuts_are_allowlisted_and_paste_requires_typing_consent(self):
        for chord in ("enter", "escape", "tab", "up", "ctrl+a", "ctrl+c", "ctrl+f", "alt+tab", "alt+f4", "win+d"):
            self.assertTrue(validate_action({"kind": "key_press", "chord": chord}))
        self.assertFalse(validate_action({"kind": "key_press", "chord": "ctrl+v"}))
        self.assertTrue(validate_action({"kind": "key_press", "chord": "ctrl+v"}, allow_typing=True))
        for chord in ("ctrl+alt+delete", "win+r", "powershell", "ctrl+shift+esc", "", "x" * 50):
            self.assertFalse(validate_action({"kind": "key_press", "chord": chord}))

    def test_scroll_amount_is_bounded_and_directional(self):
        self.assertTrue(validate_action({"kind": "scroll", "amount": 4}))
        self.assertTrue(validate_action({"kind": "scroll", "amount": -6}))
        self.assertFalse(validate_action({"kind": "scroll", "amount": 0}))
        self.assertFalse(validate_action({"kind": "scroll", "amount": 11}))
        self.assertFalse(validate_action({"kind": "scroll", "amount": True}))

    def test_active_window_capture_fails_closed(self):
        safe = SimpleNamespace(title="Notepad", isMinimized=False, left=20, top=30, width=800, height=600)
        # This assertion covers platform-independent geometry validation. The
        # separate Win32 monitor-boundary check requires a real HWND.
        self.assertEqual(_validated_window_rect(safe), {"left": 20, "top": 30, "width": 800, "height": 600})
        sensitive = SimpleNamespace(title="Bank Login", isMinimized=False, left=20, top=30, width=800, height=600)
        self.assertIsNone(safe_active_window_region(sensitive))
        minimized = SimpleNamespace(title="Notepad", isMinimized=True, left=20, top=30, width=800, height=600)
        self.assertIsNone(safe_active_window_region(minimized))
        self.assertIsNone(safe_active_window_region(None))

    def test_click_text_requires_bounded_exact_label(self):
        self.assertTrue(validate_action({"kind": "click_text", "label": "Save"}))
        self.assertTrue(validate_action({"kind": "click_text", "text": "Save"}))
        self.assertFalse(validate_action({"kind": "click_text", "label": " Save"}))
        self.assertFalse(validate_action({"kind": "click_text", "label": ""}))
        self.assertFalse(validate_action({"kind": "click_text", "label": "x" * 121}))

    def test_text_target_requires_one_visible_allowed_exact_match(self):
        button = {"name": "Save", "control_type": "Button", "visible": True}
        self.assertEqual(resolve_unique_text_target([button], "Save"), button)
        self.assertIsNone(resolve_unique_text_target([button, button], "Save"))
        self.assertIsNone(resolve_unique_text_target([{**button, "visible": False}], "Save"))
        self.assertIsNone(resolve_unique_text_target([{**button, "control_type": "Text"}], "Save"))
        self.assertIsNone(resolve_unique_text_target([button], "Save now"))

    def test_context_scoped_click_requires_button_inside_exact_named_container(self):
        button = {
            "name": "Like", "control_type": "Button", "visible": True,
            "context": "Reel by Alice • Instagram feed"
        }
        self.assertEqual(resolve_unique_text_target([button], "Like", "Reel by Alice"), button)
        self.assertIsNone(resolve_unique_text_target([button], "Like", "Reel by Bob"))
        self.assertIsNone(resolve_unique_text_target([
            button, {**button, "context": "Reel by Bob • Instagram feed"}
        ], "Like", "Reel by Alice"))

    def test_invalid_coordinates_and_unknown_actions_are_rejected(self):
        self.assertFalse(validate_action({"kind": "tap", "x": 5, "y": 0.5}))
        self.assertFalse(validate_action({"kind": "unknown"}))
        self.assertTrue(validate_action({"kind": "tap", "x": 0.5, "y": 0.5}))


    def test_file_access_rejects_path_traversal(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root, tempfile.TemporaryDirectory() as outside:
            outside_file = Path(outside) / "secret.txt"
            outside_file.write_text("private", encoding="utf-8")
            with self.assertRaises(ValueError):
                safe_relative_path(root, str(outside_file))

    def test_file_listing_and_text_preview_are_bounded(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root:
            Path(root, "notes.txt").write_text("hello", encoding="utf-8")
            Path(root, "private.exe").write_bytes(b"binary")
            self.assertEqual(list_safe_files(root)[0]["name"], "notes.txt")
            self.assertEqual(read_safe_text_file(root, "notes.txt"), "hello")
            with self.assertRaises(ValueError):
                read_safe_text_file(root, "private.exe")
            with self.assertRaises(ValueError):
                read_safe_text_file(root, "../outside.txt")

    def test_ocr_and_file_actions_require_explicit_local_flags(self):
        self.assertFalse(validate_action({"kind": "ocr"}))
        self.assertTrue(validate_action({"kind": "ocr"}, allow_ocr=True))
        self.assertFalse(validate_action({"kind": "file_list"}))
        self.assertTrue(validate_action({"kind": "file_list"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_read", "path": ""}, file_root="C:/Approved"))


    def test_offline_chat_requires_a_loaded_local_model_and_bounded_prompt(self):
        self.assertFalse(validate_action({"kind": "offline_chat", "prompt": "Hello"}))
        self.assertTrue(validate_action({"kind": "offline_chat", "prompt": "Hello"}, offline_model=object()))
        self.assertFalse(validate_action({"kind": "offline_chat", "prompt": ""}, offline_model=object()))
        self.assertFalse(validate_action({"kind": "offline_chat", "prompt": "x" * 4001}, offline_model=object()))

    def test_code_assistant_can_load_only_an_approved_project_file(self):
        action = {"kind": "code_assistant", "prompt": "Review this file", "path": "src/main.py"}
        self.assertFalse(validate_action(action, offline_model=object(), file_root=""))
        self.assertTrue(validate_action(action, offline_model=object(), file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "path": "x" * 501}, offline_model=object(), file_root="C:/Approved"))

    def test_ocr_redacts_credentials_adjacent_values_and_long_numbers(self):
        raw = chr(10).join(["Account number", "123456789012", "Public heading", "OTP: 123456", "654321", "Visible note"])
        safe = redact_ocr_text(raw)
        self.assertNotIn("123456789012", safe)
        self.assertNotIn("OTP: 123456", safe)
        self.assertNotIn("654321", safe)
        self.assertIn("Public heading", safe)
        self.assertIn("Visible note", safe)

    def test_ocr_redacts_hindi_and_marathi_payment_labels_and_adjacent_values(self):
        raw = chr(10).join(["बैंक खाता", "987654321012", "बँक पेमेंट", "123456", "सामान्य नोट"])
        safe = redact_ocr_text(raw)
        self.assertNotIn("बैंक खाता", safe)
        self.assertNotIn("987654321012", safe)
        self.assertNotIn("बँक पेमेंट", safe)
        self.assertNotIn("123456", safe)
        self.assertIn("सामान्य नोट", safe)

    def test_ocr_output_is_bounded_and_non_string_safe(self):
        self.assertEqual(redact_ocr_text(None), "")
        self.assertLessEqual(len(redact_ocr_text("hello " * 10000)), 12000)

    def test_file_search_is_confined_to_approved_folder_and_bounded(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root, tempfile.TemporaryDirectory() as outside:
            Path(root, "notes.txt").write_text("hello from Shraddha", encoding="utf-8")
            Path(root, "binary.exe").write_text("Shraddha", encoding="utf-8")
            Path(outside, "secret.txt").write_text("Shraddha secret", encoding="utf-8")
            matches = search_safe_text_files(root, ".", "shraddha")
            self.assertEqual(len(matches), 1)
            self.assertEqual(matches[0]["path"], "notes.txt")
            self.assertEqual(search_safe_text_files(root, ".", "missing"), [])
            with self.assertRaises(ValueError):
                search_safe_text_files(root, "../" + Path(outside).name, "secret")

    def test_file_search_action_validation(self):
        self.assertTrue(validate_action({"kind": "file_search", "query": "invoice"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_search", "query": ""}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_search", "query": "x" * 121}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_search", "query": "x", "limit": 51}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_search", "path": "x" * 501, "query": "x"}, file_root="C:/Approved"))

    def test_pc_control_grant_is_bound_to_one_approved_device_and_expiry(self):
        self.assertTrue(control_grant_allows(True, 200.0, 100.0, "device_A", "device_A"))
        self.assertFalse(control_grant_allows(True, 200.0, 100.0, "device_A", "device_B"))
        self.assertFalse(control_grant_allows(True, 100.0, 100.0, "device_A", "device_A"))
        self.assertFalse(control_grant_allows(False, 200.0, 100.0, "device_A", "device_A"))
        self.assertFalse(control_grant_allows(True, 200.0, 100.0, "", "device_A"))
        self.assertFalse(control_grant_allows(True, 200.0, 100.0, "device_A", ""))


    def test_pc_app_launcher_is_allowlisted(self):
        self.assertTrue(validate_action({"kind": "open_app", "name": "Notepad"}))
        self.assertTrue(validate_action({"kind": "open_app", "name": "settings"}))
        self.assertFalse(validate_action({"kind": "open_app", "name": "cmd /c del C:\\\\*"}))
        self.assertFalse(validate_action({"kind": "open_app", "name": ""}))

    def test_media_and_system_controls_are_allowlisted_and_bounded(self):
        for command in ("play_pause", "next", "previous", "volume_up", "volume_down", "mute"):
            self.assertTrue(validate_action({"kind": "media_control", "command": command}))
        self.assertFalse(validate_action({"kind": "media_control", "command": "run_shell"}))
        self.assertTrue(validate_action({"kind": "system_control", "command": "lock"}))
        self.assertTrue(validate_action({"kind": "system_control", "command": "set_brightness", "value": 55}))
        self.assertFalse(validate_action({"kind": "system_control", "command": "set_brightness", "value": 101}))
        for command in ("shutdown", "restart", "wifi_settings", "bluetooth_settings", "network_settings", "airplane_mode_settings"):
            self.assertTrue(validate_action({"kind": "system_control", "command": command}))
        self.assertFalse(validate_action({"kind": "system_control", "command": "run_shell"}))

    def test_screenshot_and_clipboard_transform_actions_are_bounded(self):
        self.assertTrue(validate_action({"kind": "screenshot"}))
        for operation in ("trim", "uppercase", "lowercase", "collapse_whitespace", "remove_blank_lines"):
            self.assertTrue(validate_action({"kind": "clipboard_transform", "operation": operation}))
        self.assertFalse(validate_action({"kind": "clipboard_transform", "operation": "upload_history"}))

    def test_web_search_and_code_assistant_require_bounded_inputs(self):
        self.assertTrue(validate_action({"kind": "web_search", "query": "Windows shortcuts"}))
        self.assertFalse(validate_action({"kind": "web_search", "query": "x"}))
        self.assertFalse(validate_action({"kind": "web_search", "query": "x" * 161}))
        self.assertFalse(validate_action({"kind": "code_assistant", "prompt": "debug"}))
        self.assertTrue(validate_action({"kind": "code_assistant", "prompt": "debug this function"}, offline_model=object()))
        self.assertFalse(validate_action({"kind": "code_assistant", "prompt": " "}, offline_model=object()))


class PcWorkspacePrivacyTests(unittest.TestCase):
    def test_sensitive_named_paths_are_blocked(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "Documents").mkdir()
            with self.assertRaisesRegex(ValueError, "sensitive-named paths"):
                safe_relative_path(str(root), "Documents/passwords.txt")
            with self.assertRaisesRegex(ValueError, "sensitive-named paths"):
                safe_relative_path(str(root), "Documents/bank/notes.txt")

    def test_listing_hides_sensitive_names_and_read_redacts_sensitive_lines(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "ordinary.txt").write_text(
                "Meeting notes\nPassword: sample-secret-value\nNext steps\n",
                encoding="utf-8"
            )
            (root / "api_token.txt").write_text("token", encoding="utf-8")
            items = list_safe_files(str(root))
            self.assertEqual([item["name"] for item in items], ["ordinary.txt"])
            content = read_safe_text_file(str(root), "ordinary.txt")
            self.assertNotIn("sample-secret-value", content)
            self.assertIn("संवेदनशील जानकारी छिपाई गई", content)

    def test_remote_write_rejects_sensitive_paths_and_credential_content(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            with self.assertRaisesRegex(ValueError, "Sensitive-named"):
                write_safe_text_file(str(root), "passwords.txt", "ordinary text")
            with self.assertRaisesRegex(ValueError, "Sensitive-named"):
                write_safe_text_file(str(root), "notes.txt", "API key: abc123")


class PcWorkspaceRecursiveSearchPrivacyTests(unittest.TestCase):
    def test_recursive_search_skips_sensitive_named_subfolders(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            secret_dir = root / "password-vault"
            secret_dir.mkdir()
            (secret_dir / "notes.txt").write_text("private meeting phrase", encoding="utf-8")
            (root / "public.txt").write_text("public meeting notes", encoding="utf-8")
            matches = search_safe_text_files(str(root), ".", "meeting")
            self.assertEqual([item["path"] for item in matches], ["public.txt"])



class PcActionJournalTests(unittest.TestCase):
    def test_pc_dispatch_classifier_distinguishes_explicit_rejection_from_uncertainty(self):
        definite_rejections = [
            "window_close_rejected_by_pc_user",
            "browser_choice_rejected_by_pc_user",
            "file_write_rejected_by_pc_user",
            "blocked_ui_changed_or_ambiguous",
        ]
        uncertain_after_possible_effect = [
            "typing_unverified_value_readback_mismatch",
            "browser_choice_unverified_dropdown_selection",
            "action_error:RuntimeError",
            "offline_inference_failed:TimeoutError",
            "browser_open_failed:OSError",
        ]
        for result in definite_rejections:
            with self.subTest(result=result):
                self.assertTrue(pc_dispatch_result_is_definite_rejection(result))
        for result in uncertain_after_possible_effect:
            with self.subTest(result=result):
                self.assertFalse(pc_dispatch_result_is_definite_rejection(result))

    def test_protocol_outcome_mapping_never_clears_unverified_actions(self):
        cases = [
            ("VERIFIED", True, "verified"),
            ("VERIFIED", False, "not_verified"),
            ("REJECTED", False, "rejected"),
            ("UNKNOWN", False, "unknown"),
            ("EXECUTED_UNVERIFIED", False, "accepted_unverified"),
            ("ACCEPTED", True, "not_verified"),
            ("unexpected", True, "not_verified"),
        ]
        for protocol_outcome, result_ok, expected in cases:
            with self.subTest(protocol_outcome=protocol_outcome, result_ok=result_ok):
                self.assertEqual(
                    pc_action_journal_outcome(protocol_outcome, result_ok), expected
                )

    def test_unverified_outcomes_remain_uncertain_and_block_startup_recovery(self):
        with tempfile.TemporaryDirectory() as folder:
            journal = PcActionJournal(Path(folder) / "actions.sqlite3")
            self.assertTrue(journal.claim("android-device-1", "action_1234567890", "click_text"))
            self.assertTrue(journal.finish("android-device-1", "action_1234567890", "unknown"))
            record = journal.get("android-device-1", "action_1234567890")
            self.assertEqual(record["state"], "uncertain")
            self.assertEqual(journal.uncertain_count(), 1)
            self.assertFalse(journal.claim("android-device-1", "action_1234567890", "click_text"))

    def test_only_definitive_verified_or_rejected_outcomes_clear_running_state(self):
        with tempfile.TemporaryDirectory() as folder:
            journal = PcActionJournal(Path(folder) / "actions.sqlite3")
            self.assertTrue(journal.claim("android-device-1", "action_verified_123", "click_text"))
            self.assertTrue(journal.finish("android-device-1", "action_verified_123", "verified"))
            self.assertEqual(journal.get("android-device-1", "action_verified_123")["state"], "finished")
            self.assertTrue(journal.claim("android-device-1", "action_reject_1234", "click_text"))
            self.assertTrue(journal.finish("android-device-1", "action_reject_1234", "rejected"))
            self.assertEqual(journal.get("android-device-1", "action_reject_1234")["state"], "finished")

    def test_uncertain_actions_can_be_listed_without_changing_state(self):
        with tempfile.TemporaryDirectory() as folder:
            journal = PcActionJournal(Path(folder) / "actions.sqlite3")
            self.assertTrue(journal.claim("android-device-1", "action_1234567890", "click_text"))
            restarted = PcActionJournal(Path(folder) / "actions.sqlite3")
            pending = restarted.list_uncertain()
            self.assertEqual(len(pending), 1)
            self.assertEqual(pending[0]["action_id"], "action_1234567890")
            self.assertEqual(restarted.get("android-device-1", "action_1234567890")["state"], "uncertain")

    def test_operator_evidence_hash_requires_bounded_regular_non_symlink_file(self):
        import tempfile
        import hashlib
        from pathlib import Path
        with tempfile.TemporaryDirectory() as folder:
            evidence = Path(folder) / "observation.txt"
            evidence.write_bytes(b"operator inspected target window")
            self.assertEqual(hash_operator_evidence_file(str(evidence)),
                             hashlib.sha256(b"operator inspected target window").hexdigest())
            self.assertRaises(ValueError, hash_operator_evidence_file, "")
            link = Path(folder) / "evidence-link.txt"
            try:
                link.symlink_to(evidence)
            except (OSError, NotImplementedError):
                self.skipTest("symlinks unavailable on this host")
            self.assertRaises(ValueError, hash_operator_evidence_file, str(link))
            if not link.is_symlink():
                self.skipTest("symlink creation unavailable on this host")
            nested = Path(folder) / "linked-parent"
            nested.symlink_to(folder, target_is_directory=True)
            self.assertRaises(ValueError, hash_operator_evidence_file, str(nested / "observation.txt"))
            empty = Path(folder) / "empty.txt"
            empty.write_bytes(b"")
            self.assertRaises(ValueError, hash_operator_evidence_file, str(empty))
            oversized = Path(folder) / "large.bin"
            oversized.write_bytes(b"x" * (5 * 1024 * 1024 + 1))
            self.assertRaises(ValueError, hash_operator_evidence_file, str(oversized))


    def test_action_id_claim_survives_process_restart_and_completed_action_cannot_replay(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "pc-actions.sqlite3"
            first_process = PcActionJournal(path)
            self.assertTrue(first_process.claim("android-device-1", "action_1234567890", "click_text"))
            self.assertEqual(
                first_process.get("android-device-1", "action_1234567890")["state"],
                "running"
            )

            restarted_process = PcActionJournal(path)
            self.assertEqual(
                restarted_process.get("android-device-1", "action_1234567890")["state"],
                "uncertain"
            )
            self.assertFalse(restarted_process.claim("android-device-1", "action_1234567890", "click_text"))
            self.assertFalse(restarted_process.finish(
                "android-device-1", "action_1234567890", "verified_click"
            ))
            evidence = __import__("hashlib").sha256(b"fresh desktop observation").hexdigest()
            self.assertTrue(restarted_process.reconcile(
                "android-device-1", "action_1234567890", "observed_completed", evidence
            ))
            self.assertFalse(restarted_process.claim("android-device-1", "action_1234567890", "click_text"))
            self.assertEqual(
                restarted_process.get("android-device-1", "action_1234567890")["outcome_code"],
                "observed_completed"
            )
            self.assertFalse(restarted_process.reconcile(
                "android-device-1", "action_1234567890", "observed_completed", evidence
            ))

    def test_legacy_action_journal_is_migrated_and_running_action_becomes_uncertain(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "legacy-actions.sqlite3"
            with _closed_sqlite_connection(path) as db:
                db.execute("""
                    CREATE TABLE pc_actions (
                        sender_id TEXT NOT NULL, action_id TEXT NOT NULL,
                        action_kind TEXT NOT NULL, state TEXT NOT NULL,
                        outcome_code TEXT NOT NULL DEFAULT '',
                        created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
                        PRIMARY KEY(sender_id, action_id)
                    )
                """)
                db.execute(
                    "INSERT INTO pc_actions(sender_id,action_id,action_kind,state,created_at,updated_at) "
                    "VALUES(?,?,?,?,?,?)",
                    ("android-device-1", "action_1234567890", "click_text", "running", 1, 1)
                )
            journal = PcActionJournal(path)
            self.assertEqual(
                journal.get("android-device-1", "action_1234567890")["state"],
                "uncertain"
            )
            with _closed_sqlite_connection(path) as db:
                columns = {row[1] for row in db.execute("PRAGMA table_info(pc_actions)")}
            self.assertIn("evidence_sha256", columns)

    def test_startup_health_reports_interrupted_actions_as_recovery_required(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "pc-actions.sqlite3"
            first = PcActionJournal(path)
            self.assertTrue(first.claim("android-device-1", "action_1234567890", "click_text"))
            restarted = PcActionJournal(path)
            endpoint_path = Path(folder) / "endpoint.sqlite3"
            with _closed_sqlite_connection(endpoint_path) as db:
                db.execute("CREATE TABLE browser_command_receipts (idempotency_key TEXT PRIMARY KEY)")
            endpoint = SimpleNamespace(_client=SimpleNamespace(journal_path=str(endpoint_path)))
            results = inspect_pc_startup_health(restarted, endpoint, "")
            recovery = next(item for item in results if item["component"] == "pc-action-recovery")
            self.assertFalse(recovery["healthy"])
            self.assertIn("1 interrupted action", recovery["detail"])
            self.assertTrue(next(item for item in results if item["component"] == "pc-action-journal")["healthy"])

    def test_reconciliation_requires_fresh_evidence(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "pc-actions.sqlite3"
            first = PcActionJournal(path)
            self.assertTrue(first.claim("android-device-1", "action_1234567890", "click_text"))
            restarted = PcActionJournal(path)
            self.assertFalse(restarted.reconcile(
                "android-device-1", "action_1234567890", "observed_completed", ""
            ))
            self.assertFalse(restarted.reconcile(
                "android-device-1", "action_1234567890", "completed", "0" * 64
            ))

    def test_action_id_is_scoped_to_sender_and_invalid_ids_are_rejected(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as folder:
            journal = PcActionJournal(Path(folder) / "pc-actions.sqlite3")
            self.assertTrue(journal.claim("android-device-1", "action_1234567890", "open_app"))
            self.assertTrue(journal.claim("android-device-2", "action_1234567890", "open_app"))
            self.assertFalse(journal.claim("android-device-1", "bad-id", "open_app"))
            self.assertFalse(journal.claim("android-device-1", "action_1234567891", ""))
            self.assertFalse(journal.finish("android-device-1", "missing_action_123456", "done"))
            self.assertFalse(journal.finish("android-device-1", "action_1234567890", "x" * 161))


class PcCompanionPolicyTests(WindowsHostValidationTestCase):
    def test_clipboard_payload_roundtrip_and_integrity(self):
        payload = build_clipboard_payload('Namaste Shraddha')
        message = dict(payload, sizeBytes=payload['sizeBytes'], sha256=payload['sha256'])
        self.assertEqual(decode_clipboard_payload(message), 'Namaste Shraddha')
        message['sha256'] = '0' * 64
        with self.assertRaises(ValueError): decode_clipboard_payload(message)

    def test_file_transfer_manifest_and_chunk_bounds(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'sample.bin'
            path.write_bytes(b'x' * 50000)
            manifest = file_transfer_manifest(str(path))
            self.assertEqual(manifest['size'], 50000)
            self.assertEqual(manifest['chunks'], 2)
            self.assertEqual(len(read_file_chunk(str(path), 0)), 48 * 1024)
            with self.assertRaises(ValueError): read_file_chunk(str(path), 2)

    def test_resume_manifest_requires_unique_bounded_indexes(self):
        self.assertEqual(validate_missing_transfer_indexes([0, 2, 4], 5), [0, 2, 4])
        self.assertEqual(validate_missing_transfer_indexes([], 5), [])
        for indexes, total in [([0, 0], 5), ([-1], 5), ([5], 5), ([True], 5), (list(range(2201)), 2201)]:
            with self.assertRaises(ValueError):
                validate_missing_transfer_indexes(indexes, total)

    def test_file_write_is_atomic_requires_overwrite_and_keeps_backup(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root:
            folder = Path(root) / "project"
            folder.mkdir()
            created = write_safe_text_file(root, "project/notes.md", "first version")
            self.assertEqual(created["status"], "file_written")
            self.assertEqual((folder / "notes.md").read_text(encoding="utf-8"), "first version")
            with self.assertRaises(FileExistsError):
                write_safe_text_file(root, "project/notes.md", "replacement", overwrite=False)
            updated = write_safe_text_file(root, "project/notes.md", "replacement", overwrite=True)
            self.assertEqual((folder / "notes.md").read_text(encoding="utf-8"), "replacement")
            backup = Path(root) / updated["backup"]
            self.assertTrue(backup.is_file())
            self.assertEqual(backup.read_text(encoding="utf-8"), "first version")

    def test_file_write_rejects_unsafe_paths_and_file_types(self):
        import tempfile
        with tempfile.TemporaryDirectory() as root:
            with self.assertRaises(ValueError):
                write_safe_text_file(root, "../outside.py", "bad")
            with self.assertRaises(ValueError):
                write_safe_text_file(root, "payload.exe", "not executable")
            with self.assertRaises(ValueError):
                write_safe_text_file(root, "large.txt", "x" * 256_001)

    def test_file_write_action_requires_root_bounded_content_and_boolean_overwrite(self):
        action = {"kind": "file_write", "path": "notes.md", "content": "hello", "overwrite": False}
        self.assertFalse(validate_action(action, file_root=""))
        self.assertTrue(validate_action(action, file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "overwrite": "yes"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "content": "x" * 256_001}, file_root="C:/Approved"))

    def test_clipboard_sensitive_text_is_blocked(self):
        self.assertEqual(sanitize_clipboard_text('hello'), 'hello')
        with self.assertRaises(ValueError): sanitize_clipboard_text('OTP: 123456')

    def test_voice_command_parser_is_allowlisted(self):
        self.assertEqual(parse_voice_device_command('go back'), {'kind': 'back'})
        self.assertEqual(parse_voice_device_command('ऐप खोलो settings'), {'kind': 'open_app', 'appName': 'settings'})
        with self.assertRaises(ValueError): parse_voice_device_command('send all passwords')

    def test_remote_action_ids_are_single_use_per_peer_and_bounded(self):
        seen = {}
        action_id = "action_1234567890"
        self.assertTrue(claim_remote_action_id(seen, "android-device-1", action_id))
        self.assertFalse(claim_remote_action_id(seen, "android-device-1", action_id))
        self.assertTrue(claim_remote_action_id(seen, "android-device-2", action_id))
        self.assertFalse(claim_remote_action_id(seen, "android-device-1", "bad"))
        self.assertFalse(claim_remote_action_id(seen, "", "action_1234567890"))
        for index in range(20):
            self.assertTrue(claim_remote_action_id(seen, "peer", f"action_{index:08d}", limit=8))
        self.assertLessEqual(len(seen), 8)

    def test_ocr_language_selection_uses_available_english_and_hindi_packs(self):
        from shraddha_pc_companion import select_ocr_languages
        self.assertEqual(select_ocr_languages(["eng", "hin"]), (["eng", "hin"], []))
        self.assertEqual(select_ocr_languages(["eng"]), (["eng"], ["hin"]))
        self.assertEqual(select_ocr_languages(["hin"]), (["hin"], ["eng"]))
        self.assertEqual(select_ocr_languages(["osd"]), ([], ["eng", "hin"]))
        self.assertEqual(select_ocr_languages(["ENG", "hin", "fra"]), (["eng", "hin"], []))

    def test_reconnect_backoff_is_bounded(self):
        self.assertEqual(reconnect_delay(0), 1.0)
        self.assertEqual(reconnect_delay(6), 60.0)
        self.assertEqual(reconnect_delay(99), 60.0)


    def test_plaintext_android_screen_frames_are_rejected(self):
        packet = bytes([6]) + b"phone1" + bytes([1, 255, 216]) + b"jpeg"
        with self.assertRaises(ValueError):
            decode_screen_frame(packet)
        with self.assertRaises(ValueError):
            decode_screen_frame(b"\\x00")


    def test_windows_can_build_bounded_actions_for_an_approved_android_phone(self):
        from types import SimpleNamespace
        args = SimpleNamespace(control_phone="android-1", phone_action="tap", phone_x=0.4, phone_y=0.6)
        self.assertEqual(build_phone_action(args), {"kind": "tap", "x": 0.4, "y": 0.6})
        args.phone_action = "type"
        args.phone_text = "hello"
        self.assertEqual(build_phone_action(args), {"kind": "type", "text": "hello"})
        args.phone_action = "open_app"
        args.phone_app = "Settings"
        self.assertEqual(build_phone_action(args), {"kind": "open_app", "appName": "Settings"})
        args.phone_action = "tap"
        args.phone_x = 1.5
        with self.assertRaises(ValueError):
            build_phone_action(args)


    def test_pairing_qr_parser_validates_scheme_relay_and_code(self):
        relay, code = parse_pairing_qr("shraddha://pair?relay=https%3A%2F%2Frelay.example&code=123456")
        self.assertEqual(relay, "https://relay.example")
        self.assertEqual(code, "123456")
        for payload in (
            "https://evil.example/?relay=https%3A%2F%2Frelay.example&code=123456",
            "shraddha://pair?relay=http%3A%2F%2Frelay.example&code=123456",
            "shraddha://pair?relay=https%3A%2F%2Frelay.example&code=abc123",
        ):
            with self.assertRaises(ValueError):
                parse_pairing_qr(payload)

    def test_normalize_point_clamps_coordinates(self):
        self.assertEqual(normalize_point(-1), 0.0)
        self.assertEqual(normalize_point(2), 1.0)
        self.assertEqual(normalize_point("0.5"), 0.5)

    def test_sensitive_windows_are_detected(self):
        self.assertTrue(is_sensitive_window("Online Banking - Login"))
        self.assertTrue(is_sensitive_window("Enter OTP"))
        self.assertFalse(is_sensitive_window("Notepad"))

    def test_type_is_disabled_by_default(self):
        self.assertFalse(validate_action({"kind": "type", "text": "hello"}))
        self.assertTrue(validate_action({"kind": "type", "text": "hello"}, allow_typing=True))

    def test_remote_keyboard_shortcuts_are_allowlisted_and_paste_requires_typing_consent(self):
        for chord in ("enter", "escape", "tab", "up", "ctrl+a", "ctrl+c", "ctrl+f", "alt+tab", "win+d"):
            self.assertTrue(validate_action({"kind": "key_press", "chord": chord}))
        self.assertFalse(validate_action({"kind": "key_press", "chord": "ctrl+v"}))
        self.assertTrue(validate_action({"kind": "key_press", "chord": "ctrl+v"}, allow_typing=True))
        for chord in ("ctrl+alt+delete", "win+r", "powershell", "ctrl+shift+esc", "", "x" * 50):
            self.assertFalse(validate_action({"kind": "key_press", "chord": chord}))

    def test_scroll_amount_is_bounded_and_directional(self):
        self.assertTrue(validate_action({"kind": "scroll", "amount": 4}))
        self.assertTrue(validate_action({"kind": "scroll", "amount": -6}))
        self.assertFalse(validate_action({"kind": "scroll", "amount": 0}))
        self.assertFalse(validate_action({"kind": "scroll", "amount": 11}))
        self.assertFalse(validate_action({"kind": "scroll", "amount": True}))

    def test_active_window_capture_fails_closed(self):
        safe = SimpleNamespace(title="Notepad", isMinimized=False, left=20, top=30, width=800, height=600)
        self.assertEqual(_validated_window_rect(safe), {"left": 20, "top": 30, "width": 800, "height": 600})
        sensitive = SimpleNamespace(title="Bank Login", isMinimized=False, left=20, top=30, width=800, height=600)
        self.assertIsNone(safe_active_window_region(sensitive))
        minimized = SimpleNamespace(title="Notepad", isMinimized=True, left=20, top=30, width=800, height=600)
        self.assertIsNone(safe_active_window_region(minimized))
        self.assertIsNone(safe_active_window_region(None))

    def test_click_text_requires_bounded_exact_label(self):
        self.assertTrue(validate_action({"kind": "click_text", "label": "Save"}))
        self.assertTrue(validate_action({"kind": "click_text", "text": "Save"}))
        self.assertFalse(validate_action({"kind": "click_text", "label": " Save"}))
        self.assertFalse(validate_action({"kind": "click_text", "label": ""}))
        self.assertFalse(validate_action({"kind": "click_text", "label": "x" * 121}))

    def test_text_target_requires_one_visible_allowed_exact_match(self):
        button = {"name": "Save", "control_type": "Button", "visible": True}
        self.assertEqual(resolve_unique_text_target([button], "Save"), button)
        self.assertIsNone(resolve_unique_text_target([button, button], "Save"))
        self.assertIsNone(resolve_unique_text_target([{**button, "visible": False}], "Save"))
        self.assertIsNone(resolve_unique_text_target([{**button, "control_type": "Text"}], "Save"))
        self.assertIsNone(resolve_unique_text_target([button], "Save now"))

    def test_invalid_coordinates_and_unknown_actions_are_rejected(self):
        self.assertFalse(validate_action({"kind": "tap", "x": 5, "y": 0.5}))
        self.assertFalse(validate_action({"kind": "unknown"}))
        self.assertTrue(validate_action({"kind": "tap", "x": 0.5, "y": 0.5}))


    def test_file_access_rejects_path_traversal(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root, tempfile.TemporaryDirectory() as outside:
            outside_file = Path(outside) / "secret.txt"
            outside_file.write_text("private", encoding="utf-8")
            with self.assertRaises(ValueError):
                safe_relative_path(root, str(outside_file))

    def test_file_listing_and_text_preview_are_bounded(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root:
            Path(root, "notes.txt").write_text("hello", encoding="utf-8")
            Path(root, "private.exe").write_bytes(b"binary")
            self.assertEqual(list_safe_files(root)[0]["name"], "notes.txt")
            self.assertEqual(read_safe_text_file(root, "notes.txt"), "hello")
            with self.assertRaises(ValueError):
                read_safe_text_file(root, "private.exe")
            with self.assertRaises(ValueError):
                read_safe_text_file(root, "../outside.txt")

    def test_ocr_and_file_actions_require_explicit_local_flags(self):
        self.assertFalse(validate_action({"kind": "ocr"}))
        self.assertTrue(validate_action({"kind": "ocr"}, allow_ocr=True))
        self.assertFalse(validate_action({"kind": "file_list"}))
        self.assertTrue(validate_action({"kind": "file_list"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_read", "path": ""}, file_root="C:/Approved"))


    def test_offline_chat_requires_a_loaded_local_model_and_bounded_prompt(self):
        self.assertFalse(validate_action({"kind": "offline_chat", "prompt": "Hello"}))
        self.assertTrue(validate_action({"kind": "offline_chat", "prompt": "Hello"}, offline_model=object()))
        self.assertFalse(validate_action({"kind": "offline_chat", "prompt": ""}, offline_model=object()))
        self.assertFalse(validate_action({"kind": "offline_chat", "prompt": "x" * 4001}, offline_model=object()))

    def test_code_assistant_can_load_only_an_approved_project_file(self):
        action = {"kind": "code_assistant", "prompt": "Review this file", "path": "src/main.py"}
        self.assertFalse(validate_action(action, offline_model=object(), file_root=""))
        self.assertTrue(validate_action(action, offline_model=object(), file_root="C:/Approved"))
        self.assertFalse(validate_action({**action, "path": "x" * 501}, offline_model=object(), file_root="C:/Approved"))

    def test_ocr_redacts_credentials_adjacent_values_and_long_numbers(self):
        raw = chr(10).join(["Account number", "123456789012", "Public heading", "OTP: 123456", "654321", "Visible note"])
        safe = redact_ocr_text(raw)
        self.assertNotIn("123456789012", safe)
        self.assertNotIn("OTP: 123456", safe)
        self.assertNotIn("654321", safe)
        self.assertIn("Public heading", safe)
        self.assertIn("Visible note", safe)

    def test_ocr_output_is_bounded_and_non_string_safe(self):
        self.assertEqual(redact_ocr_text(None), "")
        self.assertLessEqual(len(redact_ocr_text("hello " * 10000)), 12000)

    def test_file_search_is_confined_to_approved_folder_and_bounded(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root, tempfile.TemporaryDirectory() as outside:
            Path(root, "notes.txt").write_text("hello from Shraddha", encoding="utf-8")
            Path(root, "binary.exe").write_text("Shraddha", encoding="utf-8")
            Path(outside, "secret.txt").write_text("Shraddha secret", encoding="utf-8")
            matches = search_safe_text_files(root, ".", "shraddha")
            self.assertEqual(len(matches), 1)
            self.assertEqual(matches[0]["path"], "notes.txt")
            self.assertEqual(search_safe_text_files(root, ".", "missing"), [])
            with self.assertRaises(ValueError):
                search_safe_text_files(root, "../" + Path(outside).name, "secret")

    def test_file_search_action_validation(self):
        self.assertTrue(validate_action({"kind": "file_search", "query": "invoice"}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_search", "query": ""}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_search", "query": "x" * 121}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_search", "query": "x", "limit": 51}, file_root="C:/Approved"))
        self.assertFalse(validate_action({"kind": "file_search", "path": "x" * 501, "query": "x"}, file_root="C:/Approved"))

    def test_pc_control_grant_is_bound_to_one_approved_device_and_expiry(self):
        self.assertTrue(control_grant_allows(True, 200.0, 100.0, "device_A", "device_A"))
        self.assertFalse(control_grant_allows(True, 200.0, 100.0, "device_A", "device_B"))
        self.assertFalse(control_grant_allows(True, 100.0, 100.0, "device_A", "device_A"))
        self.assertFalse(control_grant_allows(False, 200.0, 100.0, "device_A", "device_A"))
        self.assertFalse(control_grant_allows(True, 200.0, 100.0, "", "device_A"))
        self.assertFalse(control_grant_allows(True, 200.0, 100.0, "device_A", ""))


    def test_pc_app_launcher_is_allowlisted(self):
        self.assertTrue(validate_action({"kind": "open_app", "name": "Notepad"}))
        self.assertTrue(validate_action({"kind": "open_app", "name": "settings"}))
        self.assertFalse(validate_action({"kind": "open_app", "name": "cmd /c del C:\\\\*"}))
        self.assertFalse(validate_action({"kind": "open_app", "name": ""}))

    def test_media_and_system_controls_are_allowlisted_and_bounded(self):
        for command in ("play_pause", "next", "previous", "volume_up", "volume_down", "mute"):
            self.assertTrue(validate_action({"kind": "media_control", "command": command}))
        self.assertFalse(validate_action({"kind": "media_control", "command": "run_shell"}))
        self.assertTrue(validate_action({"kind": "system_control", "command": "lock"}))
        self.assertTrue(validate_action({"kind": "system_control", "command": "set_brightness", "value": 55}))
        self.assertFalse(validate_action({"kind": "system_control", "command": "set_brightness", "value": 101}))
        for command in ("shutdown", "restart", "wifi_settings", "bluetooth_settings", "network_settings", "airplane_mode_settings"):
            self.assertTrue(validate_action({"kind": "system_control", "command": command}))
        self.assertFalse(validate_action({"kind": "system_control", "command": "run_shell"}))

    def test_screenshot_and_clipboard_transform_actions_are_bounded(self):
        self.assertTrue(validate_action({"kind": "screenshot"}))
        for operation in ("trim", "uppercase", "lowercase", "collapse_whitespace", "remove_blank_lines"):
            self.assertTrue(validate_action({"kind": "clipboard_transform", "operation": operation}))
        self.assertFalse(validate_action({"kind": "clipboard_transform", "operation": "upload_history"}))

    def test_web_search_and_code_assistant_require_bounded_inputs(self):
        self.assertTrue(validate_action({"kind": "web_search", "query": "Windows shortcuts"}))
        self.assertFalse(validate_action({"kind": "web_search", "query": "x"}))
        self.assertFalse(validate_action({"kind": "web_search", "query": "x" * 161}))
        self.assertFalse(validate_action({"kind": "code_assistant", "prompt": "debug"}))
        self.assertTrue(validate_action({"kind": "code_assistant", "prompt": "debug this function"}, offline_model=object()))
        self.assertFalse(validate_action({"kind": "code_assistant", "prompt": " "}, offline_model=object()))


if __name__ == "__main__":
    unittest.main()


class WindowsPointerGesturePolicyTests(unittest.TestCase):
    def test_double_and_right_click_require_bounded_normalized_coordinates(self):
        with patch("shraddha_pc_companion.platform.system", return_value="Windows"):
            for kind in ("double_click", "right_click"):
                self.assertTrue(validate_action({"kind": kind, "x": 0.5, "y": 0.5}))
                self.assertFalse(validate_action({"kind": kind, "x": -0.1, "y": 0.5}))
                self.assertFalse(validate_action({"kind": kind, "x": 0.5, "y": 1.1}))
                self.assertFalse(validate_action({"kind": kind, "x": "0.5", "y": 0.5}))

    def test_pointer_approval_summary_discloses_exact_gesture_and_position(self):
        double = remote_action_approval_summary({"kind": "double_click", "x": 0.25, "y": 0.75})
        right = remote_action_approval_summary({"kind": "right_click", "x": 0.5, "y": 0.5})
        self.assertIn("Double-click position", double)
        self.assertIn("0.25", double)
        self.assertIn("Right-click position", right)
        self.assertIn("0.50", right)

    def test_pointer_gestures_fail_closed_off_windows(self):
        for kind in ("double_click", "right_click"):
            with patch("shraddha_pc_companion.platform.system", return_value="Linux"):
                self.assertFalse(validate_action({"kind": kind, "x": 0.5, "y": 0.5}))


if __name__ == "__main__":
    unittest.main()
