"""Native settings window for the Windows Proactive Companion.

The UI changes only local policy values. It does not inspect window titles,
keystrokes, screen contents, camera, microphone, or network activity.
"""
from __future__ import annotations

from tkinter import BooleanVar, StringVar, Tk, Toplevel, messagebox, ttk

from proactive_presence import PresenceStore


def open_presence_settings(store: PresenceStore) -> None:
    root = Tk()
    root.title("Shraddha AI — Proactive Companion")
    root.geometry("540x610")
    root.minsize(480, 560)
    root.resizable(True, True)
    root.columnconfigure(0, weight=1)

    settings = store.settings()
    enabled = BooleanVar(value=bool(settings["enabled"]))
    meeting = BooleanVar(value=bool(settings["meeting_suppressed"]))
    focus = BooleanVar(value=bool(settings["focus_suppressed"]))
    away_minutes = StringVar(value=str(max(1, int(settings["away_after_seconds"]) // 60)))
    long_hours = StringVar(value=str(max(1, int(settings["long_absence_seconds"]) // 3600)))
    cooldown_minutes = StringVar(value=str(int(settings["cooldown_seconds"]) // 60))
    daily_limit = StringVar(value=str(settings["daily_limit"]))
    quiet_start = StringVar(value=settings["quiet_start"])
    quiet_end = StringVar(value=settings["quiet_end"])
    status = StringVar(value="Settings are stored locally on this PC.")

    frame = ttk.Frame(root, padding=18)
    frame.grid(row=0, column=0, sticky="nsew")
    frame.columnconfigure(1, weight=1)

    ttk.Label(frame, text="Shraddha AI", font=("Segoe UI", 18, "bold")).grid(
        row=0, column=0, columnspan=2, sticky="w", pady=(0, 2)
    )
    ttk.Label(frame, text="Proactive Companion • privacy-first local controls").grid(
        row=1, column=0, columnspan=2, sticky="w", pady=(0, 14)
    )
    ttk.Checkbutton(
        frame, text="Enable Proactive Companion (explicit opt-in)", variable=enabled
    ).grid(row=2, column=0, columnspan=2, sticky="w", pady=4)

    fields = [
        ("Mark away after (minutes)", away_minutes),
        ("Long-absence welcome-back threshold (hours)", long_hours),
        ("Reminder cooldown (minutes)", cooldown_minutes),
        ("Maximum reminders per local day", daily_limit),
        ("Quiet hours start (HH:MM)", quiet_start),
        ("Quiet hours end (HH:MM)", quiet_end),
    ]
    for index, (label, variable) in enumerate(fields, start=3):
        ttk.Label(frame, text=label).grid(row=index, column=0, sticky="w", pady=5)
        ttk.Entry(frame, textvariable=variable, width=18).grid(
            row=index, column=1, sticky="ew", pady=5
        )

    ttk.Separator(frame).grid(row=9, column=0, columnspan=2, sticky="ew", pady=12)
    ttk.Checkbutton(
        frame, text="Meeting mode — suppress all proactive prompts", variable=meeting
    ).grid(row=10, column=0, columnspan=2, sticky="w", pady=4)
    ttk.Checkbutton(
        frame, text="Focus mode — suppress all proactive prompts", variable=focus
    ).grid(row=11, column=0, columnspan=2, sticky="w", pady=4)

    def save() -> None:
        try:
            away = int(away_minutes.get()) * 60
            long_absence = int(long_hours.get()) * 3600
            cooldown = int(cooldown_minutes.get()) * 60
            cap = int(daily_limit.get())
            store.update_settings(
                away_after_seconds=away,
                long_absence_seconds=long_absence,
                cooldown_seconds=cooldown,
                daily_limit=cap,
                quiet_start=quiet_start.get().strip(),
                quiet_end=quiet_end.get().strip(),
                meeting_suppressed=meeting.get(),
                focus_suppressed=focus.get(),
            )
            store.configure(enabled.get())
            status.set("Saved. Enable is opt-in; changes apply to the running monitor.")
        except (ValueError, TypeError) as exc:
            messagebox.showerror("Invalid settings", str(exc), parent=root)

    def pause_toggle() -> None:
        paused = bool(store.settings()["paused"])
        store.set_paused(not paused)
        status.set("Proactive prompts paused." if not paused else "Proactive prompts resumed.")

    def snooze(minutes: int) -> None:
        try:
            store.snooze(minutes)
            status.set(f"Prompts snoozed for {minutes // 60} hour(s).")
        except ValueError as exc:
            messagebox.showerror("Unable to snooze", str(exc), parent=root)

    def clear_history() -> None:
        if messagebox.askyesno(
            "Clear local presence history?",
            "This permanently clears local presence state and turns the feature OFF.",
            parent=root,
        ):
            store.clear()
            enabled.set(False)
            status.set("Local presence history cleared; Proactive Companion is OFF.")

    actions = ttk.Frame(frame)
    actions.grid(row=12, column=0, columnspan=2, sticky="ew", pady=(14, 8))
    ttk.Button(actions, text="Save settings", command=save).pack(side="left", padx=(0, 6))
    ttk.Button(actions, text="Pause / Resume", command=pause_toggle).pack(side="left", padx=6)
    ttk.Button(actions, text="Snooze 1 hour", command=lambda: snooze(60)).pack(side="left", padx=6)
    ttk.Button(actions, text="Snooze 4 hours", command=lambda: snooze(240)).pack(side="left", padx=6)
    ttk.Button(frame, text="Clear local history and disable", command=clear_history).grid(
        row=13, column=0, columnspan=2, sticky="w", pady=(4, 10)
    )
    ttk.Label(frame, textvariable=status, wraplength=480).grid(
        row=14, column=0, columnspan=2, sticky="w", pady=(8, 4)
    )
    ttk.Label(
        frame,
        text=("Presence uses Windows last-input idle time and fullscreen geometry only. "
              "No keystrokes, window titles, screen content, camera, microphone, or location are collected. "
              "Meeting mode is a manual suppression control; fullscreen suppression is automatic."),
        wraplength=480,
    ).grid(row=15, column=0, columnspan=2, sticky="w", pady=(10, 0))
    root.mainloop()
