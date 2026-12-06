import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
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

    def test_concurrent_evaluation_emits_only_one_return_notification(self):
        self.store.configure(True)
        self.store.evaluate(idle_seconds=130)
        self.clock.value += 180
        second_store = PresenceStore(Path(self.tmp.name) / "presence.sqlite3", self.clock)
        with ThreadPoolExecutor(max_workers=2) as pool:
            decisions = list(pool.map(
                lambda store: store.evaluate(idle_seconds=0),
                (self.store, second_store),
            ))
        self.assertEqual(sum(decision.should_notify for decision in decisions), 1)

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

    def test_quiet_hours_support_overnight_and_daytime_ranges(self):
        from proactive_presence import is_quiet_hours
        self.assertTrue(is_quiet_hours("23:30", "22:00", "07:00"))
        self.assertTrue(is_quiet_hours("06:59", "22:00", "07:00"))
        self.assertFalse(is_quiet_hours("07:00", "22:00", "07:00"))
        self.assertTrue(is_quiet_hours("12:30", "12:00", "13:00"))
        self.assertFalse(is_quiet_hours("13:00", "12:00", "13:00"))

    def test_malformed_quiet_hours_fail_closed(self):
        from proactive_presence import is_quiet_hours
        self.assertTrue(is_quiet_hours("not-a-time", "22:00", "07:00"))
        self.assertTrue(is_quiet_hours("23:00", "25:00", "07:00"))
        self.assertTrue(is_quiet_hours("23:00", "22:00", "07:99"))

    def test_opt_in_requires_an_explicit_boolean(self):
        with self.assertRaises(TypeError):
            self.store.configure("false")
        self.assertEqual(self.store.evaluate(idle_seconds=0).reason, "opt_in_disabled")

    def test_non_finite_idle_and_activity_values_fail_closed(self):
        self.store.configure(True)
        self.assertEqual(self.store.evaluate(idle_seconds=float("nan")).reason, "invalid_idle_signal")
        self.assertEqual(self.store.evaluate(idle_seconds=10 ** 1000).reason, "invalid_idle_signal")
        self.store.record_activity(float("nan"))
        self.assertEqual(self.store.evaluate(idle_seconds=0).reason, "no_return_transition")

    def test_presence_thresholds_are_bounded(self):
        self.store.configure(True)
        with self.assertRaises(ValueError):
            self.store.evaluate(idle_seconds=0, away_after_seconds=-1)
        with self.assertRaises(TypeError):
            self.store.evaluate(idle_seconds=0, quiet_hours=1)

    @unittest.skipIf(__import__("os").name == "nt", "POSIX symlink behavior is platform-specific")
    def test_database_symlink_is_rejected(self):
        real_database = Path(self.tmp.name) / "real.sqlite3"
        PresenceStore(real_database, self.clock)
        linked_database = Path(self.tmp.name) / "linked.sqlite3"
        linked_database.symlink_to(real_database)
        with self.assertRaisesRegex(ValueError, "cannot be a symbolic link"):
            PresenceStore(linked_database, self.clock)

    @unittest.skipIf(__import__("os").name == "nt", "POSIX file permissions are platform-specific")
    def test_presence_database_permissions_are_private(self):
        import stat
        mode = stat.S_IMODE((Path(self.tmp.name) / "presence.sqlite3").stat().st_mode)
        self.assertEqual(mode & 0o077, 0)


if __name__ == "__main__":
    unittest.main()
