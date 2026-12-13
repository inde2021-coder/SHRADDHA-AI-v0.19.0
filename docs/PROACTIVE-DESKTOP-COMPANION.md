# Proactive Desktop Companion and SIM Wellbeing Check-in

## Status

Implementation is in progress on the current mainline. The Windows companion has local idle/return detection, persistent policy state, a local settings window, optional toast notifications, and an authenticated encrypted handoff to the paired Android chat. Android has a consent-gated 48-hour wellbeing check-in, paired-device activity aggregation, and approval-only settings proposals.

The code is not ready to be marked complete until the consolidated CI matrix and physical Windows/Android validation pass. Android activity sharing is now an explicit opt-in on each phone; local activity continues to be recorded even when sharing is off. Android prompt reservation is atomic per app process to prevent duplicate WorkManager notifications. Automatic cross-device SIM-caller election and failover remain intentionally disabled.

## Windows Proactive Companion (#384)

### Implemented

- Windows idle/away/return detection uses `GetLastInputInfo`; full-screen suppression uses foreground window bounds only, and known meeting clients are detected by foreground process executable name.
- No keylogging, typed text, window titles, screen content, OCR, camera, microphone, location, or browsing-history collection is used for presence detection.
- Local SQLite state stores opt-in, coarse timestamps, cooldowns, daily caps, quiet hours, pause/snooze state, and the last notification trigger reason for local inspection.
- Launch `shraddha_pc_companion.py --presence-settings` to open the local settings window. It supports:
  - explicit Proactive Companion opt-in;
  - away and long-absence thresholds;
  - cooldown and daily notification cap;
  - quiet-hours start/end;
  - global pause, focus suppression, and one-hour snooze;
  - clear local presence history;
  - a separate opt-in to share timestamp-only activity with mutually verified paired Android devices.
- Settings are read on each monitor poll, so pause/snooze and policy changes apply without restarting an already-running monitor. Start local return notifications with `--proactive-presence`.
- While the PC is recently active and paired-device activity sharing is enabled, the Windows companion sends an encrypted activity timestamp to mutually verified peers at most every 30 seconds. No input events or user content are sent.
- Full-screen foreground windows and known foreground meeting clients (Teams, Zoom, Webex, GoToMeeting, Skype) suppress local return notifications using window geometry/process executable name only. A persisted manual focus-suppression checkbox, CLI override, and global pause are available.
- A return can produce a neutral Windows toast (with console fallback) and an encrypted prompt to the selected paired Android device. The user taps the Android notification; the prompt is prefilled in ChatScreen and the user must choose Send. The normal selected AI/local-model pipeline may use explicitly saved memory or the last task summary; the PC does not upload the memory or create a context card.
- Relay/network failure does not block ordinary companion startup. Encrypted handoff is sent only to a mutually verified online peer.

### Remaining

- Calendar-based meeting detection and OS-level Focus Assist / Do Not Disturb state integration remain unimplemented; users can use the manual focus toggle or pause. The user can use manual pause/focus suppression and full-screen bounds suppression.
- A separate desktop-generated context card is not implemented; the Android chat uses its existing explicit-memory pipeline only after the user chooses Send.
- “Don't ask this again” as a per-notification action is not implemented.
- Validate native Windows toast delivery, idle detection, battery/CPU overhead and the encrypted handoff on a physical Windows PC paired with an Android phone.

## Android SIM Wellbeing Check-in (#386)

### Implemented

- The feature is OFF by default and requires explicit local opt-in on the selected Android caller phone.
- Settings are available in **Settings → Proactive Companion & SIM Check-in**. The user configures primary and optional alternate destination numbers, inactivity threshold (24–720 hours), and the local caller phone.
- Only the explicitly selected caller phone may show the check-in. The Android notification opens the system dialer; the user chooses the SIM and confirms the call. Normal carrier-plan charges may apply.
- No Twilio, Exotel, Plivo, Vonage, SIP gateway, cloud telephony or external calling provider is used.
- Android app resume/user interaction records a coarse local activity timestamp. Cross-device send/receive is OFF by default and requires the separate **Share activity timestamps with paired devices** opt-in on each Android phone; timestamps are encrypted and accepted only from mutually verified peers. Turning the opt-in OFF stops send/receive and clears cached peer timestamps.
- Windows can participate in the same activity aggregation only when the separate timestamp-sharing opt-in is enabled in the Windows settings window.
- The latest known timestamp across the local phone and consent-enabled paired peers is used by the inactivity policy. The Android settings UI shows online/offline paired peers and last-known activity for offline devices; a last-known timestamp is not presented as live presence or proof of current inactivity.
- Destination/timing settings can be proposed to another mutually verified Android phone. The receiving user must approve locally; the proposal never copies the receiving phone's enable/disable consent or caller identity.
- The check-in policy enforces configurable quiet hours and a daily prompt cap. A per-process atomic prompt reservation prevents duplicate WorkManager runs on the same phone. It does not record calls or continuously monitor the microphone.

### Remaining safety and validation gates

- Automatic primary/backup SIM-caller election, caller-device priority/fallback, group-wide attempt/cooldown accounting, cross-device duplicate-call prevention, and unattended caller-device failover are not implemented. Per-phone atomic prompt reservation is not a substitute for a server-backed atomic claim/lease protocol and background liveness semantics.
- Destination numbers are format-validated and shown for user confirmation, but OTP/ownership verification is not implemented. The system dialer exposes primary and alternate destinations as user-selected actions; automatic alternate-number retry after a failed call is not implemented.
- Self-call detection is not reliable without access to the handset's own SIM number; the app does not request sensitive phone-number permissions just to guess it.
- Each caller phone currently acts only under its own local opt-in and opens the system dialer for user confirmation. Do not describe this as unattended automatic calling.
- Normal third-party Android apps cannot inject arbitrary AI-generated speech into a carrier SIM call uplink through public Android APIs. AI voice inside a normal SIM call is not implemented; no workaround or external provider is assumed.
- Validate notification permission, WorkManager timing, background-start restrictions, SIM selection, call handoff and two-phone settings/activity convergence on the target OPPO/Android version and a second Android phone.
- Offline peers contribute their last-known activity timestamp; the UI labels it as last-known/offline. Device validation must confirm stale data is never presented as live presence.

## Test and release gates

- Run the consolidated Windows companion tests, Android unit tests, Android release/security audit, APK size audit, and integration verification on the final PR head.
- Complete physical Windows-to-Android encrypted handoff and Android multi-device activity tests.
- Do not close #384 or #386, merge the PR, or claim production-ready completion until all applicable CI and physical-device gates pass.
