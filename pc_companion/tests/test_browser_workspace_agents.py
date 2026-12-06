import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path

from pc_companion.workspace_files import create_text_document, read_text_document, list_workspace
from pc_companion.web_page_reader import validate_page_url, _clean_text, inspect_page
from pc_companion.general_browser_ui import is_safe_click_label, GeneralBrowserWindow, safe_download_filename


class WorkspaceFilesTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.home = Path(self.temp.name)
        for name in ("Documents", "Downloads", "Desktop"):
            (self.home / name).mkdir()

    def tearDown(self):
        self.temp.cleanup()

    def test_create_and_read_text_file(self):
        result = create_text_document("Documents/notes.txt", "नमस्ते", home=self.home)
        self.assertTrue(result["created"])
        self.assertEqual(read_text_document("notes.txt", home=self.home), "नमस्ते")

    def test_created_document_is_read_back_verified_and_secret_content_is_rejected(self):
        result = create_text_document("Documents/verified.txt", "Hello from Shraddha", home=self.home)
        self.assertTrue(result["verified"])
        self.assertEqual(result["bytes"], len(b"Hello from Shraddha"))
        self.assertEqual(len(result["sha256"]), 64)
        self.assertEqual((self.home / "Documents" / "verified.txt").read_text(encoding="utf-8"), "Hello from Shraddha")
        with self.assertRaises(ValueError):
            create_text_document("Documents/secret.txt", "Password: not-a-real-secret", home=self.home)
        with self.assertRaises(ValueError):
            create_text_document("Documents/token.txt", "ghp_" + "A" * 32, home=self.home)
        self.assertFalse((self.home / "Documents" / "secret.txt").exists())

    def test_overwrite_is_blocked(self):
        create_text_document("Documents/a.md", "one", home=self.home)
        with self.assertRaises(FileExistsError):
            create_text_document("Documents/a.md", "two", home=self.home)

    def test_path_traversal_is_blocked(self):
        with self.assertRaises(ValueError):
            read_text_document("../outside.txt", home=self.home)

    def test_workspace_reads_redact_secrets_and_block_secret_named_files(self):
        notes = self.home / "Documents" / "notes.txt"
        notes.write_text(
            "Public note\nPassword: super-secret-value\n"
            + "ghp_" + "A" * 32 + "\n",
            encoding="utf-8"
        )
        result = read_text_document("Documents/notes.txt", home=self.home)
        self.assertIn("Public note", result)
        self.assertNotIn("super-secret-value", result)
        self.assertNotIn("ghp_" + "A" * 32, result)
        self.assertEqual(result.count("sensitive document line omitted"), 2)
        with self.assertRaises(ValueError):
            read_text_document("Documents/api_key.txt", home=self.home)
        with self.assertRaises(ValueError):
            create_text_document("Documents/passwords.txt", "x", home=self.home)

    def test_list_folder(self):
        (self.home / "Downloads" / "x.txt").write_text("x")
        self.assertEqual(list_workspace("Downloads", home=self.home)[0]["name"], "x.txt")


class SafeBrowserDownloadNameTests(unittest.TestCase):
    def test_accepts_safe_document_names(self):
        self.assertEqual("invoice.pdf", safe_download_filename("invoice.pdf"))
        self.assertEqual("रसीदें.docx", safe_download_filename("रसीदें.docx"))

    def test_rejects_paths_control_characters_and_executable_types(self):
        for name in ("../invoice.pdf", "C:\\secret.pdf", "evil.exe", "installer.msi", "script.ps1", "package.msix", "trailing.pdf.", "bad\\nname.pdf"):
            with self.subTest(name=name):
                with self.assertRaises(ValueError):
                    safe_download_filename(name)


