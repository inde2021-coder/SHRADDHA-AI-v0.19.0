import subprocess
import tempfile
import unittest
from pathlib import Path

from pc_companion.git_sentinel import GitInspectionError, inspect_git_workspace


def git(cwd, *args):
    return subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True, check=True)


class ReadOnlyGitSentinelTests(unittest.TestCase):
    def make_repo(self, root):
        git(root, "init", "-q")
        git(root, "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
            "commit", "--allow-empty", "-m", "initial")
        return root

    def test_reports_local_status_diff_and_history_without_mutating_repository(self):
        with tempfile.TemporaryDirectory() as temp:
            root = self.make_repo(Path(temp))
            before = git(root, "rev-parse", "HEAD").stdout.strip()
            result = inspect_git_workspace(root)
            after = git(root, "rev-parse", "HEAD").stdout.strip()
            self.assertEqual(before, after)
            self.assertEqual(result["mode"], "read_only_local_git_inspection")
            self.assertFalse(result["network_access"])
            self.assertFalse(result["mutations_performed"])
            self.assertIn("initial", result["recent_commits"])

    def test_requires_explicit_repository_root_not_nested_subdirectory(self):
        with tempfile.TemporaryDirectory() as temp:
            root = self.make_repo(Path(temp))
            nested = root / "nested"
            nested.mkdir()
            with self.assertRaisesRegex(GitInspectionError, "repository_root_must_be_selected_explicitly"):
                inspect_git_workspace(nested)

    def test_rejects_non_repository_path(self):
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaises(GitInspectionError):
                inspect_git_workspace(Path(temp))

    def test_rejects_invalid_timeout(self):
        with tempfile.TemporaryDirectory() as temp:
            root = self.make_repo(Path(temp))
            with self.assertRaisesRegex(ValueError, "invalid_git_inspection_timeout"):
                inspect_git_workspace(root, timeout=60)

    def test_command_timeout_fails_closed(self):
        with tempfile.TemporaryDirectory() as temp:
            root = self.make_repo(Path(temp))
            def timeout_runner(*args, **kwargs):
                raise subprocess.TimeoutExpired(args[0], kwargs.get("timeout"))
            with self.assertRaisesRegex(GitInspectionError, "git_inspection_command_failed"):
                inspect_git_workspace(root, runner=timeout_runner)


if __name__ == "__main__":
    unittest.main()
