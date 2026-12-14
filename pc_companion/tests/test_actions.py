import unittest
from unittest.mock import patch

from pc_companion.actions import capture_active_window_state, windows_open_app_postcondition, execute_action, focused_control_is_sensitive, redact_ocr_text, _SENSITIVE_WINDOW, paste_text_preserving_clipboard, windows_send_context_preflight


class FakeGui:
    def __init__(self):
        self.calls = []
    def size(self):
        return (1000, 500)
    def click(self, *args): self.calls.append(("click", args))
    def moveTo(self, *args, **kwargs): self.calls.append(("moveTo", args, kwargs))
    def mouseDown(self): self.calls.append(("mouseDown",))
    def mouseUp(self): self.calls.append(("mouseUp",))
    def hotkey(self, *args): self.calls.append(("hotkey", args))
    def scroll(self, amount): self.calls.append(("scroll", amount))
    class FailSafeException(Exception): pass


class FakeClipboard:
    def __init__(self): self.value = None
    def copy(self, value): self.value = value
    def paste(self): return self.value


class ActionTests(unittest.TestCase):
    def test_folder_open_alias_reaches_approved_folder_opener(self):
        for kind in ("open_folder", "folder_open"):
            with self.subTest(kind=kind), patch(
                "pc_companion.actions.open_user_path", return_value="Opened approved folder"
            ) as opener:
                ok, message = execute_action(
                    {"kind": kind, "path": "Projects"}, self.gui, self.clipboard,
                    lambda _name: False
                )
                self.assertTrue(ok)
                self.assertEqual(message, "Opened approved folder")
                opener.assert_called_once_with("Projects", "folder")

    def test_open_app_verifier_requires_fresh_matching_foreground_window(self):
        before = {"title": "Desktop", "observed_at_epoch_ms": 1000}
        after = {"title": "Untitled - Notepad", "observed_at_epoch_ms": 1100}
        self.assertTrue(windows_open_app_postcondition("Notepad", before, after))
        self.assertFalse(windows_open_app_postcondition(
            "Chrome", before, after
        ))
        self.assertFalse(windows_open_app_postcondition(
            "Notepad", before, {"title": "Untitled - Notepad", "observed_at_epoch_ms": 900}
        ))
        self.assertFalse(windows_open_app_postcondition(
            "Notepad", before, {"title": "Password Manager", "observed_at_epoch_ms": 1100}
        ))
        self.assertFalse(windows_open_app_postcondition(
            "Edge", before, {"title": "Knowledge Base", "observed_at_epoch_ms": 1100}
        ))


    def setUp(self):
        self.gui = FakeGui()
        self.clipboard = FakeClipboard()
        # Unit-test the action mapping with a deterministic safe foreground window.
        self.active_window = patch("pc_companion.actions._active_window",
                                   return_value=(None, "Test Window", (0, 0, 1000, 500)))
        self.active_window.start()
        self.addCleanup(self.active_window.stop)


    def test_windows_send_preflight_requires_one_exact_recipient_and_composed_message(self):
        from types import SimpleNamespace

        class FakeControl:
            def __init__(self, name, control_type, value="", is_password=False):
                self._value = value
                self.element_info = SimpleNamespace(
                    name=name, control_type=control_type,
                    element=SimpleNamespace(CurrentIsPassword=is_password)
                )
            def is_visible(self):
                return True
            def get_value(self):
                return self._value
            def window_text(self):
                return self._value

        def factory(controls):
            class FakeRoot:
                def descendants(self):
                    return controls
            class FakeDesktop:
                def __init__(self, **_kwargs):
                    pass
                def get_active(self):
                    return FakeRoot()
            return FakeDesktop

        recipient = FakeControl("Rahul", "Text")
        composer = FakeControl("Message", "Edit", "Namaste")
        self.assertTrue(windows_send_context_preflight(
            "Rahul", "Namaste", factory([recipient, composer])
        ))
        self.assertFalse(windows_send_context_preflight(
            "Rahul", "Different message", factory([recipient, composer])
        ))
        self.assertFalse(windows_send_context_preflight(
            "Rahul", "Namaste", factory([recipient, composer, FakeControl("Rahul", "Text")])
        ))
        self.assertFalse(windows_send_context_preflight(
            "Rahul", "Namaste", factory([recipient, FakeControl("Message", "Edit", "Namaste", True)])
        ))

    def test_approved_typing_restores_previous_clipboard(self):
        self.clipboard.value = "user's previous clipboard"
        message = paste_text_preserving_clipboard("approved text", self.gui, self.clipboard, delay_seconds=0)
        self.assertEqual("user's previous clipboard", self.clipboard.value)
        self.assertIn("previous clipboard restored", message)
        self.assertIn(("hotkey", ("ctrl", "v")), self.gui.calls)

    def test_typing_fails_closed_when_clipboard_cannot_be_read(self):
        class BrokenClipboard:
            def paste(self): raise OSError("clipboard unavailable")
            def copy(self, _value): raise AssertionError("must not overwrite unreadable clipboard")
        with self.assertRaises(RuntimeError):
            paste_text_preserving_clipboard("approved text", self.gui, BrokenClipboard(), delay_seconds=0)
        self.assertEqual([], self.gui.calls)

    def test_tap_maps_normalized_coordinates(self):
        ok, _ = execute_action({"kind": "tap", "x": 0.5, "y": 1.0}, self.gui, self.clipboard, lambda _name: False)
        self.assertTrue(ok)
        self.assertEqual(self.gui.calls[0], ("click", (500, 499)))

    def test_swipe_uses_drag_and_releases_mouse(self):
        ok, _ = execute_action({"kind": "swipe", "x1": 0, "y1": 0, "x2": 1, "y2": 1}, self.gui, self.clipboard, lambda _name: False)
        self.assertTrue(ok)
        self.assertIn(("mouseDown",), self.gui.calls)
        self.assertIn(("mouseUp",), self.gui.calls)

    def test_type_uses_clipboard_paste_and_clears_when_no_previous_clipboard(self):
        with patch("pc_companion.actions._active_window", return_value=(None, "Notepad", (0, 0, 1000, 500))):
            ok, _ = execute_action({"kind": "type", "text": "नमस्ते"}, self.gui, self.clipboard, lambda _name: False, focus_guard=lambda: False)
        self.assertTrue(ok)
        self.assertEqual(self.clipboard.value, "")
        self.assertIn(("hotkey", ("ctrl", "v")), self.gui.calls)

    def test_remote_input_fails_closed_for_unknown_and_sensitive_windows(self):
        actions = [
            {"kind": "tap", "x": 0.5, "y": 0.5},
            {"kind": "swipe", "x1": 0.2, "y1": 0.2, "x2": 0.8, "y2": 0.8},
            {"kind": "key_press", "chord": "enter"},
            {"kind": "scroll", "amount": 3},
            {"kind": "type", "text": "hello"},
            {"kind": "home"},
            {"kind": "back"},
        ]
        for title in ("", "Bank - secure payment", "Enter OTP", "Password Manager", "CAPTCHA verification", "Two-factor authentication"):
            with self.subTest(window=title):
                with patch("pc_companion.actions._active_window", side_effect=RuntimeError("blocked window")):
                    for action in actions:
                        ok, message = execute_action(action, self.gui, self.clipboard, lambda _name: False)
                        self.assertFalse(ok)
                        self.assertIn("blocked window", message)
                self.assertEqual(self.gui.calls, [])
                self.assertIsNone(self.clipboard.value)


    def test_focused_control_guard_detects_sensitive_uia_label_and_password_flag(self):
        from types import SimpleNamespace

        class FakeControl:
            def __init__(self, focused, name="", is_password=False):
                self._focused = focused
                self.element_info = SimpleNamespace(
                    name=name, automation_id="", class_name="Edit", control_type="Edit",
                    element=SimpleNamespace(CurrentIsPassword=is_password)
                )
            def has_keyboard_focus(self):
                return self._focused
            def parent(self):
                return None
            def children(self):
                return []

        class FakeRoot(FakeControl):
            def __init__(self, focused):
                super().__init__(False)
                self._focused_control = focused
            def descendants(self):
                return [self._focused_control]

        def factory_for(focused):
            class FakeDesktop:
                def __init__(self, **_kwargs):
                    pass
                def get_active(self):
                    return FakeRoot(focused)
            return FakeDesktop

        self.assertTrue(focused_control_is_sensitive(factory_for(FakeControl(True, name="Password"))))
        self.assertTrue(focused_control_is_sensitive(factory_for(FakeControl(True, is_password=True))))
        self.assertFalse(focused_control_is_sensitive(factory_for(FakeControl(True, name="Message"))))
        self.assertTrue(focused_control_is_sensitive(factory_for(FakeControl(False, name="Message"))))

    def test_windows_type_target_requires_exact_focused_edit_and_value_match(self):
        from types import SimpleNamespace
        from pc_companion.actions import focused_control_matches_target, focused_control_value_matches

        class FakeControl:
            def __init__(self, name, focused=True, value="weather"):
                self._focused = focused
                self._value = value
                self.element_info = SimpleNamespace(
                    name=name, automation_id="", class_name="Edit", control_type="Edit",
                    element=SimpleNamespace(CurrentIsPassword=False)
                )
            def has_keyboard_focus(self):
                return self._focused
            def parent(self):
                return None
            def children(self):
                return []
            def get_value(self):
                return self._value

        class FakeRoot(FakeControl):
            def __init__(self, child):
                super().__init__("", False)
                self.child = child
            def descendants(self):
                return [self.child]

        def factory(child):
            class FakeDesktop:
                def __init__(self, **_kwargs):
                    pass
                def get_active(self):
                    return FakeRoot(child)
            return FakeDesktop

        control = FakeControl("Search")
        desktop = factory(control)
        self.assertTrue(focused_control_matches_target("Search", desktop))
        self.assertTrue(focused_control_value_matches("Search", "weather", desktop))
        self.assertFalse(focused_control_matches_target("Message", desktop))
        self.assertFalse(focused_control_value_matches("Search", "different", desktop))
        self.assertFalse(focused_control_matches_target("Password", factory(FakeControl("Password"))))

    def test_windows_type_verification_requires_a_new_value_transition(self):
        from pc_companion.actions import focused_control_value_transition_verified

        with patch("pc_companion.actions.focused_control_value_matches", return_value=True):
            self.assertFalse(focused_control_value_transition_verified("Search", "weather", True))
            self.assertFalse(focused_control_value_transition_verified("Search", "weather", None))
            self.assertTrue(focused_control_value_transition_verified("Search", "weather", False))
        with patch("pc_companion.actions.focused_control_value_matches", return_value=False):
            self.assertFalse(focused_control_value_transition_verified("Search", "weather", False))

    def test_windows_type_pre_dispatch_snapshot_is_unknown_when_unreadable(self):
        from pc_companion.actions import focused_control_value_snapshot_matches

        with patch("pc_companion.actions.focused_control_matches_target", return_value=False):
            self.assertIsNone(focused_control_value_snapshot_matches("Search", "weather"))

    def test_type_is_blocked_when_focused_control_is_sensitive_or_unverified(self):
        with patch("pc_companion.actions._active_window", return_value=(None, "Notepad", (0, 0, 1000, 500))):
            ok, message = execute_action(
                {"kind": "type", "text": "123456"}, self.gui, self.clipboard,
                lambda _name: False, focus_guard=lambda: True
            )
        self.assertFalse(ok)
        self.assertIn("focused control is sensitive", message)
        self.assertIsNone(self.clipboard.value)
        self.assertEqual(self.gui.calls, [])

    def test_key_press_is_blocked_in_sensitive_or_unverified_fields(self):
        with patch("pc_companion.actions._active_window", return_value=(None, "Notepad", (0, 0, 1000, 500))):
            ok, message = execute_action(
                {"kind": "key_press", "chord": "ctrl+v"}, self.gui, self.clipboard,
                lambda _name: False, focus_guard=lambda: True
            )
        self.assertFalse(ok)
        self.assertIn("Keyboard input blocked", message)
        self.assertEqual(self.gui.calls, [])

    def test_open_app_uses_only_resolver(self):
        ok, _ = execute_action({"kind": "open_app", "appName": "Notepad"}, self.gui, self.clipboard, lambda name: name == "Notepad")
        self.assertTrue(ok)

    def test_text_click_rejects_sensitive_control_labels(self):
        with patch("pc_companion.actions._active_window", return_value=(None, "Notepad", (0, 0, 1000, 500))):
            with self.assertRaisesRegex(RuntimeError, "credential, payment or verification"):
                from pc_companion.actions import click_unique_text
                click_unique_text("Show password")

    def test_windows_scroll_requires_one_visible_vertical_uia_area(self):
        from pc_companion.actions import scroll_unique_accessibility_area

        class Pattern:
            def __init__(self, scrollable=True):
                self.CurrentVerticallyScrollable = scrollable
                self.calls = []
            def Scroll(self, horizontal, vertical):
                self.calls.append((horizontal, vertical))

        class Control:
            def __init__(self, pattern, visible=True):
                self.iface_scroll = pattern
                self.visible = visible
            def is_visible(self):
                return self.visible

        class Root:
            def __init__(self, children):
                self.children = children
            def descendants(self):
                return self.children

        class Desktop:
            def __init__(self, root):
                self.root = root
            def get_active(self):
                return self.root

        pattern = Pattern()
        root = Root([Control(pattern)])
        factory = lambda **_kwargs: Desktop(root)
        with patch("pc_companion.actions._active_window",
                   return_value=(None, "Test Window", (0, 0, 1000, 500))):
            result = scroll_unique_accessibility_area(-3, desktop_factory=factory)
        self.assertIn("unique visible Windows UIA area", result)
        self.assertEqual(pattern.calls, [(0, 4), (0, 4), (0, 4)])

        hidden = Root([Control(Pattern(), visible=False)])
        with patch("pc_companion.actions._active_window",
                   return_value=(None, "Test Window", (0, 0, 1000, 500))):
            with self.assertRaisesRegex(RuntimeError, "exactly one visible vertical UIA"):
                scroll_unique_accessibility_area(2, desktop_factory=lambda **_kwargs: Desktop(hidden))

        ambiguous = Root([Control(Pattern()), Control(Pattern())])
        with patch("pc_companion.actions._active_window",
                   return_value=(None, "Test Window", (0, 0, 1000, 500))):
            with self.assertRaisesRegex(RuntimeError, "exactly one visible vertical UIA"):
                scroll_unique_accessibility_area(2, desktop_factory=lambda **_kwargs: Desktop(ambiguous))

    def test_windows_scroll_rejects_invalid_or_unbounded_amounts(self):
        from pc_companion.actions import scroll_unique_accessibility_area
        for amount in (0, 21, -21, True, 1.5):
            with self.subTest(amount=amount):
                with self.assertRaisesRegex(ValueError, "outside the approved range"):
                    scroll_unique_accessibility_area(amount, desktop_factory=lambda **_kwargs: None)

    def test_scroll_is_executed_as_a_bounded_gesture(self):
        with patch("pc_companion.actions.scroll_unique_accessibility_area",
                   return_value="Scroll completed in the unique visible area.") as scroll:
            ok, message = execute_action(
                {"kind": "scroll", "amount": -3}, self.gui, self.clipboard,
                lambda _name: False
            )
        self.assertTrue(ok)
        self.assertIn("Scroll completed", message)
        scroll.assert_called_once_with(-3)

    def test_text_click_uses_the_exact_text_targeter(self):
        calls = []
        ok, message = execute_action(
            {"kind": "click_text", "text": "Save"}, self.gui, self.clipboard,
            lambda _name: False, text_clicker=lambda label: calls.append(label) or "Clicked Save"
        )
        self.assertTrue(ok)
        self.assertEqual(calls, ["Save"])
        self.assertEqual(message, "Clicked Save")

    def test_akkps_module_action_calls_only_allowlisted_browser_handler(self):
        calls = []
        ok, message = execute_action(
            {"kind": "akkps_module", "module": "farmers"}, self.gui, self.clipboard,
            lambda _name: False, akkps_handler=lambda kind, module: calls.append((kind, module)) or "Farmers opened"
        )
        self.assertTrue(ok)
        self.assertEqual(calls, [("akkps_module", "farmers")])
        self.assertEqual(message, "Farmers opened")

    def test_ocr_action_returns_local_reader_result(self):
        ok, message = execute_action(
            {"kind": "ocr"}, self.gui, self.clipboard, lambda _name: False,
            ocr_reader=lambda: "OCR • Notepad\nNamaste Shraddha"
        )
        self.assertTrue(ok)
        self.assertIn("Namaste Shraddha", message)

    def test_ocr_language_selection_falls_back_to_installed_packs(self):
        from pc_companion.actions import select_ocr_languages
        self.assertEqual(select_ocr_languages(["eng", "hin"]), (["eng", "hin"], []))
        self.assertEqual(select_ocr_languages(["eng"]), (["eng"], ["hin"]))
        self.assertEqual(select_ocr_languages(["hin"]), (["hin"], ["eng"]))
        self.assertEqual(select_ocr_languages(["osd"]), ([], ["eng", "hin"]))
        self.assertEqual(select_ocr_languages(["ENG", "hin"]), (["eng", "hin"], []))

    def test_ocr_keeps_ordinary_shipping_labels(self):
        self.assertEqual("Shipping update for today", redact_ocr_text("Shipping update for today"))
        self.assertIsNone(_SENSITIVE_WINDOW.search("Shipping Dashboard"))

    def test_ocr_redacts_spaced_hindi_security_labels(self):
        safe = redact_ocr_text("ओ टी पी\n123456\nसामान्य नोट")
        self.assertNotIn("123456", safe)
        self.assertIn("सामान्य नोट", safe)

    def test_ocr_redacts_api_tokens_and_recovery_secrets(self):
        safe = redact_ocr_text("A P I K E Y\nsecret-value\nNormal note")
        self.assertNotIn("secret-value", safe)
        self.assertIn("Normal note", safe)

    def test_ocr_redacts_secret_lines_and_long_numbers(self):
        safe = redact_ocr_text("Invoice total 42\nOTP: 123456\n654321\nAmount 900")
        self.assertIn("Invoice total 42", safe)
        self.assertIn("[संवेदनशील OCR पंक्ति छिपाई गई]", safe)
        self.assertIn("[संवेदनशील जानकारी छिपाई गई]", safe)
        self.assertNotIn("654321", safe)

    def test_marathi_financial_windows_and_ocr_labels_are_sensitive(self):
        for title in ("बँक पेमेंट", "यूपीआई खाता", "कार्ड वॉलेट"):
            with self.subTest(title=title):
                self.assertIsNotNone(_SENSITIVE_WINDOW.search(title))
        safe = redact_ocr_text("बँक खाते\n987654321012\nसामान्य नोट")
        self.assertNotIn("बँक खाते", safe)
        self.assertNotIn("987654321012", safe)
        self.assertIn("सामान्य नोट", safe)


    def test_approved_path_resolver_rejects_traversal_and_outside_symlink(self):
        import tempfile
        from pathlib import Path
        from pc_companion.approved_paths import resolve_user_path
        with tempfile.TemporaryDirectory() as td:
            home = Path(td)
            (home / "Documents").mkdir()
            (home / "Downloads").mkdir()
            (home / "Desktop").mkdir()
            target = home / "Documents" / "report.pdf"
            target.write_text("test", encoding="utf-8")
            self.assertEqual(str(resolve_user_path("report.pdf", "file", home)).casefold(), str(target.resolve()).casefold())
            with self.assertRaises(ValueError):
                resolve_user_path("../outside.txt", "file", home)
            outside = home / "outside.txt"
            outside.write_text("secret", encoding="utf-8")
            try:
                (home / "Documents" / "escape.txt").symlink_to(outside)
            except OSError:
                self.skipTest("Symlink creation is unavailable on this Windows test account.")
            with self.assertRaises(FileNotFoundError):
                resolve_user_path("escape.txt", "file", home)

    def test_approved_path_opener_only_receives_resolved_user_path(self):
        import tempfile
        from pathlib import Path
        from pc_companion.approved_paths import open_user_path
        with tempfile.TemporaryDirectory() as td:
            home = Path(td)
            for folder in ("Documents", "Downloads", "Desktop"):
                (home / folder).mkdir()
            (home / "Downloads" / "invoice.pdf").write_text("invoice", encoding="utf-8")
            opened = []
            result = open_user_path("invoice.pdf", "file", opener=opened.append, home=home)
            self.assertEqual(len(opened), 1)
            self.assertTrue(opened[0].endswith("invoice.pdf"))
            self.assertIn("Opened approved file", result)

    def test_approved_root_junction_cannot_redirect_outside_user_home(self):
        import tempfile
        from pathlib import Path
        from pc_companion.approved_paths import resolve_user_path
        with tempfile.TemporaryDirectory() as td:
            parent = Path(td)
            home = parent / "user"
            home.mkdir()
            for folder in ("Documents", "Downloads", "Desktop"):
                (home / folder).mkdir()
            outside = parent / "external"
            outside.mkdir()
            (outside / "secret.txt").write_text("secret", encoding="utf-8")
            try:
                (home / "Documents").rmdir()
                (home / "Documents").symlink_to(outside, target_is_directory=True)
            except OSError:
                self.skipTest("Directory symlink creation is unavailable on this Windows test account.")
            with self.assertRaises(FileNotFoundError):
                resolve_user_path("secret.txt", "file", home)


if __name__ == "__main__":
    unittest.main()
