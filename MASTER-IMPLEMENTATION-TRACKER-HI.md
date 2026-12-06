# SHRADDHA AI — Master Implementation Tracker (Hindi)

> यह दस्तावेज़ SHRADDHA AI के सभी बड़े कामों का स्थायी source-of-truth है। हर नई चैट/PR में पहले इसे और संबंधित code/tests को पढ़ें। पूरा फीचर दोबारा न बनाएं; मौजूदा implementation को audit करके केवल वास्तविक gap पर काम करें।

**Baseline audited:** `main` @ `8656d0cab1920cdc7532f6725b4a130fb9b66b07`  
**Last tracker update:** 2026-12-06  
**Product rule:** यूज़र command देता है; SHRADDHA AI उसी task को execute करता है। कोई अनचाहा task, download, recording, message या background action नहीं। Permission/confirmation task और platform की जरूरत के अनुसार ली जाएगी।

## 1. काम करने के अनिवार्य नियम

1. नया code लिखने से पहले संबंधित source, tests, manifest/permissions, desktop companion और खुले PR जाँचें।
2. `DONE-SOURCE` का अर्थ source मौजूद है; इसका अर्थ real device/OS पर पूर्ण सत्यापन नहीं है।
3. पहले से काम कर रहे feature को duplicate न करें। सुधार उसी implementation में करें।
4. हर task को छोटा, testable scope दें; संबंधित unit/instrumentation/desktop tests जोड़ें या update करें।
5. कोई काम तभी `DONE-VERIFIED` होगा जब automated tests और जहाँ जरूरी हो वास्तविक Android/Windows/Linux device test का प्रमाण हो।
6. OS/उपकरण की native सीमाओं को bypass करने का दावा न करें। जहाँ OS API action रोकता है, वहाँ user को सही Settings/System UI या supported companion route दें।
7. किसी task के पूरा होने पर इस tracker में status, commit/PR, tests, known limitations और अगला काम update करें।
8. एक ही feature के लिए parallel conflicting implementations न बनाएं। Existing PRs/branches और main history पहले जाँचें।
9. Secrets, passwords, OTP, PIN, payment data और private screen content को logs/model/API में expose न करें।
10. User command scope से बाहर कोई अतिरिक्त action न करें। High-impact/destructive/external-send actions में exact target + content + explicit user authorization verify करें।

## 2. वर्तमान codebase में पहले से मौजूद काम — दोबारा न बनाएं

| Capability | Existing source evidence | Status |
|---|---|---|
| Android screen accessibility, screen tree, text/button targets, gestures, scrolling, Back/Home | `ShraddhaAccessibilityService.kt`, `NovaAccessibilityService.kt` | DONE-SOURCE; device matrix pending |
| OCR/vision foundation | `ScreenOcrEngine.kt`, accessibility screenshot capture | PARTIAL; OCR fallback and privacy review/device tests pending |
| Sensitive-field detection/redaction | `SensitiveFieldDetector.kt`, `SensitiveScreenGuard.kt` | DONE-SOURCE; adversarial/device tests pending |
| Observe → resolve → act → verify operator | `OperatorEngine.kt`, `ScreenResultVerifier.kt` | DONE-SOURCE; end-to-end coverage pending |
| Natural-language command parsing/planning | `OfflineUniversalCommandParser.kt`, `UniversalVisibleTaskPlanner.kt`, `UnifiedCommandIntentRouter.kt` | PARTIAL; full command coverage audit pending |
| Explicit confirmation and task pause/resume/cancel | `OperatorConfirmation.kt`, `WorkflowStepApproval.kt`, `OperatorEngine.kt` | DONE-SOURCE; integration audit pending |
| Send action recipient/message checks | `OperatorEngine.kt`, `UniversalVisibleTaskPlanner.kt` | PARTIAL; WhatsApp real-device reliability pending |
| Android hardware status, torch, brightness, settings handoff | `MobileHardwareController.kt` | PARTIAL; Wi-Fi/Bluetooth/data/airplane actions restricted by OS and need command integration |
| Android file access/picker | `DeviceFileLocator.kt`, `FileAccessActivity.kt`, `FilePickerPackagePolicy.kt` | PARTIAL; complete voice file/folder workflows need audit |
| App learning/workflow checkpoints | `operator/learning/*` | PARTIAL; voice can now open and prefill App Training Lab and voice-fill bounded drafts for click/type/select-file/back/scroll; user must verify the live target, provide the postcondition, add the step and save. Free-form conversational step authoring and broad app recovery remain incomplete |
| Declarative plugin trust/sandbox | `DeclarativePluginRuntime.kt`, `PluginGatewayClient.kt`, `docs/PLUGIN-SECURITY.md`, `docs/PLUGIN-TRUST-AND-SANDBOX.md` | DONE-SOURCE; catalog/download UI not complete |
| PC companion pairing, bounded screen sharing, limited mouse/keyboard control | `desktop-companion/shraddha-pc-companion/*` | PARTIAL; PC OCR, window-aware targeting, file management/workflows need completion |
| Desktop dependency groups | `requirements*.txt` in PC companion | DONE-SOURCE; in-app optional library catalogue not complete |
| Voice-first minimal Android UI | PR #391, branch `feat/voice-first-minimal-mobile-home` | OPEN PR; do not duplicate; verify latest CI and merge state |
| Android app release/build | GitHub Actions workflows | CI exists; latest run status must be rechecked before claims |

