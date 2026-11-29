# Firebase setup for Shraddha AI

1. Create a Firebase project and register Android package `in.shraddha.ai`.
2. Enable **Authentication → Email/Password**, **Cloud Firestore**, **Realtime Database**, **Cloud Storage**, and **Cloud Messaging**.
3. From the repository root, deploy the configured rule files with `firebase deploy --only firestore:rules,storage,database`. `firebase.json` points to `firebase/firestore.rules`, `firebase/storage.rules`, and `firebase/database.rules.json`; the root `firestore.rules` and `storage.rules` files are compatibility copies checked by the emulator suite. The Realtime Database rules allow each signed-in user to access only their own encrypted vault. Do not use test mode in production. The rules enforce owner-only access, exact encrypted backup paths/metadata, size limits and hashed device IDs.
4. Copy `local.properties.example` to `local.properties` in the Android project root and replace every placeholder with the values from Firebase Project settings, including the Storage bucket and `FIREBASE_DATABASE_URL` (the Realtime Database URL).
5. Firebase App Check is installed on both Firebase app instances: debug builds use the Debug provider (register its debug token in Firebase Console), and release builds use Play Integrity. Configure the correct SHA-256 signing certificate and Play Integrity project linkage before enforcing App Check in production.
6. In Shraddha AI → Firebase Account & Encrypted Cloud Vault, create/sign in to the owner account. Explicitly opt in before backup/restore.
7. For small legacy vault records, use the Firestore vault (100 KB plaintext limit). Portable `.sba` backups use Firebase Storage: up to 1.5 MB UTF-8 backup plaintext, a 2.1-million-character inner encrypted envelope, and a 3 MiB outer encrypted Storage object. New Storage revisions use v2 metadata with a SHA-256 checksum in Firestore and Storage custom metadata; older v1 revisions remain readable. Storage backup history retains up to 10 timestamped revisions. Restore always shows an overwrite preview and asks for confirmation.
8. For push, explicitly opt in and tap **REGISTER THIS DEVICE FOR PUSH**. Grant Android notification permission when requested. Send a data-only test message from Firebase Console → Cloud Messaging with no notification title/body fields (the app maps approved data event types to generic local notices). **DISABLE PUSH & REMOVE THIS DEVICE** deletes the owner-scoped device token record, disables FCM auto-init and asks FCM to delete the token.

## Encryption and data scope

Cloud recovery payloads are encrypted client-side with AES-256-GCM; the key is derived from the account password using PBKDF2-HMAC-SHA256. Firebase stores ciphertext, not the plaintext note or selected device records. If the user loses the password, the backup cannot be decrypted. The password is not uploaded by this feature.

Selected snapshots include consented person/child records, trained app profiles and workflow recipes, encrypted Expert Project Library, workflow checkpoints, task inbox, active project, digital twin, knowledge graph and private memory. Face/voice biometric templates, API keys, gateway credentials, pairing tokens, OTPs and payment data are excluded. Restore validates allowed record keys and schemas, replaces only selected record families, and attempts to roll back the prior local state if a restore step fails.

FCM device tokens are stored in the Android Keystore-backed encrypted feature store on-device and in the signed-in owner's private Firestore `devices` subcollection. A cached token is never uploaded during ordinary cloud backup/sign-in unless the explicit push-consent flag is enabled; revocation disables that flag locally before attempting remote cleanup. The notification service displays generic event categories only; it does not show message contents, biometric data or other sensitive payloads. Token rotation cleanup and user-initiated revocation are supported. This build receives notifications; outbound FCM delivery must be sent by Firebase Console or a separately secured trusted server.

Storage objects are owner-scoped under `users/{uid}/backups/`, use `application/octet-stream`, and are limited to 3 MiB. New Storage uploads require v2 format metadata and a 64-character lowercase SHA-256 digest; Firestore revision metadata must carry the same digest and exact owner-scoped object path. Root rule copies are kept byte-identical to the `firebase/` deployment targets. Deploy App Check and verify the published rules before production.


## Security-rules tests

The repository includes Firebase Emulator tests for Firestore, Realtime Database and Storage ownership, backup metadata, invalid paths, and FCM device records. From the repository root run:

```sh
npm install --prefix firebase/rules-tests --no-audit --no-fund
./firebase/rules-tests/node_modules/.bin/firebase emulators:exec --project demo-shraddha-ai --only firestore,storage,database "npm --prefix firebase/rules-tests test"
```

The Android GitHub Actions workflow runs these tests before the Android build. Emulator tests validate the rules source; production deployment and App Check still need to be verified in the target Firebase project.
