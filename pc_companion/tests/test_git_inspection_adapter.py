import unittest

from pc_companion.git_inspection_adapter import GitInspectionAdapter


class GitInspectionAdapterTests(unittest.TestCase):
    def test_only_inspection_action_is_supported(self):
        adapter = GitInspectionAdapter(lambda path: {})
        with self.assertRaisesRegex(ValueError, "unsupported_git_inspection_action"):
            adapter.observe({"action": "commit", "target": "/tmp/repo"})

    def test_requires_explicit_existing_directory(self):
        adapter = GitInspectionAdapter(lambda path: {})
        with self.assertRaises((ValueError, FileNotFoundError)):
            adapter.observe({"action": "inspect_repository", "target": ""})

    def test_verification_requires_read_only_result_contract(self):
        adapter = GitInspectionAdapter(lambda path: {})
        before = {"repository": "/repo"}
        good = {"mode": "read_only_local_git_inspection", "repository": "/repo",
                "mutations_performed": False, "network_access": False}
        self.assertTrue(adapter.verify({}, before, good))
        bad = dict(good, mutations_performed=True)
        self.assertFalse(adapter.verify({}, before, bad))


if __name__ == "__main__":
    unittest.main()
