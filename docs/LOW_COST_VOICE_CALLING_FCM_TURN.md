# Low-cost app-to-app voice calling: FCM and TURN rollout

## Current behavior and limits

The paired-device call signaling is encrypted end-to-end. WebRTC now fetches a per-device ICE configuration from the authenticated relay endpoint when the secure WebSocket connects. Google STUN remains the fallback; short-lived Coturn credentials are used only when TURN is configured on the server. The relay keeps pairing sessions in process memory. Therefore a callee whose WebSocket is disconnected cannot currently receive a durable offline call invitation. A process restart also loses active pairing sessions. Do not describe the current implementation as background/offline-call capable.

Android FCM can deliver a notification while the app is backgrounded or ordinarily swiped away, subject to Android/OEM battery policies and notification permission. Android force-stop is a platform boundary: delivery is not guaranteed until the user manually launches the app again.

## TURN credentials endpoint

The backend now exposes:

`GET /api/device/ice-servers?sessionId=<session>&deviceId=<device>`

It requires the paired device's bearer token. If `TURN_SHARED_SECRET` and `TURN_URLS` are absent, it returns the public STUN fallback and `relayAvailable:false`. If configured, it creates Coturn REST credentials using HMAC-SHA1 with a bounded 60–900 second lifetime. The shared secret is never returned to the client.

Environment variables:

- `TURN_URLS`: comma-separated `turn:` / `turns:` endpoints.
- `TURN_SHARED_SECRET`: random server-only secret of at least 32 characters; configure the same value as Coturn's `static-auth-secret`.
- `TURN_CREDENTIAL_TTL_SECONDS`: 60–900 seconds; default 600.

The endpoint authenticates against the relay's in-memory session map, so it is available only while the session exists on that backend process. Android now fetches it when the secure WebSocket opens and passes validated `iceServers` into the WebRTC PeerConnection. If TURN variables are absent, the endpoint returns STUN-only fallback. This client/server integration is covered by backend CI, but real TURN media traversal still requires a provisioned Coturn server and two external networks.

## Coturn deployment

Use a low-cost Linux VPS only after approving its recurring cost. Install Coturn, enable long-term REST authentication with `use-auth-secret`, configure `static-auth-secret` to match `TURN_SHARED_SECRET`, set a realm, restrict relay port range, and open UDP/TCP 3478 plus the configured relay port range. For restrictive mobile networks, provide a TLS TURN listener on 443 where supported. Monitor bandwidth and set provider-side quotas/alerts. TURN relays audio and can incur bandwidth charges; prefer direct P2P first.

## FCM offline-call work still required

A complete offline invitation implementation must:
1. Register/refresh/revoke each device's FCM token using its paired-device bearer credential and explicit FCM + push consent.
2. Persist token ownership and pending invitations in Firestore (not in process memory), with TTL, one-use claim, replay protection and device/session binding.
3. On invite, store only an opaque invite ID and send a high-priority data message containing `type=incoming_voice_call` and that ID. Never include SDP, ICE candidates, bearer tokens, encryption keys, phone numbers or private call content in push payloads.
4. On notification action, authenticate to claim the pending invitation, then establish the normal E2E signaling channel and negotiate WebRTC.
5. Add Android notification permission handling, Accept/Reject actions, deep-link validation and notification-channel tests.

The backend must have `FIREBASE_SERVICE_ACCOUNT_JSON` for Firebase Admin messaging and Firestore. Do not commit a service-account key. Push delivery is not live until server credentials, Firestore rules/permissions and a real Android device test are complete.

## Verification

Run `npm test` and `npm run check` from `backend/`. TURN helper tests validate HMAC output, expiry bounds, invalid configuration and STUN fallback. A live TURN connectivity test requires an actual Coturn server and two external networks; no server is provisioned by this change.
