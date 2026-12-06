# Android release signing-key provisioning

This project intentionally ships no fabricated or developer-generated production trust anchor. A release build must receive the **public** RSA root key from the controlled release process. The private root key must remain offline and must never be committed, placed in local.properties, or uploaded as a build artifact.

## 1. Create an offline root key

Use a controlled offline signing workstation:

```sh
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out shraddha-release-root-private.pem
openssl pkey -in shraddha-release-root-private.pem -pubout -outform DER | base64 -w0 > shraddha-release-root-public.der.b64
```

Keep `shraddha-release-root-private.pem` in offline, access-controlled key storage with a documented recovery procedure. Back up the private key according to the organization's signing-key policy. Never add it to Git.

## 2. Provision the Android build

Set these protected build environment variables in the trusted release pipeline:

- `SHRADDHA_RELEASE_ROOT_KEY_ID`: stable identifier, e.g. `shraddha-root-2026`.
- `SHRADDHA_RELEASE_ROOT_PUBLIC_KEY_B64`: contents of `shraddha-release-root-public.der.b64`.

Gradle emits only those public values into `BuildConfig.RELEASE_ROOT_KEY_ID` and `BuildConfig.RELEASE_ROOT_PUBLIC_KEY_B64`. `ReleaseKeyPinStore.fromBuildConfig(context)` returns null when no trust configuration has been provisioned and fails closed when the root configuration is partial or malformed.

To bootstrap the routine release-signing key into a fresh install, also provision these **public** values:
- `SHRADDHA_RELEASE_SIGNING_KEY_ID`: routine release key ID.
- `SHRADDHA_RELEASE_SIGNING_PUBLIC_KEY_B64`: DER X.509 RSA public key, Base64 encoded.
- `SHRADDHA_RELEASE_SIGNING_KEY_ROTATION_SIGNATURE_B64`: offline-root RSA/SHA-256 signature over the exact rotation payload in section 4.

The app verifies this root-signed rotation envelope and pins the release key in Android Keystore-encrypted storage on first launch. Subsequent launches accept the same key only if its bytes match the immutable stored pin. A partial envelope, changed key under an existing ID, invalid signature, or previously revoked key fails closed. The root private key is never needed by the app or CI.

The public key is not a secret, but the build pipeline must protect its integrity: only a trusted, signed application release may establish the initial root. Do not accept a root key downloaded at runtime.


## 2A. Configure the HTTPS manifest endpoint

Set `SHRADDHA_RELEASE_MANIFEST_URL` in the trusted release build environment. It must be an absolute HTTPS URL to the JSON manifest, for example a controlled static release origin ending in `manifest.json`. The APK is requested as a sibling path using the signed `artifactName`.

The downloader:
- rejects non-HTTPS URLs, user-info/fragments, cross-origin artifact URLs and all HTTP redirects;
- applies 10-second connect / 20-second read timeouts and 64 KiB manifest / 200 MiB APK limits;
- downloads only to app-private cache, then passes the APK to the pinned-key signature and SHA-256 verifier before staging;
- never installs automatically; the user must separately approve the in-app install action and Android PackageInstaller confirmation.

Use an origin that serves the manifest and APK directly without redirects. The endpoint is configuration, not an authenticity anchor: the manifest signature and APK digest remain mandatory.

## 3. Sign a release manifest

The signed UTF-8 manifest payload is exactly these five fields joined with newline characters, with no trailing newline:

```text
in.shraddha.ai
VERSION
ARTIFACT_FILENAME
SHA256_LOWERCASE
SIGNING_KEY_ID
```

Sign that exact byte sequence with the currently pinned RSA private signing key using SHA-256 with RSA. The artifact digest must be computed over the exact APK bytes. The Android verifier checks both signature and digest before staging.

## 4. Rotate a release key

Generate a new RSA keypair offline. Create the rotation payload exactly as:

```text
SHRADDHA-RELEASE-KEY-ROTATION
NEW_KEY_ID
NEW_PUBLIC_KEY_BASE64
```

Sign those UTF-8 bytes with SHA256withRSA using the offline root private key for the first routine release key. For example, after setting `NEW_KEY_ID` and `NEW_PUBLIC_KEY_BASE64` to the exact values being provisioned:

```sh
printf 'SHRADDHA-RELEASE-KEY-ROTATION\\n%s\\n%s' "$NEW_KEY_ID" "$NEW_PUBLIC_KEY_BASE64" > rotation-payload.txt
openssl dgst -sha256 -sign shraddha-release-root-private.pem \\
  -out rotation-signature.bin rotation-payload.txt
base64 -w0 rotation-signature.bin > rotation-signature.b64
```

