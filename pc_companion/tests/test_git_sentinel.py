import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from pc_companion.git_sentinel import GitInspectionError, inspect_git_workspace


class GitSentinelTests(unittest.TestCase):
    def test_only_allowlisted_read_only_git_commands_run(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder).resolve()
            calls = []
            class Result:
                returncode = 0
                stdout = str(root) + "\\n"
            def runner(command, **kwargs):
                calls.append(command)
                result = Result()
                if "rev-parse" not in command:
                    result.stdout = "safe summary"
                return result
            with patch("pc_companion.git_sentinel.shutil.which", return_value="/usr/bin/git"):
                result = inspect_git_workspace(root, runner=runner)
            self.assertEqual(len(calls), 4)
            self.assertTrue(all(command[0] == "/usr/bin/git" for command in calls))
            self.assertTrue(all(not any(word in {"push", "pull", "commit", "checkout", "stash"} for word in command) for command in calls))
            self.assertFalse(result["mutations_performed"])
            self.assertFalse(result["network_access"])

    def test_rejects_subdirectory_and_invalid_timeout(self):
        with tempfile.TemporaryDirectory() as folder:
            nested = Path(folder) / "nested"
            nested.mkdir()
            with self.assertRaises(ValueError):
                inspect_git_workspace(folder, timeout=0)
            with patch("pc_companion.git_sentinel.shutil.which", return_value="/usr/bin/git"):
                def runner(command, **kwargs):
                    class Result: returncode=0; stdout=str(Path(folder).resolve())
                    return Result()
                with self.assertRaises(GitInspectionError):
                    inspect_git_workspace(nested, runner=runner)


if __name__ == "__main__":
    unittest.main()
