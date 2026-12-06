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

Gradle emits only those public values into `BuildConfig.RELEASE_ROOT_KEY_ID` and `BuildConfig.RELEASE_ROOT_PUBLIC_KEY_B64`. `ReleaseKeyPinStore.fromBuildConfig(context)` returns null when no root has been provisioned and fails closed when only one value or malformed key data is supplied.

The public key is not a secret, but the build pipeline must protect its integrity: only a trusted, signed application release may establish the initial root. Do not accept a root key downloaded at runtime.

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

Sign those UTF-8 bytes with SHA256withRSA using a currently pinned key. Submit the new key ID, DER X.509 public key Base64, signer key ID, and signature Base64 as a rotation envelope. Rotation is monotonic: key IDs cannot be reused and the embedded root cannot be replaced by an ordinary rotation.

## 5. Operational controls

- Protect the release pipeline, signing workstation, root private key, and release approval process independently.
- Require a human release approval before publishing a manifest or rotating keys.
- Keep a documented offline recovery and emergency revocation procedure. Current on-device pin storage is monotonic and bounded; emergency revocation policy and remote key-status distribution still need an explicitly designed, signed protocol.
- Android PackageInstaller remains the final OS-controlled install gate. The app never silently installs or disables Android protections.
- Google Play distribution eligibility for `REQUEST_INSTALL_PACKAGES` must be reviewed separately; sideload-only builds may use a different distribution channel.