Submit the new key ID, DER X.509 public key Base64, signer key ID (the embedded root ID for first bootstrap), and signature Base64 as the rotation envelope. Put only the public key and signature into the protected GitHub Environment variables described below. Rotation is monotonic: key IDs cannot be reused and the embedded root cannot be replaced by an ordinary rotation.

## 5. Operational controls

- Protect the release pipeline, signing workstation, root private key, and release approval process independently.
- Require a human release approval before publishing a manifest or rotating keys.
- Keep a documented offline recovery and emergency revocation procedure. Current on-device pin storage is monotonic and bounded; emergency revocation policy and remote key-status distribution still need an explicitly designed, signed protocol.
- Android PackageInstaller remains the final OS-controlled install gate. The app never silently installs or disables Android protections.
- Google Play distribution eligibility for `REQUEST_INSTALL_PACKAGES` must be reviewed separately; sideload-only builds may use a different distribution channel.

## 6. Approval-gated GitHub Actions release bundle

The repository includes `.github/workflows/android-signed-release.yml`. It is manual-only (`workflow_dispatch`) and requires the GitHub Environment `android-production-release`. Before enabling it, configure that Environment with required reviewers and restrict deployment branches to the protected release branch.

Configure these Environment variables:
- `SHRADDHA_RELEASE_ROOT_KEY_ID`: the offline root key ID embedded in the trusted app.
- `SHRADDHA_RELEASE_ROOT_PUBLIC_KEY_B64`: DER X.509 root public key, Base64 encoded.
- `SHRADDHA_RELEASE_MANIFEST_URL`: final absolute HTTPS manifest URL; the APK is published beside it.
- `SHRADDHA_RELEASE_SIGNING_KEY_ID`: routine release signing key ID.
- `SHRADDHA_RELEASE_SIGNING_PUBLIC_KEY_B64`: Base64 DER public key matching the CI release private key.
- `SHRADDHA_RELEASE_SIGNING_KEY_ROTATION_SIGNATURE_B64`: offline-root signature authorizing that public key for this ID.

Configure these Environment secrets:
- `SHRADDHA_RELEASE_SIGNING_PRIVATE_KEY_B64`: Base64-encoded PEM private key for the currently pinned release signing key. This is not the offline root private key.
- `ANDROID_KEYSTORE_BASE64`: Base64-encoded Android APK signing keystore.
- `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`: APK signing credentials.

The workflow:
1. Requires a protected Environment approval.
2. Checks the dispatch version against Gradle's `versionName`.
3. Builds the signed APK with the public root key and manifest endpoint configured.
4. Computes the APK SHA-256 and signs the exact five-line manifest payload described above.
5. Produces `manifest.json`, the APK, and the canonical payload as a short-retention Actions artifact.

**Publishing remains a deliberate human-controlled step:** download the Actions artifact and upload both `manifest.json` and the APK to the exact same HTTPS origin/path layout configured by `SHRADDHA_RELEASE_MANIFEST_URL`. The current downloader rejects redirects and cross-origin artifact URLs. The workflow does not publish to an unknown hosting provider or invent an upload API. Confirm the static host serves the manifest and APK directly with no redirect before distributing the app update.

The workflow validates the embedded root and release public keys as DER RSA, verifies the release public key matches the CI private key, verifies the offline-root signature over the exact rotation payload, and rejects a release signing key ID equal to the root key ID. The trusted app build embeds only the root public key, release public key, key IDs and root-signed rotation signature; no private trust key is embedded. Do not place either private key in repository variables or source control. Never use the offline root private key as the routine CI signing key.

## 7. Emergency release-key revocation

The Android trust store now supports a root-signed, monotonic revocation envelope. Canonical UTF-8 payload bytes are exactly:

```text
SHRADDHA-RELEASE-KEY-REVOCATION
SEQUENCE_NUMBER
KEY_ID_1,KEY_ID_2,...
```

The key IDs must be unique, sorted lexicographically for signing, already pinned, and must not include the embedded root. Sign the exact bytes with `SHA256withRSA` using the offline root private key. Deliver the envelope fields (`sequence`, `revokedKeyIds`, `signatureBase64`) through a trusted application update or authenticated operator workflow; the app does not trust an unsigned remote revocation response.

The sequence must strictly increase. Revoked keys remain recorded as historical pins so their IDs cannot be reused; they are excluded from `trustedKeys()` and cannot authorize future rotations. Revocation state is separately AES-GCM encrypted in Android Keystore-backed storage. A compromised release signing key cannot revoke another key because revocation signatures are verified only against the embedded root.

The embedded root itself cannot be remotely revoked or replaced. If the offline root is compromised, recovery requires a separately distributed trusted application update/new trust anchor. Test source covers forged signatures, replay, root protection and active-key filtering; these tests have not been run.

