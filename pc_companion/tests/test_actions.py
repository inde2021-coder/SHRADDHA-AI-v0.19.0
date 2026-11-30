import unittest
from unittest.mock import patch

from pc_companion.actions import execute_action, redact_ocr_text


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


class ActionTests(unittest.TestCase):
    def setUp(self):
        self.gui = FakeGui()
        self.clipboard = FakeClipboard()

    def test_tap_maps_normalized_coordinates(self):
        ok, _ = execute_action({"kind": "tap", "x": 0.5, "y": 1.0}, self.gui, self.clipboard, lambda _name: False)
        self.assertTrue(ok)
        self.assertEqual(self.gui.calls[0], ("click", (500, 499)))

    def test_swipe_uses_drag_and_releases_mouse(self):
        ok, _ = execute_action({"kind": "swipe", "x1": 0, "y1": 0, "x2": 1, "y2": 1}, self.gui, self.clipboard, lambda _name: False)
        self.assertTrue(ok)
        self.assertIn(("mouseDown",), self.gui.calls)
        self.assertIn(("mouseUp",), self.gui.calls)

    def test_type_uses_clipboard_paste(self):
        ok, _ = execute_action({"kind": "type", "text": "नमस्ते"}, self.gui, self.clipboard, lambda _name: False)
        self.assertTrue(ok)
        self.assertEqual(self.clipboard.value, "नमस्ते")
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
        for title in ("", "Bank - secure payment", "Enter OTP", "Password Manager"):
            with self.subTest(window=title):
                with patch("pc_companion.actions._active_window", side_effect=RuntimeError("blocked window")):
                    for action in actions:
                        ok, message = execute_action(action, self.gui, self.clipboard, lambda _name: False)
                        self.assertFalse(ok)
                        self.assertIn("blocked window", message)
                self.assertEqual(self.gui.calls, [])
                self.assertIsNone(self.clipboard.value)

    def test_browser_field_entry_is_delegated_to_confirming_browser_handler(self):
        action = {"kind": "browser_fill", "label": "Email address", "value": "alex@example.com"}
        calls = []
        def browser_handler(received):
            calls.append(received)
            return "Verified field by exact read-back; form not submitted."
        ok, message = execute_action(
            action, self.gui, self.clipboard, lambda _name: False,
            browser_handler=browser_handler
        )
        self.assertTrue(ok)
        self.assertIn("form not submitted", message)
        self.assertEqual(calls, [action])

    def test_copy_and_move_use_approved_file_helper(self):
        with patch("pc_companion.actions.copy_or_move_user_file", return_value="Copied invoice.pdf") as copier:
            ok, message = execute_action({"kind": "copy_file", "source": "Downloads/invoice.pdf", "destination": "Documents/invoice.pdf"}, self.gui, self.clipboard, lambda _name: False)
            self.assertTrue(ok)
            self.assertIn("Copied invoice.pdf", message)
            copier.assert_called_once_with("Downloads/invoice.pdf", "Documents/invoice.pdf", move=False)
        with patch("pc_companion.actions.copy_or_move_user_file", return_value="Moved invoice.pdf") as mover:
            ok, message = execute_action({"kind": "move_file", "source": "Downloads/invoice.pdf", "destination": "Documents/invoice.pdf"}, self.gui, self.clipboard, lambda _name: False)
            self.assertTrue(ok)
            self.assertIn("Moved invoice.pdf", message)
            mover.assert_called_once_with("Downloads/invoice.pdf", "Documents/invoice.pdf", move=True)

    def test_copy_move_file_helper_never_overwrites_and_verifies_move(self):
        import tempfile
        from pathlib import Path
        from pc_companion.approved_paths import copy_or_move_user_file
        with tempfile.TemporaryDirectory() as td:
            home = Path(td)
            for folder in ("Documents", "Downloads", "Desktop"):
                (home / folder).mkdir()
            source = home / "Downloads" / "invoice.pdf"
            source.write_bytes(b"invoice-content")
            result = copy_or_move_user_file("Downloads/invoice.pdf", "Documents/invoice.pdf", home=home)
            target = home / "Documents" / "invoice.pdf"
            self.assertTrue(target.exists())
            self.assertEqual(target.read_bytes(), b"invoice-content")
            with self.assertRaises(FileExistsError):
                copy_or_move_user_file("Downloads/invoice.pdf", "Documents/invoice.pdf", home=home)
            result = copy_or_move_user_file("Downloads/invoice.pdf", "Desktop/invoice.pdf", move=True, home=home)
            self.assertFalse(source.exists())
            self.assertEqual((home / "Desktop" / "invoice.pdf").read_bytes(), b"invoice-content")

    def test_copy_helper_normalizes_windows_paths_and_folder_case(self):
        import tempfile
        from pathlib import Path
        from pc_companion.approved_paths import copy_or_move_user_file
        with tempfile.TemporaryDirectory() as td:
            home = Path(td)
            for folder in ("Documents", "Downloads", "Desktop"):
                (home / folder).mkdir()
            (home / "Downloads" / "invoice.pdf").write_bytes(b"invoice")
            result = copy_or_move_user_file(
                "downloads\\\\invoice.pdf", "documents\\\\invoice-copy.pdf", home=home
            )
            self.assertIn("Documents/invoice-copy.pdf", result)
            self.assertEqual((home / "Documents" / "invoice-copy.pdf").read_bytes(), b"invoice")

    def test_copy_helper_rejects_nested_symlink_components(self):
        import tempfile
        from pathlib import Path
        from pc_companion.approved_paths import copy_or_move_user_file
        with tempfile.TemporaryDirectory() as td:
            home = Path(td)
            for folder in ("Documents", "Downloads", "Desktop"):
                (home / folder).mkdir()
            outside = home / "outside"
            outside.mkdir()
            (outside / "invoice.pdf").write_bytes(b"secret")
            (home / "Downloads" / "invoice.pdf").write_bytes(b"normal")
            try:
                (home / "Documents" / "linked").symlink_to(outside, target_is_directory=True)
            except OSError:
                self.skipTest("Directory symlink creation is unavailable on this Windows test account.")
            with self.assertRaises(ValueError):
                copy_or_move_user_file(
                    "Downloads/invoice.pdf", "Documents/linked/copied.pdf", home=home
                )

    def test_copy_helper_rejects_windows_reserved_and_invalid_destination_names(self):
        import tempfile
        from pathlib import Path
        from pc_companion.approved_paths import copy_or_move_user_file
        with tempfile.TemporaryDirectory() as td:
            home = Path(td)
            for folder in ("Documents", "Downloads", "Desktop"):
                (home / folder).mkdir()
            (home / "Downloads" / "invoice.pdf").write_bytes(b"invoice")
            for name in ("CON.txt", "NUL", "LPT1.log", "bad?.pdf", "trailing."):
                with self.subTest(name=name), self.assertRaises(ValueError):
                    copy_or_move_user_file(
                        "Downloads/invoice.pdf", "Documents/" + name, home=home
                    )

    def test_copy_file_helper_rejects_root_escape_and_symlinked_roots(self):
        import tempfile
        from pathlib import Path
        from pc_companion.approved_paths import copy_or_move_user_file
        with tempfile.TemporaryDirectory() as td:
            parent = Path(td)
            home = parent / "home"
            home.mkdir()
            for folder in ("Documents", "Downloads", "Desktop"):
                (home / folder).mkdir()
            outside = parent / "outside"
            outside.mkdir()
            (outside / "secret.pdf").write_bytes(b"secret")
            (home / "Downloads" / "invoice.pdf").write_bytes(b"invoice")
            try:
                (home / "Documents").rmdir()
                (home / "Documents").symlink_to(outside, target_is_directory=True)
            except OSError:
                self.skipTest("Directory symlink creation is unavailable on this Windows test account.")
            with self.assertRaises((ValueError, FileNotFoundError)):
                copy_or_move_user_file("Downloads/invoice.pdf", "Documents/copy.pdf", home=home)

    def test_file_discovery_actions_use_approved_path_helpers(self):
        with patch("pc_companion.actions.list_user_folder", return_value=["FILE invoice.pdf"]) as listing:
            ok, message = execute_action({"kind": "list_folder", "folder": "Downloads"}, self.gui, self.clipboard, lambda _name: False)
            self.assertTrue(ok)
            self.assertIn("invoice.pdf", message)
            listing.assert_called_once_with("Downloads")
        with patch("pc_companion.actions.find_user_files", return_value=["C:/Users/test/Downloads/invoice.pdf"]) as finder:
            ok, message = execute_action({"kind": "find_file", "name": "invoice"}, self.gui, self.clipboard, lambda _name: False)
            self.assertTrue(ok)
            self.assertIn("invoice.pdf", message)
            finder.assert_called_once_with("invoice")

    def test_file_search_reports_ambiguous_candidates_without_selecting_one(self):
        matches = [
            "C:/Users/test/Downloads/invoice-old.pdf",
            "C:/Users/test/Documents/invoice-final.pdf",
        ]
        with patch("pc_companion.actions.find_user_files", return_value=matches):
            ok, message = execute_action({"kind": "find_file", "name": "invoice"}, self.gui, self.clipboard, lambda _name: False)
        self.assertTrue(ok)
        self.assertIn("Multiple matching files", message)
        self.assertIn("Choose one exact path", message)
        self.assertIn(matches[0], message)
        self.assertIn(matches[1], message)

    def test_open_app_uses_only_resolver(self):
        ok, _ = execute_action({"kind": "open_app", "appName": "Notepad"}, self.gui, self.clipboard, lambda name: name == "Notepad")
        self.assertTrue(ok)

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

    def test_browser_extract_action_is_routed_to_active_browser(self):
        calls = []
        ok, message = execute_action(
            {"kind": "browser_extract", "topics": ["price"]}, self.gui, self.clipboard, lambda _name: False,
            browser_handler=lambda action: calls.append(action) or '{"extracted":{"price":["₹500"]}}'
        )
        self.assertTrue(ok)
        self.assertIn("₹500", message)
        self.assertEqual(calls, [{"kind": "browser_extract", "topics": ["price"]}])

    def test_browser_read_action_returns_active_browser_page_data(self):
        calls = []
        ok, message = execute_action(
            {"kind": "browser_read"}, self.gui, self.clipboard, lambda _name: False,
            browser_handler=lambda action: calls.append(action) or '{"title":"Example","visible_text":"Hello"}'
        )
        self.assertTrue(ok)
        self.assertIn('"visible_text":"Hello"', message)
        self.assertEqual(calls, [{"kind": "browser_read"}])

    def test_ocr_action_returns_local_reader_result(self):
        ok, message = execute_action(
            {"kind": "ocr"}, self.gui, self.clipboard, lambda _name: False,
            ocr_reader=lambda: "OCR • Notepad\\nNamaste Shraddha"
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

    def test_ocr_redacts_secret_lines_and_long_numbers(self):
        safe = redact_ocr_text("Invoice total 42\nOTP: 123456\n654321\nAmount 900")
        self.assertIn("Invoice total 42", safe)
        self.assertIn("[संवेदनशील OCR पंक्ति छिपाई गई]", safe)
        self.assertIn("[संवेदनशील जानकारी छिपाई गई]", safe)
        self.assertNotIn("654321", safe)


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
