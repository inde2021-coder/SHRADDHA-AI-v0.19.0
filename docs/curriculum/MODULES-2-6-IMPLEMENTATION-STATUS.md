# Shraddha AI — Modules 2–6 implementation status

Working branch: `integration/shraddha-complete-coding-v2`

This document separates source-code implementation from model/data availability and validation. It is not a release-readiness claim.

## Module 2 — Local AI Brain

Implemented in source:
- Added `LocalBrainCoordinator` to execute the existing offline-first policy.
- A local-model failure or empty response is surfaced; it does not silently retry through a cloud provider.
- Cloud execution is reachable only when the policy explicitly selects the free API route after network availability, user opt-in and quota checks.
- Wired the coordinator into the Android on-device LLM action and the local Indic microphone conversation path.
- Added regression test source for local failure/no-cloud fallback, opt-in gating, authorized free API routing and private document knowledge priority.

Pending:
- Validate encrypted document retrieval, citations, model import, LiteRT-LM backend selection and real-device memory/latency on target phones.

## Module 3 — Offline TTS

Implemented in source:
- Android `OfflineShraddhaVoiceRuntime` uses sherpa-onnx Piper/VITS on CPU for Hindi, Marathi, Sanskrit and English voice-pack profiles.
- Voice packs are imported explicitly from a user-selected folder into app-private storage; model weights are not bundled or downloaded implicitly.
- Offline Indic conversation calls the local TTS runtime only when the matching local pack is installed and its stored pack fingerprint still matches. Stop/cancel invalidates playback; no Google/Android TTS or cloud fallback is used.
- The Voice screen exposes per-language local voice-pack import and status.
- Import now requires `voice-pack.json` to list every payload file and its SHA-256. Missing, extra, malformed or mismatched hashes are rejected before pack activation.
- Added the voice-pack folder/manifest format and trust/licensing guidance in `ANDROID-OFFLINE-VOICE-PACK-FORMAT.md`.

Pending:
- Licensed, publisher-authenticated Hindi, Marathi, Sanskrit and English voice packs still need to be supplied and imported; a manifest's self-declared hashes alone do not authenticate its publisher.
- Native-speaker pronunciation, intelligibility, memory and latency checks are required before claiming language quality.
- Sanskrit pronunciation needs specialist review. Pawari TTS remains blocked on community-specific consented data and review.

## Module 4 — Offline Translation

Implemented in source:
- Windows Language Lab exposes Hindi, English, Marathi and Sanskrit.
- IndicTrans2 routes each request to a direction-specific local checkpoint: `en-indic`, `indic-en` or `indic-indic`.
- Checkpoints load from local-only paths; remote model code and implicit downloads are not used.
- Individual environment paths or a root folder with all three checkpoints are supported.
- Each direction now fails closed unless its folder contains `config.json` and at least one `.safetensors` weight file; symlinked checkpoint directories, config files and weight files are rejected before model loading.
- Added regression coverage for a symlinked checkpoint directory and repaired the missing local test fixture in the direction-checkpoint test.
- Model loading uses `use_safetensors=True`, `local_files_only=True`, `eval()` and a lock around direction switching/inference.
- Input length/NUL checks, language-code normalization, output-size cap and same-language identity handling are implemented.

Pending:
- Install the three licensed local IndicTrans2 checkpoints and verify all requested directions on the user's Windows hardware.
- Added Android UI to send up to 5,000 characters to a mutually fingerprint-verified paired Windows PC using the existing E2E channel. Windows shows a local approval dialog, runs the local IndicTrans2 runtime only after approval, and returns a bounded encrypted response. Android correlates responses to outstanding request IDs and rejects malformed/unmatched replies; outstanding requests are capped.
- This is Android-to-Windows assisted offline translation, not an Android-native translation engine. Native Android tokenizer/model/pre/post-processing and model artifacts are still required for phone-only offline translation.
- Sanskrit/Marathi translation quality must be measured on held-out reviewed sentences.

