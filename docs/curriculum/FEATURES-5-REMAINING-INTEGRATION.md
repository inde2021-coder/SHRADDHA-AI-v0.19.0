# Five Requested Feature Areas — Implementation Ledger

Updated: 2026-11-29
Branch: `integration/shraddha-complete-coding-v2`

This ledger separates existing partial code from production-complete capability. A screen or adapter is not evidence that the end-to-end feature is finished.

## 1. YouTube official video publishing and X media upload

### Existing implementation
- Android `YouTubeVideoPublisher` uses the official YouTube Data API v3 resumable upload flow, with user-authorized OAuth access token input, metadata validation, bounded 8 MiB chunks, and a private-by-default visibility setting.
- X text publishing uses the official X API v2 `POST /2/tweets` endpoint.
- X image publishing uses the official X API v2 media upload endpoint followed by tweet creation. The current supported X media type is JPEG/PNG image only, with an 8 MiB limit.
- Backend social publisher keeps X credentials server-side and rejects redirects on its X requests.

### Remaining work / blockers
- X video/GIF upload is not implemented. Do not describe X media publishing as supporting all media types.
- Complete and validate OAuth consent/token refresh/revocation and account-connection UX; no publisher credential may be embedded in the APK.
- Add upload cancellation/resume state persistence and robust retry/status reconciliation for process death.
- Verify current X API plan/entitlements and media endpoint permissions with a real authorized account.
- Run official-account end-to-end tests only after coding is frozen.

### Coding hardening added in this update
- YouTube OkHttp client now disables HTTP and HTTPS redirects so a bearer token is not forwarded to a redirect destination.
- Per-chunk video byte arrays are wiped immediately after the upload request completes.

## 2. Matter device discovery, commissioning and control

### Existing implementation
- `HomeAssistantGateway` can query Home Assistant's authenticated entity registry and identify entities whose registry platform is `matter`.
- `MqttHomeAssistantBridge` supports TLS MQTT connection, a constrained state subscription, and explicit-confirmation ON/OFF/TOGGLE command publishing.
- Home Assistant REST control is HTTPS-only and restricted to a small service allowlist; each control call requires explicit confirmation.

### Remaining work / blockers
- This is Home Assistant integration discovery, not native Matter commissioning. Pairing, fabric creation, Thread credential handling, device attestation, and commissioning are not implemented in this adapter.
- Native Android Matter commissioning/controller integration, device/fabric lifecycle, secure credential storage, and capability mapping remain to be built and validated against supported Matter devices.
- MQTT broker acknowledgement is not proof that a physical device executed a command; state confirmation and timeout handling remain necessary.
- Add device capability discovery, per-device user approval, revocation, and offline/LAN behavior before calling the feature complete.

## 3. Full App Builder pipeline

### Existing implementation
- The repository contains agent/operator and task scheduling infrastructure that can accept goals and queue background AI work.

### Remaining work
- No verified end-to-end App Builder pipeline was found in the current integration branch during this review.
- Still required: requirements/specification capture, project templates, deterministic file generation, dependency and secret policy, isolated build execution, lint/compile/test gates, artifact packaging, preview, user approval, deployment, rollback, and build logs.
- Arbitrary generated code must not execute inside the Android app process. Build execution requires an isolated runner and explicit user approval for external effects.
- Until the pipeline exists end to end, do not represent a task queue or code-generation helper as a full App Builder.

## 4. CAD / 3D authoring and export

### Existing implementation
- `Cad3dExport` imports the geometry subset of Wavefront OBJ (vertices and faces) and exports OBJ, ASCII STL, and ASCII PLY.
- It validates mesh bounds, vertex/triangle counts, indices, finite coordinates, and degenerate triangles.
- The current UI is an OBJ import/export utility; it is not a CAD authoring workspace.

### Remaining work
- Parametric Box/Cylinder/Sphere creation, Move/Scale/Rotate controls, a 30-step in-memory Undo stack, model bounds and an auto-fit wireframe preview are now present in the CAD screen. A full authoring workflow still needs snapping, constraints, dimensions, materials, scene hierarchy, interactive camera controls and persistent projects.
- STEP/IGES and native parametric CAD support are not present.
- Add mesh preview and round-trip interoperability checks, binary STL/PLY where needed, and robust large-model streaming rather than constructing all output in memory.
- Add export/import UI for the supported formats and explicit units/scale metadata.

