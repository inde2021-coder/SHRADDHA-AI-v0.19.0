import unittest
from pc_companion.universal_task_planner import plan_command


class GitInspectionPlanningTests(unittest.TestCase):
    def test_requires_explicit_absolute_repository_path(self):
        plan = plan_command("inspect git repository C:\\\\work\\\\shraddha", "git_plan_000001")
        self.assertEqual(plan.steps[0].capability, "git.inspect")
        self.assertEqual(plan.steps[0].action, "inspect_repository")
        with self.assertRaises(ValueError):
            plan_command("inspect git repository shraddha", "git_plan_000002")


if __name__ == "__main__":
    unittest.main()