- Added an Android-to-Windows translation request path over the existing mutually fingerprint-verified E2E peer channel. Requests are bounded to 5,000 characters and supported language codes; responses are bound to a pending request ID and originating peer, with unsolicited/expired replies rejected.
- Windows requires a local user approval dialog before passing text to the local IndicTrans2 runtime; it sends only an encrypted response. Duplicate request IDs are blocked for the active companion session.
- Android UI exposes paired-PC translation and result copy. This is a PC-assisted offline path, not an Android-native offline model. Actual local checkpoint files, runtime compatibility, and end-to-end device validation remain prerequisites.
- Added the actual paired-PC translation controls to the Android Device Center: bounded text input, source/target language codes, trusted-online-peer gating, request submission, response display and copy. Windows decline responses now also echo the exact source/target pair so Android's strict response policy can accept a legitimate declined request. This closes a protocol/UI mismatch discovered during integration review.
- Hardened Android response correlation: each pending request now records peer, creation time, source language and target language. A response is accepted only when all four match, its ID is valid, its age is within ten minutes, and its success/error payload is bounded. The pending entry is atomically consumed only after validation; a mismatched peer cannot consume another request. Added JVM policy tests for peer/language mismatch, expiry, malformed IDs and payload bounds.
- Pending-request cleanup now removes both expired and future-dated entries (for example after a device wall-clock rollback), so invalid requests cannot occupy the 20-request capacity indefinitely. Expired/future entries are also removed when explicitly consumed.

### Module 4 — local checkpoint and long-input hardening (coding update)
- Windows IndicTrans2 now rejects symbolic links throughout the entire selected checkpoint tree, including nested tokenizer assets and weight shards, rather than checking only the top-level config and weight files.
- Translation tokenization no longer silently truncates long input. The runtime checks the encoded sequence and returns a clear split-the-passage error above 1,024 tokens; generation uses an explicit 512-token output budget.
- These are source changes only. No Python tests, Android builds, or model/device validation were run during this coding phase.

## Module 5 — Marathi offline ASR

Implemented in source:
- Added a Marathi sherpa-onnx IndicConformer release model and its matching language-specific token table.
- Pinned the model SHA-256 to `2f175ac95ba94df5e70fb24a59619c4f0c892f62ac6dca353268f3d596a89289`.
- Pinned the tokenizer SHA-256 to `1fa2b1c57360011169a4c47d987b41662ab1187c11fcbfa2af2bd827560b2f65`.
- User-initiated download uses the same verified partial-file, checksum and recovery path as the other IndicConformer packs.
- Marathi is selectable through the existing offline voice session and microphone pipeline.
- Added attribution and configuration test source.

Pending:
- Download and load the artifact on Android, then validate real microphone Hindi/Marathi separation, long utterances, memory and latency on physical devices.
- Tests and build are deliberately not run during this coding phase.

## Module 6 — Pawari

Implemented in source:
- Retained fail-closed behavior: Pawari is not mapped to Hindi/Marathi and is not advertised as a supported ASR, TTS or translation model.
- Dataset validator requires pseudonymous speaker IDs and explicit `train`/`dev`/`test` assignments.
- Packaging rejects symlinked CSV/audio/output entry points and re-checks source audio paths immediately before copying to reduce path-swap attacks.
- Validator rejects speaker leakage across splits.
- Updated field-collection CSV template and guidance to capture speaker-disjoint splits.
- Added regression test source for split leakage and invalid split labels.

Blocked by required external inputs:
- No verified, licensed Pawari audio/text corpus is currently present in the repository.
- Community fluent speakers from Balaghat, Seoni, Gondia and Bhandara must confirm their own variety labels, review transcripts and pronunciation, and provide separate consent for transcription, research, commercial training and voice synthesis.
- A genuine Pawari ASR/TTS/translation model cannot be created or validated from an empty dataset. Do not synthesize fake Pawari data or label Hindi output as Pawari.

