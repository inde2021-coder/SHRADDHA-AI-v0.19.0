import tempfile
import unittest
from pathlib import Path

from proactive_presence import PresenceStore, windows_idle_seconds


class FakeClock:
    def __init__(self, value=1000.0):
        self.value = value
    def __call__(self):
        return self.value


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

    def test_clear_disables_and_resets_state(self):
        self.store.configure(True)
        self.store.clear()
        self.assertEqual(self.store.evaluate(idle_seconds=0).reason, "opt_in_disabled")

    def test_windows_idle_adapter_is_safe_off_windows(self):
        result = windows_idle_seconds()
        if __import__("os").name != "nt":
            self.assertIsNone(result)


if __name__ == "__main__":
    unittest.main()
