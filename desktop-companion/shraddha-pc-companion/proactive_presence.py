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

        user32 = ctypes.WinDLL("user32", use_last_error=True)
        user32.GetForegroundWindow.restype = wintypes.HWND
        user32.GetWindowRect.argtypes = [wintypes.HWND, ctypes.POINTER(RECT)]
        user32.GetWindowRect.restype = wintypes.BOOL
        user32.GetSystemMetrics.argtypes = [ctypes.c_int]
        user32.GetSystemMetrics.restype = ctypes.c_int
        hwnd = user32.GetForegroundWindow()
        if not hwnd:
            return False
        rect = RECT()
        if not user32.GetWindowRect(hwnd, ctypes.byref(rect)):
            return False
        class MONITORINFO(ctypes.Structure):
            _fields_ = [
                ("cbSize", wintypes.DWORD),
                ("rcMonitor", RECT),
                ("rcWork", RECT),
                ("dwFlags", wintypes.DWORD),
            ]

        user32.MonitorFromWindow.argtypes = [wintypes.HWND, wintypes.DWORD]
        user32.MonitorFromWindow.restype = wintypes.HANDLE
        user32.GetMonitorInfoW.argtypes = [wintypes.HANDLE, ctypes.POINTER(MONITORINFO)]
        user32.GetMonitorInfoW.restype = wintypes.BOOL
        monitor = user32.MonitorFromWindow(hwnd, 2)  # MONITOR_DEFAULTTONEAREST
        if not monitor:
            return False
        info = MONITORINFO()
        info.cbSize = ctypes.sizeof(MONITORINFO)
        if not user32.GetMonitorInfoW(monitor, ctypes.byref(info)):
            return False
        bounds = info.rcMonitor
        return (
            int(rect.left) <= int(bounds.left) + 8
            and int(rect.top) <= int(bounds.top) + 8
            and int(rect.right) >= int(bounds.right) - 8
            and int(rect.bottom) >= int(bounds.bottom) - 8
        )
    except (AttributeError, OSError, TypeError, ValueError):
        return False

_MEETING_PROCESS_NAMES = frozenset({
    "teams.exe", "ms-teams.exe", "zoom.exe", "webex.exe",
    "webexmta.exe", "gotomeeting.exe", "g2mstart.exe", "lync.exe", "skype.exe",
})


def is_meeting_process_name(value: str) -> bool:
    """Match known meeting-client executable names without reading window titles/content."""
    return isinstance(value, str) and Path(value).name.casefold() in _MEETING_PROCESS_NAMES