## Validation phase

Per the agreed workflow, Android build, JVM/Python tests, emulator tests, physical microphone tests and model quality evaluation remain deferred until coding scope is complete. No test-pass, build-pass, merge or deployment claim is made here.


## Module 7 — Backup & Restore (guardian safety-state boundary)

- Manifest version 12 explicitly excludes guardian PIN hashes, PIN lockout counters, guardian-mode state, learning daily-limit/usage counters and temporary override windows. Curriculum completion is portable; device-local child-safety controls must be configured and verified on the destination device.
- The exclusion avoids transferring a parent credential or weakening a destination device's local safety policy.

## Module 7 — Backup & Restore (version 12 compatibility)

- Version 12 is the current format. It adds opted-in encrypted voice conversation history and explicitly lists guardian PIN/lockout, guardian mode and learning usage state as device-local exclusions.
- Historical manifest versions 1–11 are still accepted with their exact historical included/excluded lists. Legacy backups without a coverage manifest remain supported.

## Module 7 — Backup & Restore (opted-in voice conversation history)

- Manifest version 12 adds the separately encrypted recent voice conversation history to portable user backups, but only when its existing encrypted-history preference is enabled. Disabled history exports as disabled with no turns.
- The outer backup passphrase envelope encrypts the exported turns again. Validation rejects malformed roles, excess turns, sensitive-looking credential/OTP content and any turn payload while persistence consent is off.
- Restore applies the saved preference and re-encrypts turns under the destination device's Android Keystore key; it never transfers the source device key. If an opted-in history cannot be decrypted during export, backup fails instead of silently omitting it.
- Android instrumentation test sources cover valid/disabled consent states and malformed/sensitive records. Full encrypted Keystore round-trip on a clean test profile remains to be executed during Module 8.

## Module 7 — Backup & Restore (manifest-to-payload integrity)

- Export validates the generated manifest against the assembled payload before encryption; restore validates the manifest version and exact section lists and verifies every declared included section is present in the decrypted payload.
- The AKKPS common-default category additionally requires portable-section version 2 and a commonFields object. This blocks an incomplete or edited envelope from claiming a section it does not carry.
- Regression test sources cover missing payload sections and missing AKKPS common defaults. They have not been executed yet.

## Module 7 — Backup & Restore (device-specific consent boundary)
- Failed restores use a separate same-device People Memory snapshot to reinstate the previous local online-context consent. Successful portable restores intentionally reset that consent to OFF and require fresh review.


- Manifest version 11 explicitly excludes per-device privacy/notification consents, including online AI context consent, Firebase push/FCM opt-ins and Android permission grants. These require fresh user review on the destination device; restoring a data backup must not silently grant consent.
- Versions 1–11 remain accepted with their exact historical coverage lists.

## Module 7 — Backup & Restore (Firebase cloud-vault boundary)

- Manifest version 10 explicitly states that remote Firebase vault copies and Firebase account credentials are not part of the local portable backup. The local encrypted memory records are included; remote records remain in Firebase and are not modified by portable restore.
- Versions 1–11 remain accepted with their exact historical included/excluded lists. No Firebase login or cloud deletion is attempted during local backup/restore.

## Module 7 — Backup & Restore (device-bound external action safety)

- Manifest version 9 explicitly excludes Command Execution, Operator Action and Voice Tool action journals. Their in-flight/uncertain state is tied to the original device and current external app state; copying it to another device could misrepresent whether a call, message, form submission or other side effect already occurred.
- These journals are not replayed by backup restore. Portable workflow checkpoints remain a separate section and restore their interrupted steps as failed/review-required.
- Versions 1–11 remain accepted with the exact historical coverage lists.

## Module 7 — Backup & Restore (AKKPS verified common defaults)

