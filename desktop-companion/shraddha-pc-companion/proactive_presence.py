"""Privacy-first, opt-in Windows presence policy for Shraddha AI.

This module records only coarse activity timestamps and policy state. It does not
read keystrokes, window titles, screen contents, camera, or microphone.
"""
from __future__ import annotations

import os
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




def windows_fullscreen_focus() -> bool:
    """Detect a foreground window covering the full display without reading its title."""
    if os.name != "nt":
        return False
    try:
        import ctypes
        from ctypes import wintypes

        class RECT(ctypes.Structure):
            _fields_ = [
                ("left", wintypes.LONG), ("top", wintypes.LONG),
                ("right", wintypes.LONG), ("bottom", wintypes.LONG),
            ]

        user32 = ctypes.windll.user32
        hwnd = user32.GetForegroundWindow()
        if not hwnd:
            return False
        rect = RECT()
        if not user32.GetWindowRect(hwnd, ctypes.byref(rect)):
            return False
        screen_width = int(user32.GetSystemMetrics(0))
        screen_height = int(user32.GetSystemMetrics(1))
        if screen_width <= 0 or screen_height <= 0:
            return False
        return (
            int(rect.left) <= 8 and int(rect.top) <= 8
            and int(rect.right) >= screen_width - 8
            and int(rect.bottom) >= screen_height - 8
        )
    except (AttributeError, OSError, TypeError, ValueError):
        return False


def is_quiet_hours(
    *, start: str = "22:00", end: str = "08:00", now: Optional[time.struct_time] = None
) -> bool:
    """Check local quiet hours, including windows that cross midnight."""
    def minutes(value: str) -> int:
        if not isinstance(value, str) or not __import__("re").fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", value):
            raise ValueError("Quiet-hour values must use 24-hour HH:MM format.")
        hour, minute = (int(part) for part in value.split(":"))
        return hour * 60 + minute

    start_minute, end_minute = minutes(start), minutes(end)
    current = time.localtime() if now is None else now
    current_minute = int(current.tm_hour) * 60 + int(current.tm_min)
    if start_minute == end_minute:
        return True
    if start_minute < end_minute:
        return start_minute <= current_minute < end_minute
    return current_minute >= start_minute or current_minute < end_minute



def show_presence_notification(message: str) -> str:
    """Show a Windows toast when available; safely fall back to an attached console."""
    safe_message = str(message).strip()[:240]
    if not safe_message:
        return "unavailable"
    try:
        from winotify import Notification

        Notification(
            app_id="Shraddha AI",
            title="Shraddha AI — Welcome back",
            msg=safe_message,
            duration="short",
        ).show()
        return "toast"
    except Exception:
        import sys

        stream = getattr(sys, "stdout", None)
        if stream is None:
            return "unavailable"
        try:
            print(f"\n[SHRADDHA • PRESENCE] {safe_message}", file=stream, flush=True)
            return "console"
        except Exception:
            return "unavailable"


def default_state_path() -> Path:
    root = Path(os.environ.get("LOCALAPPDATA") or (Path.home() / ".local" / "share"))
    folder = root / "ShraddhaAI"
    folder.mkdir(parents=True, exist_ok=True)
    return folder / "presence_state.sqlite3"


class PresenceStore:
    """Small SQLite store containing opt-in, timestamps, cooldown and counters only."""

    def __init__(self, path: str | Path, clock: Callable[[], float] = time.time):
        self.path = str(path)
        self.clock = clock
        Path(self.path).parent.mkdir(parents=True, exist_ok=True)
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
                (self.clock(),),
            )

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
        with self._connect() as db:
            # Re-enabling starts a fresh baseline; disabling discards any pending
            # away transition so time spent opted out can never trigger a reminder.
            db.execute(
                "UPDATE presence SET enabled=?, "
                "last_activity=CASE WHEN enabled=0 AND ?=1 THEN ? ELSE last_activity END, "
                "away_since=CASE WHEN ?=0 OR (enabled=0 AND ?=1) THEN 0 ELSE away_since END "
                "WHERE id=1",
                (int(enabled), int(enabled), self.clock(), int(enabled), int(enabled)),
            )

    def record_activity(self, at: Optional[float] = None) -> None:
        now = self.clock() if at is None else float(at)
        if now > self.clock() + 60 or now < self.clock() - 120:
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
        now = self.clock()
        with self._connect() as db:
            row = db.execute(
                "SELECT enabled,last_activity,last_notification,last_local_date,"
                "notifications_today,away_since FROM presence WHERE id=1"
            ).fetchone()
            enabled, last_activity, last_notice, day, count, away_since = row
            if not enabled:
                return PresenceDecision("disabled", False, "opt_in_disabled")
            if idle_seconds is None:
                return PresenceDecision("unknown", False, "idle_signal_unavailable")
            if idle_seconds < 0:
                return PresenceDecision("unknown", False, "invalid_idle_signal")
            if idle_seconds >= away_after_seconds:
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


def build_proactive_return_payload(now_ms: int, prompt: str = "Windows PC is active again. Would you like to continue your Shraddha AI task?") -> dict:
    """Build a bounded, content-free encrypted return suggestion payload."""
    import uuid
    if isinstance(now_ms, bool) or not isinstance(now_ms, int) or now_ms <= 0:
        raise ValueError("now_ms must be a positive integer timestamp")
    safe_prompt = str(prompt).strip()
    if not safe_prompt or len(safe_prompt) > 1200:
        raise ValueError("prompt must contain 1–1200 characters")
    return {"requestId": uuid.uuid4().hex, "createdAt": now_ms, "prompt": safe_prompt}
