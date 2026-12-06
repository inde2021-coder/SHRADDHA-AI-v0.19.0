"""Privacy-first, opt-in Windows presence policy for Shraddha AI.

This module records only coarse activity timestamps and policy state. It does not
read keystrokes, window titles, screen contents, camera, or microphone.
"""
from __future__ import annotations

import math
import os
import re
import sqlite3
import time
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Optional


@dataclass(frozen=True)
class PresenceDecision:
    state: str
    should_notify: bool
    reason: str


def windows_idle_seconds() -> Optional[float]:
    """Return Windows last-input idle seconds; None when unsupported/unavailable."""
    if os.name != "nt":
        return None
    try:
        import ctypes
        from ctypes import wintypes

        class LASTINPUTINFO(ctypes.Structure):
            _fields_ = [("cbSize", wintypes.UINT), ("dwTime", wintypes.DWORD)]

        info = LASTINPUTINFO()
        info.cbSize = ctypes.sizeof(LASTINPUTINFO)
        if not ctypes.windll.user32.GetLastInputInfo(ctypes.byref(info)):
            return None
        tick = ctypes.windll.kernel32.GetTickCount()
        elapsed_ms = (int(tick) - int(info.dwTime)) & 0xFFFFFFFF
        return max(0.0, elapsed_ms / 1000.0)
    except (AttributeError, OSError, TypeError, ValueError):
        return None


def default_state_path() -> Path:
    root = Path(os.environ.get("LOCALAPPDATA") or (Path.home() / ".local" / "share"))
    folder = root / "ShraddhaAI"
    folder.mkdir(parents=True, exist_ok=True)
    return folder / "presence_state.sqlite3"

def is_quiet_hours(current_time: str, quiet_start: str, quiet_end: str) -> bool:
    """Evaluate local HH:MM quiet hours; malformed settings fail closed."""
    def minutes(value: str) -> int:
        if not isinstance(value, str) or not re.fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", value):
            raise ValueError("Quiet-hours values must use 24-hour HH:MM.")
        hour, minute = (int(part) for part in value.split(":"))
        return hour * 60 + minute

    try:
        current = minutes(current_time)
        start = minutes(quiet_start)
        end = minutes(quiet_end)
    except (TypeError, ValueError):
        return True
    if start == end:
        return False
    if start < end:
        return start <= current < end
    return current >= start or current < end


