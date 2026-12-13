# Shraddha AI Digital Life Architecture

## Product goal

Shraddha AI is a persistent, user-directed digital assistant across Android and Windows. Digital life means durable identity, continuity, health monitoring, recoverability, controlled learning, and portable memory. It does not imply consciousness or permission to modify the host device without bounds.

## Core capabilities

1. **Persistent identity and continuity**
   - One account/device identity shared by approved Android and Windows peers.
   - Durable SQLite task journal with checkpoints, pause/resume, cancellation and crash recovery (`DurableTaskJournal`). In-flight actions become `uncertain` after restart and are never automatically replayed.
   - Clear state: idle, working, waiting for user, paused, recovering, updating, offline.
   - No replay of uncertain external actions after a crash.

2. **Self-observation and self-repair**
   - Register health checks for the relay, local database, browser runtime, automation adapters, memory store, update service and model connectivity.
   - Repairs are named, local, bounded handlers (restart an owned worker, rebuild a derived index, restore a verified local configuration snapshot).
   - Diagnose first, preserve logs without secrets, snapshot before repair, apply one repair, re-check, and roll back if the health check remains unhealthy.
   - Never run arbitrary shell/code generated from a user prompt or model response.
   - Host OS repair, security settings, firewall, permissions and data deletion stay outside unattended self-repair.

3. **Self-upgrade and feature growth**
   - Feature requests become proposed capability manifests with permissions, platform requirements, dependencies, data access and rollback instructions.
   - AI may draft code and tests in an isolated workspace; it cannot silently grant itself permissions or install arbitrary libraries.
   - Releases require a trusted Ed25519 signature, product/version compatibility, artifact digest verification, staged installation, health verification and automatic rollback to the previous known-good version.
   - Updates are opt-in or follow a user-configured update policy. Never execute an unsigned package or model-generated update script.
   - SignedReleaseVerifier in pc_companion/digital_life.py verifies signed release metadata and the artifact SHA-256 before staging.

4. **Portable encrypted memory**
   - User selects the memory roots/files to back up; browser profiles, cookies, credentials, .env files, tokens, caches and runtime directories are excluded.
   - Backup is encrypted with AES-256-GCM and a password-derived Scrypt key.
   - Restore authenticates and verifies the archive, extracts to a new staging folder, and never overwrites the active memory database.
   - The user can review the staged archive and explicitly activate/merge it using the application's version-aware memory migration layer.
   - Backups should support scheduled local snapshots, retention limits, integrity checks and optional user-owned cloud storage in a later integration.
   - EncryptedMemoryArchive supplies encrypted create and verified restore-to-stage primitives. The caller must connect actual Android/Windows memory directories.

5. **Cross-device handoff**
   - Memory and task metadata sync only between paired, authenticated devices.
   - Use end-to-end encryption, per-device keys, replay protection and conflict-aware merges. Never sync passwords, OTPs, payment credentials or browser cookies.
   - A device can be revoked independently; backups remain encrypted and user-owned.

## Runtime lifecycle

START -> LOAD CONFIG -> VERIFY IDENTITY -> HEALTH CHECK -> RESTORE CHECKPOINTS -> READY -> EXECUTE TASK -> CHECKPOINT -> COMPLETE/PAUSE

On a failed health check: DIAGNOSE -> SNAPSHOT -> APPROVED REPAIR HANDLER -> RE-CHECK -> READY. If repair fails: ROLL BACK -> SAFE MODE -> NOTIFY USER.

For an update: DISCOVER SIGNED RELEASE -> VERIFY SIGNATURE + HASH -> STAGE -> BACK UP -> APPLY THROUGH PLATFORM INSTALLER -> HEALTH CHECK -> COMMIT OR ROLL BACK.

## Integration work required

The new pc_companion/digital_life.py module is a foundation, not a finished end-to-end feature. The following integration is still required:

