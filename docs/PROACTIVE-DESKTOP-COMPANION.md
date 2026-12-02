# Proactive Desktop Companion — implementation specification

## Status
Approved product direction; implementation is not complete yet. This document deliberately does not claim that presence detection or proactive conversations already work.

## Goal
Make the Windows Shraddha companion notice a user's return after a meaningful absence and optionally start a short, context-aware conversation without requiring the user to initiate it.

## Required behaviour
- Start only when the user explicitly enables **Proactive Companion** in the Windows companion settings.
- Detect active / idle / away / returned states using Windows last-input idle time and companion lifecycle events. Do not capture keystrokes, typed text, window contents, or browsing history for presence detection.
- Default thresholds: mark away after 2 minutes of inactivity; treat a return as a new session after 2 minutes away; use a separate configurable long-absence threshold (default 24 hours) for a “welcome back” style check-in.
- Keep timestamps and compact state locally. Do not upload presence history by default. If cross-device memory is enabled, sync only a user-approved summary, never raw activity.
- On return, build a short context card from the user's explicitly saved memory and last conversation/task summary. If no safe/relevant context exists, use a neutral greeting.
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

## Existing foundations and gaps
The repository already has a Windows companion, authenticated device pairing, local action journaling, task handoff messages, and Android ambient-intelligence policy code. These are useful foundations, but the current desktop companion documentation and code do not establish an integrated idle/return detector that autonomously initiates a context-aware conversation. Existing Android Live Eyes / Visual Lens camera functionality is separate and must not be silently repurposed as desktop presence monitoring.