## 5. Offline task handoff and automatic task execution

### Existing implementation
- The current screen persists background AI tasks through the scheduler/WorkManager path and displays task history/results.
- The screen itself documents that cloud providers require network access.

### Remaining work
- This is not yet a full offline peer-to-peer handoff protocol.
- Required: signed task envelope, stable task ID/idempotency key, expiry, capability manifest, sender/receiver trust and consent, encrypted transfer queue, resumable delivery, acknowledgement, deduplication, cancellation propagation, and conflict handling.
- Define a local execution policy that distinguishes tasks executable fully offline from tasks that require cloud/network access.
- Add durable result handback and retry semantics across Android/Windows reconnects. Never claim a cloud task ran offline.

## Completion rule
These five feature areas remain open until implementation, UI integration, permission/credential flows, failure recovery, and post-coding validation are all complete. Per project workflow, do not run the final test/build campaign during the coding phase. GitHub Actions may run automatically; that is not a declaration that the project verification phase has begun.

## Additional non-duplicating hardening (2026-11-29)
- Existing YouTube publisher now refuses to advance a resumable upload after HTTP 308 unless YouTube explicitly returns a valid `Range` acknowledgement. This prevents silently skipping a chunk when the server did not confirm accepted bytes.
- Added source-level regression cases for complete, partial, missing/malformed, and out-of-window byte-range acknowledgements. Tests were added but not run.
- Existing Home Assistant Matter-registry discovery now always cancels/closes its WebSocket and shuts down its dedicated executor in a `finally` block, including timeout and failure paths.
- No second uploader, Matter adapter, CAD exporter, App Builder, or task queue was created. Existing components were extended only.

- OBJ import now rejects source files with more than 1,000,000 lines, individual lines over 1 MiB, and faces containing more than 4,096 vertices. These bounds stop pathological single-line and polygon inputs before large parser allocations; regression tests were added but not run.

- Existing Android background-task enqueue now normalizes and allowlists output language (`AUTO`, `HI`, `EN`, `MR`, `SA`) before persisting the task; unsupported values are rejected before scheduler submission. The existing handoff screen now shows Marathi (`MR`) as an available option. Regression tests were added but not run.\n- App Builder now has a safe declarative project model, versioned JSON codec, deterministic Compose source generator, and a first visual studio composable. Model validation and generator regression tests were added. Navigation wiring, durable save/load, isolated Android build and artifact lifecycle remain outstanding.\n- YouTube's selected source video is now copied into app-private files storage and is no longer deleted when an upload attempt fails; this preserves the original bytes for manual recovery. The resumable upload URL and acknowledged offset are still not durably stored, so automatic resume after process death is not yet complete.

- Android's existing paired-PC remote-action receiver now applies NFKC normalization, strips invisible Unicode format controls, and checks compact and deliberately spaced secret terms before accepting typed text. This aligns Android's receiver-side secret-input protection with the Windows companion validator; the existing click-text path remains available for locating UI labels without typing into them. Regression cases were added for zero-width OTP, spaced password/OTP/UPI PIN, Hindi OTP/password/CAPTCHA, recovery phrase, and secret-key text. Tests have not yet been run.

- Windows Offline Language Lab now rejects symlinked ASR model files and IndicF5 model directories before resolving them, and rejects symlinks nested anywhere inside an IndicF5 model tree. This prevents a configured local model path from redirecting model loading to an unapproved file tree. Regression tests were added for direct and nested symlinks; they have not been run.