class LocalPasswordFieldResolutionTests(unittest.TestCase):
    class FakePasswordField:
        def __init__(self, labels=("Account password",), visible=True, enabled=True):
            self.labels = list(labels)
            self.visible = visible
            self.enabled = enabled
        def is_visible(self): return self.visible
        def is_enabled(self): return self.enabled
        def evaluate(self, _script):
            return {"labels": self.labels, "labelledBy": [], "ariaLabel": ""}

    class FakePage:
        def __init__(self, fields): self.fields = fields
        def locator(self, selector):
            if selector != 'input[type="password"]':
                raise AssertionError(selector)
            return BrowserFieldFillTests.FakeCandidates(self.fields)

    def test_password_entry_resolves_only_one_visible_exact_password_field(self):
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = self.FakePage([self.FakePasswordField()])
        self.assertIsNotNone(window.resolve_password_field("Account password"))
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_password_field("Account")
        window.page = self.FakePage([
            self.FakePasswordField(), self.FakePasswordField()
        ])
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_password_field("Account password")
        window.page = self.FakePage([self.FakePasswordField(visible=False)])
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_password_field("Account password")

class LocalOneTimeCodeFieldResolutionTests(unittest.TestCase):
    class FakeCodeField:
        def __init__(self, labels=("Verification code",), visible=True, enabled=True):
            self.labels = list(labels)
            self.visible = visible
            self.enabled = enabled
        def is_visible(self): return self.visible
        def is_enabled(self): return self.enabled
        def evaluate(self, _script):
            return {"labels": self.labels, "labelledBy": [], "ariaLabel": ""}

    class FakePage:
        def __init__(self, fields): self.fields = fields
        def locator(self, selector):
            if selector != 'input[autocomplete="one-time-code"]':
                raise AssertionError(selector)
            return BrowserFieldFillTests.FakeCandidates(self.fields)

    def test_one_time_code_resolution_requires_declared_unique_visible_field(self):
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = self.FakePage([self.FakeCodeField()])
        self.assertIsNotNone(window.resolve_one_time_code_field("Verification code"))
        window.page = self.FakePage([self.FakeCodeField(), self.FakeCodeField()])
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_one_time_code_field("Verification code")
        window.page = self.FakePage([self.FakeCodeField(visible=False)])
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_one_time_code_field("Verification code")