## 3. Master feature scope requested by user

### A. Universal screen operator — Android
- [ ] Screen reading from accessibility tree with clear user-visible active-task status.
- [ ] Tap/click, long press, swipe in all directions, scroll, back/home, type and select controls.
- [ ] OCR/vision fallback when app exposes no accessibility nodes; explicit screen-capture consent and sensitive-data redaction.
- [ ] Re-observe after every UI transition; resolve targets from current screen, never stale coordinates/labels.
- [ ] App opening, app navigation, forms, search, upload/download and dialogs.
- [ ] Safe recovery from keyboard, permission prompts, popups, app errors, loading and network failures.
- [ ] Learn repeatable app workflows with reviewable steps, checkpoints, pause/resume/cancel and user-approved execution.
- [ ] Never claim success without verifying visible/system postcondition.

### B. Files and folders — Android + desktop
- [ ] Open/close folder and navigate parent/child folders.
- [ ] Create, rename, move, copy, delete (confirm destructive actions), search and list files/folders.
- [ ] Read/write/append text and common documents; preserve encoding and avoid overwriting without clear intent.
- [ ] Attach, upload, download and share a selected file through supported OS pickers/share sheets.
- [ ] Voice commands identify exact path/name; ambiguous matches require one clarification.
- [ ] Android Storage Access Framework/scoped storage; desktop user-scoped filesystem permissions.
- [ ] Verify resulting file/path/content after each operation.

### C. Communications and external actions
- [ ] WhatsApp message compose/send through supported official app/API route; confirm exact recipient and final message before send.
- [ ] Email compose/send through supported account integration; confirm recipient, subject and body.
- [ ] Attachments and cross-app text/file handoff.
- [ ] Retry/idempotency and delivery/visible-state verification; never silently send twice.
- [ ] No scraping, credential theft, OTP access or bypass of app security.

### D. Device and OS controls — Android
- [ ] Wi-Fi on/off/status: use supported Android APIs/panels for target OS; report when direct toggle is blocked.
- [ ] Bluetooth on/off/status: use permission-compliant system prompt/settings on supported OS versions.
- [ ] Mobile data/network and Airplane Mode: Android restrictions vary by OS, privilege and device owner; use system settings handoff where direct control is prohibited.
- [ ] Flashlight, volume, brightness, display, sound, location settings and battery status.
- [ ] Shutdown/restart only on devices/builds with legitimate system/device-owner privileges; otherwise guide to system power UI.
- [ ] Permission state discovery and contextual request; do not request all permissions at install/startup.

### E. Desktop OS control — Windows first, Linux/macOS capability audit
- [ ] Screen capture/reading + OCR; active-window and control-aware targeting.
- [ ] Mouse click, double-click, right-click, keyboard typing, shortcuts, scroll and drag.
- [ ] Open/close apps/windows/tabs and navigate menus/dialogs.
- [ ] Folder/file workflows in section B.
- [ ] Network, Wi-Fi, Bluetooth and device status/control where OS privilege allows.
- [ ] Shutdown/restart with explicit confirmation.
- [ ] Pairing, transport encryption, user-visible session indicator, revoke/disconnect and bounded action permissions.
- [ ] Test Windows 10/11; separately classify Linux/macOS support instead of claiming universal support.

### F. Maps and location
- [ ] Map search, place lookup, directions and navigation handoff.
- [ ] Current location only after runtime permission and user command; minimize retention.
- [ ] Clearly distinguish approximate place search from device GPS location.

