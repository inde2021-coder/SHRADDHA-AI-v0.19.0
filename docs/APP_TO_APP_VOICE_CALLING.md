# Shraddha AI — Free App-to-App Voice Calling

## Product requirement

Provide private, two-way voice calls between two Android phones that both have Shraddha AI installed. Calls are app-to-app over the internet, not carrier/SIM calls. The caller selects a mutually paired phone; the callee can accept or reject. A call must not start microphone capture before the user accepts. Both participants can mute and end the call.

The feature must not depend on Twilio, Exotel, Plivo, Vonage, SIP/cloud telephony, or paid AI voice APIs. Keep it opt-in and explain that mobile data/Wi-Fi is used. A direct peer-to-peer call can avoid per-minute provider fees, but NAT traversal is not guaranteed to work with STUN alone. A TURN relay such as self-hosted coturn is the open-source fallback; hosting and bandwidth may still have a cost. Never promise universally free calls on every network.

## Architecture

1. **Identity and authorization:** reuse the existing DeviceLinkManager pairing session and mutually confirmed E2E peer key. Only an online, mutually verified Android peer may receive an invite. Do not accept calls from an arbitrary device ID or plaintext relay message.
2. **Signaling:** extend the existing relay's server-side message allowlist and Android E2E message dispatch with bounded, authenticated call messages: invite, accept, reject, busy, SDP offer/answer, ICE candidate, and end. Bind every message to a random call ID, caller, callee, creation time, and short expiry. Reject replayed, stale, oversized, mismatched, or out-of-order messages. Do not log SDP, ICE candidates, audio, or secrets.
3. **Media:** integrate a maintained Android WebRTC implementation. Use audio-only peer connections by default, disable camera tracks, configure echo cancellation/noise suppression where supported, and use encrypted WebRTC media (DTLS-SRTP). Prefer direct ICE; support configurable STUN and an optional self-hosted TURN relay for restrictive NATs. Do not hardcode a third-party TURN credential.
4. **Incoming call while backgrounded:** deliver a high-priority FCM data notification only to the paired callee, then show an Android incoming-call notification/full-screen intent only when platform policy permits. Handle Android 13+ notification permission and Android 14/15 foreground microphone-service restrictions. If delivery cannot be guaranteed (force-stopped app, disabled notifications, offline phone, OEM battery restriction), show the call as unavailable rather than claiming it rang.
5. **Call lifecycle:** model Idle → Ringing → Connecting → Connected → Ending/Ended/Failed. Enforce one active call per device, invite timeout, busy/reject, disconnect timeout, ICE restart, and idempotent end. Release microphone, audio focus, wake lock, peer connection, and foreground service on every terminal path.
6. **AI conversation mode:** ordinary two-party voice calling and AI conversation are separate modes. For AI mode, route only the user's consented audio to an explicitly selected on-device model or an enabled AI provider. If no free/local speech-to-text + model + text-to-speech route is available, keep the normal peer call working and disclose that AI mode is unavailable. Do not silently upload call audio. No call recording by default.

## Existing repository foundations and gaps (checked on PR #385 head)

- DeviceLinkManager already has secure paired-device sessions, mutual E2E peer-key confirmation, encrypted message envelopes, and an allowlisted message-kind dispatch.
- Firebase Messaging is included in the Android build and a messaging service is declared in the manifest; this alone does not prove that per-device incoming-call push routing is implemented or reliable.
- The Android manifest already declares RECORD_AUDIO, INTERNET, POST_NOTIFICATIONS, and foreground microphone service permissions/types, but runtime consent, call-specific service lifecycle, notification UX, and Android background-policy compliance still need implementation and testing.
- No WebRTC dependency or app-to-app media engine was present in the inspected Android Gradle dependencies.
- Existing telephony InCallService is for carrier-call integration and is not a substitute for WebRTC media transport.
- The current paired-device E2E dispatch has no call signaling message handlers. Adding client handlers alone is insufficient until the relay server's accepted message kinds, routing, payload limits, and authentication are updated and tested.