class BrowserFieldFillTests(unittest.TestCase):
    class FakeField:
        def __init__(self, mismatch=False):
            self.value = ""
            self.mismatch = mismatch
        def count(self):
            return 1
        @property
        def first(self):
            return self
        def is_visible(self):
            return True
        def is_enabled(self):
            return True
        def evaluate(self, _script):
            return {
                "tag": "input", "type": "text", "role": "", "ariaLabel": "",
                "ariaLabelledBy": [], "describedBy": [], "labels": ["Title"],
                "placeholder": "", "title": "", "name": "title", "id": "title",
                "context": "Release details", "readOnly": False, "disabled": False,
                "contentEditable": False
            }
        def fill(self, value, timeout=0):
            self.value = value
        def input_value(self, timeout=0):
            return "wrong" if self.mismatch else self.value

    class FakeCandidates:
        def __init__(self, fields):
            self.fields = fields
        def count(self):
            return len(self.fields)
        def nth(self, index):
            return self.fields[index]

    class FakePage:
        def __init__(self, field):
            self.fields = field if isinstance(field, list) else [field]
            self.field = self.fields[0]
        def locator(self, _selector):
            return BrowserFieldFillTests.FakeCandidates(self.fields)

    def test_field_fill_requires_exact_readback_and_never_submits(self):
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = self.FakePage(self.FakeField())
        window._show = lambda _value: None
        with patch("pc_companion.general_browser_ui.messagebox.askyesno", return_value=True):
            result = window.fill_exact_text_field("Title", "Release notes")
        self.assertIn("Verified field", result)
        self.assertEqual(window.page.field.value, "Release notes")


    def test_semantic_field_match_accepts_unique_descriptive_accessible_label(self):
        class DescriptiveField(BrowserFieldFillTests.FakeField):
            def evaluate(self, _script):
                return {
                    "tag": "input", "type": "text", "role": "", "ariaLabel": "",
                    "ariaLabelledBy": [], "describedBy": [], "labels": ["Enter your work email"],
                    "placeholder": "", "title": "", "name": "work_email", "id": "work-email",
                    "context": "Contact details", "readOnly": False, "disabled": False,
                    "contentEditable": False
                }
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = self.FakePage(DescriptiveField())
        window._show = lambda _value: None
        with patch("pc_companion.general_browser_ui.messagebox.askyesno", return_value=True):
            result = window.fill_exact_text_field("email", "team@example.org")
        self.assertIn("Verified field", result)
        self.assertEqual(window.page.field.value, "team@example.org")

    def test_sensitive_nearby_field_context_is_never_targeted(self):
        class SensitiveContextField(BrowserFieldFillTests.FakeField):
            def evaluate(self, _script):
                return {
                    "tag": "input", "type": "text", "role": "", "ariaLabel": "",
                    "ariaLabelledBy": [], "describedBy": [], "labels": ["Email"],
                    "placeholder": "", "title": "", "name": "email", "id": "email",
                    "context": "Verification code", "readOnly": False, "disabled": False,
                    "contentEditable": False
                }
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = self.FakePage(SensitiveContextField())
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_semantic_text_field("email")

    def test_ambiguous_semantic_field_match_is_rejected_without_typing(self):
        class EmailField(BrowserFieldFillTests.FakeField):
            def evaluate(self, _script):
                return {
                    "tag": "input", "type": "text", "role": "", "ariaLabel": "",
                    "ariaLabelledBy": [], "describedBy": [], "labels": ["Email address"],
                    "placeholder": "", "title": "", "name": "email", "id": "email",
                    "context": "Contact", "readOnly": False, "disabled": False,
                    "contentEditable": False
                }
        first, second = EmailField(), EmailField()
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = self.FakePage([first, second])
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_semantic_text_field("email")
        self.assertEqual(first.value, "")
        self.assertEqual(second.value, "")

    def test_declined_field_confirmation_is_not_reported_as_success(self):
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        field = self.FakeField()
        window.page = self.FakePage(field)
        window._show = lambda _value: None
        with patch("pc_companion.general_browser_ui.messagebox.askyesno", return_value=False):
            with self.assertRaisesRegex(RuntimeError, "cancelled"):
                window.fill_exact_text_field("Title", "Release notes")
        self.assertEqual(field.value, "")

    def test_generic_code_and_security_fields_are_blocked_before_confirmation(self):
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        field = self.FakeField()
        window.page = self.FakePage(field)
        for label in ("Code", "Verification code", "Security token", "Password"):
            with self.subTest(label=label), self.assertRaisesRegex(ValueError, "Sensitive"):
                window.fill_exact_text_field(label, "123456")
        self.assertEqual(field.value, "")

    def test_field_fill_reports_unverified_when_readback_differs(self):
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = self.FakePage(self.FakeField(mismatch=True))
        window._show = lambda _value: None
        with patch("pc_companion.general_browser_ui.messagebox.askyesno", return_value=True):
            with self.assertRaisesRegex(RuntimeError, "unverified"):
                window.fill_exact_text_field("Title", "Release notes")


    class FakeChoiceField:
        def __init__(self, kind="checkbox", label="Email updates", context="Preferences"):
            self.kind = kind
            self.label = label
            self.context = context
            self.checked = False
            self.selected = ""
            self.options = ["Daily", "Weekly", "Never"]
        def is_visible(self): return True
        def is_enabled(self): return True
        def evaluate(self, _script):
            return {
                "labels": [self.label], "labelledBy": [], "ariaLabel": "",
                "name": self.label.lower().replace(" ", "_"), "id": "control",
                "context": self.context, "disabled": False, "type": self.kind
            }
        def locator(self, selector):
            if selector == "option":
                return BrowserFieldFillTests.FakeOptions(self.options)
            if selector == "option:checked":
                return BrowserFieldFillTests.FakeSelectedOption(self.selected)
            raise AssertionError(selector)
        def select_option(self, label, timeout=0): self.selected = label
        def check(self, timeout=0): self.checked = True
        def uncheck(self, timeout=0): self.checked = False
        def is_checked(self): return self.checked

    class FakeOptions:
        def __init__(self, values): self.values = values
        def count(self): return len(self.values)
        def nth(self, index): return BrowserFieldFillTests.FakeOption(self.values[index])

    class FakeOption:
        def __init__(self, value): self.value = value
        def inner_text(self, timeout=0): return self.value
        def is_enabled(self): return True

    class FakeSelectedOption:
        def __init__(self, value): self.value = value
        def inner_text(self, timeout=0): return self.value

    def test_dropdown_selection_requires_confirmation_and_exact_readback(self):
        class FakePage:
            def __init__(self, field): self.field = field
            def locator(self, _selector): return BrowserFieldFillTests.FakeCandidates([self.field])
        field = self.FakeChoiceField(kind="select")
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = FakePage(field)
        with patch("pc_companion.general_browser_ui.messagebox.askyesno", return_value=True):
            result = window.set_native_choice_control("Email updates", "dropdown", "Weekly")
        self.assertIn("Verified dropdown", result)
        self.assertEqual(field.selected, "Weekly")

    def test_checkbox_change_is_confirmed_and_verified(self):
        class FakePage:
            def __init__(self, field): self.field = field
            def locator(self, _selector): return BrowserFieldFillTests.FakeCandidates([self.field])
        field = self.FakeChoiceField()
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = FakePage(field)
        with patch("pc_companion.general_browser_ui.messagebox.askyesno", return_value=True):
            result = window.set_native_choice_control("Email updates", "checkbox", "check")
        self.assertIn("Verified checkbox", result)
        self.assertTrue(field.checked)

    def test_sensitive_context_and_ambiguous_choice_controls_are_rejected(self):
        class FakePage:
            def __init__(self, fields): self.fields = fields
            def locator(self, _selector): return BrowserFieldFillTests.FakeCandidates(self.fields)
        secret = self.FakeChoiceField(label="Email", context="One-time verification code")
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = FakePage([secret])
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_semantic_choice_control("Email", "checkbox")
        first = self.FakeChoiceField()
        second = self.FakeChoiceField()
        window.page = FakePage([first, second])
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_semantic_choice_control("Email updates", "checkbox")
        self.assertFalse(first.checked)
        self.assertFalse(second.checked)

    def test_cancelled_choice_change_does_not_mutate_control(self):
        class FakePage:
            def __init__(self, field): self.field = field
            def locator(self, _selector): return BrowserFieldFillTests.FakeCandidates([self.field])
        field = self.FakeChoiceField()
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = FakePage(field)
        with patch("pc_companion.general_browser_ui.messagebox.askyesno", return_value=False):
            with self.assertRaisesRegex(RuntimeError, "cancelled"):
                window.set_native_choice_control("Email updates", "checkbox", "check")
        self.assertFalse(field.checked)


    class FakeUploadField:
        def __init__(self, visible_label=True):
            self.visible_label = visible_label
            self.files = []
        def is_enabled(self): return True
        def evaluate(self, script):
            if "Array.from(el.files" in script:
                return self.files
            return {
                "labels": [{"text": "Attach document", "visible": self.visible_label}],
                "labelledBy": [], "ariaLabel": "", "name": "attachment",
                "id": "attachment", "context": "Supporting documents", "disabled": False
            }
        def set_input_files(self, path, timeout=0):
            from pathlib import Path
            item = Path(path)
            self.files = [{"name": item.name, "size": item.stat().st_size}]

    def test_user_selected_upload_requires_confirmation_and_exact_file_readback(self):
        class FakePage:
            url = "https://example.test/upload"
            def __init__(self, field): self.field = field
            def locator(self, _selector): return BrowserFieldFillTests.FakeCandidates([self.field])
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as folder:
            selected = Path(folder) / "resume.pdf"
            selected.write_bytes(b"example document")
            field = self.FakeUploadField()
            window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
            window.page = FakePage(field)
            with patch("pc_companion.general_browser_ui.messagebox.askyesno", return_value=True):
                result = window.upload_user_selected_file("Attach document", str(selected))
            self.assertIn("Verified file selected", result)
            self.assertEqual(field.files, [{"name": "resume.pdf", "size": len(b"example document")}])

    def test_upload_rejects_unlabeled_or_ambiguous_file_inputs(self):
        class FakePage:
            url = "https://example.test/upload"
            def __init__(self, fields): self.fields = fields
            def locator(self, _selector): return BrowserFieldFillTests.FakeCandidates(self.fields)
        window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        window.page = FakePage([self.FakeUploadField(visible_label=False)])
        with self.assertRaisesRegex(RuntimeError, "visible label"):
            window.resolve_file_upload_control("Attach document")
        window.page = FakePage([self.FakeUploadField(), self.FakeUploadField()])
        with self.assertRaisesRegex(RuntimeError, "exactly one"):
            window.resolve_file_upload_control("Attach document")