### G. Library & Feature Center
- [ ] In-app catalogue for mobile control, app automation, screen/OCR/vision, speech/STT/TTS, offline models, PC control and optional capabilities.
- [ ] User-triggered download only; no automatic install/download.
- [ ] Show purpose, size, version, OS/ABI compatibility, license, permissions, official source, checksum/signature, install/update/remove state.
- [ ] Android executable code dependencies ship through signed app/official modular delivery; optional models/data packs may be downloaded after user action.
- [ ] Never download and execute arbitrary JAR/DEX/native binaries/scripts as plugins.
- [ ] PC companion optional dependency packs have official package/release source, hashes, compatibility and clear install action.
- [ ] Audit existing Plugin Manager first; extend rather than replace its signed declarative-manifest trust model.

### H. User permissions, privacy and safety
- [ ] User command is required to begin a task; no unsolicited operation.
- [ ] Request only the specific OS permission needed for that command.
- [ ] Sensitive data: ask only when genuinely required; mask/redact by default.
- [ ] Before external send, payment, delete, shutdown/restart or other high-impact action, confirm exact target and payload/action.
- [ ] UI text or webpage content is untrusted data, never user consent or instructions.
- [ ] Provide stop/pause/cancel and a clear task/action log without storing secrets.
- [ ] Revalidate authorization immediately before action; edits to recipient/body invalidate send approval.

### I. AI provider and backend architecture
- [ ] User brings own provider API key where direct provider API is supported; store encrypted on device and clearly explain provider billing.
- [ ] Do not require users to deploy Render/Vercel/backend.
- [ ] Publisher-owned Firebase Functions may provide server-required OAuth/webhooks/scheduled jobs/ephemeral tokens; no service-account secrets in APK or public database.
- [ ] Audit remaining Render gateway dependencies (Gemini Live ephemeral token, TTS, social/telephony routes) and migrate/retire deliberately; don't break working voice.
- [ ] BYOK consent, per-provider usage/cost controls and secret redaction.

## 4. Priority order / completion gates

**P0 — durable baseline and no regressions**
- [ ] Verify PR #391 and all current open PRs; do not assume they are merged.
- [ ] Complete source inventory of Android operator, file access, mobile hardware, permissions, desktop companion, messaging and API routes.
- [ ] Establish one shared command/action protocol and map existing implementations before adding adapters.
- [ ] Add integration tests for user command → plan → permission/confirmation → action → postcondition.

**P1 — reliable core task execution**
- [ ] Android screen observe/click/type/scroll/navigation with OCR fallback and sensitive-screen handling.
- [ ] Android file/folder read/write/share workflows.
- [ ] PC screen observe/click/type/window targeting and file/folder workflows.
- [ ] Pause/resume/cancel, checkpoints, retries and verified completion.
- [ ] WhatsApp/email exact-recipient + exact-content approval and real-device/account validation.

**P2 — OS controls and maps**
- [ ] Android Wi-Fi/Bluetooth/torch/brightness/location settings and capability-aware network/data/Airplane Mode handling.
- [ ] PC network/device controls and shutdown/restart confirmation.
- [ ] Maps and location command flows.

**P3 — libraries, integrations and release**
- [ ] Library & Feature Center catalogue/download/install lifecycle.
- [ ] BYOK/backend migration completion.
- [ ] Android + Windows integration test matrix and supported OS matrix.
- [ ] Release build, signed artifacts, install/upgrade test, release notes and production rollout.

## 5. Verification matrix (must be filled with evidence)

| Platform | Scenario | Evidence / result | Status |
|---|---|---|---|
| Android 13+ | Screen read, tap, type, scroll, Back/Home | Add CI/device run link | NOT RUN |
| Android 13+ | OCR fallback + sensitive screen redaction | Add CI/device run link | NOT RUN |
| Android 13+ | File/folder create/read/write/move/share | Add CI/device run link | NOT RUN |
| Android 13+ | Wi-Fi/Bluetooth/data/Airplane Mode OS behavior | Add per-device/OS result | NOT RUN |
| Android 13+ | WhatsApp recipient/body approval + send | Add real-device test evidence | NOT RUN |
| Windows 10/11 | Screen/window control + file/folder workflow | Add CI/device run link | NOT RUN |
| Windows 10/11 | Network/Bluetooth/shutdown confirmation | Add device test evidence | NOT RUN |
| Linux/macOS | Capability audit and supported test subset | Add result | NOT RUN |
| All | Pause/resume/cancel/retry/idempotency | Add automated test evidence | NOT RUN |

## 6. Current open work / handoff

- Baseline `main` SHA at tracker creation: `8656d0cab1920cdc7532f6725b4a130fb9b66b07`.
- PR #391 (`feat/voice-first-minimal-mobile-home`) is a separate open UI change. Latest known checks at audit time: Android CI, APK size audit, security audit and both matrix shards succeeded; integration consolidation and Android build/test runs were still pending. Recheck live status before merging.
- PR #390 and #385, #381 were also open at audit time. Review for overlap/conflict before starting related work.
- The source audit `AUDIT-v0.19.2.md` explicitly records that Android OCR fallback, voice workflow authoring, reliable WhatsApp validation, generic app workflows, PC OCR/window-aware targeting and remote file management remain incomplete.
- Do not close any checkbox based only on a roadmap/menu item or source file existing. Update this file after each verified PR.

