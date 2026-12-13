# Proactive Desktop Companion — implementation specification

## Status
Implementation in progress. Local Windows idle/return detection, persistent timestamp-only policy state, explicit CLI opt-in, configurable quiet hours/cooldown/daily limits, full-screen suppression, and disable/clear controls are integrated into the desktop companion runtime. Notifications use an optional native Windows toast with console fallback. Android has a consent-gated local 48-hour SIM check-in settings UI, app activity timestamps, paired-device activity exchange and approval-only settings proposals. Windows settings UI, context-card generation, meeting detection, dynamic focus integration, pause/snooze controls, multi-device caller election and physical-device validation remain incomplete.

## Goal
Make the Windows Shraddha companion notice a user's return after a meaningful absence and optionally start a short, context-aware conversation without requiring the user to initiate it.

## Required behaviour
- Start only when the user explicitly enables **Proactive Companion** in the Windows companion settings.
- Detect active / idle / away / returned states using Windows last-input idle time and companion lifecycle events. Do not capture keystrokes, typed text, window contents, or browsing history for presence detection.
- Default thresholds: mark away after 2 minutes of inactivity; treat a return as a new session after 2 minutes away; use a separate configurable long-absence threshold (default 24 hours) for a “welcome back” style check-in.
- Keep timestamps and compact state locally. Do not upload presence history by default. If cross-device memory is enabled, sync only a user-approved summary, never raw activity.
- On return, send a neutral encrypted handoff prompt that asks the existing Android chat to use only explicitly saved memory / last task summary if the user chooses Send. No desktop-generated context card or automatic message submission is performed.
- Ask one concise, non-intrusive question; do not claim to know where the user was or what they did.
- Enforce cooldowns, daily limits, quiet hours, meeting/focus mode, full-screen/presentation suppression, and a global pause switch.
- Never interrupt calls, meetings, games, presentations, or user-selected focus sessions. Allow snooze and “don't ask this again”.
- Camera is optional and OFF by default. Presence detection must work without camera. If camera is later enabled, show a clear indicator, use a separate consent toggle, process locally where possible, and never identify people or infer sensitive traits.
- If the relay/network is unavailable, keep local state and do not block normal companion startup.
- Provide an explanation/log entry for why a proactive message was triggered, plus controls to clear local presence history.

## Safety and privacy acceptance criteria
1. Default state is OFF until the user opts in.
2. No camera permission or image capture is required for idle/return detection.
3. No keylogging, screen capture, OCR, microphone recording, or window-content collection is used by the presence detector.
4. Quiet mode and pause suppress all proactive speech/notifications immediately.
5. Cooldown and daily cap are enforced across restarts.
6. A long absence produces a neutral greeting, never an accusation or an invented explanation.
7. User can inspect and clear the local state.
8. Unit tests cover clock rollback, restart persistence, thresholds, cooldown, quiet hours, and duplicate notifications.
9. Windows integration tests verify GetLastInputInfo handling and safe failure on unsupported platforms.
10. End-to-end tests verify the message reaches the user only through an approved Shraddha notification/chat surface.

## Implementation plan
1. Add a small platform adapter for Windows idle-time detection with a testable clock abstraction.
2. Add a persistent local presence state store (SQLite) containing only timestamps, opt-in state, cooldown state, and minimal task/conversation reference IDs.
3. Add a policy engine for idle/away/return/long-absence transitions, quiet mode, meeting suppression, cooldowns, and daily caps.
4. Connect policy events to the existing authenticated desktop companion relay and the approved conversation/notification surface. Do not invent a new unauthenticated endpoint.
5. Add settings UI/CLI flags for enable, thresholds, quiet hours, pause, snooze, and clear history.
6. Add tests, Windows packaging coverage, and a physical-PC soak test for false triggers and battery/CPU overhead.