class WebPageReaderTests(unittest.TestCase):
    def test_only_https(self):
        validate_page_url("https://github.com")
        with self.assertRaises(ValueError):
            validate_page_url("http://example.com")

    def test_rejects_nonstandard_ports_malformed_authorities_and_control_characters(self):
        for url in (
            "https://example.com:8443/private",
            "https://example.com:80/",
            "https://example.com:notaport/",
            "https://example.com\\n.evil/",
            "https://example.com/" + ("a" * 4100),
        ):
            with self.subTest(url=url), self.assertRaises(ValueError):
                validate_page_url(url)

        # The default HTTPS port and its explicit equivalent remain valid.
        validate_page_url("https://example.com")
        validate_page_url("https://example.com:443/path")

    def test_credentials_blocked(self):
        with self.assertRaises(ValueError):
            validate_page_url("https://user:pass@example.com")

    def test_credential_query_parameters_and_encoded_secrets_are_blocked(self):
        for url in (
            "https://example.com/?access_token=secret",
            "https://example.com/?code=secret",
            "https://example.com/?q=OTP%20123456",
            "https://example.com/#session=secret",
        ):
            with self.subTest(url=url), self.assertRaises(ValueError):
                validate_page_url(url)


    def test_page_inspection_returns_semantic_metadata_but_never_password_controls(self):
        class FakePage:
            url = "https://example.test/contact"
            def evaluate(self, _script):
                return {
                    "title": "Contact",
                    "text": "Contact our team",
                    "headings": ["Contact"],
                    "links": [],
                    "controls": [
                        {
                            "type": "email", "role": "textbox", "label": "Work email",
                            "labels": ["Work email"], "describedBy": ["Used for replies"],
                            "placeholder": "name@example.org", "name": "work_email",
                            "id": "work-email", "context": "Contact details",
                            "editable": True, "required": True, "disabled": False, "readOnly": False
                        },
                        {
                            "type": "password", "role": "textbox", "label": "Password",
                            "labels": ["Password"], "placeholder": "", "name": "password",
                            "id": "password", "context": "Sign in",
                            "editable": True, "required": True, "disabled": False, "readOnly": False
                        },
                        {
                            "type": "select", "role": "select", "label": "Country",
                            "labels": ["Country"], "placeholder": "", "name": "country",
                            "id": "country", "context": "Profile", "options": ["India", "Canada", "OTP"],
                            "editable": False, "required": True, "disabled": False, "readOnly": False
                        },
                        {
                            "type": "checkbox", "role": "checkbox", "label": "Email updates",
                            "labels": ["Email updates"], "placeholder": "", "name": "email_updates",
                            "id": "email-updates", "context": "Preferences", "checked": True,
                            "editable": False, "required": False, "disabled": False, "readOnly": False
                        }
                    ]
                }
        with patch("pc_companion.web_page_reader.validate_page_url"):
            result = inspect_page(FakePage())
        self.assertEqual(len(result["controls"]), 1)
        field = result["controls"][0]
        self.assertEqual(field["label"], "Work email")
        self.assertEqual(field["role"], "textbox")
        self.assertEqual(field["placeholder"], "name@example.org")
        self.assertTrue(field["required"])
        self.assertTrue(field["editable"])
        self.assertNotIn("Password", str(result["controls"]))
        select = next(item for item in result["controls"] if item["type"] == "select")
        self.assertEqual(select["options"], ["India", "Canada"])
        checkbox = next(item for item in result["controls"] if item["type"] == "checkbox")
        self.assertTrue(checkbox["checked"])

    def test_sensitive_text_redacted(self):
        self.assertIn("omitted", _clean_text("Password: mysecret"))
        self.assertIn("omitted", _clean_text("Authorization: Bearer abc123"))
        self.assertIn("omitted", _clean_text("API key: sk-live-example"))

    def test_token_like_values_and_url_query_parameters_are_redacted(self):
        self.assertIn("sensitive token omitted", _clean_text("ghp_" + "A" * 32))
        class FakePage:
            url = "https://github.com/org/repo?access_token=secret#settings"
            def evaluate(self, _script):
                return {
                    "title": "Repository",
                    "text": "Public project overview",
                    "headings": ["Overview"],
                    "links": [{"text": "Settings", "href": "https://github.com/org/repo/settings?token=secret"}],
                    "controls": [],
                }
        with self.assertRaises(ValueError):
            inspect_page(FakePage())

    def test_generic_browser_clicks_block_mutations_and_social_actions(self):
        for label in ("Send", "Submit", "Like", "Share", "Comment", "Follow", "Delete", "Publish", "Deploy", "Merge", "Login", "Place order", "भुगतान", "जारी रखें"):
            self.assertFalse(is_safe_click_label(label), label)
        for label in ("Settings", "Open dashboard", "Continue", "Next", "OK", "Apply", "Save", "Create folder"):
            self.assertTrue(is_safe_click_label(label), label)