- Windows companion startup now runs named HealthSupervisor checks for the durable task journal and owned transfer-state directory; only the transfer directory has a bounded repair handler. Remote paired actions create a DurableTaskJournal task and store only action-kind metadata plus a SHA-256 digest; only independently verified outcomes are marked completed. Remaining Windows health checks (relay, browser runtime, memory/update adapters) and shutdown finalization still need integration.
- Register concrete, narrowly scoped diagnostics and recovery handlers for existing relay, browser, journal and local configuration components. Windows self-repair now re-runs the same diagnostic after each approved handler and reports success only when the component is observed healthy; a handler return value alone is never treated as proof.
- Android already has CommandExecutionJournal and encrypted workflow checkpoints for app tasks. `AndroidHealthSupervisor` now checks command-journal recovery, private storage, Android Keystore AES-GCM round-trip, Main Brain scheduler and WorkManager availability; Accessibility availability is surfaced as a capability check. The snapshot is shown on the Android home dashboard. Remaining lifecycle wiring still needs Room/WorkManager/foreground-service integration where background execution is required, plus platform package/update constraints.
- Learned Android workflows now detect likely sign-in/OTP gates using non-editable screen text and field metadata only. The runner saves an encrypted `WAITING_AUTHENTICATION` checkpoint, stops without typing credentials, and exposes a manual sign-in → explicit Checkpoint Resume path. It rechecks the live screen before continuing; automatic password/OTP entry and unattended resume are deliberately not provided.
- Android SAF File Access now includes user-selected destination folder creation and uses a shared filename policy for create/rename. File copy is streamed with a 100 MB ceiling, source/destination size checks where the provider exposes lengths, and destination read-back SHA-256 verification before a move attempts source deletion. Provider limitations are reported without claiming an unverified move.
- Android now has `PortableMemoryArchive` (AES-256-GCM with PBKDF2-HMAC-SHA256 passphrase derivation) and a user-facing SAF import/export screen. It exports only `UnifiedMemoryRepository` local memory records, validates record count/size/unique keys, decrypts to memory for preview, and requires explicit restore confirmation; Firebase copies are not changed. This is a source-level integration; lifecycle interruption handling, device validation and broader memory-schema migration remain.
- Android Operator now provides a masked, one-time local password/OTP handoff. The user explicitly arms one exact sensitive-field label for one installed package, then switches to that app. Accessibility attempts only that exact matching field, for at most two minutes; the secret is not stored in a workflow, read back, logged or uploaded, and is wiped on completion, cancellation, timeout or service shutdown. Generic AI text-fill continues to reject sensitive fields.
- Define the signed release manifest schema and protect the Ed25519 public key in the trusted application distribution/configuration channel.
- Connect artifact staging to the existing Windows installer and Android update flow; preserve last-known-good releases and rollback metadata.
- Connect memory backup to the real memory database/schema, with schema-versioned import/merge, duplicate detection and export/restore UI on both platforms.
- Add scheduled backup policy, retention, backup status, restore preview and cross-device transfer UI.
- PR #393 now contains an Android official-library catalogue and allowlisted in-app download flow; downloads require confirmation and are never auto-installed or executed. Remaining work is install/update lifecycle, local dependency/model compatibility checks, permission review and revocable capability activation.

## Security invariants

- No arbitrary code execution from a natural-language command.
- No silent permission escalation or disabling of OS/app security controls.
- No credentials, OTPs, payment secrets, cookies or tokens in model context, logs, memory exports or telemetry.
- No unattended purchase, transfer, publication, deletion or other consequential external action.
- Never overwrite live memory during restore; stage, validate, migrate, then activate.
- Never install unsigned or digest-mismatched updates.
- Keep a recovery path to the last known-good application and memory snapshot.
- Report uncertainty honestly; a click, local acknowledgement or successful download is not proof that a remote action completed.

## Delivery note

This architecture is intentionally cross-platform. The current Python module provides Windows-side reusable primitives. Android requires a native Kotlin implementation using platform storage, Keystore, WorkManager, package installation and accessibility APIs; it must not attempt to reuse Windows-specific code.