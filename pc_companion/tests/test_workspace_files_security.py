import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path

from pc_companion.approved_paths import copy_or_move_user_file, find_user_files
from pc_companion.workspace_files import create_text_document, list_workspace, read_text_document


class WorkspaceSensitivePathTests(unittest.TestCase):
    def _home(self, directory):
        home = Path(directory)
        for folder in ("Documents", "Downloads", "Desktop"):
            (home / folder).mkdir()
        return home

    def test_read_rejects_sensitive_parent_directory(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            secret_dir = home / "Documents" / "passwords"
            secret_dir.mkdir()
            (secret_dir / "notes.txt").write_text("ordinary-looking note", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "secret-named paths"):
                read_text_document("Documents/passwords/notes.txt", home=home)

    def test_create_rejects_sensitive_parent_directory(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            (home / "Documents" / "api_keys").mkdir()
            with self.assertRaisesRegex(ValueError, "secret-named paths"):
                create_text_document(
                    "Documents/api_keys/notes.txt", "not a credential", home=home
                )

    def test_read_rejects_sensitive_leaf_filename(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            (home / "Documents" / "backup-secrets.txt").write_text("private", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "secret-named paths"):
                read_text_document("Documents/backup-secrets.txt", home=home)

    def test_windows_separators_are_checked_in_every_path_component(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            secret_dir = home / "Downloads" / "recovery_phrase"
            secret_dir.mkdir()
            (secret_dir / "readme.txt").write_text("ordinary-looking note", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "secret-named paths"):
                read_text_document(r"Downloads\recovery_phrase\readme.txt", home=home)

    def test_listing_hides_sensitive_entries(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            documents = home / "Documents"
            (documents / "passwords").mkdir()
            (documents / "api_keys.txt").write_text("private", encoding="utf-8")
            (documents / "meeting-notes.txt").write_text("ordinary", encoding="utf-8")
            names = {item["name"] for item in list_workspace("Documents", home=home)}
            self.assertEqual(names, {"meeting-notes.txt"})

    def test_listing_rejects_benign_symlink_to_sensitive_folder(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            secret_dir = home / "Documents" / "passwords"
            secret_dir.mkdir()
            alias = home / "Documents" / "shared"
            try:
                alias.symlink_to(secret_dir, target_is_directory=True)
            except (OSError, NotImplementedError):
                self.skipTest("Directory symlinks are unavailable.")
            with self.assertRaisesRegex(ValueError, "secret-named paths"):
                list_workspace("Documents/shared", home=home)

    def test_listing_rejects_sensitive_parent_folder(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            secret_dir = home / "Documents" / "bank-records"
            secret_dir.mkdir()
            with self.assertRaisesRegex(ValueError, "secret-named paths"):
                list_workspace("Documents/bank-records", home=home)

    def test_file_search_bounds_single_directory_before_materializing_all_entries(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            root = home / "Documents"
            visited_entries = []

            class FakeEntry:
                def __init__(self, index):
                    self.name = f"empty-{index}"
                    self.path = str(root / self.name)

                def is_symlink(self):
                    return False

                def is_dir(self, follow_symlinks=False):
                    return False

                def is_file(self, follow_symlinks=False):
                    return False

            class FakeScandir:
                def __enter__(self):
                    return self

                def __exit__(self, *args):
                    return False

                def __iter__(self):
                    for index in range(20_000):
                        visited_entries.append(index)
                        yield FakeEntry(index)

            with patch("pc_companion.approved_paths.os.scandir", return_value=FakeScandir()):
                self.assertEqual(find_user_files("missing", home=home), [])
            self.assertLessEqual(len(visited_entries), 10_000)

    def test_file_transfer_accepts_single_windows_path_separators(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            source = home / "Documents" / "source.txt"
            source.write_text("transfer payload", encoding="utf-8")
            result = copy_or_move_user_file(
                r"Documents\source.txt",
                r"Downloads\copy.txt",
                home=home,
            )
            self.assertIn("Copied source.txt", result)
            self.assertEqual((home / "Downloads" / "copy.txt").read_text(encoding="utf-8"), "transfer payload")
            self.assertTrue(source.exists())

    def test_file_move_accepts_windows_paths_and_removes_source_only_after_verification(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            source = home / "Documents" / "move-me.txt"
            source.write_bytes(b"verified move payload")
            copy_or_move_user_file(
                r"Documents\move-me.txt",
                r"Desktop\moved.txt",
                move=True,
                home=home,
            )
            self.assertFalse(source.exists())
            self.assertEqual((home / "Desktop" / "moved.txt").read_bytes(), b"verified move payload")

    def test_normal_workspace_document_remains_available(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            created = create_text_document(
                "Documents/meeting-notes.txt", "Meeting at 10 AM", home=home
            )
            self.assertTrue(created["verified"])
            self.assertEqual(
                read_text_document("Documents/meeting-notes.txt", home=home),
                "Meeting at 10 AM",
            )


if __name__ == "__main__":
    unittest.main()
