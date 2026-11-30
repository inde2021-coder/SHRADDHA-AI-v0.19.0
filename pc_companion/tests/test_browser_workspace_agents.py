import tempfile
import unittest
from pathlib import Path

from pc_companion.workspace_files import create_text_document, read_text_document, list_workspace
from pc_companion.web_page_reader import validate_page_url, _clean_text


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

    def test_overwrite_is_blocked(self):
        create_text_document("Documents/a.md", "one", home=self.home)
        with self.assertRaises(FileExistsError):
            create_text_document("Documents/a.md", "two", home=self.home)

    def test_path_traversal_is_blocked(self):
        with self.assertRaises(ValueError):
            read_text_document("../outside.txt", home=self.home)

    def test_list_folder(self):
        (self.home / "Downloads" / "x.txt").write_text("x")
        self.assertEqual(list_workspace("Downloads", home=self.home)[0]["name"], "x.txt")


class WebPageReaderTests(unittest.TestCase):
    def test_only_https(self):
        validate_page_url("https://github.com")
        with self.assertRaises(ValueError):
            validate_page_url("http://example.com")

    def test_credentials_blocked(self):
        with self.assertRaises(ValueError):
            validate_page_url("https://user:pass@example.com")

    def test_sensitive_text_redacted(self):
        self.assertIn("omitted", _clean_text("Password: mysecret"))


if __name__ == "__main__":
    unittest.main()