## Delivery phases

### Phase A — secure call signaling
- Audit and update the relay server allowlist/routing.
- Add call message schemas, validation, expiry, replay protection, and unit tests.
- Add caller/callee state machine and incoming-call notification.
- Test invite/accept/reject/busy/end between two paired Android devices without opening the microphone until accepted.

### Phase B — WebRTC audio
- Add and pin a maintained Android WebRTC dependency compatible with the project's Android/ABI constraints.
- Implement audio-only peer connection, ICE/SDP signaling, audio focus, foreground service, mute, reconnect, and cleanup.
- Test Wi-Fi↔Wi-Fi, Wi-Fi↔mobile data, both directions of mobile data, app background, screen locked, and network switching.
- Add optional self-hosted TURN configuration; never make an unverified public TURN server a production dependency.

### Phase C — optional AI voice participant
- Add explicit "Talk to Shraddha" mode separately from person-to-person calls.
- Prefer on-device speech recognition, local model inference, and on-device TTS where hardware permits.
- Make cloud AI an explicit opt-in; show provider and possible quota/cost before use.
- Validate latency, echo handling, language support, and privacy before calling this complete.

## Acceptance criteria

- Only a mutually verified paired device can ring the callee.
- No microphone access before explicit accept; visible ongoing-call notification while mic is active.
- Two-way audio works and remains intelligible on supported networks.
- Caller/callee identity and call ID are authenticated; replayed or expired messages are rejected.
- Busy, reject, missed, timeout, disconnect, mute, speaker, and hang-up paths are tested.
- No audio is stored or uploaded by default.
- No external paid telephony provider is used.
- Background/force-stop limitations are documented and surfaced honestly.
- CI covers signaling/state machine tests; physical-device testing covers real audio and network traversal before merge.

## Current status

**Phase A signaling and an initial foreground-only Phase B implementation are present; end-to-end calling is not verified.**

- Added a bounded server-side allowlist and per-session authorization: paired participants only, 45-second invite expiry, callee-only accept/reject/busy, one offer/answer exchange, ICE candidate cap, one active call per participant, and terminal end handling.
- Added Android DeviceLinkManager encrypted send/receive signaling after mutual peer verification.
- Added an audio-only WebRTC engine using the size-optimized prefixed WebRTC Android artifact, direct STUN discovery, ICE candidate buffering, mute/speaker controls, and call teardown.
- Added a microphone foreground service that starts only after the user accepts/answers and has granted microphone permission.
- Added a paired-phone call card to the existing Phone Call Agent screen. It lists mutually verified online peers and offers call/accept/reject controls.

**Known blockers before this is a complete calling product:**
- The callee must currently have Shraddha open on the call screen and an active paired WebSocket; no incoming-call FCM token registration, backend push routing, or lock-screen incoming-call notification has been implemented.
- Android now fetches authenticated, short-lived per-device TURN credentials from the relay and uses the returned ICE servers. If `TURN_SHARED_SECRET` / `TURN_URLS` are not configured, it falls back to direct STUN; restrictive/symmetric NATs may still fail. A real Coturn host and Wi-Fi↔mobile-data tests are still required; TURN hosting has bandwidth costs.
- Direct peer-to-peer ICE can expose each participant's public network IP to the other peer and to the configured STUN service. The UI discloses this; a TURN relay can reduce peer IP exposure but is not configured yet.
- Call UI and signaling are not yet tested on two physical phones. No Android build/CI pass has been verified for these newest commits.
- The audio is person-to-person app calling, **not an AI voice participant**. AI speech conversation mode, on-device speech/model/TTS integration, and explicit cloud-AI consent flow remain Phase C work.
- The existing relay is a signaling path only; it does not relay audio.

Therefore this is an implementation in progress, not a released or verified calling feature. Do not mark complete until Android CI, signaling tests, background/notification behavior, two-device audio, and Wi-Fi↔mobile-data network tests pass.
