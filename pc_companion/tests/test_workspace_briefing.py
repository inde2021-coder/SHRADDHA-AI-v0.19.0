import unittest

from pc_companion.workspace_briefing import WorkspaceBriefing


class WorkspaceBriefingTests(unittest.TestCase):
    def setUp(self):
        self.calls = []
        self.status = {
            "platform": "Windows",
            "cpu": {"usage_percent": 12.5, "logical_cores": 8},
            "memory": {"usage_percent": 41.0, "available_bytes": 8_000_000},
            "battery": {"percent": 90, "plugged_in": True},
            "gpu": {"available": True, "summary": "GPU model and telemetry"},
            "temperature": {"available": False},
            "processes": ["private-process"],
            "active_window_title": "private document title",
            "clipboard": "private clipboard",
        }

    def reader(self):
        self.calls.append("read")
        return self.status

    def test_requires_explicit_approval_before_reading_hardware(self):
        briefing = WorkspaceBriefing(self.reader, clock=lambda: 1_700_000_000)
        with self.assertRaisesRegex(PermissionError, "explicit_user_approval_required"):
            briefing.capture()
        self.assertEqual(self.calls, [])

    def test_returns_only_aggregate_read_only_telemetry(self):
        briefing = WorkspaceBriefing(self.reader, clock=lambda: 1_700_000_000)
        result = briefing.capture(user_approved=True, profile="research")
        self.assertEqual(result["workspace_profile"], "research")
        self.assertEqual(result["capture_mode"], "one_shot_read_only")
        self.assertFalse(result["background_monitoring"])
        self.assertFalse(result["activity_history_saved"])
        self.assertEqual(result["hardware"]["cpu"]["usage_percent"], 12.5)
        self.assertTrue(result["hardware"]["gpu"]["available"])
        self.assertNotIn("processes", result)
        self.assertNotIn("active_window_title", result)
        self.assertNotIn("clipboard", result)
        self.assertNotIn("summary", result["hardware"]["gpu"])
        self.assertEqual(self.calls, ["read"])

    def test_hardware_can_be_omitted_without_calling_provider(self):
        briefing = WorkspaceBriefing(self.reader)
        result = briefing.capture(user_approved=True, profile="creative", include_hardware=False)
        self.assertEqual(result["workspace_profile"], "creative")
        self.assertNotIn("hardware", result)
        self.assertEqual(self.calls, [])

    def test_unknown_profile_and_invalid_consent_are_rejected(self):
        briefing = WorkspaceBriefing(self.reader)
        with self.assertRaisesRegex(ValueError, "unknown_workspace_profile"):
            briefing.capture(user_approved=True, profile="gaming")
        with self.assertRaisesRegex(ValueError, "invalid_hardware_consent"):
            briefing.capture(user_approved=True, include_hardware=1)
        self.assertEqual(self.calls, [])

    def test_invalid_hardware_response_fails_closed(self):
        briefing = WorkspaceBriefing(lambda: None)
        with self.assertRaisesRegex(RuntimeError, "hardware_status_unavailable"):
            briefing.capture(user_approved=True)


if __name__ == "__main__":
    unittest.main()