- Added the local AKKPS administrative defaults (district, block and tehsil) to the portable AKKPS backup section.
- The adapter only accepts the three approved administrative labels and bounded plain-text values. Existing malformed preference data causes export/update to fail closed instead of being silently replaced or omitted. Farmer identity, phone numbers, plot IDs, survey numbers and measurements are not part of this common-default record.
- AKKPS portable section version 2 carries these defaults; version 1 remains restorable without them. This category was introduced in manifest version 8 and remains included in the current version 12 manifest.
- Added Android instrumentation coverage for encrypted backup round-trip and preservation of corrupt existing defaults. It has not been run.

## Module 7 — Backup & Restore (external media portability boundary)

- Manifest version 7 explicitly excludes assistant avatar media, external source files, and Android content-URI permission grants. Personal Knowledge exports include the extracted text and source reference metadata, not the original external PDF/image file or its permission grant.
- Versions 1–6 remain readable with their original exclusion list. Manifest versions 7–12 explicitly list external media and source-file URI grants as exclusions; no version claims to transfer model files, Android permissions, or a full device image.

## Module 7 — Backup & Restore (AKKPS Runner inventory)

- Added the second encrypted AKKPS Runner inventory family, which records the inspected module/capability checklist separately from the observed-route inventory.
- Restore validates the versioned module inventory with its codec before replacing the encrypted local record.
- Coverage manifest version 6 includes this category; versions 1–5 remain accepted.

## Module 7 — Backup & Restore (device people/care/task records)

- Added portable backup for the encrypted person_directory, kids_profile, kids_care_log and task_inbox record families already supported by Device Recovery.
- Export includes only those four exact key families. Restore rejects unknown keys and validates the record structure using the Device Recovery validation policy before atomically replacing the selected encrypted families.
- The user backup manager captures a rollback snapshot and restores it if a later step fails.
- Manifest version 5 declares this additional category; versions 1–4 remain compatible.
- Added an Android instrumentation round-trip test for all four record families. It has not been run.

## Module 7 — Backup & Restore (coverage manifest update)

- The current coverage manifest is version 12 and includes assistant/user preferences, knowledge and memory stores, opted-in encrypted voice history, Personal Knowledge timeline/skills/routines, AKKPS plot data, the offline Main Brain task queue, device people/care/task records, the AKKPS Runner capability inventory and verified common defaults, and the previously documented project/operator/curriculum sections. Version 12 also explicitly excludes guardian PIN/lockout state, guardian mode, and learning usage counters.
- Manifest versions 1–11 remain accepted with their exact historical included/excluded lists; old backups without a manifest remain readable.
- Secrets, biometrics, Android Keystore keys, live capture/permission state, downloaded models/voice packs, external app data and paired-device secrets remain excluded.

## Module 7 — Backup & Restore (offline Main Brain queue coverage)

- Added portable export/restore for the encrypted Main Brain dependency task queue. Queue contents are decrypted only in memory for the outer passphrase-encrypted backup; the Android Keystore key itself is never exported.
- Restore validates task IDs, titles, priorities, payload limits, dependency uniqueness/graph constraints and queue bounds before mutating the local queue.
- PENDING, RUNNING and FAILED tasks are converted to CANCELLED with an explicit restore-review reason; this prevents BackgroundTaskQueue from automatically re-enqueueing even previously failed provider-only council jobs after cross-device restore.
- Empty task-queue restore is now supported and covered by a JVM regression test.
- The backup manager uses a separate same-device rollback snapshot so a failed restore preserves the user's pre-existing pending and terminal task states; interrupted RUNNING work remains FAILED for safety. After restore it cancels stale tagged WorkManager jobs and reloads an already-live in-memory scheduler; rollback may re-enqueue only provider-only council jobs. Android instrumentation coverage was added for a pending task round-trip, pending/running/failed non-replay safety, and exact rollback preservation of pending state; tests have not been run.

## Module 7 — Backup & Restore (AKKPS local data coverage)