## Additional implementation progress (2026-11-30; automated verification pending)
- CAD core creates validated parametric box, cylinder and UV-sphere triangle meshes and supports validated translate, non-uniform scale and axis rotation operations. Unit tests cover primitive counts, transforms and invalid inputs. The CAD screen now exposes primitive creation, Move XYZ, Scale XYZ, Rotate X/Y/Z, a 30-step in-memory Undo stack, model bounds and an auto-fit isometric wireframe mesh preview, alongside OBJ import and OBJ/STL/PLY export. Persistent project files, selectable scene hierarchy, snapping/constraints, dimensions/material editing, interactive camera manipulation, STEP/IGES and binary streaming exports remain open. Android build verification for this UI increment is pending.
- Smart Home now includes an Android Google Play services Matter commissioning action using the official CommissioningClient flow and a result callback; it commissions into the phone's Android fabric. It is not a custom Shraddha fabric commissioner and does not automatically share the device to Google Home or Home Assistant. Commissioning requires compatible Google Play services, user consent and a real commissionable Matter device.
- The Matter commissioning dependency and UI code were added to the integration branch. Android compilation and device commissioning have not yet been verified; wait for CI and physical-device testing before treating this as complete.
- App Builder still needs a true visual editor/project model, deterministic source generation, isolated build/test runner, artifact install/export, preview and approval gates. Website Forge alone is not a complete visual native-app builder.
- YouTube still needs durable encrypted upload-session persistence and UI recovery wiring around the existing status/resume primitive; no real account upload was performed.
- X still needs OAuth 2.0 PKCE account connection/token refresh/revocation and resumable video/GIF media upload, plus entitlement validation with the user's X developer app.
- These are partial coding increments, not completion claims. Keep PR #323 draft and unmerged until code audit and CI are successful.

## Corrected implementation update (2026-11-30; verification still pending)

This section supersedes earlier "remaining work" bullets where they conflict with the current branch state.

### App Builder
- AppBuilderStudioScreen is registered as the app_builder route and can be opened from Project Lab.
- The visual studio supports TEXT, BUTTON, TEXT_FIELD, SPACER and DIVIDER components, label editing, reordering, removal, live preview, encrypted local project save/load, JSON export and Compose source export.
- Generated screens now accept an onAction callback so generated button handlers have a declared target.
- Still not a complete native-app factory: generated actions need application-specific implementation; isolated Gradle build/test, APK packaging/signing, install preview, dependency allowlisting, artifact lifecycle and approval gates remain outstanding.

### CAD Authoring
- The cad_export route exposes parametric Box/Cylinder/Sphere creation, Move/Scale/Rotate, Undo, wireframe preview, bounds, OBJ import and OBJ/STL/PLY export.
- Snapping, geometric constraints, dimension tools, materials, scene hierarchy, camera interaction, durable project storage, STEP/IGES and binary/streaming exports remain outstanding.

### Matter
- The Smart Home screen exposes native Google Play services CommissioningClient commissioning to the phone's Android fabric.
- A separate matter_commissioning route supports an empty-payload Google QR scanner flow or a manually entered MT: payload / 11- or 21-digit pairing code. Pairing payloads are not persisted.
- Home Assistant Matter registry discovery remains a separate post-commissioning integration. A custom Shraddha Matter fabric, direct Matter control and physical-device commissioning verification are not claimed.

### YouTube
- YouTubeUploadRecovery encrypts the resumable upload URL and metadata in Android Keystore-backed storage; the original source video remains in app-private storage.
- YouTubePublishScreen saves the session as soon as YouTube returns its upload URL and exposes a Resume action. Resume first queries YouTube's acknowledged offset; it does not blindly resend bytes. OAuth access tokens are not persisted.
- Real Google OAuth consent and upload have not been tested with the user's Google account; Google Cloud OAuth client/package/signing SHA-1 configuration is still required.

### X
- Added OAuth 2.0 Authorization Code + PKCE with one-time, expiring state, tweet.read, tweet.write, users.read, media.write and offline.access scopes.
- Backend stores access/refresh tokens AES-256-GCM encrypted in the owner's Firestore connection record and refreshes access tokens server-side. Android has Connect, Check Connection and Disconnect controls; no X token is embedded in the APK.
- Added X MP4/GIF INIT/APPEND/FINALIZE/STATUS media flow and composer selection for JPEG/PNG, MP4 and GIF. The bounded media path currently caps uploads at 8 MiB.
- Configure these backend environment variables before use:
  - X_OAUTH_CLIENT_ID: the X developer app's OAuth 2.0 client ID (public client / PKCE enabled).
  - X_OAUTH_REDIRECT_URI: exact HTTPS callback, https://YOUR_GATEWAY_HOST/api/social/x/oauth/callback, also registered in the X developer console.
  - X_OAUTH_ENCRYPTION_KEY: randomly generated 32-byte key, encoded as base64 or 64 hex characters. Keep it only in the backend secret store and back it up securely; losing it makes saved OAuth records unreadable.
  - FIREBASE_SERVICE_ACCOUNT_JSON, SOCIAL_PUBLISHER_OWNER_UID, and the existing secure gateway settings must also be configured.
