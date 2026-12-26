import json
import tempfile
import unittest
from pathlib import Path

from pc_companion.website_profiles import WebsiteProfileStore


class WebsiteProfileStoreTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.store = WebsiteProfileStore(Path(self.temp.name) / "website-profiles.json")

    def tearDown(self):
        self.temp.cleanup()

    def test_saves_named_https_profile_without_query_or_fragment(self):
        self.assertTrue(self.store.save(
            "Work dashboard",
            "https://example.com/dashboard?customer=private#overview",
        ))
        self.assertEqual(
            self.store.get("work dashboard"),
            {"name": "Work dashboard", "url": "https://example.com/dashboard"},
        )

    def test_updates_existing_profile_case_insensitively(self):
        self.assertTrue(self.store.save("Mail", "https://mail.google.com/"))
        self.assertTrue(self.store.save("MAIL", "https://outlook.office.com/mail/"))
        profiles = self.store.all()
        self.assertEqual(len(profiles), 1)
        self.assertEqual(profiles[0]["name"], "MAIL")
        self.assertEqual(profiles[0]["url"], "https://outlook.office.com/mail/")

    def test_rejects_http_credentials_sensitive_routes_and_unsafe_names(self):
        for url in (
            "http://example.com/",
            "https://user:pass@example.com/",
            "https://example.com/password/reset",
            "https://example.com/checkout",
            "https://example.com/oauth/callback",
        ):
            with self.subTest(url=url):
                self.assertFalse(self.store.save("Unsafe", url))
        for name in ("", "../profile", "bad/name", "bad\\name", "x" * 49, "bad\nname"):
            with self.subTest(name=name):
                self.assertFalse(self.store.save(name, "https://example.com/"))
        self.assertEqual(self.store.all(), ())

    def test_profile_count_is_bounded_but_existing_names_can_be_updated(self):
        for index in range(30):
            self.assertTrue(self.store.save(f"site-{index}", f"https://site-{index}.example/"))
        self.assertFalse(self.store.save("site-30", "https://site-30.example/"))
        self.assertTrue(self.store.save("site-0", "https://updated.example/"))
        self.assertEqual(len(self.store.all()), 30)

    def test_removes_only_the_selected_profile(self):
        self.store.save("Mail", "https://mail.google.com/")
        self.store.save("Social", "https://www.instagram.com/")
        self.assertTrue(self.store.remove("mail"))
        self.assertIsNone(self.store.get("Mail"))
        self.assertEqual([item["name"] for item in self.store.all()], ["Social"])

    def test_corrupt_or_unsafe_persisted_profile_data_is_rejected(self):
        self.store.path.write_text(
            json.dumps({"version": 1, "profiles": [{"name": "unsafe", "url": "https://example.com/checkout"}]}),
            encoding="utf-8",
        )
        with self.assertRaises(ValueError):
            self.store.all()

    def test_rejects_symlinked_storage_file(self):
        target = Path(self.temp.name) / "target.json"
        target.write_text(json.dumps({"version": 1, "profiles": []}), encoding="utf-8")
        link = Path(self.temp.name) / "link.json"
        try:
            link.symlink_to(target)
        except (OSError, NotImplementedError):
            self.skipTest("Symlinks are unavailable on this platform.")
        with self.assertRaises(ValueError):
            WebsiteProfileStore(link)


if __name__ == "__main__":
    unittest.main()
