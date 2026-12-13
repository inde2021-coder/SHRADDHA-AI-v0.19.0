import io
import subprocess
import sys
import types
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path

from proactive_presence import PresenceStore, build_proactive_return_payload, is_quiet_hours, show_presence_notification, windows_fullscreen_focus, windows_idle_seconds, is_meeting_process_name, windows_meeting_app_active


class FakeClock:
    def __init__(self, value=1000.0):
        self.value = value
    def __call__(self):
        return self.value


class ProactiveReturnPayloadTests(unittest.TestCase):
    def test_payload_has_bounded_prompt_timestamp_and_unique_request_id(self):
        first = build_proactive_return_payload(1_800_000_000_000)
        second = build_proactive_return_payload(1_800_000_000_000)
        self.assertEqual(first["createdAt"], 1_800_000_000_000)
        self.assertIn("selected language (Hindi or English)", first["prompt"])
        self.assertIn("explicitly saved memory", first["prompt"])
        self.assertIn("greet neutrally", first["prompt"])
        self.assertIn("Do not infer where the user was", first["prompt"])
        self.assertRegex(first["requestId"], r"^[0-9a-f]{32}$")
        self.assertNotEqual(first["requestId"], second["requestId"])

    def test_payload_rejects_invalid_timestamp_and_prompt(self):
        for timestamp in (0, -1, True, "123"):
            with self.subTest(timestamp=timestamp), self.assertRaises(ValueError):
                build_proactive_return_payload(timestamp)
        with self.assertRaises(ValueError):
            build_proactive_return_payload(1_800_000_000_000, " ")
        with self.assertRaises(ValueError):
            build_proactive_return_payload(1_800_000_000_000, "x" * 1201)


class PresenceStoreTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.store = PresenceStore(Path(self.tmp.name) / "presence.sqlite3", self.clock)

    def tearDown(self):
        self.tmp.cleanup()

    def test_opt_in_is_off_by_default(self):
        self.assertEqual(self.store.evaluate(idle_seconds=0).reason, "opt_in_disabled")

    def test_idle_then_return_triggers_once(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 180
        decision = self.store.evaluate(idle_seconds=0)
        self.assertTrue(decision.should_notify)
        self.assertEqual(decision.reason, "short_return")

    def test_quiet_and_focus_suppress_notification(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 180
        self.assertFalse(self.store.evaluate(idle_seconds=0, quiet_hours=True).should_notify)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 180
        self.assertFalse(self.store.evaluate(idle_seconds=0, focus_suppressed=True).should_notify)

    def test_cooldown_and_daily_cap(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 180
        self.assertTrue(self.store.evaluate(idle_seconds=0, cooldown_seconds=60).should_notify)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 180
        self.assertEqual(
            self.store.evaluate(idle_seconds=0, cooldown_seconds=3600).reason,
            "cooldown_or_clock_rollback",
        )

    def test_settings_persist_and_validate(self):
        settings = self.store.get_settings()
        self.assertEqual(settings["away_after_seconds"], 120)
        settings.update({
            "away_after_seconds": 180,
            "long_absence_hours": 72,
            "cooldown_seconds": 900,
            "daily_limit": 2,
            "quiet_start": "21:30",
            "quiet_end": "07:30",
            "paused": False,
            "focus_suppressed": True,
        })
        self.store.save_settings(settings)
        reopened = PresenceStore(Path(self.tmp.name) / "presence.sqlite3", self.clock)
        self.assertEqual(reopened.get_settings()["away_after_seconds"], 180)
        self.assertEqual(reopened.get_settings()["long_absence_hours"], 72)
        self.assertTrue(reopened.get_settings()["focus_suppressed"])
        with self.assertRaises(ValueError):
            reopened.save_settings({**settings, "away_after_seconds": 20})

    def test_paired_activity_sharing_is_off_by_default_and_persists(self):
        self.assertFalse(self.store.get_settings()["share_activity"])
        settings = self.store.get_settings()
        settings["share_activity"] = True
        self.store.save_settings(settings)
        reopened = PresenceStore(Path(self.tmp.name) / "presence.sqlite3", self.clock)
        self.assertTrue(reopened.get_settings()["share_activity"])
        reopened.clear()
        self.assertFalse(reopened.get_settings()["share_activity"])

    def test_pause_and_snooze_suppress_notifications(self):
        self.store.configure(True)
        settings = self.store.get_settings()
        settings["paused"] = True
        self.store.save_settings(settings)
        self.assertEqual(self.store.evaluate(idle_seconds=0).reason, "user_paused")
        settings["paused"] = False
        self.store.save_settings(settings)
        self.store.snooze(10)
        self.assertEqual(self.store.evaluate(idle_seconds=0).reason, "user_snoozed")
        self.clock.value += 11 * 60
        self.assertEqual(self.store.evaluate(idle_seconds=0).reason, "no_return_transition")

    def test_unknown_idle_signal_fails_closed(self):
        self.store.configure(True)
        self.assertEqual(self.store.evaluate(idle_seconds=None).reason, "idle_signal_unavailable")

    def test_restart_persists_opt_in_and_away_state(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        reopened = PresenceStore(Path(self.tmp.name) / "presence.sqlite3", self.clock)
        self.clock.value += 180
        self.assertTrue(reopened.evaluate(idle_seconds=0).should_notify)

    def test_long_absence_is_classified_after_configured_threshold(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 3 * 86400
        decision = self.store.evaluate(idle_seconds=0, long_absence_seconds=48 * 3600)
        self.assertTrue(decision.should_notify)
        self.assertEqual(decision.reason, "long_absence_return")

    def test_opt_in_does_not_reset_existing_absence_baseline(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 3 * 86400
        self.store.configure(True)
        decision = self.store.evaluate(idle_seconds=0, long_absence_seconds=48 * 3600)
        self.assertEqual(decision.reason, "long_absence_return")

    def test_disable_and_reenable_discards_opted_out_absence(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 3 * 86400
        self.store.configure(False)
        self.store.configure(True)
        decision = self.store.evaluate(idle_seconds=0, long_absence_seconds=48 * 3600)
        self.assertFalse(decision.should_notify)
        self.assertEqual(decision.reason, "no_return_transition")

    def test_last_notification_reason_is_persisted_for_local_explanation(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 180
        self.assertTrue(self.store.evaluate(idle_seconds=0).should_notify)
        reopened = PresenceStore(Path(self.tmp.name) / "presence.sqlite3", self.clock)
        self.assertEqual(reopened.settings()["last_notification_reason"], "short_return")

    def test_meeting_process_active_adapter_fails_safe_off_windows(self):
        if __import__("os").name != "nt":
            self.assertFalse(windows_meeting_app_active())

    def test_meeting_process_detection_uses_only_executable_name(self):
        self.assertTrue(is_meeting_process_name("C:/Program Files/Microsoft Teams/ms-teams.exe"))
        self.assertTrue(is_meeting_process_name("zoom.exe"))
        self.assertFalse(is_meeting_process_name("chrome.exe"))
        self.assertFalse(is_meeting_process_name(""))

    def test_last_notification_reason_is_persisted_for_local_explanation(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 180
        self.assertTrue(self.store.evaluate(idle_seconds=0).should_notify)
        reopened = PresenceStore(Path(self.tmp.name) / "presence.sqlite3", self.clock)
        self.assertEqual(reopened.get_settings()["last_notification_reason"], "short_return")

    def test_clear_disables_and_resets_state(self):
        self.store.configure(True)
        self.store.clear()
        self.assertEqual(self.store.evaluate(idle_seconds=0).reason, "opt_in_disabled")

    def test_quiet_hours_support_cross_midnight_and_daytime_ranges(self):
        from time import struct_time
        def at(hour, minute=0):
            return struct_time((2026, 12, 10, hour, minute, 0, 0, 0, -1))

        self.assertTrue(is_quiet_hours(now=at(23, 30)))
        self.assertTrue(is_quiet_hours(now=at(7, 59)))
        self.assertFalse(is_quiet_hours(now=at(8, 0)))
        self.assertFalse(is_quiet_hours(now=at(12, 0)))
        self.assertTrue(is_quiet_hours(start="09:00", end="17:00", now=at(12)))
        self.assertFalse(is_quiet_hours(start="09:00", end="17:00", now=at(18)))

    def test_quiet_hours_reject_invalid_configuration(self):
        from time import struct_time
        now = struct_time((2026, 12, 10, 12, 0, 0, 0, 0, -1))
        for value in ("24:00", "9:00", "aa:bb", ""):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    is_quiet_hours(start=value, now=now)

    def test_presence_notification_uses_toast_when_available(self):
        shown = {}
        class FakeNotification:
            def __init__(self, **kwargs):
                shown.update(kwargs)
            def show(self):
                shown["displayed"] = True

        fake_module = types.SimpleNamespace(Notification=FakeNotification)
        with patch.dict(sys.modules, {"winotify": fake_module}):
            self.assertEqual(show_presence_notification("Welcome back."), "toast")
        self.assertTrue(shown["displayed"])
        self.assertEqual(shown["title"], "Shraddha AI — Welcome back")

    def test_presence_notification_falls_back_without_crashing(self):
        stream = io.StringIO()
        with patch.dict(sys.modules, {"winotify": None}):
            with patch("sys.stdout", stream):
                self.assertEqual(show_presence_notification("Welcome back."), "console")
        self.assertIn("Welcome back.", stream.getvalue())

    def test_companion_cli_exposes_proactive_presence_controls(self):
        script = Path(__file__).with_name("shraddha_pc_companion.py")
        result = subprocess.run(
            [sys.executable, str(script), "--help"],
            capture_output=True,
            text=True,
            timeout=20,
            check=False,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        for option in (
            "--proactive-presence",
            "--proactive-return-to",
            "--disable-proactive-presence",
            "--clear-presence-data",
            "--presence-quiet-start",
            "--presence-focus-suppressed",
            "--presence-settings",
        ):
            self.assertIn(option, result.stdout)

    def test_fullscreen_adapter_is_safe_off_windows(self):
        if __import__("os").name != "nt":
            self.assertFalse(windows_fullscreen_focus())

    def test_windows_idle_adapter_is_safe_off_windows(self):
        result = windows_idle_seconds()
        if __import__("os").name != "nt":
            self.assertIsNone(result)


if __name__ == "__main__":
    unittest.main()
