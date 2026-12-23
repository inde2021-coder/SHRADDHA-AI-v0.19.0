import unittest

from pc_companion.universal_task_planner import plan_command


class GitInspectionPlanningTests(unittest.TestCase):
    def test_english_absolute_path_creates_read_only_capability_plan(self):
        plan = plan_command("inspect git repository /tmp/sample-repo", "request_git_001")
        self.assertEqual(len(plan.steps), 1)
        step = plan.steps[0]
        self.assertEqual(step.capability, "git.inspect")
        self.assertEqual(step.action, "inspect_repository")
        self.assertEqual(step.target, "/tmp/sample-repo")
        self.assertFalse(plan.requires_confirmation)

    def test_relative_path_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "absolute_repository_path_required"):
            plan_command("check git repository ./sample-repo", "request_git_002")

    def test_unrelated_command_is_not_misclassified(self):
        with self.assertRaisesRegex(ValueError, "unsupported_or_ambiguous_command"):
            plan_command("commit all changes", "request_git_003")


if __name__ == "__main__":
    unittest.main()
