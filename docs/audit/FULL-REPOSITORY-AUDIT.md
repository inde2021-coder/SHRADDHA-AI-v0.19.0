# Shraddha AI — Full Repository Audit Ledger

**Audit branch:** `audit/full-repository-2026-11`
**Baseline:** `main` at the audit start; branch was advanced to the latest deep-fix work before continuing.
**Audit policy:** inspect every tracked file by folder, repair confirmed defects, run the narrow tests and then the full regression suite. Do not delete legacy or upstream files until references, build inclusion, licensing and migration impact have been checked.

## Repository inventory

Latest recursive Git tree at the consolidated PR #365 head (`dfdb502`):
- 2,203 tracked files
- 457 directories
- Tree response was not truncated
- Top-level areas include `.github`, `app`, `backend`, `companions`, `desktop-companion`, `firebase`, `integrations`, `pc_companion`, `reference`, `scripts`, `tests`, `tools`, `upstream-source`, and `voice-engine`.

The inventory is a moving target: update counts after each substantial batch.

## Remediation already present on this branch

The branch currently includes the 26-file deep-fix batch consolidated in PR #365:
- Android AI reasoning target parsing and regression coverage.
- Keystore-backed credential preservation and encrypted local AI notes.
- Serialized conversation-memory clearing.
- E2E key-epoch-bound replay protection on Android and Windows.
- Windows focused-control privacy guard before text paste.
- Screen-share fail-closed behavior.
- Expanded Android/PR/release-security CI triggers.

These changes are **not yet certified as a complete release**. The PR description records backend/Firebase/Android JVM/debug build/Windows policy tests and release-security audit as passed on audited heads, while final Android instrumentation, release APK/AAB, APK size and consolidated verification remain outstanding. Physical OPPO device ↔ Windows E2E is also outstanding.

## Audit work queue

| Area | Required review |
|---|---|
| Android app | Every Kotlin/Java/resource/manifest/build file; lifecycle, permissions, storage, crypto, accessibility, UI and offline behavior |
| AI brain and providers | Prompt/data boundaries, provider routing, consent, failover, budgets, key handling and offline fallback |
| Windows / PC companion | Every Python/C#/desktop module, IPC, E2E crypto, replay, UI automation, filesystem boundaries and packaging |
| Backend | Every JS/TS module, auth, relay protocol, validation, rate limits, persistence, error paths and tests |
| Firebase | RTDB/Firestore/Storage rules, indexes, client access and emulator rule tests |
| Integrations | WhatsApp, email, social and external provider adapters; distinguish implemented adapters from account-verified delivery |
| Voice engine | Model loading, audio permissions, language routing, resource use and offline behavior |
| CI/CD and release | Workflow triggers, least-privilege tokens, dependency/build reproducibility, signing, artifacts and release audit |
| Tests and tools | Test completeness, flaky tests, fixtures, scripts, generated outputs and safety checks |
| Reference/upstream/assets | Provenance, licenses, checksums, whether included in builds, and whether safe to retain |

## File disposition rules

- **Keep:** referenced runtime source, migration compatibility, tests, licensed assets and required build inputs.
- **Repair:** reachable defects, insecure defaults, inconsistent validators, missing regression coverage and incorrect documentation.
- **Quarantine/deprecate:** stale or duplicate source that may still be referenced; first prove it is not a build input or migration source.
- **Remove:** only proven unused, unlicensed, generated-secret, or unsafe material after checking references and preserving required history.
- Never commit secrets, user data, signing keys, API credentials or production database exports.

## Evidence format for each batch

Record exact paths, finding severity, evidence, patch/commit, tests executed and result. Mark a check **not run** when the required emulator, Windows host, real account, credential or physical device is unavailable. A passing unit test is not proof of real-account delivery or physical-device E2E.

## Completion criteria

The audit is complete only after all tracked files are classified, all actionable findings are repaired or explicitly documented with a reason, the relevant suites pass, release artifacts build, and device/account-dependent checks are clearly reported. No merge or deployment is implied by this ledger.