def windows_meeting_app_active() -> bool:
    """Return true only when a known conferencing app owns the foreground window."""
    if os.name != "nt":
        return False
    handle = None
    kernel32 = None
    try:
        import ctypes
        from ctypes import wintypes

        user32 = ctypes.WinDLL("user32", use_last_error=True)
        user32.GetForegroundWindow.restype = wintypes.HWND
        user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
        user32.GetWindowThreadProcessId.restype = wintypes.DWORD
        hwnd = user32.GetForegroundWindow()
        if not hwnd:
            return False
        process_id = wintypes.DWORD()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(process_id))
        if not process_id.value:
            return False
        kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
        kernel32.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
        kernel32.OpenProcess.restype = wintypes.HANDLE
        kernel32.QueryFullProcessImageNameW.argtypes = [
            wintypes.HANDLE, wintypes.DWORD, wintypes.LPWSTR, ctypes.POINTER(wintypes.DWORD)
        ]
        kernel32.QueryFullProcessImageNameW.restype = wintypes.BOOL
        kernel32.CloseHandle.argtypes = [wintypes.HANDLE]
        kernel32.CloseHandle.restype = wintypes.BOOL
        handle = kernel32.OpenProcess(0x1000, False, process_id.value)
        if not handle:
            return False
        image_path = ctypes.create_unicode_buffer(32768)
        length = wintypes.DWORD(len(image_path))
        if not kernel32.QueryFullProcessImageNameW(handle, 0, image_path, ctypes.byref(length)):
            return False
        return is_meeting_process_name(image_path.value)
    except (AttributeError, OSError, TypeError, ValueError):
        return False
    finally:
        if handle and kernel32 is not None:
            try:
                kernel32.CloseHandle(handle)
            except Exception:
                pass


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
                away_since REAL NOT NULL DEFAULT 0,
                last_notification_reason TEXT NOT NULL DEFAULT ''
            )""")
            columns = {row[1] for row in db.execute("PRAGMA table_info(presence)")}
            if "last_notification_reason" not in columns:
                db.execute("ALTER TABLE presence ADD COLUMN last_notification_reason TEXT NOT NULL DEFAULT ''")
            db.execute(
                "INSERT OR IGNORE INTO presence(id, enabled, last_activity) VALUES(1, 0, ?)",
                (self.clock(),),
            )
            db.execute("""CREATE TABLE IF NOT EXISTS presence_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )""")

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
            db.execute("DELETE FROM presence_settings WHERE key='snooze_until'")
            db.execute("UPDATE presence_settings SET value='0' WHERE key IN ('paused','focus_suppressed','share_activity')")

    def get_settings(self) -> dict:
        defaults = {
            "away_after_seconds": 120,
            "long_absence_hours": 48,
            "cooldown_seconds": 3600,
            "daily_limit": 3,
            "quiet_start": "22:00",
            "quiet_end": "08:00",
            "paused": False,
            "focus_suppressed": False,
            "share_activity": False,
            "snooze_until": 0.0,
        }
        with self._connect() as db:
            rows = dict(db.execute("SELECT key,value FROM presence_settings").fetchall())
            trigger = db.execute("SELECT last_notification,last_notification_reason FROM presence WHERE id=1").fetchone()
        defaults["last_notification_at"] = float(trigger[0] or 0) if trigger else 0.0
        defaults["last_notification_reason"] = str(trigger[1] or "") if trigger else ""
        for key in ("away_after_seconds", "long_absence_hours", "cooldown_seconds", "daily_limit"):
            if key in rows:
                try:
                    defaults[key] = int(rows[key])
                except (TypeError, ValueError):
                    pass
        for key in ("quiet_start", "quiet_end"):
            if key in rows:
                defaults[key] = rows[key]
        defaults["paused"] = rows.get("paused", "0") == "1"
        defaults["focus_suppressed"] = rows.get("focus_suppressed", "0") == "1"
        defaults["share_activity"] = rows.get("share_activity", "0") == "1"
        try:
            defaults["snooze_until"] = float(rows.get("snooze_until", "0"))
        except (TypeError, ValueError):
            defaults["snooze_until"] = 0.0
        return defaults

    def save_settings(self, settings: dict) -> None:
        values = {
            "away_after_seconds": int(settings.get("away_after_seconds", 120)),
            "long_absence_hours": int(settings.get("long_absence_hours", 48)),
            "cooldown_seconds": int(settings.get("cooldown_seconds", 3600)),
            "daily_limit": int(settings.get("daily_limit", 3)),
            "quiet_start": str(settings.get("quiet_start", "22:00")),
            "quiet_end": str(settings.get("quiet_end", "08:00")),
            "paused": "1" if bool(settings.get("paused", False)) else "0",
            "focus_suppressed": "1" if bool(settings.get("focus_suppressed", False)) else "0",
            "share_activity": "1" if bool(settings.get("share_activity", False)) else "0",
        }
        if not 60 <= values["away_after_seconds"] <= 3600:
            raise ValueError("Away threshold must be between 60 and 3600 seconds.")
        if not 1 <= values["long_absence_hours"] <= 720:
            raise ValueError("Long-absence threshold must be between 1 and 720 hours.")
        if not 0 <= values["cooldown_seconds"] <= 86400:
            raise ValueError("Cooldown must be between 0 and 86400 seconds.")
        if not 1 <= values["daily_limit"] <= 24:
            raise ValueError("Daily limit must be between 1 and 24.")
        is_quiet_hours(start=values["quiet_start"], end=values["quiet_end"])
        with self._connect() as db:
            db.executemany(
                "INSERT INTO presence_settings(key,value) VALUES(?,?) "
                "ON CONFLICT(key) DO UPDATE SET value=excluded.value",
                [(key, str(value)) for key, value in values.items()],
            )

    def snooze(self, minutes: int) -> None:
        if not 1 <= int(minutes) <= 1440:
            raise ValueError("Snooze must be between 1 and 1440 minutes.")
        with self._connect() as db:
            db.execute(
                "INSERT INTO presence_settings(key,value) VALUES('snooze_until',?) "
                "ON CONFLICT(key) DO UPDATE SET value=excluded.value",
                (str(self.clock() + int(minutes) * 60),),
            )


    def is_enabled(self) -> bool:
        with self._connect() as db:
            row = db.execute("SELECT enabled FROM presence WHERE id=1").fetchone()
        return bool(row and row[0])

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
            settings = dict(db.execute("SELECT key,value FROM presence_settings").fetchall())
            if settings.get("paused", "0") == "1":
                return PresenceDecision("paused", False, "user_paused")
            try:
                snooze_until = float(settings.get("snooze_until", "0"))
            except (TypeError, ValueError):
                snooze_until = 0.0
            if now < snooze_until:
                return PresenceDecision("snoozed", False, "user_snoozed")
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
                "UPDATE presence SET last_notification=?,last_notification_reason=?,notifications_today=notifications_today+1,last_activity=?,away_since=0 WHERE id=1",
                (now, "long_absence_return" if long_absence else "short_return", now),
            )
            return PresenceDecision(
                "returned", True, "long_absence_return" if long_absence else "short_return"
            )


def show_presence_settings_dialog(store: PresenceStore) -> bool:
    """Small local Windows settings window; no network or user-content access."""
    import tkinter as tk
    from tkinter import messagebox

    settings = store.get_settings()
    root = tk.Tk()
    root.title("Shraddha AI — Proactive Companion")
    root.resizable(False, False)
    enabled = tk.BooleanVar(value=store.is_enabled() if hasattr(store, "is_enabled") else False)
    paused = tk.BooleanVar(value=settings["paused"])
    focus_suppressed = tk.BooleanVar(value=settings["focus_suppressed"])
    share_activity = tk.BooleanVar(value=settings["share_activity"])
    fields = {}
    rows = [
        ("Away after (seconds)", "away_after_seconds"),
        ("Welcome-back after (hours)", "long_absence_hours"),
        ("Cooldown (seconds)", "cooldown_seconds"),
        ("Daily notification cap", "daily_limit"),
        ("Quiet hours start (HH:MM)", "quiet_start"),
        ("Quiet hours end (HH:MM)", "quiet_end"),
    ]
    tk.Label(root, text="Presence detection uses Windows idle-time only.").grid(row=0, column=0, columnspan=2, sticky="w", padx=12, pady=(12, 4))
    tk.Label(root, text="No keylogging, screen capture, camera, microphone or browsing history.").grid(row=1, column=0, columnspan=2, sticky="w", padx=12, pady=(0, 10))
    tk.Label(root, text="For local return notifications, launch the companion with --proactive-presence.").grid(row=2, column=0, columnspan=2, sticky="w", padx=12, pady=(0, 4))
    tk.Checkbutton(root, text="Enable Proactive Companion (opt-in)", variable=enabled).grid(row=3, column=0, columnspan=2, sticky="w", padx=12)
    tk.Checkbutton(root, text="Pause all proactive notifications", variable=paused).grid(row=4, column=0, columnspan=2, sticky="w", padx=12)
    tk.Checkbutton(root, text="Suppress proactive notifications during focus time", variable=focus_suppressed).grid(row=5, column=0, columnspan=2, sticky="w", padx=12)
    tk.Checkbutton(root, text="Share timestamp-only activity with verified paired Android devices", variable=share_activity).grid(row=6, column=0, columnspan=2, sticky="w", padx=12, pady=(0, 8))
    for row, (label, key) in enumerate(rows, start=7):
        tk.Label(root, text=label).grid(row=row, column=0, sticky="w", padx=12, pady=3)
        value = tk.StringVar(value=str(settings[key]))
        tk.Entry(root, textvariable=value, width=18).grid(row=row, column=1, sticky="e", padx=12, pady=3)
        fields[key] = value

    reason_labels = {
        "short_return": "Returned after a short idle period",
        "long_absence_return": "Returned after a long absence",
    }
    reason_code = str(settings.get("last_notification_reason") or "")
    last_reason = reason_labels.get(reason_code, "No proactive notification has been triggered yet.")
    last_at = float(settings.get("last_notification_at") or 0)
    if last_at > 0:
        last_reason = "Last trigger: " + last_reason + " • " + time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(last_at))
    tk.Label(root, text=last_reason, wraplength=360, justify="left").grid(row=13, column=0, columnspan=2, sticky="w", padx=12, pady=4)
    status = tk.StringVar(value="Settings and trigger reason are stored locally on this PC.")
    tk.Label(root, textvariable=status, wraplength=360, justify="left").grid(row=14, column=0, columnspan=2, sticky="w", padx=12, pady=8)

    def save():
        try:
            new_settings = {
                "away_after_seconds": int(fields["away_after_seconds"].get()),
                "long_absence_hours": int(fields["long_absence_hours"].get()),
                "cooldown_seconds": int(fields["cooldown_seconds"].get()),
                "daily_limit": int(fields["daily_limit"].get()),
                "quiet_start": fields["quiet_start"].get().strip(),
                "quiet_end": fields["quiet_end"].get().strip(),
                "paused": paused.get(),
                "focus_suppressed": focus_suppressed.get(),
                "share_activity": share_activity.get(),
            }
            store.save_settings(new_settings)
            store.configure(enabled.get())
            status.set("Saved locally. " + ("Disabled." if not enabled.get() else ("Paused." if paused.get() else "Enabled.")))
            messagebox.showinfo("Shraddha AI", "Proactive Companion settings saved locally.")
        except (ValueError, TypeError) as exc:
            messagebox.showerror("Invalid settings", str(exc))

    def snooze():
        try:
            store.snooze(60)
            status.set("Notifications snoozed for 60 minutes.")
        except ValueError as exc:
            messagebox.showerror("Snooze unavailable", str(exc))

    def clear_history():
        if messagebox.askyesno("Clear history", "Erase local presence history and turn Proactive Companion OFF?"):
            store.clear()
            enabled.set(False)
            paused.set(False)
            focus_suppressed.set(False)
            share_activity.set(False)
            status.set("Local presence history cleared; opt-in and activity sharing are OFF.")

    buttons = tk.Frame(root)
    buttons.grid(row=15, column=0, columnspan=2, sticky="e", padx=12, pady=(0, 12))
    tk.Button(buttons, text="Snooze 1 hour", command=snooze).pack(side="left", padx=4)
    tk.Button(buttons, text="Clear history", command=clear_history).pack(side="left", padx=4)
    tk.Button(buttons, text="Save", command=save).pack(side="left", padx=4)
    tk.Button(buttons, text="Close", command=root.destroy).pack(side="left", padx=4)
    root.mainloop()
    return True


def build_proactive_return_payload(now_ms: int, prompt: str = "Your paired Windows PC is active again. Use the user's selected language (Hindi or English). If explicitly saved memory or the last task summary contains a relevant unfinished task, suggest one brief continuation question using only that information; otherwise greet neutrally. Do not infer where the user was or what they were doing.") -> dict:
    """Build a bounded, content-free encrypted return suggestion payload."""
    import uuid
    if isinstance(now_ms, bool) or not isinstance(now_ms, int) or now_ms <= 0:
        raise ValueError("now_ms must be a positive integer timestamp")
    safe_prompt = str(prompt).strip()
    if not safe_prompt or len(safe_prompt) > 1200:
        raise ValueError("prompt must contain 1–1200 characters")
    return {"requestId": uuid.uuid4().hex, "createdAt": now_ms, "prompt": safe_prompt}
