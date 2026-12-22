import unittest
from pathlib import Path
from pc_companion.git_inspection_adapter import GitInspectionAdapter


class GitInspectionAdapterTests(unittest.TestCase):
    def test_adapter_only_accepts_inspection_and_verifies_read_only_result(self):
        adapter = GitInspectionAdapter(lambda path: {
            "mode": "read_only_local_git_inspection",
            "repository": str(path),
            "mutations_performed": False,
            "network_access": False,
        })
        step = {"action": "inspect_repository", "target": str(Path.cwd())}
        before = adapter.observe(step)
        result = adapter.execute(step, before)
        self.assertTrue(adapter.verify(step, before, result))
        with self.assertRaises(ValueError):
            adapter.observe({"action": "run_shell", "target": str(Path.cwd())})

    def test_rejects_forged_observation(self):
        adapter = GitInspectionAdapter(lambda path: {})
        with self.assertRaises(ValueError):
            adapter.execute({"action": "inspect_repository"}, {"read_only": False})


if __name__ == "__main__":
    unittest.main()