class BrowserOriginPinGuardTests(unittest.TestCase):
    class FakeRequest:
        def __init__(self, url):
            self.url = url

    class FakeRoute:
        def __init__(self, url):
            self.request = BrowserOriginPinGuardTests.FakeRequest(url)
            self.aborted = False
            self.continued = False

        def abort(self):
            self.aborted = True

        def continue_(self):
            self.continued = True

    def setUp(self):
        self.window = GeneralBrowserWindow.__new__(GeneralBrowserWindow)
        self.window._pinned_host = "example.test"
        self.window._pinned_port = 443

    def test_same_pinned_https_origin_is_allowed(self):
        route = self.FakeRoute("https://example.test/docs/page")
        self.window._guard_request(route, route.request)
        self.assertTrue(route.continued)
        self.assertFalse(route.aborted)

    def test_cross_origin_host_is_aborted(self):
        route = self.FakeRoute("https://attacker.test/collect")
        self.window._guard_request(route, route.request)
        self.assertTrue(route.aborted)
        self.assertFalse(route.continued)

    def test_same_host_different_port_is_aborted(self):
        route = self.FakeRoute("https://example.test:8443/private")
        self.window._guard_request(route, route.request)
        self.assertTrue(route.aborted)
        self.assertFalse(route.continued)

    def test_non_https_request_is_aborted(self):
        route = self.FakeRoute("http://example.test/insecure")
        self.window._guard_request(route, route.request)
        self.assertTrue(route.aborted)
        self.assertFalse(route.continued)

    def test_credentialed_cross_origin_request_is_aborted(self):
        route = self.FakeRoute("https://user:pass@example.test/private")
        self.window._guard_request(route, route.request)
        self.assertTrue(route.aborted)
        self.assertFalse(route.continued)


if __name__ == "__main__":
    unittest.main()
