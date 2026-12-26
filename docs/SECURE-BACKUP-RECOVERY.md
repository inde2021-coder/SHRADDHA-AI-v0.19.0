# Shraddha AI — Secure Backup and Recovery

## Portable backup format

- User starts export explicitly and chooses a passphrase of 12–128 characters.
- The portable envelope uses AES-256-GCM with a random 96-bit nonce, random 128-bit salt, PBKDF2-HMAC-SHA256 (210,000 iterations), and authenticated format metadata.
- The passphrase is never written to the backup. Caller buffers are cleared after success or failure.
- The encrypted payload is capped at 1.5 MB before encryption. The backup UI must keep the exported file in user-controlled storage.
- Restore validates optional creation timestamps as positive whole-number values and rejects timestamps more than 24 hours ahead of the device clock before reading or mutating any local store; this allows ordinary clock skew while rejecting implausible provenance metadata.
- Restore accepts the supported `shraddha-backup-v2` and `shraddha-backup-v3` payload schemas.

## Optional Firebase Storage copy

- Cloud backup is a separate, user-triggered operation behind an explicit consent checkbox and Firebase account sign-in; there is no automatic upload or background sync.
- The local `.sba` envelope is already encrypted with the user's 12–128 character backup passphrase. Firebase Storage encrypts that envelope again with the authenticated Firebase account password using AES-256-GCM and PBKDF2-HMAC-SHA256.
- Storage revisions are owner-scoped, retain up to 10 revisions, and validate the Firestore revision ID, object path, content type, format, timestamp, and byte size before download.
- New Storage revisions use envelope format v2 and store a SHA-256 digest in both Firestore and Storage custom metadata; download verifies the two metadata copies and the downloaded ciphertext bytes before decryption. Existing v1 revisions remain readable for backward compatibility, but do not have the additional checksum layer. Cloud decryption clears any decoded salt, nonce, and ciphertext buffers even when parsing or validation fails partway through.
- The cloud layer accepts the full 2.1 MB portable encrypted envelope and allows up to 3 MB for its outer encrypted Storage object. This avoids rejecting valid large local backups merely because of the second encryption/Base64 expansion.
- Restoring a cloud revision downloads and decrypts only the outer Firebase layer. The app still asks for the original portable backup passphrase and shows the normal replace/restore confirmation before changing local data.
- Firebase credentials and either password are never embedded in the portable backup. Losing the portable passphrase makes the inner backup unrecoverable even if the cloud account remains accessible.

## Device recovery bundle

- New device-recovery snapshots use schema v3 and serialize the current encrypted Personal Knowledge Graph, not only the deprecated legacy preferences mirror.
- Restore validates the graph and stores it back in the Android-Keystore encrypted graph slot. Existing device-recovery v1 and v2 bundles remain readable and their legacy graph arrays are migrated into the current encrypted store. If a restore write fails, each previous collection, preference set, graph, and memory snapshot is rolled back independently; rollback failures are reported instead of being silently discarded.
- Recovery bundle and knowledge-graph limits are enforced against UTF-8 bytes, including multibyte Hindi and other Unicode text; the graph codec also bounds node, edge, and record counts.
- An in-flight `EXECUTING` UI workflow checkpoint is restored as `FAILED`, with stale screen evidence cleared, so a possibly completed action cannot be blindly replayed on the new device.

## User data included in the current v3 backup

- Assistant preferences and the separate DataStore identity/personality/language/voice values.
- User task planner records, daily briefing opt-in, and daily web-research opt-in/topics.
- Knowledge graph, active project, digital-twin preferences, and enabled conversation recap.
- The newest complete local audit-history rows up to the 80 KB portable section limit.
- Imported Personal Knowledge documents (content and source metadata); built-in signed curriculum documents remain app-owned.
- Expert Studio saved results.
- Project Lab plans and workflow checkpoints.
- Multi-agent evidence and curriculum lesson completion.
- Learned app profiles, semantic anchors, saved workflow definitions, and encrypted app-workflow checkpoints (up to 200). Any checkpoint captured mid-execution is restored as failed with stale screen evidence cleared; it cannot be resumed blindly.
- Encrypted device-local Personal Timeline, Skill, and Routine memory records (up to 100 records / 250 KB); Firebase cloud copies are not exported or changed.

Saved app workflows are restored as data only. Restore does not execute them. Interrupted Project Lab workflows are restored paused; queued/running multi-agent operations are marked failed for review rather than replayed. Daily research is rescheduled in the standard 08:00 slot when the restored opt-in and topics are present.

## Deliberately excluded

- API keys, provider credentials, gateway tokens, Firebase credentials, pairing secrets, and other device-bound authentication material.
- Android Keystore keys, biometrics, guardian PINs, PIN lockout state, and device-specific permissions.
- The separate Firebase/Firestore cloud memory vault, contacts, messages, call history, and private media.
- Pending Android alarms and WorkManager job identifiers; supported reminder and opted-in daily research schedules are rebuilt from restored preferences. Task reminders use URI-keyed PendingIntent identities to avoid long-ID hash collisions; the boot/package-update receiver validates the complete task list before changing alarms and removes legacy alarm identities.
- Installed/quarantined Skill Factory packs and local Piper/Sherpa voice model files. Reinstall/re-import these separately and re-check publisher, licence, and model provenance on the destination device.
- Live phone calls, messages, WhatsApp actions, website submissions, and other pending external side effects.

Credentials and permissions must be configured again on a replacement device. Restored task/workflow records are not proof that an external action occurred.

## Restore safety

The encrypted payload is parsed and bounded before user state is mutated. Each supported section is validated before writes begin. The restore process snapshots the affected local stores and preferences, replaces supported sections, then rebuilds reminders and daily research scheduling. If a write fails, the app attempts to restore the previous snapshots and schedules.

This is a best-effort multi-store rollback, not a single filesystem transaction: Android storage providers, Keystore failures, or a second storage failure during rollback can prevent perfect recovery. Every rollback section is now attempted independently; rollback errors are collected and included in the restore failure result so the UI can distinguish a completed rollback from an incomplete one. Keep the original encrypted backup and do not uninstall the old device until the restored device has been reviewed.

Portable v2 backups and device-recovery v1/v2 bundles remain readable. Older portable backups that do not contain newer optional sections leave those sections unchanged on the target device rather than guessing or silently clearing them.
