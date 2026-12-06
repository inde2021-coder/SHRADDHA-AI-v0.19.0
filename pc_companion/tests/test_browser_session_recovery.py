import json
import tempfile
import unittest
from pathlib import Path

from pc_companion.browser_session_recovery import BrowserSessionRecovery


class BrowserSessionRecoveryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.store = BrowserSessionRecovery(Path(self.temp.name) / "recovery.json")

    def tearDown(self):
        self.temp.cleanup()

    def test_records_only_https_origin_and_path(self):
        self.assertTrue(self.store.record("https://example.com/dashboard?search=private#section"))
        self.assertEqual(self.store.recent_pages(), ("https://example.com/dashboard",))

    def test_previous_page_returns_last_distinct_safe_route(self):
        self.store.record("https://example.com/home")
        self.store.record("https://example.com/customers")
        self.store.record("https://example.com/invoices")
        self.assertEqual(
            self.store.previous_page("https://example.com/invoices?tab=recent"),
            "https://example.com/customers"
        )

    def test_refuses_non_https_credentials_and_sensitive_routes(self):
        for url in (
            "http://example.com/",
            "https://user:pass@example.com/",
            "https://example.com/password/reset",
            "https://example.com/checkout",
            "https://example.com/oauth/callback",
        ):
            with self.subTest(url=url):
                self.assertFalse(self.store.record(url))
        self.assertEqual(self.store.recent_pages(), ())

    def test_encoded_sensitive_routes_and_identifier_paths_are_not_saved(self):
        for url in (
            "https://example.com/%70assword/reset",
            "https://example.com/users/123456",
            "https://example.com/items/0123456789abcdef0123456789abcdef",
        ):
            with self.subTest(url=url):
                self.assertFalse(self.store.record(url))
        self.assertEqual(self.store.recent_pages(), ())

    def test_corrupt_or_unsafe_persisted_data_is_rejected(self):
        self.store.path.write_text(
            json.dumps({"version": 1, "pages": ["https://example.com/otp?code=123456"]}),
            encoding="utf-8"
        )
        with self.assertRaises(ValueError):
            self.store.recent_pages()

    def test_history_is_bounded_and_deduplicated(self):
        for index in range(30):
            self.store.record(f"https://example.com/page-{index}")
        self.assertEqual(len(self.store.recent_pages()), 20)
        self.store.record("https://example.com/page-29?fresh=1")
        self.assertEqual(len(self.store.recent_pages()), 20)
        self.assertEqual(self.store.recent_pages()[0], "https://example.com/page-29")

    def test_rejects_symlinked_storage_file(self):
        target = Path(self.temp.name) / "target.json"
        target.write_text('{"version":1,"pages":[]}', encoding="utf-8")
        link = Path(self.temp.name) / "link.json"
        try:
            link.symlink_to(target)
        except (OSError, NotImplementedError):
            self.skipTest("Symlinks are unavailable on this platform.")
        with self.assertRaises(ValueError):
            BrowserSessionRecovery(link)


if __name__ == "__main__":
    unittest.main()