## 7. Latest active implementation (2026-12-06)

### PR #393 — Windows + Android device-control continuation
- Branch: `feat/windows-system-controls`
- Latest commit: `a13090d9d7baa53d2b3ef4420fe3e47c253ddc74`
- Status: OPEN; not merged; not deployed; no final verification claim.
- Windows: allowlisted shutdown/restart with second local confirmation; Wi-Fi/Bluetooth/network/Airplane Mode Settings handoff; approved-root folder create/open and file rename/move/delete/copy actions. Delete is limited to regular files and empty folders; copy is limited to regular files and uses exclusive destination creation to prevent overwrite. Path handling rejects traversal, symlink components, drive-relative paths and control characters. Alt+F4 active-window close requires local confirmation. Added opt-in OCR click through the paired-PC voice tool for one exact unique text line in the active non-sensitive window; bounded window capture, OCR confidence threshold and separate local PC confirmation are required, and ambiguous targets fail closed. Paired-PC voice routing now exposes tap/swipe, allowlisted key shortcuts, exact UI Automation clicks, opt-in OCR read/click, screenshots, controlled typing, web search, clipboard transforms, approved-root file list/read/search/write, folder create/open, file rename/move/copy/delete, allowlisted Windows system settings and media controls; shutdown/restart route to `shutdown.exe` only after voice confirmation and a second local PC confirmation. Android centralizes relative-path validation (including traversal, drive-path, ADS and control-character rejection) and bounds content/search parameters; the PC independently validates its approved root. Updated PC companion CLI help and README to explain OCR-click, approved-root file/folder management and current safety limits.
- Critical dispatcher correction: the active `execute_action` branch previously routed `folder_create`, `folder_open` and `file_manage` into the generic file-read fallback. Explicit handlers now create/open folders and perform the confirmed file operation. The file-management action also now requires an approved root.
- Android: voice command aliases for Wi-Fi, Bluetooth, mobile data and Airplane Mode open OS-owned panels/settings; the voice `control_phone` tool exposes the `mobile_data` and `airplane` settings keys as well. Confirmed phone shutdown/restart opens Android's system Power Menu. Android File Access supports creating a named subfolder inside the user-granted destination tree. Standard apps cannot directly toggle protected radios on every Android/OEM version.
- Voice workflow entry: added `start_app_workflow_training` tool. On explicit user request it opens App Training Lab and pre-fills app/workflow labels. Added a small voice grammar for click target, variable-key type field, file selection, Back and Scroll drafts; sensitive labels/keys, raw-value-style variable names and control characters are rejected. The user must verify the live target, supply expected post-step text, add the step and save. It does not start background recording or execute actions. Existing encrypted profile/checkpoint runner remains the execution path.
- Tests added/updated: Windows action validation, approval summaries, safe folder create/path validation, file rename/move/delete/copy and no-overwrite behavior, OCR unique-line/ambiguity/opt-in policies, plus voice-tool declaration, voice-step parser coverage, paired-PC OCR/file/system/UI automation routing, PC typing credential-filter coverage, Windows power/settings allowlist coverage and Android safe-relative-path coverage. Per user's instruction, do not manually run the test suite until implementation scope is complete; CI may be triggered automatically by GitHub pushes, but its result is not yet being treated as final verification.
- Library Center: curated official pages for ML Kit OCR, OpenCV, Vosk Android/models, ONNX Runtime Mobile, Piper TTS, llama.cpp, whisper.cpp, Tesseract, PyAutoGUI, pywinauto and Playwright; links open publisher pages only and preserve the no-arbitrary-code execution boundary. Added a Settings → AI Automation entry.
- Still pending: free-form conversational authoring of workflow steps beyond the bounded voice grammar; richer PC window-aware/UI Automation targeting beyond the new OCR text-click path and broader app workflows; remaining cross-platform file flows; Android/Windows physical-device validation; remaining integration gaps and final end-to-end verification.
- Do not mark these features DONE until the full implementation scope is complete, final CI checks pass and target-device validation is recorded.

## 8. Update template for every completed work item

- **Date / PR / commit:**
- **Scope completed:**
- **Existing code reused (no duplicate implementation):**
- **Files changed:**
- **Tests run and exact result:**
- **Device/OS validation:**
- **Known limitations:**
- **Remaining checklist items:**
