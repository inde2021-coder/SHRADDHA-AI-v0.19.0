import tempfile
import unittest
from pathlib import Path

from pc_companion.workspace_files import (
    copy_workspace_file, create_text_document, create_workspace_folder,
    delete_workspace_file, list_workspace, move_workspace_file,
    read_text_document, rename_workspace_item,
)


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


class WorkspaceMutationTests(unittest.TestCase):
    def _home(self, directory):
        home = Path(directory)
        for folder in ("Documents", "Downloads", "Desktop"):
            (home / folder).mkdir()
        return home

    def test_mutations_require_explicit_confirmation(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            with self.assertRaises(PermissionError):
                create_workspace_folder("Documents/new", home=home)
            with self.assertRaises(PermissionError):
                delete_workspace_file("Documents/missing.txt", confirmed=False, home=home)

    def test_create_rename_copy_move_and_delete_are_verified(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            create_workspace_folder("Documents/Projects", confirmed=True, home=home)
            created = create_text_document(
                "Documents/Projects/notes.txt", "safe notes", home=home
            )
            self.assertTrue(created["verified"])

            renamed = rename_workspace_item(
                "Documents/Projects/notes.txt", "meeting.txt", confirmed=True, home=home
            )
            self.assertTrue(renamed["verified"])
            self.assertEqual(
                read_text_document("Documents/Projects/meeting.txt", home=home), "safe notes"
            )

            copied = copy_workspace_file(
                "Documents/Projects/meeting.txt", "Downloads/meeting-copy.txt",
                confirmed=True, home=home
            )
            self.assertTrue(copied["verified"])
            self.assertEqual(
                (home / "Downloads" / "meeting-copy.txt").read_text(encoding="utf-8"),
                "safe notes"
            )

            moved = move_workspace_file(
                "Downloads/meeting-copy.txt", "Desktop/meeting-moved.txt",
                confirmed=True, home=home
            )
            self.assertTrue(moved["moved"])
            self.assertTrue(moved["source_removed"])
            self.assertFalse((home / "Downloads" / "meeting-copy.txt").exists())

            deleted = delete_workspace_file(
                "Desktop/meeting-moved.txt", confirmed=True, home=home
            )
            self.assertTrue(deleted["verified"])
            self.assertFalse((home / "Desktop" / "meeting-moved.txt").exists())

    def test_copy_refuses_overwrite_and_sensitive_paths(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            (home / "Documents" / "source.txt").write_text("hello", encoding="utf-8")
            (home / "Downloads" / "existing.txt").write_text("keep", encoding="utf-8")
            with self.assertRaises(FileExistsError):
                copy_workspace_file(
                    "Documents/source.txt", "Downloads/existing.txt",
                    confirmed=True, home=home
                )
            with self.assertRaisesRegex(ValueError, "secret-named paths"):
                create_workspace_folder("Documents/password-vault", confirmed=True, home=home)

    def test_delete_refuses_directories(self):
        with tempfile.TemporaryDirectory() as directory:
            home = self._home(directory)
            (home / "Documents" / "folder").mkdir()
            with self.assertRaisesRegex(ValueError, "Only a regular file"):
                delete_workspace_file("Documents/folder", confirmed=True, home=home)


if __name__ == "__main__":
    unittest.main()