class PresenceStore:
    """Small SQLite store containing opt-in, timestamps, cooldown and counters only."""

    def __init__(self, path: str | Path, clock: Callable[[], float] = time.time):
        self.path = str(Path(path).expanduser())
        self.clock = clock
        database = Path(self.path)
        if database.is_symlink():
            raise ValueError("Presence database cannot be a symbolic link.")
        database.parent.mkdir(parents=True, exist_ok=True)
        initial_time = float(self.clock())
        if not math.isfinite(initial_time):
            raise ValueError("Presence clock must return a finite timestamp.")
        try:
            os.chmod(database.parent, 0o700)
        except OSError:
            pass
        with self._connect() as db:
            db.execute("""CREATE TABLE IF NOT EXISTS presence (
                id INTEGER PRIMARY KEY CHECK(id=1),
                enabled INTEGER NOT NULL DEFAULT 0,
                last_activity REAL NOT NULL,
                last_notification REAL NOT NULL DEFAULT 0,
                last_local_date TEXT NOT NULL DEFAULT '',
                notifications_today INTEGER NOT NULL DEFAULT 0,
                away_since REAL NOT NULL DEFAULT 0
            )""")
            db.execute(
                "INSERT OR IGNORE INTO presence(id, enabled, last_activity) VALUES(1, 0, ?)",
                (initial_time,),
            )
        try:
            os.chmod(self.path, 0o600)
        except OSError:
            pass

    @contextmanager
    def _connect(self):
        db = sqlite3.connect(self.path, timeout=10)
        try:
            db.execute("PRAGMA journal_mode=WAL")
            yield db
            db.commit()
        except Exception:
            db.rollback()
            raise
        finally:
            db.close()

    def configure(self, enabled: bool) -> None:
        if type(enabled) is not bool:
            raise TypeError("Presence opt-in must be an explicit boolean.")
        now = float(self.clock())
        if not math.isfinite(now):
            raise ValueError("Presence clock must return a finite timestamp.")
        with self._connect() as db:
            db.execute("UPDATE presence SET enabled=?, last_activity=CASE WHEN enabled=0 AND ?=1 THEN ? ELSE last_activity END WHERE id=1", (int(enabled), int(enabled), now))

    def record_activity(self, at: Optional[float] = None) -> None:
        try:
            now = float(self.clock() if at is None else at)
            reference_now = float(self.clock())
        except (TypeError, ValueError, OverflowError):
            return
        if not math.isfinite(now) or not math.isfinite(reference_now):
            return
        if now > reference_now + 60 or now < reference_now - 120:
            return
        with self._connect() as db:
            db.execute("UPDATE presence SET last_activity=MAX(last_activity, ?), away_since=0 WHERE id=1", (now,))

    def clear(self) -> None:
        with self._connect() as db:
            db.execute("DELETE FROM presence")
            db.execute(
                "INSERT INTO presence(id, enabled, last_activity) VALUES(1, 0, ?)",
                (self.clock(),),
            )

    def evaluate(
        self,
        *,
        idle_seconds: Optional[float],
        away_after_seconds: int = 120,
        long_absence_seconds: int = 86400,
        cooldown_seconds: int = 3600,
        daily_limit: int = 3,
        quiet_hours: bool = False,
        focus_suppressed: bool = False,
    ) -> PresenceDecision:
        if idle_seconds is not None:
            if isinstance(idle_seconds, bool) or not isinstance(idle_seconds, (int, float)):
                return PresenceDecision("unknown", False, "invalid_idle_signal")
            try:
                idle_value = float(idle_seconds)
            except (OverflowError, ValueError):
                return PresenceDecision("unknown", False, "invalid_idle_signal")
            if not math.isfinite(idle_value) or idle_value < 0:
                return PresenceDecision("unknown", False, "invalid_idle_signal")
        else:
            idle_value = None
        if (type(away_after_seconds) is not int or not 1 <= away_after_seconds <= 86400
                or type(long_absence_seconds) is not int
                or long_absence_seconds < away_after_seconds or long_absence_seconds > 31_536_000
                or type(cooldown_seconds) is not int or not 0 <= cooldown_seconds <= 604800
                or type(daily_limit) is not int or not 1 <= daily_limit <= 100):
            raise ValueError("Presence thresholds are outside their supported bounds.")
        if type(quiet_hours) is not bool or type(focus_suppressed) is not bool:
            raise TypeError("Quiet-hours and focus-suppression flags must be booleans.")
        now = float(self.clock())
        if not math.isfinite(now):
            return PresenceDecision("unknown", False, "invalid_clock")
        with self._connect() as db:
            # Reserve the policy row before reading it. Concurrent companion processes
            # must not both observe the same return transition and emit duplicate prompts.
            db.execute("BEGIN IMMEDIATE")
            row = db.execute(
                "SELECT enabled,last_activity,last_notification,last_local_date,"
                "notifications_today,away_since FROM presence WHERE id=1"
            ).fetchone()
            enabled, last_activity, last_notice, day, count, away_since = row
            if not enabled:
                return PresenceDecision("disabled", False, "opt_in_disabled")
            if idle_seconds is None:
                return PresenceDecision("unknown", False, "idle_signal_unavailable")
            if idle_value >= away_after_seconds:
                if not away_since:
                    db.execute("UPDATE presence SET away_since=? WHERE id=1", (last_activity,))
                return PresenceDecision("away", False, "user_idle")
            # Preserve away_since until the return decision has been evaluated.
            if not away_since:
                db.execute("UPDATE presence SET last_activity=? WHERE id=1", (now,))
                return PresenceDecision("active", False, "no_return_transition")
            absence = max(0.0, now - float(away_since))
            if absence < away_after_seconds:
                db.execute("UPDATE presence SET last_activity=?, away_since=0 WHERE id=1", (now,))
                return PresenceDecision("active", False, "short_idle")
            if focus_suppressed:
                db.execute("UPDATE presence SET last_activity=?, away_since=0 WHERE id=1", (now,))
                return PresenceDecision("active", False, "focus_suppressed")
            if quiet_hours:
                db.execute("UPDATE presence SET last_activity=?, away_since=0 WHERE id=1", (now,))
                return PresenceDecision("active", False, "quiet_hours")
            local_day = time.strftime("%Y-%m-%d", time.localtime(now))
            if day != local_day:
                count = 0
                db.execute("UPDATE presence SET last_local_date=?,notifications_today=0 WHERE id=1", (local_day,))
            if count >= daily_limit:
                db.execute("UPDATE presence SET last_activity=?, away_since=0 WHERE id=1", (now,))
                return PresenceDecision("active", False, "daily_limit")
            if now < last_notice or (last_notice and now - last_notice < cooldown_seconds):
                db.execute("UPDATE presence SET last_activity=?, away_since=0 WHERE id=1", (now,))
                return PresenceDecision("active", False, "cooldown_or_clock_rollback")
            long_absence = absence >= long_absence_seconds
            db.execute(
                "UPDATE presence SET last_notification=?,notifications_today=notifications_today+1,last_activity=?,away_since=0 WHERE id=1",
                (now, now),
            )
            return PresenceDecision(
                "returned", True, "long_absence_return" if long_absence else "short_return"
            )