## Implemented in the current feature branch
- Windows `GetLastInputInfo` adapter and SQLite state for explicit opt-in, away/return transitions, cooldowns and daily notification caps.
- Local settings window: launch `shraddha_pc_companion.py --presence-settings` to configure thresholds, quiet hours, pause, snooze, clear local history, and an independent opt-in for timestamp-only activity sharing with mutually verified paired Android devices. Changes are read by the running monitor on its next poll.
- When paired-device activity sharing is enabled, the Windows companion sends a coarse timestamp at most every 30 seconds while the PC is recently active. It does not send input events, titles, screenshots, audio, or user content.
- CLI opt-in via `--proactive-presence`; disabled unless this flag is supplied and the user confirms the privacy prompt.
- Configurable away/long-absence thresholds, polling interval, cooldown, daily cap and local quiet-hours command-line values; full-screen foreground windows suppress reminders using window bounds only, and a manual focus-suppression flag is available.
- The local monitor runs alongside the authenticated relay loop and survives relay reconnects; it does not require or upload presence data to the relay.
- `--disable-proactive-presence` pauses and disables the stored opt-in; `--clear-presence-data` erases local presence state and opts out.
- Neutral return reminders use the optional `winotify` Windows toast, falling back safely to an attached console; the full Windows executable bundles the optional toast dependency.
- Android chat handoff is not yet implemented.
- Encrypted `presence_activity` messages carry only an activity timestamp between mutually verified paired devices. The receiver rejects stale/future timestamps.
- Android app resume/user interaction broadcasts coarse activity timestamps to mutually verified Android peers. The Windows companion does not yet participate in this encrypted heartbeat protocol.
- Android Operator Tools now exposes a local consent settings dialog for the SIM check-in: primary/alternate numbers, 24–720 hour threshold, explicit opt-in, selected caller phone and a disable control. The system notification opens the dialer only; the user chooses the SIM and confirms the call. No unattended carrier call is made.

## Remaining acceptance work
- Verify the encrypted desktop-to-Android chat handoff on a real paired Windows PC and Android phone. The user taps the Android notification and then chooses Send in ChatScreen; the normal selected AI provider/local-model pipeline can use explicitly saved memory. This is a chat handoff, not an unattended voice conversation.
- Add Windows settings UI for opt-in, thresholds, quiet hours, pause/snooze and clearing local history; currently the Windows opt-in is a CLI flag and console reminder.
- Integrate meeting detection and dynamic focus-mode suppression; full-screen bounds suppression and a per-run manual focus-suppression flag are now implemented.
- Add a persistent Windows settings UI and global pause/snooze controls; the native Windows toast is implemented but still needs physical-PC delivery validation.
- Validate non-blocking Windows toast delivery and approved encrypted Android chat handoff on physical devices.
- Android devices exchange encrypted activity timestamps with mutually verified peers; only coarse timestamps are retained locally, and the latest timestamp across this phone and its paired peers is used by the 48-hour policy. Automatic primary/backup caller election and cross-device duplicate-call prevention are not implemented. Do not enable unattended failover until a server-backed atomic lease/claim protocol and background liveness semantics are designed and tested. Each phone still opens its own system dialer and requires the user to choose the SIM and confirm the call. Encrypted settings proposals are wired into the Android paired-device UI: the sender must explicitly confirm sharing; only phone destinations and reminder timing are sent over the mutually verified E2E channel; the receiving user must approve locally; local enable/disable consent and selected SIM caller identity are never copied. This path still needs two-physical-phone acceptance testing.
- Run the full Windows + Android CI matrix and validate on the target PC and Android 15 phone.
- Normal third-party Android apps cannot inject arbitrary AI-generated audio into a carrier SIM call uplink through public Android APIs. AI voice inside a normal SIM call remains unimplemented; it requires OEM/system-level call-audio support or a separately validated device-specific approach. No external telephony provider is used.

## Existing foundations and gaps
The repository already has a Windows companion, authenticated device pairing, local action journaling, task handoff messages, and Android ambient-intelligence policy code. These are useful foundations, but the current desktop companion documentation and code do not establish an integrated idle/return detector that autonomously initiates a context-aware conversation. Existing Android Live Eyes / Visual Lens camera functionality is separate and must not be silently repurposed as desktop presence monitoring.
