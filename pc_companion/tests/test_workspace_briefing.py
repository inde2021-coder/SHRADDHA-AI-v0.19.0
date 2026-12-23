import unittest
from pc_companion.workspace_briefing import WorkspaceBriefing

class WorkspaceBriefingTests(unittest.TestCase):
    def setUp(self):
        self.calls = []
        self.status = {
            "platform": "Windows", "cpu": {"usage_percent": 12.5},
            "memory": {"usage_percent": 41.0}, "battery": {"percent": 90},
            "gpu": {"available": True, "summary": "private GPU detail"},
            "temperature": {"available": False}, "processes": ["private"],
            "active_window_title": "private title", "clipboard": "private clipboard",
        }
    def reader(self):
        self.calls.append("read")
        return self.status
    def test_requires_explicit_approval_before_hardware_read(self):
        briefing = WorkspaceBriefing(self.reader)
        with self.assertRaisesRegex(PermissionError, "explicit_user_approval_required"):
            briefing.capture()
        self.assertEqual([], self.calls)
    def test_returns_only_aggregate_read_only_telemetry(self):
        briefing = WorkspaceBriefing(self.reader, clock=lambda: 1700000000)
        result = briefing.capture(user_approved=True, profile="research")
        self.assertEqual("research", result["workspace_profile"])
        self.assertFalse(result["background_monitoring"])
        self.assertFalse(result["activity_history_saved"])
        self.assertEqual(12.5, result["hardware"]["cpu"]["usage_percent"])
        self.assertTrue(result["hardware"]["gpu"]["available"])
        self.assertNotIn("processes", result)
        self.assertNotIn("active_window_title", result)
        self.assertNotIn("clipboard", result)
        self.assertNotIn("summary", result["hardware"]["gpu"])
        self.assertEqual(["read"], self.calls)
    def test_hardware_can_be_omitted(self):
        result = WorkspaceBriefing(self.reader).capture(
            user_approved=True, profile="creative", include_hardware=False)
        self.assertNotIn("hardware", result)
        self.assertEqual([], self.calls)
    def test_unknown_profile_and_invalid_consent_are_rejected(self):
        briefing = WorkspaceBriefing(self.reader)
        with self.assertRaisesRegex(ValueError, "unknown_workspace_profile"):
            briefing.capture(user_approved=True, profile="gaming")
        with self.assertRaisesRegex(ValueError, "invalid_hardware_consent"):
            briefing.capture(user_approved=True, include_hardware=1)
        self.assertEqual([], self.calls)
    def test_invalid_hardware_response_fails_closed(self):
        with self.assertRaisesRegex(RuntimeError, "hardware_status_unavailable"):
            WorkspaceBriefing(lambda: None).capture(user_approved=True)

if __name__ == "__main__":
    unittest.main()