- Added a portable adapter for encrypted user-saved AKKPS plot boundaries, unfinished GPS boundary drafts, and the observed Runner module inventory.
- The adapter exports only the explicitly namespaced AKKPS local record keys; it does not export login credentials, cookies, or live website sessions.
- Before restore, every record key is checked against the approved hashed-key formats and each payload is decoded by its corresponding boundary, GPS-draft, or observed-inventory validator.
- Restore replaces the selected encrypted record families atomically. The user backup manager snapshots these records and attempts rollback if a later restore step fails.
- Coverage manifest version 3 lists this category; versions 1 and 2 remain accepted, as do legacy backups without a manifest.
- An Android instrumentation round-trip test covers a saved boundary and an unfinished GPS draft. It has not been run.

## Module 7 — Backup & Restore (personal knowledge coverage)

- Added encrypted portable export/restore for Personal Knowledge timeline events, explicitly approved skill examples, and routine definitions.
- Restore validates version, record limits, IDs, duplicate IDs, required text, and field bounds before any store mutation. All three collections are committed together through the encrypted feature store.
- Existing routine definitions are restored as definitions only; they do not execute during restore and still require fresh action approval at runtime.
- The user backup manager now includes this section and snapshots it for rollback if a later restore step fails.
- Coverage manifest version 2 lists this category. Manifest version 1 remains accepted for already-created backups; backups without a manifest remain compatible.
- An Android instrumentation round-trip test was added; it has not been run. No build or test result is claimed.

## Module 7 — Backup & Restore (curriculum portability boundary)
- Curriculum progress backup validation now accepts exactly the two portable fields: completed verse references and completed lesson-pack IDs. Missing fields, non-array values, unknown fields, or attempts to include Guardian Mode/daily limits are rejected before restore.
- Guardian PIN material, lockout state, guardian controls, active override and learning usage remain device-local and are not overwritten during a curriculum progress restore.
- Added Android instrumentation regression coverage for the strict field boundary and malformed arrays. Test source is not yet executed.

## Module 7 — Backup & Restore (continued)

Implemented in source:
- New user exports include a versioned, validated coverage manifest. It explicitly identifies the data sections included in the portable backup and the device-only/security-sensitive data excluded from it.
- Restore validates the manifest before inspecting or mutating stores. Existing v2/v3 backups without a manifest remain backward compatible.
- The manifest makes clear that this is a user-data backup, not a full device image: API/authentication secrets, biometric templates, device Keystore keys, runtime capture state, downloaded model/voice files, Android permissions, external-app data, paired-device private keys and live sessions are not exported.
- Added JVM regression-test source for manifest completeness, tampering, malformed names, duplicates and unsupported versions.

Pending:
- Confirm every app-managed persistent store and file-backed feature against the manifest and add any missing user-owned data that is safe and portable.
- Verify model/voice assets can be re-downloaded and SHA-verified after restore; confirm user-facing restore flow explains permission re-grants and device re-pairing.
- Run backup/restore tests, interrupted-restore fault injection and physical-device storage checks only in the later Module 8 validation phase.


### Module 5 — Windows offline ASR memory hardening (coding update)
- Windows PCM16 WAV decoding now converts mono/stereo samples into a packed float32 array instead of a Python list of boxed float objects. This materially reduces peak host-memory overhead for the existing bounded 10-minute recording limit before NumPy inference.
- Regression-test source now checks the packed float32 representation and stereo downmix values. Tests remain deferred until the complete coding scope is closed.


### Module 1 — Android offline ASR output hardening (coding update)
- IndicConformer now rejects an empty transcript with a clear language-specific message rather than returning a successful-looking blank result to the voice pipeline.
- Added a 20,000-character transcript ceiling before returning recognized text to downstream features.
- This is a source-only change. No Android build, JVM tests, emulator tests, or physical microphone validation were run during this coding phase.