- Real X developer-app consent, account connection, token refresh against X, and media publishing remain unverified. API plan/entitlement and media restrictions must be checked with the user's X developer account.

### Verification boundary
- Code changes above are committed to the draft integration branch only.
- Backend tests and Android unit/build tests have not yet been executed in this environment. Physical device commissioning and real Google/X account actions have not been run.
- Do not merge or deploy until CI/build and test results are reviewed.


## Incremental UI hardening (2026-11-30)
- App Builder now allows editing initial text-field values and button action keys, while preserving the existing encrypted local save/load and JSON/Kotlin export. It remains a screen composer rather than a complete multi-screen APK build pipeline.
- CAD editor already had a versioned project codec and SAF save/reopen flow; the authoring screen now also exposes optional XYZ grid snapping for Move. Project files are portable JSON and remain separate from mesh exchange exports.
- X video upload was aligned with the current X API v2 protocol: dedicated /2/media/upload/initialize, /{media_id}/append, /{media_id}/finalize paths; STATUS uses the documented command query. GIF uses the v2 simple media upload path with tweet_gif category. The in-app media payload remains capped at 8 MiB, below the platform's advertised category limits.
- X Disconnect removes the encrypted server-side token record. Provider-side OAuth grant revocation is not invoked; remove Shraddha AI from X account connected apps for full provider revocation.
- Verification remains pending on GitHub Actions; no merge, production deployment, or real-account publishing has been performed.

- CAD preview now includes a user-controlled orbit/yaw slider; grid snapping remains optional and applies only to XYZ Move deltas. Full scene hierarchy, constraints and material authoring are still open.


### Additional hardening after the previous update
- Matter commissioning now includes Google Home Mobile SDK (`play-services-home:16.0.0`) and Home module delivery metadata; code-only UI wiring without the SDK dependency is no longer the intended state.
- App Builder imports external JSON projects, escapes Kotlin keyword package segments (for example `in`), and rejects reserved Kotlin identifiers before source generation.
- CAD adds a parametric cone primitive alongside Box, Cylinder and Sphere.
- YouTube resumable records now include a SHA-256 fingerprint of the original private video. Resume verifies the complete file content before asking YouTube for the acknowledged offset; same-size file replacement is blocked.
- X OAuth refuses authorization tokens that do not grant both `tweet.write` and `media.write`. X video and GIF uploads wait for provider processing before creating the post.


### App Builder export update
- Added Android Studio starter-project ZIP export with Gradle Kotlin DSL files, manifest, generated Compose screen, launcher Activity and README build steps.
- Generated button actions currently show their action key in a Toast; app-specific business logic must still be wired before production. The ZIP is not a signed APK and does not include signing keys or a self-contained Gradle wrapper.
- Export generation has unit coverage for expected project files and callback-name collision validation.


### X media limits
- The X API's documented one-shot upload supports images and GIFs; video uses the dedicated chunked v2 endpoints. This build limits binary payloads to 8 MiB and enforces X's 5 MiB image ceiling; the official GIF category can allow more, but the current app gateway intentionally stays below its own 8 MiB cap.

- CAD Move now has independent X/Y/Z axis locks, in addition to optional grid snapping. These are basic translation constraints; full parametric/geometric constraint solving is still not implemented.

- X OAuth PKCE state and verifier are now stored encrypted in a separate Firestore collection and consumed atomically on callback, so authorization survives separate/serverless backend instances and state replay is rejected. Configure Firestore TTL on the `expiresAt` timestamp field of `socialOAuthStates` to clean up abandoned consent attempts.
