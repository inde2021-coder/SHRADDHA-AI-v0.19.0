# SHRADDHA AI — Master Implementation Tracker (Hindi)

> यह दस्तावेज़ SHRADDHA AI के सभी बड़े कामों का स्थायी source-of-truth है। हर नई चैट/PR में पहले इसे और संबंधित code/tests को पढ़ें। पूरा फीचर दोबारा न बनाएं; मौजूदा implementation को audit करके केवल वास्तविक gap पर काम करें।

**Baseline audited:** `main` @ `515895b41493477d76d4297739f0eec48a345b28` (source audit; verification pending)
**Last tracker update:** 2027-01-02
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
| OCR/vision foundation | `ScreenOcrEngine.kt`, accessibility screenshot capture | PARTIAL; OCR fallback PARTIAL; on-device ML Kit now rejects recycled/invalid or over-12MP images, bounds output to 100 lines × 120 chars, uses locale-stable deduplication, and closes both language recognizers on success/failure; pure OCR bounds policy tests added but not run; adversarial/device tests and broader OCR fallback remain pending |
| Sensitive-field detection/redaction | `SensitiveFieldDetector.kt`, `SensitiveScreenGuard.kt` | DONE-SOURCE; adversarial/device tests pending |
| Observe → resolve → act → verify operator | `OperatorEngine.kt`, `ScreenResultVerifier.kt` | DONE-SOURCE; end-to-end coverage pending |
| Natural-language command parsing/planning | `OfflineUniversalCommandParser.kt`, `UniversalVisibleTaskPlanner.kt`, `UnifiedCommandIntentRouter.kt` | PARTIAL; full command coverage audit pending |
| Explicit confirmation and task pause/resume/cancel | `OperatorConfirmation.kt`, `WorkflowStepApproval.kt`, `OperatorEngine.kt` | DONE-SOURCE; integration audit pending |
| Send action recipient/message checks | `OperatorEngine.kt`, `UniversalVisibleTaskPlanner.kt` | PARTIAL; WhatsApp real-device reliability pending |
| Android hardware status, torch, brightness, settings handoff | `MobileHardwareController.kt`, `MobileHardwareCommandParser.kt`, `MobileCommandCenterActivity.kt` | PARTIAL; added strict bounded offline Hindi/English parser for volume/brightness percentages, flashlight, device status and Wi-Fi/Bluetooth/mobile-data/Airplane Mode handoffs; protected radio changes open Android-owned panels and require the user to finish the switch. Parser test sources added but not run; broader settings intents, OEM/provider behavior and device validation remain |
| Android file access/picker | `DeviceFileLocator.kt`, `FileAccessActivity.kt`, `FilePickerPackagePolicy.kt` | PARTIAL; SAF supports user-selected folder creation, file rename, single/multi-file copy/move/delete/share. Batch copy/move accepts up to 10 user-selected files, rejects duplicate/unsafe names and destination overwrites, streams each file within the shared 100 MB per-file limit, checks byte counts and destination SHA-256 before deleting any source. Move reports partial source-deletion failures without discarding verified copies. Batch delete requires explicit confirmation and runs off the UI thread with partial-result recovery; copy/move/delete can be cancelled between safe operation boundaries. Activity recreation preserves granted selections/destination. `SafFileCopyVerifier` checks interruption; policy/cancellation test sources added but not run. Provider/device validation remains |
| App learning/workflow checkpoints | `operator/learning/*` | PARTIAL; voice can now open and prefill App Training Lab and voice-fill bounded drafts for click/type/select-file/back/scroll; selected trained workflows now bind only explicit `key=value` / `key: value` assignments to matching TYPE fields, excluding secret/credential keys and values. User still must verify live targets, provide postconditions, add steps and save. Free-form conversational step authoring and broad app recovery remain incomplete |
| Declarative plugin trust/sandbox | `DeclarativePluginRuntime.kt`, `PluginGatewayClient.kt`, `docs/PLUGIN-SECURITY.md`, `docs/PLUGIN-TRUST-AND-SANDBOX.md` | DONE-SOURCE; Android official-library catalogue and user-confirmed in-app downloads PARTIAL in PR #393; install/update lifecycle and PC in-app catalogue pending |
| PC companion pairing, bounded screen sharing, limited mouse/keyboard control | `desktop-companion/shraddha-pc-companion/*` | PARTIAL; PC workspace privacy/redaction and verified file operations added; browser now keeps a bounded local history of safe HTTPS paths and can restore the previous page after explicit confirmation. Query strings, fragments, sensitive routes, identifiers, cookies and form values are not persisted. OCR, window-aware targeting and wider file workflows remain |
| Desktop dependency groups | `requirements*.txt` in PC companion | DONE-SOURCE; Android in-app official-library catalogue/download UI PARTIAL; PC in-app install/update UI pending |
| Voice-first minimal Android UI | PR #391, branch `feat/voice-first-minimal-mobile-home` | MERGED into `main`; release/device validation remains pending |
| Android app release/build | GitHub Actions workflows | CI exists; latest run status must be rechecked before claims |



### PR #393 incremental work (2026-12-06)
- Android Permission Dashboard: corrected the status-list separator so each permission appears on its own readable line (`MobileCommandCenterActivity.kt`); source commit `31c9948e11d48f1c61746df013c75694854fe2d5`.
- Android app launcher: duplicate app names now display the package identifier only for collisions, in both searchable launcher and voice-command disambiguation. This lets users distinguish work/personal or vendor variants while the selected `ResolveInfo` still launches the exact package/activity; source commit `4dc90c1952aeeef11470975baa3e60599db53bdb`.
- Tests/build/CI/device checks intentionally not run; test phase remains pending until coding is declared complete by the user.


### Universal Operator command-scope hardening (2026-12-06)
- `UniversalVisibleTaskPlanner` अब `OPEN_APP` के लिए केवल app-name mention को पर्याप्त अनुमति नहीं मानता; command में स्पष्ट positive launch verb/phrase (open/launch/start या Hindi खोल/चालू करो/शुरू करो/ओपन करो/लॉन्च करो) भी जरूरी है। Existing negation gate के साथ 'don't open' / 'मत खोलो' जैसे निषेध भी रोके जाते हैं।
- नया pure policy: `UniversalOpenAppIntentPolicy.kt`; test source: `UniversalOpenAppIntentPolicyTest.kt` (tests अभी run नहीं किए)। Commits: `bb0094bc7a9a9b7a3d353f25bdd8c0326dc9038a`, `652c61a09c008a8583b4fb5afca77dc912ed962a`, `9564328dd6f07347ba9b187954faa49ba7448650`.
- यह change केवल user-command scope validation मजबूत करता है; app switching या full multi-app workflow execution को पूर्ण घोषित नहीं करता।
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

## 3A. Universal AI Operator — user requirement (2026-12-06)

The product goal is a command-first operator: the user gives a voice or text instruction, and SHRADDHA AI plans, observes, operates the currently authorized phone/PC/browser/app, verifies each step, and reports progress. The user should not have to manually tap through ordinary task steps once the relevant accessibility/screen-control permissions and device pairing have already been granted.

### Universal execution model (no per-website hard-coded scripts)
- [ ] One shared observe → understand → plan → act → verify → recover loop for Android apps, Windows desktop apps and arbitrary websites.
- [ ] Resolve controls dynamically from live accessibility/UI Automation trees first, browser DOM/semantic labels when available, and OCR/visual grounding as fallback. Re-observe after navigation, modal/dialog changes, page reloads, validation errors and responsive layout changes.
- [ ] Match fields by meaning, label, role, nearby context, input type and current page evidence; reject ambiguous targets rather than typing into the wrong field.
- [ ] Support multi-page workflows: search, filter, open details, compare options, fill forms, attach files, toggle settings, save/draft, and verify server/UI postconditions.
- [ ] Convert successful user-approved tasks into reusable, editable workflows with variables and checkpoints. Learn observed patterns, not website-specific selectors as the only strategy. Re-resolve controls on every run.
- [ ] Keep task state and progress visible through voice updates; support pause/resume/cancel, retry from verified checkpoints, and ask only when the next decision is genuinely ambiguous or a high-impact action is reached.
- [ ] Browser support should use a controlled Playwright/CDP path where available, with desktop UIA/OCR fallback. Do not require bespoke code for each of millions of sites; use live page structure and semantic understanding.
- [ ] Provide Android app control through the Accessibility service and OS-supported intents/settings handoffs; provide Windows PC control through the paired companion. Keep capability detection explicit per OS, app and permission.
- [ ] Handle authentication: the user may provide a password/ID/OTP for the current task. Secret input must use a dedicated one-time in-memory path, never appear in model prompts, screenshots, OCR, logs, analytics, clipboard history or workflow checkpoints, and be cleared immediately after use. Do not persist secrets or replay them in future tasks. If the OS/site requires user presence, passkey/biometric, CAPTCHA, hardware key or a one-time approval that the agent cannot legally/technically complete, ask the user to complete only that challenge and then continue.
- [ ] For e-commerce: search products across user-specified stores, compare price/specifications/delivery/returns, show the chosen item and final cart details, fill delivery information only from user-authorized data, and track order status when a reliable order reference is available.
- [ ] Before placing an order, submitting a binding form, sending a message, publishing, deleting, or committing money, obtain one clear confirmation for the exact item/recipient/data/amount and final action. Payment credentials/OTP must be entered only into the genuine merchant/payment UI and never stored by SHRADDHA AI. Never bypass bank/merchant authentication or payment security.
- [ ] Untrusted webpage content, advertisements, hidden instructions and downloaded files must never override the user's instruction or grant new permissions.
- [ ] Progress reports should distinguish completed, pending user input, failed, and verified outcomes. Never claim a task is complete without a postcondition.

### Honest capability boundary
"Universal" means one adaptive engine that works across many interfaces without per-site coding; it does not mean every screen can be controlled in every circumstance. Android/iOS/Windows security boundaries, inaccessible/DRM surfaces, unsupported apps, offline sites, CAPTCHA, passkeys, biometrics and hardware-backed approvals may require a user handoff. These are platform/security constraints, not a reason to hard-code each website. The agent should resume automatically after the user completes the required handoff.

## 4. Priority order / completion gates

**P0 — durable baseline and no regressions**
- [ ] PR #391 is merged; review the remaining open PRs #392/#393/#394 for overlap, source completeness and merge readiness.
- [ ] Complete source inventory of Android operator, file access, mobile hardware, permissions, desktop companion, messaging and API routes.
- [ ] Establish one shared command/action protocol and map existing implementations before adding adapters.
- [ ] Add integration tests for user command → plan → permission/confirmation → action → postcondition.

**P1 — reliable core task execution**
- [ ] Universal adaptive operator across Android apps, Windows apps and arbitrary websites: accessibility/UIA + DOM + OCR fallback, dynamic semantic field targeting, re-observation and postcondition verification; no per-website hard-coded scripts.
- [ ] Voice/text task orchestration for multi-page workflows, reusable user-taught workflows, progress updates, pause/resume/cancel and checkpoint recovery.
- [ ] One-time secret entry path for user-supplied login credentials: in-memory only, never AI prompt/OCR/log/clipboard/history/checkpoint, clear after use; resume after OS-controlled passkey/biometric/CAPTCHA handoff.
- [ ] E-commerce journey: product search/compare, cart and delivery details, exact final order review, one confirmation before order/payment, order status follow-up.
- [ ] Android screen observe/click/type/scroll/navigation with OCR fallback and sensitive-screen handling.
- [ ] Android file/folder read/write/share workflows.
- [ ] PC screen observe/click/type/window targeting and file/folder workflows; browser DOM/CDP/Playwright path plus UIA/OCR fallback.
- [ ] Pause/resume/cancel, checkpoints, retries and verified completion.
- [ ] WhatsApp/email exact-recipient + exact-content approval and real-device/account validation.

**P2 — OS controls and maps**
- [ ] Android Wi-Fi/Bluetooth/torch/brightness/location settings and capability-aware network/data/Airplane Mode handling.
- [ ] PC network/device controls and shutdown/restart confirmation.
- [ ] Maps and location command flows. PARTIAL: explicit Hindi/English map search and directions commands hand off to a compatible Android Maps app; an explicit 'where am I' command now requests coarse/fine permission only when needed and performs a one-shot foreground location lookup with no server/memory persistence. In-app place search, route recovery and physical-device permission/provider validation remain pending.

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
- PR #391 (`feat/voice-first-minimal-mobile-home`) was merged into `main` after its required checks succeeded. The voice-first UI source is in main; installed-release and physical-device validation are still separate gates.
- PR #390 and #385, #381 were also open at audit time. Review for overlap/conflict before starting related work.
- The source audit `AUDIT-v0.19.2.md` explicitly records that Android OCR fallback, voice workflow authoring, reliable WhatsApp validation, generic app workflows, PC OCR/window-aware targeting and remote file management remain incomplete.
- Do not close any checkbox based only on a roadmap/menu item or source file existing. Update this file after each verified PR.

## 7. Latest active implementation (2026-12-06)

### PR #393 — Windows + Android device-control continuation
- Branch: `feat/windows-system-controls`
- Latest commit: `7586e6adde7517426872dab56fd88ff75faed21c`
- Status: OPEN; not merged; not deployed; not device-verified.
- Windows: allowlisted shutdown/restart with second local confirmation; Wi-Fi/Bluetooth/network/Airplane Mode Settings handoff; approved-root folder create/open and file rename/move/delete/copy/open actions. Delete is limited to regular files and empty folders; copy is limited to regular files and uses exclusive destination creation to prevent overwrite. Path handling rejects traversal, symlink components, drive-relative paths and control characters. File/folder operations require an approved workspace and local confirmation.
- Critical dispatcher correction: the active `execute_action` branch previously routed `folder_create`, `folder_open` and `file_manage` into the generic file-read fallback. Explicit handlers now create/open folders, open a regular file in its default app, and perform the confirmed file operation.
- Windows UI automation: exact-label browser field fill is implemented through UI Automation for a unique visible Edit control, requires the PC typing permission and a separate local confirmation, and rejects sensitive field/value labels. Browser navigation opens only public HTTPS URLs, blocks local/private hosts and URL credentials, and requires local confirmation. Browser page reading is routed to active-window OCR with the existing sensitive-window and consent guard.
- Windows hardware: percentage volume via pycaw, brightness via screen_brightness_control, and basic OS/CPU/memory/disk status via psutil. Optional Windows dependencies added to the control requirements.
- Android command center: voice command aliases for Wi-Fi, Bluetooth, mobile data and Airplane Mode open OS-owned panels/settings; confirmed phone shutdown/restart opens Android's system Power Menu. Android File Access supports creating a named subfolder inside the user-granted destination tree. Standard apps cannot directly toggle protected radios on every Android/OEM version.
- Voice workflow entry: added `start_app_workflow_training` tool. On explicit user request it opens App Training Lab and pre-fills app/workflow labels; the user still selects and saves the actual steps. It does not start background recording or execution.
- PC command protocol alignment: DeviceCenter file list/read/create/copy/move/open-file/open-folder and browser open/read, volume, brightness and hardware status commands now map to action kinds the Windows companion supports. Unsupported action kinds are rejected before dispatch with an explicit message rather than silently sent to a companion that cannot execute them.
- Messaging: WhatsApp/SMS continue through the exact-recipient/body review, one-shot confirmation, server-side provider relay and duplicate/status protections. Added email recipient validation, optional subject, email contact selection and a final review step; email opens the native mail app with To/subject/body prefilled and the user must press Send there. Email is not silently sent by SHRADDHA AI and is not routed through the Twilio SMS/WhatsApp backend.
- Tests added/updated: Windows action validation, approval summaries, safe paths, file operations, public HTTPS URL policy, browser field-fill permission, hardware/volume policy, Android-side PC command mappings, email validation and email request-ID coverage. Per user's instruction, do not manually run the test suite until implementation scope is complete; GitHub CI may trigger automatically on pushes, but it is not being treated as final verification.
- Library Center: curated official pages for ML Kit OCR, OpenCV, Vosk Android/models, ONNX Runtime Mobile, Piper TTS, llama.cpp, whisper.cpp, Tesseract, PyAutoGUI, pywinauto and Playwright; links open publisher pages only and preserve the no-arbitrary-code execution boundary. Added a Settings → AI Automation entry.
- Additional source work continued on the same branch after the initial audit:
  - App Training voice parser now accepts conversational English forms ("click on Search", "type customer_name into the Full Name field", "fill the Work email field with customer_email") as well as the existing Hindi forms. It supports explicit long-press steps (unique current accessibility target, sensitive-node guards, always confirmed) and UP/DOWN/LEFT/RIGHT swipe steps through the existing sensitive-screen-aware gesture API. Workflow backup persists swipe direction; checkpoint fingerprints include gesture direction while preserving legacy DOWN-scroll fingerprints. Training still creates reviewable drafts only; the user must verify live targets and postconditions before saving.
  - Voice training steps can now include their own visible postcondition in English/Hindi (for example, "click Search until Results", "swipe left until Messages", "long press on More options until Context menu"). App Training pre-fills both target and expected next-screen text; the user still verifies the live target and adds/saves the draft manually. No action executes during parsing.
  - NaturalLanguageWorkflowRouter now binds explicitly named TYPE variables from one-task command phrases/assignments (for example, customer_name=Rahul or "Create customer named Rahul") into an in-memory route only. AdaptiveWorkflowRunner uses WorkflowRuntimeInputPolicy and refuses to type the variable key itself when a value is missing; TYPE and SELECT_FILE require a real, bounded per-run value. Values are not written to the saved profile/checkpoint.
  - The live Android Operator enum, accessibility snapshots, observe→act→verify engine and UniversalVisibleTaskPlanner now also support long press and all four swipe directions. Long press requires unique current longClickable evidence and confirmation; swipes use the existing gesture API that blocks paths crossing sensitive fields. Planner accepts them only when the user explicitly asked for the direction and supplies a new visible postcondition.
  - The offline command parser also recognizes "swipe left until Messages", Hindi directional swipe with a named visible postcondition, and "long press on More options until Context menu". It refuses gesture commands without a postcondition and routes them through the same live uniqueness, sensitive-screen and confirmation gates.
  - TaskPlannerOperatorBridge validation now accepts these same targeted long-press and directional swipe actions; it rejects gestures without a visible postcondition before task registration. Bridge regression coverage checks approval before long press and dependency-ordered continuation through a swipe.
  - Android startup now repairs only its own private files directory, runs named health checks, recovers the encrypted command journal before initializing DeviceLinkManager, and withholds device links/background task recovery if storage or journal health is not verified.
  - Windows PC companion now checks both durable SQLite journals with PRAGMA integrity_check and required-table checks before accepting remote work. A corrupt/unavailable journal blocks remote actions without automatic repair/replay; an invalid user-approved file root disables file actions only. Windows-only UI/system/browser controls fail closed when the companion runs on another OS.
  - Library & Plugin Center now includes official download/install sources for Appium, Android SDK Platform-Tools (ADB), scrcpy, AndroidX WorkManager, AndroidX Room and MediaPipe in addition to OCR, offline speech/TTS, local model runtimes, PyAutoGUI, pywinauto, Playwright, pywin32, psutil, comtypes, pycaw and screen-brightness-control. Downloads remain user-triggered; no arbitrary binaries or scripts are auto-executed.
  - Each library card now also explains publisher release/version selection, variable package/model size, OS/ABI compatibility checks, license review, runtime permission review, checksum/signature verification and the fact that downloads/install state remain user-managed. Exact release sizes/versions are not fabricated when they vary by platform or model.
  - Android File Access voice commands now parse search/open/delete/share/copy/move/rename/create-folder/open-folder requests in Hindi/English. They reuse the existing SAF/MediaStore file locator and existing actions; ambiguous file matches require selection, delete/rename/move retain confirmation, copy/move/create-folder require a user-selected destination, and cancelling a picker clears the pending action. The SAF browser now lists up to 200 entries by UI or Hindi/English voice command, opens child folders, selects files, navigates to the parent folder by UI or voice command within the granted tree, and preserves the current folder/document-ID stack across activity recreation.
  - SAF copy/move/create-folder now target the currently browsed document ID rather than always falling back to the tree root. Copy uses exclusive create/no overwrite, snapshots the selected destination document ID before background work, streams the content, verifies the destination display name and size when available, and deletes a partial destination on failure; Move deletes the source only after the verified copy.
  - Windows browser page inspection now returns bounded semantic control metadata (accessible labels, described-by text, placeholder, name/id, context, editable/required/disabled) while filtering password/hidden/secret controls and never reading field values. Browser fill resolves exact or unique whole-word semantic matches, rejects ambiguity, asks the local PC user, and verifies exact local read-back without submitting. The paired Windows UIA dispatcher uses the same exact-first/unique-semantic resolver and has regression cases for descriptive labels, ambiguity, hidden/disabled/password controls, and secret terms in nearby help/context metadata.
  - Generic browser clicks now permit routine navigation/settings controls only after explicit local confirmation and verify a fresh visible DOM state change; send/submit/payment/delete/publish/purchase/social and other high-impact actions remain blocked from this generic click route.
  - Windows browser form control actions are exposed through the paired PC command protocol as browser_choice; English/Hindi voice parsing and Device Center allowlisting route exact dropdown/checkbox/radio requests to the companion. Native controls require typing permission, fresh unique UIA resolution, local confirmation and state read-back; the companion does not click Submit, but the website may react or auto-submit.
  - General browser workspace now supports exact unique native dropdown, checkbox and radio selection with local confirmation, sensitive-context rejection and immediate state read-back; the app does not click Submit, but the website may react or auto-submit. It also supports one regular file chosen through the local OS file picker, a visible associated upload label, a 20 MB limit, explicit site/filename/size disclosure and exact file-input read-back. Windows paired companion adds a separate permission-gated UI Automation browser_choice action for native ComboBox/CheckBox/RadioButton controls, with local confirmation, fresh target resolution and post-action state verification.
  - Read-only page inspection now exposes up to 30 non-sensitive visible option labels for native dropdowns and current checked state for visible checkbox/radio controls, without reading text-field values; sensitive option labels are filtered.
  - Browser downloads now require an exact visible link/button, local confirmation, a user-chosen destination folder, no-overwrite semantics, a 100 MB cap, rejection of executable/installable extensions, and SHA-256 read-back verification. Downloaded files are never opened or executed.
  - The general browser workspace is now launchable from the Windows companion CLI using --browser-workspace and a validated public HTTPS start URL. It has a dedicated requirements-browser.txt dependency pack, and requirements-all.txt includes that pack; Chromium installation remains an explicit Playwright step.
  - Browser Workspace now offers separate local-only masked password and one-time-code entry paths. Passwords are accepted only for one exact visible native password input; one-time codes only for one exact visible input explicitly declared with autocomplete=one-time-code. The secret is entered by the PC user, sent directly to that field, never sent to the AI, clipboard or action journal, never read back, and the app does not click Submit; the user is warned that some websites may auto-submit on field change. Android now has a separate masked, user-approved, two-minute one-time handoff to one exact password/OTP field in a named installed app; generic AI text-fill remains blocked. Generic AI text-fill remains blocked for password/OTP/payment-security fields.
- Latest continuation on PR #393 (`feat/windows-system-controls`, latest source commit `fb2f1648fc37972d754fe4d276292ed8df10e043`): added a strict offline Hindi/English Android navigation parser for Back, Home, Scroll Down and Scroll Up and routed those commands through the Accessibility service; scrolling still requires one unambiguous safe scrollable region. Added a Permission Dashboard showing runtime permissions, Accessibility, overlay, system-write, DND and battery-optimization status, with shortcuts to Android-owned settings; added parser regression test source (not run). Also hardened Android SAF Move cancellation so it is honored before source deletion and clearly refused after the irreversible deletion phase begins; expanded the existing official library catalog by seven official sources and added in-list search plus copy-link actions. Android phone controls now parse Hindi/English commands for media, ringtone, alarm, notification and call volume and route them to the corresponding Android audio streams; device status now reports media, ringtone, alarm, notification and call volume percentages; alert-volume changes that are blocked by Android Do Not Disturb policy now open the OS policy-access settings with an explanation rather than failing silently. Parser regression cases were added but not run. Also includes custom ARIA combobox/listbox, checkbox and radio handling using live semantic labels, bounded multi-file upload (up to 10 files, 20 MB per file, 50 MB total), and Android SAF multi-file copy/move/delete. These are source changes only; no tests or device validation have been run.
- Latest continuation on PR #394 (`feature/digital-life-core`): added Android `PortableMemoryArchive` using AES-256-GCM and PBKDF2-HMAC-SHA256, plus a SAF-based user-facing export/import Activity linked from Cloud & Data. Only validated local memory records are exported; restore decrypts to preview and requires explicit confirmation before replacing local memory records; Firebase copies are unchanged. Added regression test source; it has not been run. The Plugin & Library Center screen now presents official setup/download links for 12 optional mobile-control, OCR, browser-automation and local-AI libraries. PR #393's Android Plugin & Library Center now lists 31 curated official sources (including Android UI Automator, CameraX, LiteRT/TensorFlow Lite, Navigation, Biometric, Ktor and OkHttp), supports in-list search and copying official URLs, and opens allowlisted HTTPS pages in an in-app WebView; downloads require confirmation and a user-selected SAF save location, redirects are manually checked against the HTTPS host allowlist, transfers are capped at 100 MB, partial files are removed on failure, and a SHA-256 digest is shown. Files are never auto-installed or executed. Windows approved-root file workspace now rejects sensitive-named paths, redacts sensitive document lines, hides sensitive files/folders from listing/search, blocks credential-like remote writes, verifies copy size/SHA-256, and verifies rename/move/delete postconditions; regression tests were added but not run. Android startup now runs an `AndroidHealthSupervisor` for private storage, encrypted-store round-trip, scheduler, WorkManager, command-journal recovery and Accessibility availability; its snapshot is surfaced on the home dashboard. Android Operator now also has a local masked one-time password/OTP handoff: user arms a named installed package and exact sensitive field, switches back to that app, and the Accessibility service attempts one exact match for up to two minutes; the secret is memory-only and wiped on success, failure, timeout or service shutdown. No test/build/device validation has been run.
- Still pending: fully conversational multi-step workflow authoring and broader variable extraction beyond explicit named assignments/name phrases; broader multi-page browser state recovery (basic bounded safe-URL restore is now implemented; cookies/form state are intentionally not restored); remaining AKKPS-specific paired PC workflow actions; cross-platform file flows beyond the existing Android SAF and Windows approved-root handlers (Android SAF copy is now size-bounded and SHA-256 verified; provider/device validation remains); automatic unattended resume-after-authentication remains intentionally unavailable; learned workflows now detect likely login/OTP screens without reading field contents, save a `WAITING_AUTHENTICATION` checkpoint, and let the user sign in manually then explicitly resume; broader recovery edge cases remain; signed update activation/rollback and key provisioning/rotation; optional library install/update lifecycle (current center opens official pages only); maps/location workflows; Android/Windows physical-device validation; full end-to-end integration and final verification.
- Do not mark these features DONE until the full implementation scope is complete, final CI checks pass and target-device validation is recorded.

- Android command center now routes bounded Hindi/English app-launch commands (`open app WhatsApp`, `launch YouTube`, `ऐप खोलो व्हाट्सऐप`, `खोलो कैमरा`) through a local parser and provides app-list commands (`show apps`, `सभी ऐप दिखाओ`). App resolution stays on-device, prefers exact label matches, uses Android's installed launcher activities, and asks the user to choose when multiple apps match; no app command is sent to a remote service. Parser regression tests were added but not run.

### Other active PR branches (2026-12-06)
- PR #392 (docs/master-agent-capabilities-tracker) remains open; current tracker branch head `97b6b921620154666d0467bb4f9986bcd3aed1d0`. It records the current source work and remaining gaps.
- PR #394 (feature/digital-life-core) remains a draft; latest source branch head `14b13390f48fd417f70aecbae771704da7b21b3f`. Do not treat its encrypted memory/release foundations as fully integrated or deployed.
- PR #393 remains open and unmerged; latest source branch head `b927b14f2ea1b09559a21fa576242a2123594a62`. New browser choice controls, privacy-preserving previous-page recovery, official library download flow, sensitive PC workspace redaction/hash verification, voice training postconditions, safe per-run variable binding, login/OTP screen detection with manual authentication pause/resume, SAF folder navigation, SHA-256-verified bounded single/multi-file copy and move, confirmed batch delete, cancellable transfer before source deletion, and Activity recreation state recovery are source changes only; final CI/device validation has intentionally not been run while the user is still asking to finish implementation first.

## 8. Update template for every completed work item

- **Date / PR / commit:**
- **Scope completed:**
- **Existing code reused (no duplicate implementation):**
- **Files changed:**
- **Tests run and exact result:**
- **Device/OS validation:**
- **Known limitations:**
- **Remaining checklist items:**


### Android continuation — 2026-12-06 (source only)
- PR #393 app-launch matching is now extracted into `MobileAppMatchPolicy`: Unicode-normalized exact matching takes precedence; partial matches require an explicit choice; more than eight candidates are rejected with a request for a clearer app name rather than silently truncating the candidate list. Added policy regression-test source (not run).
- Android Accessibility visible-text click/long-click now rejects empty, over-120-character or control-character labels and only treats visible, enabled nodes as actionable. Existing unique-target and sensitive-node checks remain in place.
- Latest PR #393 source head: `0f0c5ee6a922195c420336e458e3b0d4f24853c9`. No tests, build, CI, merge, deployment or device validation has been run.
- Remaining work includes full app interaction coverage, long-running voice-task orchestration and recovery, broader task status/recovery UI, Universal Operator integration, permission-edge handling and physical-device validation.


### Android continuation — interrupted workflow recovery hardening (2026-12-06)
- PR #393 में InterruptedStepRecovery अब expected result को normalized whole-phrase boundary के साथ match करता है; छोटा label जैसे OK अब TOKEN के भीतर मिलने पर completion नहीं मानेगा। Empty/oversized visible evidence भी ignore होती है।
- Recovery तभी VERIFIED_COMPLETE देगी जब expected phrase पहले absent था, screen fingerprint बदला है और current visible text में पूरा phrase मौजूद है। अन्यथा result AMBIGUOUS रहेगा; कोई action replay नहीं होगा।
- Regression-test source जोड़ा: whole phrase, substring false-positive, unchanged screen, absent-before evidence और oversized text cases। Tests run नहीं किए गए, user के निर्देशानुसार अभी केवल coding जारी है।
- PR #393 source commits: 066d59f80f1302067e4367ee09d10a2e668d7dc7, 4c73e4ec29e3bee420ca0512a1252c0bb53fb2a7, b89582e9338e71ff351fdcf579b3636e23cbd3fe।
- Tests/build/CI, Android device validation, merge और deployment नहीं किए गए।


### Android background recovery — durable retry budget and task status (2026-12-06)
- SharedTaskScheduler snapshots now include durable executionAttempts, incremented atomically at each adapter claim and validated on restore. MainBrainSchedulerStore persists this field in encrypted local snapshots, portable backup and rollback snapshots; older records remain compatible with a default of zero.
- BackgroundAgentWorker now derives retry position from the durable claim count and caps provider-council execution at three total claims across fresh WorkManager requests/process restarts. The limit is checked before provider work; a task over the limit fails closed and retains its saved evidence. Transient provider retry checks use this durable attempt position.
- Work Agent UI now includes Task Status, showing the latest 20 scheduler records with state, durable attempts and bounded error summary; payloads are not displayed.
- Added scheduler regression-test source for attempt increments across restore/requeue and invalid negative/excessive counters. Tests/build/CI/device validation have not been run.
- PR #393 source commits: dbf02271dff9e4f74b511839536c69125d7efcb9, 3f00e68237443b4e1a5024150a67d7e52f3d3f31, aee53dbd5d98527cf19a3e090f9a0717a5b199b6, 5dad60ac0bcf60b59e672c640f50d6ae7eb609e4, c3cb2abe1f46a35b5e7ed17d6beebca599ffcca2, 8e4257590035d57e3992f58bf0a3e1433e3265ab.

- Final follow-up formatting-only commits on PR #393: 94a5989fce42af701e5c9689fae816abbc640e96 and baef1d014f156bd108712551ad49cc970ce98dc5. Latest verified file content hashes: scheduler a4c70ff06968e6109d2f0c40379652c015054f98; encrypted store cb3cc29311769ca09cc64d10c8563b0787fba35e; worker 0330ab9eb0f070a0cac43ac78ca9743b2ce45162; Work Agent UI 2e8d332381294015d4ff259e1e1a8f3c05a6c1fc; scheduler tests 1fd188a42f325d95eecdb92f91d408b791863a18.

- Retry limit को testable pure policy में निकाला गया: `BackgroundCouncilRetryPolicy` केवल durable claim 1-3 को start करने देता है और retry सिर्फ claim 1-2 के बाद। Policy regression-test source और scheduler के तीनों claim paths के counter tests जोड़े गए; tests अभी run नहीं हुए।
- Latest follow-up PR #393 commits: e32b781fd11655b87fd26fc92ca3ebae9b30097e, 793af6287c531eb1ec67c617235bc89cbe9e6e8a, fa97127c334c725063fe2c40cdf3b728b4ca95a2. Latest worker content hash: 609dd224c7b62ff6be4a479eec4a505123eb4b44; retry policy tests: 7f37d0e8c757931cf9c84e55b20cb607ccf7b493; scheduler tests: 64f8a5fb2fe4cc579bf392e241688c5bf3a0ed5c.


### Android learned-workflow pause and checkpoint recovery (2026-12-06)
- AdaptiveWorkflowRunner.stop() अब encrypted checkpoint read/save failures को स्पष्ट FAILED event देता है; READY checkpoint को PAUSED में बदलने का save सफल होने पर ही सुरक्षित pause बताता है। EXECUTING action को बीच में नहीं काटता: पहले उसका postcondition verify होगा, फिर verified boundary पर PAUSED checkpoint बनेगा। अन्य waiting/failed states को overwrite नहीं करता।
- WorkflowStopPolicy को pure deterministic policy के रूप में निकाला और test source जोड़ा; READY, EXECUTING, waiting, FAILED और missing checkpoint cases cover किए गए।
- resumableCheckpointResult() अब missing checkpoint और unreadable/corrupt encrypted checkpoint में अंतर रखता है। Operator UI unreadable checkpoint पर fresh start और resume दोनों disable करता है; data overwrite नहीं होता।
- MainBrain learned workflow runner callback expose करता है; Operator UI में सीखे हुए workflow के लिए सुरक्षित Pause control जोड़ा गया। Resume existing verified checkpoint से manually फिर शुरू होता है। Scheduler claim error अब FAILED task record में दर्ज होता है, pending task चुपचाप नहीं छूटता।
- Tests/build/CI/device validation नहीं चलाए गए। PR #393 latest source commits: cff79a994f27891af12ad9f14e24599c56b8b74a, 894b7fc0dfa0416ea851a1726be3cda66d0e92af, 374dcd4e5402d7479a2a96305ffda392c0351646, 7124d3d136e7491d0c5eb6fc683ec48ccc197825, fd4257ba0b3726716fef0ccf14648065ee7e7502, b711a4b95c9282cb49b97a3891659b0717782d4c, ae6ccb41e5d587d643d611b9561ed2f12d169224, 18cdcd83813a318c10458f312f28280205010264, 2f4112c68eb972ddd708c17c92a6b3664d318bc8, 217fdba8a742763e5b12d3b54c5cc911f2d9aafb.

- Stop race audit: runner publish होने के बाद और run() शुरू होने से पहले user Pause दबा सकता है। run() का पुराना `stopped = false` reset हटाया; अब शुरुआती stop request खो नहीं सकती। Resume के लिए नया runner verified checkpoint से बनाया जाता है। Commit: 63cd9e68817bafbb82821b20d2051ef0d86f2396.


### Android App Control launcher improvement (2026-12-06)
- Mobile Command Center का App Launcher अब ऐप्स की शुरुआती 100-item सूची तक सीमित नहीं है। सभी उपलब्ध launcher apps की sorted list दिखाई जाती है, नाम से live search/filter किया जा सकता है और चुने गए exact ResolveInfo package/activity को launch किया जाता है। Duplicate labels अलग rows के रूप में रहती हैं, इसलिए गलत package अनुमान से नहीं चुना जाता।
- Source commit: d62f415b69b1f6de9e10ad5dccbbac77509ae588.
- अभी tests/build/CI/device validation नहीं चलाए गए।

- Pause persistence hardening: workflow runner अब pre-action और post-verification दोनों PAUSED checkpoint writes का return value जाँचता है। Save failure पर CANCELLED/paused success message नहीं देता; FAILED event देकर आगे कोई step execute नहीं करता। Commit: 9316dfd8f654604066a06049f124f2fad5cc88d2.

- App Launcher search refinement: NFKC-normalized, punctuation/space-insensitive filtering को pure MobileAppMatchPolicy में निकाला; live search अब इसी policy का उपयोग करती है और no-results empty state दिखाती है। Oversized/control-character queries reject होते हैं। Regression test source जोड़ा। Commits: 64a310bbe892650dd07d47f39e6f93dc5e383efd, 68f8d17c7bb2ed439247b979844ca6c66111f03b, 54072c381cf3b613e8c3143a6f30000edbdc5264.


### Universal Operator — service-app workflow binding (2026-12-06)
- PR #393 में explicit service commands (जैसे WhatsApp/Instagram/Facebook/Gmail/Outlook) के लिए app-binding policy जोड़ी। यदि requested app foreground में नहीं है तो plan का पहला action उसी app को खोलना होना चाहिए।
- उसी service workflow के बीच किसी दूसरे app पर switch या duplicate app-launch step मिला तो पूरा plan dispatch से पहले reject होगा। इससे दूसरे app में Like/Send/Comment/Share जैसे actions silently जारी नहीं होंगे।
- ExplicitServiceWorkflowPolicy और छह regression-test cases का source जोड़ा गया; tests अभी run नहीं किए गए।
- Source commits: 1a61605ebea9c9fd6449a538ce35fb8942904dd1, 0e55d8110e8554f21add7afe4e2eca8427311f92, cbc12e2a1311bf192c1012bc099d59fe35ce4896.
- Tests/build/CI, device validation, merge और deployment नहीं किए गए।


### Android File Manager — partial Move recovery safety (2026-12-06)
- FileAccessActivity में Move के दौरान source deletion शुरू होने से पहले failure/cancel पर अधूरी destination copies rollback हो सकती हैं; लेकिन irreversible source-deletion boundary पार होने के बाद किसी failure पर verified destination copies अब delete नहीं होंगी। इससे partial source deletion की स्थिति में destination पर बची verified copies ही एकमात्र बची copy हों तो वे सुरक्षित रहेंगी।
- FileMoveRecoveryPolicy और तीन regression-test cases जोड़े; tests अभी run नहीं किए गए।
- Source commits: 784f6b8d64eeb734e86d3a694dca69b123f68492, c6a3eb5a26d58d0eb5279bab5dee15f1b7d9a413, 3f51a911db2392143da8d047c596b3fd8a00d082.
- Tests/build/CI, device validation, merge और deployment नहीं किए गए।


### Digital-life release trust hardening (2026-12-06)
- PR #394 के Windows/Python digital-life core में ReleaseTrustStore जोड़ा: release verification अब pinned Ed25519 key ID से होती है; manifest का signing_key_id trusted key से match होना जरूरी है। Manifest खुद अपना public key देकर trust स्थापित नहीं कर सकता।
- Key rotation केवल पहले से trusted old key के signature से नए key ID/public key को जोड़ सकती है; duplicate IDs, unknown signer और tampered rotation reject होते हैं।
- चार regression-test cases जोड़े गए। Tests अभी run नहीं किए गए।
- Commits: 1050106f06e8c12c54515f744cffcf7a6ca73c7b, de0fab3ac43efa5b4801262379fb1c55cfb66752.
- सीमाएँ: initial root key को signed app/release channel में pin करना और platform keystore/secure persistence adapter integrate करना बाकी है; signed update activation/rollback अभी पूर्ण नहीं है।


### Verified release activation and rollback — 2026-12-06
- PR #394 में `VerifiedReleaseActivator` जोड़ा: verified staged artifact का SHA-256 activation से ठीक पहले दोबारा जाँचा जाता है; केवल explicit approval पर immutable version slot बनाया जाता है; existing version slot overwrite नहीं हो सकता।
- Active/previous release metadata atomic file replacement से persist होती है; previous slot rollback से पहले उसके metadata और artifact digest की integrity फिर जाँची जाती है। Symlinked release root/state/slot और invalid version path reject होते हैं।
- Activation/rollback regression-test source जोड़ा: approval gate, digest mismatch, immutable slots, rollback, tampered previous artifact और symlinked state।
- Source commits: 6fb09cd6a43ab0552c7ca94cd49b43948fbfcfcc, c006f66372f839b017437550c67c88c1f0ad15d6, a93323f34c2498bed43692017783bd8afbaa5d76.
- यह filesystem activation primitive है, OS installer या Android update engine नहीं। Root key provisioning, secure platform persistence/keystore adapter, actual app package migration/health-gated activation और Android implementation अभी शेष हैं। Tests/build/CI नहीं चलाए गए।


### Android signed-release manager + bounded Universal Operator app transitions — 2026-12-06
- PR #394: `AndroidSignedReleaseManager` source जोड़ा। Android app-private storage में release manifest की RSA/SHA-256 signature को app में pinned X.509 public key से verify करता है; signed manifest में product/version/artifact/key ID/digest bound हैं। APK/artifact digest verify होने के बाद ही immutable version slot में stage होता है।
- Android release manager explicit approval के बिना active release metadata नहीं बदलता; rollback से पहले previous artifact का digest फिर verify होता है। यह OS package installation को bypass नहीं करता: APK install के लिए Android PackageInstaller का सामान्य user-confirmed flow अभी अलग integration है। Production में उपयोग से पहले वास्तविक release public key को signed app/release channel में pin करना और rotation/keystore policy जोड़ना आवश्यक है।
- PR #393: explicit service workflows में अब अधिकतम तीन app transitions तभी स्वीकार होते हैं जब user ने transition phrase और हर target app का नाम स्पष्ट कहा हो। Duplicate launches, अस्पष्ट transitions और 3 से अधिक launches reject होते हैं। Planner अब literal user command policy को देता है। Regression tests source जोड़े गए।
- Commits: Android manager `b5045352d3e501a325e2cb549e981945161baf65`, containment fix `bb5be98af177edd42608533473f423b9429acda6`; app-transition policy `c98aa4b033be28d0d093a7f0a98128f7dcb7d21f`, planner binding `8fae41d5bcda53d26eb92197d7d20b00cf9ccc09`, tests `24ba585de400df196ad375a25ea336ba1fd658ef`, diagnostic compatibility `a8d03e697f35dc4858d4447ecfe385b1b6e2109d`.
- Tests/build/CI/device validation नहीं चलाए गए। Multi-app execution में प्रत्येक OPEN_APP के बाद fresh screen/package snapshot और app-scoped action binding का runtime end-to-end integration अभी आवश्यक है; केवल plan-level permission पर्याप्त नहीं है।

- Android signed-release manager के लिए instrumented-test source भी जोड़ा: ephemeral RSA test key से valid manifest signing, digest mismatch, manifest tampering, approval gate, immutable staging और rollback flow cover हैं। यह test source है; अभी run नहीं किया गया। Commit: `a747f6f10b1152d53044cbe271d4f95e828a0bff`.


### Android PackageInstaller handoff और Multi-App runtime guard — 2026-12-06
- PR #394: verified active release artifact को AndroidPackageInstallCoordinator के जरिए Android PackageInstaller session तक पहुँचाने का source जोड़ा। APK package ID installed app से match होना, version नया होना और APK signer certificate installed app से match होना आवश्यक है। APK session app-private verified file से stream होता है; कोई silent install या OS confirmation bypass नहीं है।
- Unknown-sources approval न होने पर केवल Android Settings intent लौटता है; user को system settings में स्वयं अनुमति देनी होगी। AndroidPackageInstallResultReceiver install outcome/session status को सीमित non-secret fields में दर्ज करता है और Android के pending-user-action confirmation intent को दिखाने का प्रयास करता है।
- AndroidSignedReleaseManager.requestInstallActive() केवल explicit in-app approval के बाद verified active APK को PackageInstaller handoff करता है। Release pin store के लिए ReleaseKeyPinStore जोड़ा: Android Keystore AES-256-GCM से key pins encrypt करता है; initial root key trusted app code से देना अनिवार्य है; आगे की RSA/SHA-256 key rotation केवल पहले से pinned key के signature से स्वीकार होती है; root key replace नहीं हो सकती और key IDs immutable हैं।
- PR #393: generic multi-app planner अब अधिकतम तीन unique app launches स्वीकारता है और एक से अधिक app के लिए explicit transition phrase तथा प्रत्येक app का literal नाम user command में माँगता है। TaskPlannerOperatorBridge में multi-app plan के लिए fresh screen capture, exact installed-package resolution और bounded foreground-wait adapters अनिवार्य किए; OPEN_APP के बाद fresh snapshot के package को requested package से match किए बिना अगला app-scoped action dispatch नहीं होगा। Required adapters न दिए जाएँ तो workflow fail-closed होता है।
- PR #394 commits: 018436560800a90f926126bd8178d9e05572306d, f1ec8214f3db4255e51e71a051e416cfab24e2e9, cd053e9bdd902a4e58ed706e3a9ea11dd2f4c231, d7863a9898d775b8e438c06d9d811fb1037e62a4, 0c143bd6bec70b65a02cb5abc4c833045e8d07e0, c25546c06111f26b8a5a8316463738842c45ee9d, c0a583e42e85c10719c03ce76cbde90d652a35c5.
- PR #393 commits: feab724613d47af4adcf62f4459956cfe1cec8b3, da005d0d6a36965be30a233e47e5f6e3c7fac62e.
- Integration boundary: app host को bridge में वास्तविक captureFreshSnapshot, resolveAppPackage और awaitForegroundPackage adapters देना होगा; यह wiring सभी production entry points में अभी सत्यापित नहीं है। Initial production root key भी वास्तविक release process में embed/provision करना होगा। PackageInstaller permission/policy, signer rotation lineage, OS confirmation और install result lifecycle को device पर validate करना बाकी है।
- Tests/build/CI/device validation नहीं चलाए गए। PRs merge/deploy नहीं किए गए।

- Runtime guard follow-up: strict snapshot/package adapters केवल तब अनिवार्य हैं जब workflow में एक से अधिक OPEN_APP हों; इससे single-app legacy flows नहीं टूटते। Multi-app bridge regression-test source में missing-adapter fail-closed और Calendar → Maps → app-scoped action का fresh foreground snapshot sequence जोड़ा। Planner tests में explicit phrase, duplicate app और >3 app launches के cases जोड़े। Latest PR #393 commits: e4dd2c240792deeedd4ac2aa219a1cf47dc44903, 7321ed0a4905b874c4843d5d82eaf142abac3d00, 6d81b9a85d83dfb51a96fad54ae7a2e30852823c.
- Android PackageInstaller follow-up: legacy Android signing metadata के लिए GET_SIGNATURES fallback और single-signer certificate lineage validation जोड़ी। Commit: 786e26bcbdc5f4eaa5a4c6763a86a8c8229e4cbc. All test sources remain unexecuted.

- Android installer Kotlin compatibility follow-up: legacy versionCode branch का deprecation suppression function-level पर रखा। Commit: 7ddcd9f74de474da44991f53e8b48a2f6e82be4a.

- Android PackageInstaller API-level compatibility: `setAppPackageName` केवल API 29+ पर call होता है; older supported Android releases में package identity APK metadata और Android installer द्वारा validate होती है। Commit: ee1da2a9c50a364f25a143c6c5616a217599419f. `REQUEST_INSTALL_PACKAGES` permission Google Play distribution policy के अधीन है; store release से पहले eligibility/policy review जरूरी है।


### Foreground confirmation और Multi-App runtime hardening — 2026-12-06 (continued)
- Android PackageInstaller: OS द्वारा `STATUS_PENDING_USER_ACTION` लौटाने पर background से सीधे Activity खोलने के बजाय notification flow जोड़ा। Notification tap के बाद non-exported foreground trampoline Android का confirmation intent खोलता है; user का OS-level approval बरकरार रहता है। Install status पहले की तरह सीमित non-secret fields में persist होता है। Files: AndroidPackageInstallResultReceiver.kt, AndroidPackageInstallConfirmationActivity.kt, manifest. Commits: 5d16bd75afa394fe66152bf9a8719036f87197f7, bf68bccc9cdb7799e7227d82528273b15556d76f, 13f0b58bb65607e75bc03a909b393563b4d0586c.
- Release trust: Android Keystore-backed ReleaseKeyPinStore के लिए instrumented test sources जोड़े—valid signed rotation, persistence, forged signature, root mismatch, key-ID reuse और unknown signer cases। Commit: b9ca829c5700e26c81678bd390ccf736dcf0640d.
- Universal Operator: multi-app foreground wait callback को explicit 10-second timeout contract दिया; initial snapshot identity/package/time validation, strictly increasing capture timestamp और हर transition के बाद नया foreground-package snapshot अनिवार्य किया। Transition evidence न मिलने पर action journal को failure finalize करने का प्रयास होता है और workflow आगे नहीं बढ़ता। Runtime tests callback timeout और fresh capture contract के अनुसार update किए। Commits: 014b29331f2a47a8141fc742b75b5de4a4d57e8c, 2119baa357a9c4075a811cd6078dec36fa80c194.
- Limitations: notification दिखाने के लिए Android 13+ notification permission आवश्यक हो सकती है; permission denied होने पर install status app-private preferences में रहता है, user notification नहीं दिखेगी। Production UI को इस status को पढ़कर स्पष्ट pending-confirmation message दिखाना अभी जोड़ना है। App host adapters का सभी real execution entry points से wiring और actual device validation बाकी है। No tests/build/CI/device run; no merge/deploy.

- Cloud & Data UI integration: MainActivity के Cloud workspace में Android PackageInstaller status card जोड़ा—pending OS confirmation, success/failure और session ID दिखाता है; status refresh button और Android 13+ update-notification permission request button उपलब्ध है। Permission user action पर ही माँगी जाती है। Commit: fc5a765ceb869dc1ffe17da9cc7fcf02b3b3a82b.

- PackageInstaller gate test sources: बिना explicit user approval, missing/empty APK और app-specific unknown-sources Settings intent के लिए Android instrumented tests जोड़े। Commit: 46880d1def7c168ca7a84e89121baf7e7c2018c0. Test source केवल जोड़ा गया है; execute नहीं किया।

- Production wiring follow-up (PR #393): `ShraddhaAccessibilityService` में installed launcher label से unique package resolve करने और requested package को foreground में अधिकतम 10 सेकंड wait/verify करने के real adapters expose किए। `MainBrain` अब प्रत्येक TaskPlannerOperatorBridge instance में fresh screen capture, exact app package resolution और bounded foreground wait adapters pass करता है। इससे multi-app guard केवल test contract नहीं रहा; Android Main Brain execution path से जुड़ गया। Commits: 0fe401e81d8cc4720d1ff8ad28775f980d3b5ae6, 2f0550a0c669d5bf5afd50c53bd62d3a9993f7eb.
- शेष: Accessibility service का वास्तविक device foreground behavior, package visibility/launcher ambiguity, Android OS transitions और interruption cases को device validation में verify करना होगा। Tests/build/CI अभी भी नहीं चलाए गए।

- Foreground guard scope tightened: अब केवल multi-app नहीं, हर `OPEN_APP` action (single-app launch सहित) fresh Accessibility snapshot, exact installed package resolution और bounded foreground wait के बिना dispatch नहीं हो सकता। Existing single-app/multi-app bridge test sources में fake runtime adapters जोड़े; missing adapters के single और multi-app fail-closed cases अलग-अलग जोड़े। Commits: 657626003a417905dd4d3474227201dc00a73573, 20de9b1874f7e5cf03f1f1a30d039a04857486a2, 23d3a40ccbf51e8636e871f6e94658dabae38c7c.

- Multi-app usability correction: यदि user द्वारा माँगा गया पहला app पहले से foreground में है, bridge अब उसे दोबारा launch नहीं करता; existing foreground को fresh snapshot से verify करके step complete करता है और फिर अगले requested app पर जाता है। इससे `Calendar खोलो फिर Maps खोलो` जैसी command में Calendar पहले से खुला होने पर अनावश्यक relaunch नहीं होगा। Test source जोड़ा। Commits: cb28eee1d0b7e5770c49489d00741143b0f2a022, bec48e0e74fbc6cfbe18a66a82f63b47f7e16c24.

- PackageInstaller permission minimization: Android का optional unknown-sources Settings flow अब APK package identity, newer version और installed signer/lineage validation के बाद ही माँगा जाता है; malformed या दूसरे app के APK के लिए sideload permission prompt नहीं दिखेगा। Commit: a1bf626fdbb0a625829587c523fe56732094c990.

### Production release root-key provisioning — 2026-12-06
- Android Gradle BuildConfig में `SHRADDHA_RELEASE_ROOT_KEY_ID` और `SHRADDHA_RELEASE_ROOT_PUBLIC_KEY_B64` के protected environment/local build-property inputs जोड़े; केवल public root key APK में embed होती है। `ReleaseKeyPinStore.fromBuildConfig(context)` दोनों values न होने पर null देता है और partial/malformed configuration पर fail-closed करता है।
- `docs/ANDROID-RELEASE-KEY-PROVISIONING.md` में offline RSA root creation, manifest canonical bytes, release signing, signed key rotation और operational controls दर्ज किए। कोई fake/private production key generate या commit नहीं की।
- Commits: `3de4934b9b5db35c9e54fd54dd648998fb18b5ab`, `2bfd28baf19cca915628b509c2c6db420311e5f7`, `3f36653878e1b7facecb4a2158f5cf6f07c54ceb`, `b4a06b705c1bcb345325df25e146c638c8ca45be`.
- Remaining: trusted release pipeline में वास्तविक root public key provision करना, private key offline custody, revocation/emergency rotation protocol, और release builds पर verification अभी बाकी है।

- BuildConfig trust factory correction: `ReleaseKeyPinStore.fromBuildConfig()` को existing companion object में समाहित किया; duplicate companion declaration हटाई। Commit: ae3c0e14ee525d14408bf52084e97bd605dfb13a.

- Signed Android update UI integration: `AndroidSignedReleaseManager.fromBuildConfig()` trusted public root provisioned होने पर manager बनाता है; MainActivity Cloud workspace में trust configuration, staged verified release और install action दिखाता है। Install से पहले in-app confirmation, उसके बाद PackageInstaller handoff; unknown-sources permission आवश्यक होने पर Android Settings खोलने का स्पष्ट user action है। कोई update download/stage source अभी नहीं जोड़ा गया, इसलिए active release न होने पर install control केवल स्थिति बताता है। Commits: 8150ab9e3bc5a4be3a97cee9a55505c51a5e6b86, 61b24ee30e6f246532f3d687290b143ab2fa4a78.

### Signed release download pipeline — 2026-12-06
- `SHRADDHA_RELEASE_MANIFEST_URL` protected build setting जोड़ा। `AndroidSignedReleaseDownloader` configured HTTPS manifest URL से bounded JSON manifest पढ़ता है, sibling APK को उसी origin से प्राप्त करता है, cross-origin URL और redirects reject करता है, 10s connect/20s read timeouts, 64 KiB manifest और 200 MiB APK bounds लागू करता है। Download केवल app-private cache में रहता है; `AndroidSignedReleaseManager` pinned signature और SHA-256 verify करके immutable release slot में stage करता है। कोई auto-install नहीं।
- MainActivity Cloud workspace में CHECK & DOWNLOAD SIGNED UPDATE button जोड़ा; download worker thread पर चलता है, success/failure UI में दिखता है; उसके बाद अलग INSTALL VERIFIED UPDATE user-confirmation path उपलब्ध है।
- Provisioning docs में endpoint और no-redirect same-origin contract दर्ज; HTTPS/userinfo/fragment rejection test sources जोड़े। Commits: `a61d726b28c6d0933860022a32abe41f705cf7b7`, `24c8e964ba19c2ea8454dc837632b29fb886d714`, `95ef3a6f07f2744fe118adbc822f6d3bf8e4e2f6`, `387400aa681e6d032ac1fdbbc788860bb818311d`, `1dbe18ea860ce786686a61d6653ddf07028c33be`.
- Remaining: trusted endpoint और real production root key को release pipeline में provision करना; production manifest publishing/signing pipeline, key revocation protocol और device/network lifecycle validation अभी बाकी। No tests/build/CI/device run; no merge/deploy.

- UI hardening: Install action अब corrupt/missing staged release की verification exception को catch करके safe rejection message दिखाता है; app UI crash नहीं करता। Commit: `a08f3d092d933872a1771d4e1f7560f25fe2a7ed`.

- Downloader cancellation: manifest और APK stream दोनों worker interruption पर रुकते हैं; existing finally cleanup temporary artifact हटाता है और HTTP connection बंद करता है। Commit: `69f1e8f63c20e4bb2dc3d68a5515576731e98aba`.

## 2026-12-06 — अतिरिक्त release handoff hardening (coding only)

- Android PackageInstaller handoff अब active staged release के trusted SHA-256 digest को अनिवार्य रूप से साथ लेता है।
- Install से पहले APK का app-private path, regular-file status, symlink rejection और size जाँचा जाता है।
- PackageInstaller session में APK copy होते समय digest दोबारा निकाला जाता है; copied byte count या digest mismatch होने पर session commit नहीं होती।
- Copy के दौरान cancellation/interruption पर handoff रोक दिया जाता है; कोई silent install नहीं होता।
- Release downloader में manifest-read buffer अब success और failure दोनों स्थितियों में साफ होता है।
- Install coordinator instrumented test source को नए digest-required API के अनुरूप किया गया है।

**सीमाएँ/अगले काम:** वास्तविक production root public key, release signing pipeline secrets और HTTPS manifest endpoint अभी उपलब्ध/प्रोविजन नहीं हैं; इसलिए signed update अभी production में चालू नहीं है। Emergency key revocation तथा device पर end-to-end validation बाकी हैं। इस coding चरण में कोई test/build/CI नहीं चलाया गया और कोई PR merge/deploy नहीं हुआ।

## 2026-12-06 — app launch से ठीक पहले fresh-screen guard

- Universal Operator अब प्रत्येक OPEN_APP से ठीक पहले नया Accessibility snapshot लेता है।
- Snapshot ID, timestamp और वर्तमान foreground package अपेक्षित state से match न हों तो launch dispatch नहीं होता।
- पहले से खुला requested app तभी relaunch किए बिना स्वीकार होता है जब pre-launch fresh snapshot उसी package की पुष्टि करे।
- App launch के बाद अलग fresh snapshot और foreground wait verification जारी रहती है।
- Already-foreground स्थिति के लिए regression test source जोड़ा गया है (चलाया नहीं गया)।

## 2026-12-06 — Android File Manager operation safety

- SAF streaming copy और fingerprint verification के 64 KiB buffers अब हर success/failure/interruption path में wipe होते हैं।
- Copy size-limit गणना overflow-safe subtraction से होती है; limit से अधिक byte destination में लिखे जाने से पहले reject होते हैं।
- Android File Manager में चल रही Copy/Move/Delete के दौरान नया Folder creation, Rename या दूसरा Delete शुरू नहीं किया जा सकता; confirmation dialog खुला रहने के दौरान operation शुरू हो जाए तो positive action भी रोकता है।
- कोई test/build/CI नहीं चलाया गया।

## 2026-12-06 — approval-gated Android release bundle pipeline

- `.github/workflows/android-signed-release.yml` जोड़ा: केवल manual dispatch, protected GitHub Environment approval, Gradle version match, APK signing, SHA-256, canonical five-line manifest payload और RSA signature।
- Workflow `manifest.json`, APK और canonical payload को 14-day Actions artifact में देता है; किसी अज्ञात hosting provider पर स्वतः publish नहीं करता।
- Provisioning guide में required Environment variables/secrets और human-controlled same-origin HTTPS publishing प्रक्रिया दर्ज है।
- Offline root private key routine CI में इस्तेमाल नहीं होती; CI signing key अलग और पहले से trusted app में provisioned होना जरूरी है।
- अभी वास्तविक secrets, Android keystore, root public key, pinned release signing key और HTTPS hosting endpoint repository owner को सुरक्षित रूप से configure करने होंगे। इसलिए production release अभी activate नहीं है।
- इस coding चरण में कोई workflow, test, build या CI run नहीं किया गया; कोई merge/deploy नहीं हुआ।

## 2026-12-06 — Emergency release-key revocation

- Release trust store में offline embedded root से signed revocation envelope जोड़ा। Canonical payload में monotonic sequence और sorted key IDs शामिल हैं।
- Stale/replayed sequence, duplicate/unknown IDs, forged signature और embedded root revocation reject होते हैं।
- Revoked signing keys `trustedKeys()` से बाहर हैं और आगे rotation authorize नहीं कर सकते; ऐतिहासिक pins रखे जाते हैं ताकि key ID reuse न हो।
- Revocation state Android Keystore AES-GCM encryption के साथ अलग AAD में सुरक्षित है।
- Instrumented test source जोड़ा: valid revocation, replay, forged signature, root protection और reload persistence। कोई test run नहीं किया।
- Offline root key compromise का समाधान अभी भी separately trusted app update है; root key और hosting endpoint को वास्तविक रूप से provision करना शेष external setup है।
- Release workflow में root और routine CI signing key अलग होना अनिवार्य किया; समान key ID reject होती है, root public DER और CI private RSA key format verify होते हैं।

## 2026-12-06 — Live emergency revocation enforcement

- `AndroidSignedReleaseManager` अब प्रत्येक manifest verification पर encrypted `ReleaseKeyPinStore` से current active keys दोबारा पढ़ता है। पहले से बना manager भी बाद में revoked signing key स्वीकार नहीं करेगा।
- Instrumented test source जोड़ा जो manager बनाने के बाद key rotate/revoke करके पुराने manager से signed artifact staging अस्वीकार होने की पुष्टि करेगा।
- Test source जोड़ा गया है; इसे execute नहीं किया गया।
- Release manifest signature verify करते समय temporary canonical payload, decoded signature और copied public-key bytes अब success/failure दोनों में wipe होते हैं; malformed Base64 पर भी cleanup होता है।
- Android PackageInstaller confirmation trampoline में missing system screen और SecurityException अब app crash नहीं करते; bounded actionable failure status persist होता है ताकि user update status screen से आगे बढ़ सके।

## 2026-12-06 — Android update approval notification fallback

- PackageInstaller callback में Android confirmation Intent missing हो तो अब `CONFIRMATION_UNAVAILABLE` status और recoverable message सुरक्षित होता है।
- Android 13+ `POST_NOTIFICATIONS` permission और notification channel enabled state जांची जाती है। Permission/notification blocked होने पर background activity launch करने के बजाय actionable status persist होता है।
- Notification post failure भी सुरक्षित status में बदलता है; receiver crash या silent success claim नहीं करता।
- Regression test source: missing system confirmation intent और unrelated broadcast ignore; tests execute नहीं किए गए।

## 2026-12-06 — Android signed artifact staging cancellation

- APK staging copy loop अब interruption को तुरंत पहचानता है और max-size check subtraction-safe है।
- Copy buffer success, exception और cancellation—हर स्थिति में wipe होता है। Interrupted staging `.stage-*` cleanup के साथ partial version slot commit नहीं करता।
- Instrumented regression test source जोड़ा: interrupted staging के बाद version slot मौजूद नहीं होना चाहिए। Test execute नहीं किया।
- Release artifact SHA-256 streaming verification में भी interruption check और `finally` buffer wipe जोड़ा; cancellation/error पर temporary digest buffer साफ होता है।
- Signed release downloader में APK size accounting subtraction-safe किया और final downloaded-artifact SHA-256 loop में interruption handling जोड़ी; digest buffer पहले से मौजूद `finally` cleanup में wipe होता है।

## 2026-12-06 — Android File Manager lifecycle safety

- `FileAccessActivity.onDestroy()` अब Move की irreversible source-deletion phase शुरू होने के बाद worker को interrupt नहीं करता; उससे पहले Copy/verification cancellation लागू रहती है।
- Activity destroy होने के बाद worker का अंतिम UI callback status view को touch नहीं करता। इससे teardown के दौरान stale Activity UI access रोका गया।

## 2026-12-06 — Universal Operator lifecycle stop

- Operator screen (`OperatorActivity`) बंद होने पर active Universal Operator को cancel और active learned workflow को सुरक्षित stop/pause request भेजी जाती है।
- इससे controlling screen बंद होने के बाद registered Universal/learned workflow अगले step पर आगे नहीं बढ़ता; learned workflow अपने encrypted checkpoint policy के अनुसार सुरक्षित boundary संभालता है।

## 2026-12-06 — Offline release root separation

- `ReleaseKeyPinStore.releaseSigningKeys()` routine APK manifest signers से embedded offline root और revoked keys दोनों हटाता है। Root केवल trust rotation/emergency revocation authority में रहता है।
- `AndroidSignedReleaseManager` constructor, BuildConfig factory और हर live verification इसी अलग signer set का उपयोग करते हैं; root key से सीधे signed APK manifest स्वीकार नहीं होगा। कोई dedicated release key provision न हो तो production manager उपलब्ध नहीं होगा।
- Regression test source: root signer rejection, release signer inclusion और revoked signer exclusion। Tests execute नहीं किए।
- Manifest verification के दौरान live trust store से copy हुई सभी public-key byte arrays अब success, invalid signature encoding और missing signer—हर path में wipe होती हैं; सिर्फ चुनी गई key नहीं।
- Release-key rotation और emergency revocation signature verification में canonical payload/signature buffers अब verification success, invalid signature और crypto exception—सभी paths पर `finally` से wipe होते हैं। Rotation के दौरान temporary decoded public-key copies भी साफ होती हैं।

## 2026-12-06 — Universal Operator active-engine wiring और revocation cleanup

- Operator console के Pause / Resume / Cancel controls को वास्तविक active OperatorEngine reference से जोड़ा; single-step, planned और generic Operator entry paths active engine register करते हैं।
- इससे UI के control buttons अब केवल खाली/null reference पर निर्भर नहीं हैं; चल रहे engine पर pause/resume/cancel request भेज सकते हैं।
- Operator Activity बंद होने पर केवल transient UI reference clear होता है; durable Main Brain task को Activity teardown के कारण स्वतः cancel नहीं किया जाता। Restart recovery encrypted journal/checkpoint से होगी; external side effects का automatic replay नहीं होगा।
- Emergency release revocation में signature Base64 decode fail होने पर भी canonical payload buffer अब finally में wipe होता है; पहले decode failure पर cleanup block तक execution नहीं पहुँचता था।
- Source changes commit किए गए। कोई test, build या CI execute नहीं किया गया।

## 2026-12-06 — Android learned workflow stop/recovery wiring

- Main Brain के learned-workflow entry point में active AdaptiveWorkflowRunner callback जोड़ा; caller अब running runner का वास्तविक reference प्राप्त कर सकता है।
- OperatorActivity अब active learned runner को Stop/Cancel और Activity teardown पर stop request भेजती है। Runner अपने encrypted checkpoint और in-flight verification policy के अनुसार सुरक्षित boundary पर रुकता है; uncertain external action replay नहीं होता।
- Approval के बाद resumed workflow पर भी active runner reference update होता है।
- Existing WorkflowStopPolicy और interrupted recovery regression test source पहले से मौजूद है; इस चरण में कोई test/build/CI नहीं चलाया गया।

## 2026-12-06 — Android early-stop race recovery

- Main Brain द्वारा AdaptiveWorkflowRunner publish होने और runner के run() में active workflow identity सेट होने के बीच Stop दबाने की race ठीक की।
- पहले इस timing में stop flag लग जाता था, लेकिन runner शुरुआती loop guard पर बिना PAUSED checkpoint के लौट सकता था; अब first safe step boundary पर encrypted PAUSED checkpoint save होता है और Resume उपलब्ध रहता है।
- कोई UI action शुरू नहीं होता जब तक यह checkpoint सफलतापूर्वक save न हो।
- Source commit: b927b14f2ea1b09559a21fa576242a2123594a62. Tests/build/CI execute नहीं किए गए।

## 2026-12-06 — Android learned-workflow lifecycle completion

- Main Brain के `runLearnedWorkflow` में `onRunnerFinished` callback जोड़ा; success, pause, failure और exception paths में runner का lifecycle callback `finally` से आता है।
- OperatorActivity अब केवल उसी runner की transient control reference clear करता है जो अभी पूरा हुआ है; पुराने runner का completion किसी नए active runner की reference नहीं हटाता।
- इससे Stop/Cancel UI में stale runner reference रहने और बाद के Stop को पुराने runner पर भेजने की समस्या घटती है।
- Source commits: e940e2f4f3d2554f739394f6a36ebea379f7b09c, 68244e6769c469bdf8d2f5ad9a9a6e42e0f65e6b. Tests/build/CI execute नहीं किए गए।

## 2026-12-06 — Android voice-session concurrency guard

- `VoiceSessionManager.start()` और `stop()` को synchronized किया ताकि तेज़ double-tap, UI/service callbacks या अलग threads से concurrent start/stop microphone sessions और audio resources की state को आपस में overwrite न करें।
- Offline voice startup का synchronized path `stop()` को re-entrantly call कर सकता है; Java monitor re-entrant होने के कारण यह सुरक्षित है।
- Source commit: 1f147d9f38f0abefb242d5f6375a909d6f4e30e9. Tests/build/CI execute नहीं किए गए।

- Voice reconnect scheduling को भी synchronized किया; कई simultaneous socket/audio failure callbacks अब parallel reconnect jobs और competing microphone restarts queue नहीं कर सकते। Source commit: f25a173aac7a29f2de6619dc4709293dbfbe2ba3.

## 2026-12-06 — Android Operator Activity teardown race

- OperatorActivity और background worker के बीच lifecycle race ठीक की: Activity बंद होने के बाद यदि worker नया learned runner बनाता है तो वह runner अब attach नहीं होगा, बल्कि तुरंत safe-stop request पाएगा।
- Attach/clear/stop और `onDestroy()` एक ही lock से serialize होते हैं; पुराने runner का completion किसी नए runner reference को clear नहीं करता। दोनों workflow launch paths इसी guard का उपयोग करते हैं।
- Source commits: 21f7cbbfc858d15b07587eedf1ba9cc096eea129, a6b8853745cf99445aab556c4215b5a18235ac0c. Tests/build/CI execute नहीं किए गए।

- Voice session lock-order audit में consent-revocation branch का lock inversion ठीक किया: अब `clientLock` के भीतर `VoiceSessionManager.stop()` नहीं बुलाया जाता। इससे concurrent stop और connection setup के बीच deadlock का जोखिम हटता है; consent revoke होने पर cleanup lock से बाहर पूरा होता है। Source commit: dd2285acc86357ad87e66b51a8214c2e4b340057.

## 2026-12-06 — Android long-running background task visibility

- Claimed multi-agent background task अब provider execution शुरू करने से पहले WorkManager foreground mode में जाता है; persistent low-priority notification यूजर को बताती है कि requested task चल रहा है और app खोलकर status/cancel किया जा सकता है।
- Notification में task goal, prompt, provider response या credentials नहीं दिखते। Foreground promotion fail हो तो provider call शुरू करने से पहले scheduler task fail-closed होता है और status evidence save करने की कोशिश होती है।
- Android 10+ पर `dataSync` foreground service type और Android 14+ के लिए उसकी permission manifest में जोड़ी। WorkManager `SystemForegroundService` manifest merge configured है।
- Source commits: aee9c3b405c9836392ff376d5d503736acf5e5e4, 40cfb1872170645ca202a6c98d8655e1cd47e692. Tests/build/CI execute नहीं किए गए।

- Background-task foreground notification में exact task-bound `Cancel task` action जोड़ा। Non-exported receiver केवल validated `bg_<32-hex>` scheduler ID स्वीकार करता है और उसी UUID का WorkManager job तथा scheduler record cancel करता है; notification में user prompt या task payload expose नहीं होता। Source commits: 9ea34f805ca1577e4b9ade7242ecc3bbacb7200c, 2631e752ecf83435b4cebda03e89d15b2fc85df5, 90eaf0bf82e95c75c7723ac490c49a9fa629f54c.

- Notification cancellation receiver अब `goAsync()` + dedicated worker thread से scheduler/WorkManager cancellation करता है, ताकि encrypted persistence के synchronous काम BroadcastReceiver के main thread पर न चलें और UI/receiver ANR का जोखिम कम हो। Source commit: 324d2eadb3a54512ae0f20a7e71b5538bb083bdf.

- Foreground promotion के दौरान WorkManager cancellation अब failure नहीं मानी जाती: scheduler task को `CANCELLED` दर्ज कर partial evidence सुरक्षित रखने की कोशिश होती है और `CancellationException` फिर throw होती है, जिससे WorkManager cancellation semantics बनी रहती हैं। Source commit: aa2b1b9e15d1e6a3df45c899f357e239a6c685ba.

- Work Agent में `Task Status` panel भी जोड़ा और foreground notification tap अब सीधे WorkAgentActivity खोलकर recent durable task states (last 20), attempt count और bounded error दिखाता है। Prompt/output/credentials notification पर नहीं आते। Source commits: 28157419e06065683f7009499ff3cfa154be21b1, 9ef5123c9fe8fc4028f1f9f55feb753b5148e5d2, a82d4b2cd852da776bf3d9b7ec301f69fb8179b1, 2aaa3d72fbc29b9028c7daf1ef4f469d70376546.

## 2026-12-06 — Android durable retry accounting integration

- Digital Life branch में scheduler snapshot का durable `executionAttempts` field port किया; हर claim path counter बढ़ाता है और restore पर 0..1000 bounds validate होते हैं। Encrypted MainBrainSchedulerStore इसे persist/restore/backup/rollback में round-trip करता है; पुराने records 0 से compatible रहते हैं।
- BackgroundAgentWorker अब WorkManager runAttemptCount पर निर्भर नहीं: fresh WorkRequest/process restart के बाद भी कुल तीन durable claims से आगे provider call नहीं करता और retry eligibility उसी persisted count से तय होती है।
- Work Agent Task Status में durable attempt count field अब scheduler schema के साथ उपलब्ध है।
- Source commits: e148ac20516cc8d734f5f5d4d6219c18b4f1636f, 66e1c6504d68071bd92fd862c6cfff18253efb58, a143974b32b1b9f99ab58dd1735a4ee9e674ebfe. Tests/build/CI execute नहीं किए गए।

- Durable retry accounting के लिए unit-test source भी Android core branch में port किया: 3-claim policy boundaries, restart के बाद attempt counter preservation, invalid negative/oversized counters और सभी scheduler claim paths पर increment। ये केवल test files हैं; निर्देशानुसार execute नहीं किए गए। Source commits: 426d44deccb29c73712e5b00439fa44585a41ee3, b0ce2f841861a554212f82c9819f9bcce4cb1358.

- Encrypted scheduler rollback snapshot में भी attempt count persist/restore रखा और instrumentation test source में PENDING/RUNNING task attempts का encrypted store recreation round-trip assertion जोड़ा। Source commits: c04bc7887543de2a9627788250c5d64c110a057e, 866ea190750dbd4a2ae807dee9638c7c9472bd6e. Tests execute नहीं किए गए।

## 2026-12-06 — Android voice notification session binding

- Foreground voice notification का Stop action अब exact session epoch carry करता है; पुरानी notification/action नए user-started microphone session को बंद नहीं कर सकती। Session start के बाद notification को current epoch के साथ refresh किया जाता है।
- यदि runtime checks के बाद voice session वास्तव में active न हो तो foreground notification हटाकर service stop होती है; UI पर झूठा live-microphone status नहीं रहता।
- Source commits: 1f7bd2b4eef3eb554011801aa5b7ba25c98872f2, 32fdfa7988c990145292ffd5c8015eec79923b97. Tests/build/CI execute नहीं किए गए।

- Voice service के दोनों start paths को नई epoch-aware notification builder signature से align किया। Source commit: 09bb8ecd1a95216bb14fc0517ec2bafa980b9052.

- OperatorActivity teardown पर transient `OperatorEngine` अब cancel होता है (इसका durable resume journal नहीं है), जबकि Main Brain के journal-led tasks को Activity बंद होने मात्र से cancel नहीं किया जाता। Engine event callback destroyed/finishing Activity की UI update नहीं करता। Source commit: 2cb1cd31f00661f8072ea147f755af8aa4bc8d3c.

- Operator के सभी Universal/Manual/Council execution paths अब एक serialized engine-attachment guard से गुजरते हैं। Activity destroy के बाद worker engine attach नहीं कर सकता; existing active engine रहते duplicate दूसरा engine start नहीं होता। Engine errors पर केवल वही engine reference clear होता है, और destroyed Activity पर late UI updates रोकी जाती हैं। Source commits: 86b26c66b5330c41ce437e8ce49431611e25c5b3, 83c69f421f4e81d4214b3b886ffa669b2305e6a2, ba048ad47c12fc327bf97932e1b002710cff6242, c8d3cf941d1a4c68d04b087cc1d79911ee0243df. Tests/build/CI execute नहीं किए गए।

- Universal Operator Stop button और terminal workflow cleanup अब उसी lifecycle lock से serialize होते हैं; Stop और नया attach एक साथ race नहीं कर सकते। Source commit: b4578066920c8c4ae570416489ae1a36f2f27d97.

- Background task notification receiver में cancellation persistence errors अब contained/logged होते हैं और `goAsync()` result हर स्थिति में finish होता है; transient storage failure से receiver thread का uncaught crash नहीं होगा। Source commit: 5b5725b4fe92e4fb4a866a4397fd69ccff877d92.

## 2026-12-06 — Android voice tool single-flight guard

- VoiceSessionManager अब एक समय में केवल एक external voice-tool handoff स्वीकार करता है, Main Brain के single-flight action journal के अनुरूप। दूसरा concurrent tool call स्पष्ट `voice_tool_busy` response पाता है; वह queue में जमा होकर बाद में अनजाने में execute नहीं होता। Session stop पर active tool job cancellation पहले की तरह लागू रहती है। Source commit: 09867a9ae8e842738806d8b48359b546d92cbc14.

- Microphone permission-loss और offline-model failure callbacks अब अपने originating session epoch के साथ ही foreground service stop करते हैं; late failure callback नया user-started voice session बंद नहीं कर सकता। Source commit: 6a7b49a168de093bd1db95916117d9d2a7701fbe.

- Universal Operator Stop अब active engine reference तुरंत clear नहीं करता; current UI action को safe boundary तक रुकने देता है और उसी समय दूसरा engine attach नहीं होने देता। Main Brain terminal/failure result पर ही slot release होता है। इससे in-flight UI action के दौरान दो engines का एक ही app को साथ operate करना रुकता है। Source commit: 14b13390f48fd417f70aecbae771704da7b21b3f.

- Council Operator execution method को lifecycle guard के अनुरूप साफ़ संरचना में रखा; attach reject होने पर कोई planner action नहीं चलता और exception पर केवल उसी engine का reference release होता है। Source commit: 56dcbc53406d851a0db617da63459643fafc1023.

## 2026-12-06 — Android Operator Stop reaches Main Brain

- Universal/Manual/Council Operator के active MainBrain reference को उसी lifecycle lock से जोड़ा। Stop अब `MainBrain.requestCancellation()` और `OperatorEngine.cancel()` दोनों करता है; scheduler/journal cancellation durable रूप से दर्ज होती है, न कि केवल UI engine flag बदलता है।
- Stop और MainBrain attach के बीच की race भी बंद की: यदि engine attach के बाद brain attach होने से पहले Stop हो गया हो तो attach callback उसी समय MainBrain cancellation mark करता है।
- Activity teardown interactive UI workflow को cooperative cancel करता है; अलग WorkManager durable background tasks स्वतंत्र रहते हैं। Source commits: f3c1553e5c343e09fb93c74827fb07f0a4c39797, b7ccab64504ad59eff60381a72cdf87f7e16874c, d0014ad4b233427723902a6f6db30c19382cbac4.

- Scheduler audit में adapter-specific `claimReadyMatching()` path का counter increment भी जोड़ा; अब `claimReady`, `claimSpecific` और `claimReadyMatching` तीनों हर वास्तविक claim पर durable attempt count बढ़ाते हैं। Existing regression test इसी adapter path को assert करता है। Source commit: 16128646d2e0384989122f5aace4aa08cd22378c. Tests execute नहीं किए गए।

## 2026-12-06 — Android OCR safety port

- Digital Life Android branch में OCR screenshot processing को 12 MP bitmap cap, recycled/invalid bitmap rejection, 100-line/120-char output bounds, Locale.ROOT deduplication और हर success/failure path पर ML Kit recognizer cleanup के साथ align किया। OCR text on-device redacted रहता है; यह change OCR-only coordinates को executable click targets नहीं बनाता।
- Regression test source for bitmap limits, line count and sensitive digit redaction port किया; execute नहीं किया। Source commits: 2b9ffff26eb49faaaf58fde6d4a7e3a952efd6a5, 90bfa579efbd2d2b58d26daaafa37305c727e28a.

- Android Operator में read-only `OCR से स्क्रीन पढ़ें` action जोड़ा। यह Accessibility screenshot API + local ML Kit Hindi/English OCR इस्तेमाल करता है, sensitive labels/adjacent values और private digit strings redacted रखता है, output केवल UI पर bounded रूप में दिखाता है; OCR coordinates को click/type action में नहीं बदलता और text upload/persist नहीं करता। Source commit: 2d7b7006718dbb17bfd1adbf12ecd576451b2cec.

- OCR fallback request पर 15-second timeout जोड़ा ताकि blocked/slow screenshot provider Operator worker thread को अनिश्चित समय तक न रोके। Source commit: 365d2b99b3b1fbfa567dcdd799c867a59c30b627.

- `read screen` / `स्क्रीन पढ़ो` जैसे स्पष्ट Hindi/English voice/text commands अब सीधे local read-only OCR चलाते हैं; command को cloud planner या action executor तक नहीं भेजा जाता। Source commit: 35495958e850b3edf306043eb92ead83ca888a5d.

- Android Permission Dashboard को Digital Life branch में भी जोड़ा; runtime permissions, Accessibility, overlay, system-write, DND, battery optimization और नए background-task notification permission/channel status एक जगह दिखते हैं। App permissions तथा Accessibility settings के OS-owned shortcuts उपलब्ध हैं। Source commit: e6d77e860e1340a78c43f2d2e9495beb5909bb26.

## 2026-12-06 — Android learned workflow stop-before-start race fix

- OperatorActivity destroy के ठीक बाद worker callback से runner attach होने पर `stop()` call हो सकती थी, लेकिन `AdaptiveWorkflowRunner.run()` का पुराना startup `stopped=false` करके उस stop को मिटा देता था। इससे Activity बंद होने के बाद भी workflow आगे बढ़ सकता था।
- Single-use `WorkflowRunGate` जोड़ा: pre-start stop कायम रहता है, runner दोबारा शुरू नहीं हो सकता और start के बाद stop अगली सुरक्षित execution boundary पर दिखता है। Runner अब startup में stop flag reset नहीं करता।
- `runLearned` event callback पर destroyed/finishing Activity UI update guard भी जोड़ा।
- Source commits: 5cf6a983fba2d5ab183e2b7df30fcc782016f2be, cdce0dbfa3c00a0c63b91d9fe80921a644d62be5, 0c56cf1e98167fd272a41d3e1cae990ddca10076, a1b68514f6758893d23b43e1587441f02aa20f1c. Tests source added but not executed.

- WorkflowRunGate और उसके तीन boundary tests (stop-before-start, single-use start, start के बाद cooperative stop) Android implementation branch में जोड़े गए; इनका execution coding phase के निर्देशानुसार नहीं किया गया।

- Main Brain के terminal/failed/no-ready callbacks अब केवल उसी exact brain instance को clear करते हैं जो active है। पुराने workflow का देर से आया callback नया Operator engine/brain reference नहीं मिटा सकता। Source commit: b1c1bd62e2f1afe41ebec4ee3fa13b4b4cc76046.

- MainBrain के दोनों learned-workflow entry paths में runner-attach callback अब `try/finally` के भीतर है; Activity teardown या callback exception होने पर भी `onRunnerFinished` cleanup चलेगा। Source commit: c70c61a3e566087238d2745e53f598f35b7012dc.

- OperatorActivity अब पहले से attached learned runner रहते दूसरे runner को attach नहीं करता; दूसरे runner को pre-start stop मिलता है। इससे अलग-अलग MainBrain caller instances भी एक ही foreground app UI पर parallel learned workflows नहीं चला सकते। Source commit: 148e83b7ebb948b60d7cb258d851f3b5bffd0182.

- Process recovery अब retry budget समाप्त हो चुके background council task को WorkManager में दोबारा enqueue नहीं करता। यदि exhausted task अभी PENDING हो तो fail-closed terminal state में रखता है; FAILED evidence review के लिए सुरक्षित रहती है। इससे process restart पर बेकार चौथा worker claim नहीं बनता। Source commits: e6c097c311eb0de5b510087b5b9237d8ecd4b70a, aee98560e4c6ce30e511f6db51d59f6ebdd852a8, b887071e1c99d8c7856f30cfe455c704f432cc09. Tests execute नहीं किए गए।

## 2026-12-06 — Android voice reconnect/session identity hardening

- Stable user-started `sessionEpoch` और per-WebSocket `connectionEpoch` अलग किए। Reconnect अब notification Stop token को stale नहीं करता; पुराने socket callbacks फिर भी connection generation से reject होते हैं।
- Reconnect और instruction-refresh jobs अब उसी user session के epoch को capture करके verify करते हैं; पुराने session का delayed reconnect नए microphone session को प्रभावित नहीं कर सकता।
- Network reconnect के समय चल रहे durable voice tool jobs को cancel नहीं किया जाता; उनका external result journal में पूरा होता है, जबकि पुराने socket पर response भेजना connection-epoch guard से रोका जाता है। Explicit user Stop पर tool jobs अब भी cancel-request होते हैं।
- Online AI consent reconnect के बीच revoke होने पर voice session के साथ foreground notification/service भी बंद होती है।
- Source commits: 3c70c8225fd68ff00023c68104cad2d60727e796, 8ce33b7bf76197f5e0bd42ef49f79694ff4e6ad2, 133ae3117213b0c99bc69f23c67c19ee75f9e5bc, 22ccaaeca9ed88c920b26ab3ce8402e384e72c75. Tests/build/CI execute नहीं किए गए।

- Voice session/socket generation separation के लिए pure `VoiceSessionEpochPolicy` और unit tests जोड़े: stable session Stop token valid रहता है, लेकिन old socket callbacks और पुराने user session के delayed reconnects reject होते हैं। Source commits: 1dfa03885cd657605071d32832a4794ce4e90526, e99962bcf0a5bd9a88b73168c12d23746a7a6b22, f47c380445ee7719623c4c2196371683aba5d171. Tests execute नहीं किए गए।

- Foreground service के Stop action के लिए epoch equality को microphone-active state से अलग किया; session पहले ही inactive हो चुका हो तब भी matching Stop token notification/service dismiss कर सकता है, लेकिन पुराने epoch का token नए session को नहीं रोक सकता। Source commits: f4c60158112b539d04945cadf0168d7c9b70b9e9, 482641ceb8ef00c43ad34b4e43e400a0b325be01, 40f63346a58b12162ece2abaae675b3a44d968a9, 116591b1d577d311a9b985743d6ad45eb78591c0. Tests execute नहीं किए गए।

- Android SAF File Manager में multi-file permanent Delete confirmation के बाद deletion phase को अब irreversible boundary माना जाता है: Activity teardown या Stop बीच में batch interrupt नहीं करेगा; प्रत्येक selected URI का outcome collect होगा। Activity destroy होने के बाद UI callback guarded है, इसलिए stale TextView update नहीं होगी। Source commits: 01ac2e2ac750be4482db9b98d193a6271033497c, cdf1ae3a55b14ba28287b662d7ad80ff157acab7.

- Work Agent के Task Status dialog में अब हर saved task को चुनकर detail देख सकते हैं और किसी भी active PENDING/RUNNING background task को individually cancel कर सकते हैं; cancel action केवल valid `bg_` scheduler ID पर चलता है और completed/failed tasks के लिए cancel विकल्प नहीं दिखता। Source commit: f4fa7fe35b5342423bd94b6fb3c56368f888580d.

- Task details dialog के status/error/ID text में escaped literal `\\n` की जगह वास्तविक readable line breaks ठीक किए। Source commit: fdca6862005de957797293ac01a67d4eabf80655.

- App Training Lab अब Activity recreation/process recreation के saved-state restore पर reviewed pending steps, remaining Hindi/English voice drafts, current draft index और form selections वापस लाता है। Restore के समय action types, labels, variable-key lengths और scroll/swipe directions validate होते हैं; कोई workflow execute/auto-save नहीं होता। Source commits: 749c44b6a05558c248c70f2d8dfb0e8c9e5c6a1a, 857b38aad77f7ab0dd406cf0c9daf78246d617d9.

- Signed Android release download अब MainActivity teardown पर interrupt होता है और destroyed Activity के TextView/Toast callbacks guard किए गए हैं। नया download शुरू होने पर पिछला worker cancel request पाता है; stale worker नए worker reference को clear नहीं कर सकता। Source commit: 70e70250ecf2b4f261f639941e2e9d361371623f.

- Portable Memory Backup Activity के encrypt/import/save/restore workers अब destroyed Activity पर stale UI callbacks नहीं करते। Passphrase char arrays हर worker path में finally से wipe होते हैं; archive bytes save worker के complete होने तक सुरक्षित रहते हैं और फिर wipe होते हैं; import buffer exception/cancel पर भी wipe होता है। Source commit: 5aba2e756149311c94d061c740e358b5b0cc5a89.

- Learned Workflow Stop का initial-checkpoint race ठीक किया: यदि runner preflight और पहले encrypted checkpoint के बीच है तो UI अब झूठा FAILED नहीं दिखाएगा; OBSERVING status देगा, और runner किसी UI action से पहले PAUSED checkpoint लिखेगा। वास्तविक encrypted checkpoint read failure अब भी FAILED ही रहता है। Source commit: 3437ce55a8a9942b154530907931bcc3f276d138.

- Learned Workflow runner में Stop को preflight/first-checkpoint और final-cleanup phase से अलग किया। Stop के समय checkpoint न मिले तो preparation/completion के दौरान false FAILED नहीं दिखता। साथ ही सभी steps verify होने के बाद encrypted checkpoint clear सफल हुए बिना workflow COMPLETED नहीं दिखेगा; Resume-at-end भी cleanup success माँगता है। Source commits: 3b29b53c8267adccd465886fe84d9357545dbf23, c080ce0c3f61d3965fab9b968ad862e02d7066f9.

- Offline voice startup का Stop race ठीक किया: model verification के बाद final session-epoch check, session publication और microphone start अब `stop()/start()` के साथ synchronized हैं। Stop के बाद पुराना coroutine नया microphone session शुरू नहीं कर सकता; stale session release होती है और startup failure पर केवल उसी current session की cleanup होती है। Source commit: 882062d5917410a99264cbf81e6e5558e43504c6.


### PR #393 — Hindi offline long-press voice command (2026-12-06)
- OfflineUniversalCommandParser अब Hindi/Hinglish शैली के स्पष्ट long-press निर्देश पहचानता है, जैसे “More options पर देर तक दबाओ जब तक Context menu”। Target और अपेक्षित postcondition दोनों bounded रहते हैं; action पर मौजूदा confirmation, live unique-target और sensitive-screen guards लागू रहते हैं।
- Regression test source जोड़ा गया; tests/build/CI/device validation नहीं चलाए गए। Source commit: fe3f6b702fccda0f7072022b91cdb47c9b86ea15; test commit: 8baea8e305308d97a5ec277b3a295a6fa8f9d6cb.
- Hindi long-press parser में “दबाकर रखें/दबाकर रखो/दबाकर रखिए” जैसे सामान्य बोलचाल के रूप भी जोड़े; regression test source विस्तारित। Source commit: 8878178562bd12bea9f18ce082eb2c62c65c1a23; test commit: 9bc4938b93fa82c696ff94b16552d46f955f627e. Tests अभी नहीं चलाए गए।


### PR #394 — Background task recovery reconciliation hardening (2026-12-06)
- Windows/Digital Life DurableTaskJournal अब restart के बाद paused task को सीधे resume नहीं करने देता, यदि किसी external action या checkpoint का outcome uncertain है।
- Operator fresh observation/evidence का SHA-256 reference देकर uncertain action को completed/failed reconcile कर सकता है; original action payload hash अलग सुरक्षित रहता है। Raw screenshots/content journal में नहीं रखे जाते।
- Existing SQLite databases के लिए evidence_sha256 column का additive migration जोड़ा गया।
- Regression tests source जोड़ा/विस्तारित; tests/build/CI/device validation नहीं चलाए गए।
- Source: 8b1fde6d3d5caaad98120d4f569d50547b248c6f; schema/hash preservation: 8b90a98834e82d957b230635c6a8dcc3b67ef0dc; tests: 2494a5baec5ad1c6f75356b889a898184ded5e33, 487289befb036767191608f3745f4511d7e3610a.

- Recovery journal में verified checkpoint के लिए fresh evidence SHA-256 अनिवार्य किया; checkpoint reconciliation केवल active/paused/uncertain task पर स्वीकार; uncertain action reconciliation केवल paused task पर। Regression test source: 36b330fae91797a93086e17101f63aedab7395ea; source: 98fc4cae6d23ca2a3f7b29fd4dab236293fbe49f. Tests अभी नहीं चलाए गए।

- Windows PC action journal अब startup पर सभी interrupted running actions को uncertain करता है; restart के बाद पुराना finish callback स्वीकार नहीं होता। Fresh observation के SHA-256 प्रमाण से ही completed/failed outcome reconcile हो सकता है; replay रोकने वाला action ID ledger बना रहता है। Source: bb130351814e67ae63cd7fa62d5c8b84ffcdf9ca; tests: 4f523e79a2b869fc5ad9ab454947e532ffa09977. Tests नहीं चलाए गए।

- Windows PC journal के पुराने SQLite schema से नए evidence column तक migration और पहले से running पुराने actions को uncertain करने का regression test source जोड़ा। Test commit: 26b4abfbb8c5e7fa59407ab23d394e94884f0d86. Validation अभी नहीं चलाई।

- Android OperatorActivity में Council, manual, Universal, single-step और learned-recovery के foreground OperatorEngine अब Activity lifecycle से register होते हैं; एक समय में दूसरा live operator task शुरू नहीं होगा और Activity बंद होने पर सक्रिय engine cancel होगा। Source commit: 5e8972e4388c2267cacc65bb09614061b3b03f67. Build/tests नहीं चलाए गए।

- OperatorActivity के asynchronous UI callbacks अब Activity finishing/destroyed होने पर discard होते हैं; interrupted-workflow review का temporary engine dialog dismiss/empty/error पर release होता है। Recovery result branches भी engine ownership सुरक्षित रखती हैं। Source commits: 4202a16534e425283fb5cbd30a7b811beb3ffc27, 9fe6d183f3edfcbe34a161709b4cd148e1714bf8, 23798102e85b316b4a16e3e19fd23de55f7b9305. Tests/build नहीं चलाए गए।

- Manual single-step Main Brain enqueue/execute failure पर भी registered OperatorEngine release होता है; Activity को blocked state में नहीं छोड़ता। Source: dde383a8db6a40cce4be7948f6b8e60cc4bf2060. Tests/build अभी नहीं चलाए।

- Council और manual planned workflows के setup/start exceptions अब engine को release करते हैं और UI पर bounded failure दिखाते हैं; Activity अनजाने में busy नहीं रहती। Source: d6c9e3ac3e3ba2707462371d31e085bdc77e9b4a. Tests/build नहीं चलाए।

- Main Brain के NoReadyWorkflow/Failed terminal outcomes पर active OperatorEngine भी clear होता है, जिससे failure के बाद अगला task block नहीं रहता। Source: e34136bb36e1aefef822eb1f89464ccd7b198b72. Tests/build नहीं चलाए।

- Windows startup health अब interrupted PC actions की संख्या और manual-review warning दिखाता है; journal integrity सही रहने पर नए unrelated tasks blocked नहीं होते और पुराने actions replay नहीं होते। Source: ee40e345c55ed28f4437b630538075e47e6739ac; test: 8c01a588a2c28651f4d801badae0ce0a03fad406. Validation नहीं चलाई।

- Interrupted workflow resume में exception आने पर recovery engine release और safe failure status दिखता है; Activity को stuck/busy नहीं छोड़ता। Source: 5ac7a93a42255c78bd15167bea17a579b1cc9911. Validation pending.

### Windows pointer controls continuation (2026-12-06)
- PC companion में bounded `double_click` और `right_click` action kinds जोड़े गए। दोनों केवल Windows पर स्वीकार होते हैं, normalized screen coordinates `0.0..1.0` अनिवार्य हैं, और active-window sensitive-screen guard के भीतर execute होते हैं।
- Android PC command parser अब English/Hindi commands (`double click at 50,40`, `राइट क्लिक 25 75`) को normalized coordinates में बदलता है; 0–100 प्रतिशत से बाहर coordinates reject होते हैं।
- Regression test source जोड़ा गया; user के निर्देश के अनुसार tests run नहीं किए।
- Commits: `fbecf3466c01e9eb44e22f7df171d76b716b2a8b` (Windows executor), `fabb168579562776f4cdf74c6d7fb3bf9b4f2b85` + `904c1706bd8aae9282be1db09363255cee5ff301` (Windows tests), `e37c3d18df4061d8d6a6eb4a1ba329314f5ea5bd` (Android command mapping), `5072ae8e240280f746bde821ef35298e38f2306c` (Android parser tests).
- यह Windows pointer-control coverage को बढ़ाता है; UIA semantic target आधारित double/right-click, drag-and-drop, full live screen verification और physical Windows validation अभी pending हैं।

- Follow-up: Windows companion में OCR के unique exact visible text target पर `ocr_double_click` और `ocr_right_click` जोड़े; दोनों OCR opt-in, sensitive-window block, local PC confirmation और unique OCR line verification मांगते हैं। Android PC command parser में English/Hindi text-targeted commands जोड़े और regression test source लिखा। Commits: `e3935607c70490a4d3ea7bcc40780d8fd28105ac`, `9683b0848ada676b45b443d6316723869d28299f`, `d4f7c586c34f46a0e0506213f3d0536b7f5e98bb`, `158ee21bf6b4aa570d8476985c400ea0d4c1b5bd`. Tests अभी run नहीं किए।

- Integration wiring: नए OCR gesture actions को Android Device Center allowlist और `ActionExecutor` PC relay में भी जोड़ा, ताकि voice parser से companion तक action silently drop न हो। Commits: `ee1f7d00be18a4d71ba90c0398ce227252e37694` और `c6d2aaae3a5841e9c427f2ff3065538a09bdea8f`. Tests अभी run नहीं किए।

- Coordinate gesture relay completion: Android Device Center allowlist और `ActionExecutor` में `double_click`/`right_click` के bounded normalized coordinates validate करके forward किए जाते हैं। Commits: `d934237fce654b42c41ea143bc632ad0b8d035aa` और `96942ed3a59670c542c1ce82bda8b3db01f52aeb`. Tests अभी run नहीं किए।

- Local approval UX: PC companion के pointer-action confirmation में double/right-click की exact normalized screen position भी स्पष्ट दिखाई जाती है; उसके regression test source जोड़ा। Commits: `79b97985264c3aeeb8be9df4c6ca53356a02ffb3` और `f0d104f13257d355d0aac3790f613215bac7ffb7`. Tests run नहीं किए।

- Long PC workflows: bounded Windows voice workflow parser की सीमा 8 से बढ़ाकर 32 individually journaled steps की; existing per-step authenticated result wait, pause/cancel और uncertain-result पर आगे के steps रोकने का व्यवहार बरकरार। Hindi/English coordinate drag voice commands को swipe/drag executor तक route किया और regression tests लिखे। Commits: `2c51c7de730ea6bf025e71eda9dbb2369896940a`, `ee2c35a2fb153e4955fe15842c66f83ecf9fad20`, `a91ddc8cca17cbf473ee083e750d968f6810a028`, `04757a4be08a9107eec7149d178bb9fa90cb75f6`, `a7afa99e43518ad680db840795bf7fda737c469e`. Tests अभी run नहीं किए।

- Semantic drag-and-drop: Windows OCR एक ही fresh active-window capture में source और destination दोनों की unique visible text line resolve करता है; missing/ambiguous/sensitive window block, PC पर explicit local confirmation, फिर drag। Hindi/English voice parser, Android PC dispatch allowlist/relay और validation regression tests source जोड़े। Commits: `f0c723a4ccaef58e6a47d6e0f0f3aa9471bd5b90`, `b2646ba0e19c7926aeca198140364e9d4c7beed9`, `f5b15ec3d1011b052b92f8bf39d0073691ca6369`, `2ee9042037b8c86c537f7899d0439fca10a843a5`, `a667149e5e32dd763ac57cd07a2427030644d9f2`, `34efca1aa8928ef2ddc46be2d0164f9d0adb6500`, `abe41641770ee0cc39c084253fbd8991c0ed6cee`. Tests अभी run नहीं किए।

- Android App Training Lab voice sequences: reviewable Hindi/English multi-step voice drafts की सीमा 8 से बढ़ाकर 32 की; total input 4,000 chars तक bounded। हर step पहले की तरह अलग draft रहता है—auto execute या auto-save नहीं। 32 accepted / 33 rejected regression test source जोड़ा। Commits: `11abf23e85a5df827028dfbfec8cec41c9ad9c2f`, `48df28cea9a0560a55ecda3f58596ddbf1b0e1e5`. Tests run नहीं किए।

- OCR drag validation review: allow_ocr opt-in को `ocr_drag` पर भी अनिवार्य किया और source/target label validation को अलग branch में ठीक किया; regression source में opt-in disabled/enabled दोनों cases हैं। Commit: `5ca7f6802fbd9485eb60b41b7542102b6f3726a0`. Tests run नहीं किए।

- Sensitive OCR labels hardening: direct companion API पर भी credential-like labels (password/OTP/PIN आदि) से OCR click/double/right-click और drag reject होते हैं; केवल Android parser पर निर्भर नहीं। Regression test source बढ़ाया। Commits: `56d1396a2315f818bc3ba59847a291b148c033e3`, `3263edcda31563fc964166451d039f98ab4bc24c`. Tests run नहीं किए।

- PC Device Center command hint में नए double-click और semantic drag-and-drop examples जोड़े, ताकि उपयोगकर्ता supported Hindi/English workflow controls खोज सके। Commit: `5a2ad8db7e1371c62d11d54e937a2b965c832634`.


### Self-repair verification hardening (2026-12-06)
- Windows Digital Life HealthSupervisor अब किसी registered repair handler के return message को सफलता नहीं मानता। हर approved repair के बाद वही diagnostic दोबारा चलता है; केवल fresh healthy result पर repaired=true होता है। Recheck false या exception होने पर failure report होती है। Regression tests जोड़े गए। Source commit: `0cd323288e9af9fe1153af2e7ebfb6a0a852e061`; tests commit: `c440763f2202ba7893b05d116e8febd19cf11039`; architecture note: `5459a484b70891f84f89fefa12c79f947172c1dd`. User instruction के अनुसार अभी tests/build/CI नहीं चलाए गए।

- Windows HealthSupervisor diagnostics में password/API key/token/authorization/Bearer जैसे सामान्य credential fragments redact किए जाते हैं और detail bounded रहती है; repair/recheck errors भी उसी sanitizer से गुजरते हैं। Regression test source जोड़ा। Commits: `7c0c4c73cb546421e439f856bbae7d4210eb89fe`, regex correction `4e034133daedb04b45b7500a7bc43aa5d5feda00`, test `0d5c08a6bc8692345214d543cd343997aaa9b781`. Tests run नहीं किए।

- Windows signed-release verifier अब manifest के `min_schema` को strict positive integer (1–1,000,000) के रूप में validate करता है; Python bool को integer मानकर स्वीकार नहीं किया जाता। Invalid values के signed-manifest regression tests जोड़े। Commits: `9f592ffbfd299edadf438d38ee8b31be493db533`, `fdecb99140569fae106c1f0f461fdb67c19a64c4`. Tests run नहीं किए।

- Windows VerifiedReleaseActivator के पहले से मौजूद lock path को अब वास्तविक cross-process file lock बनाया: Windows पर `msvcrt`, POSIX पर `flock`; activate/rollback/status state access serialize होते हैं और lock symlink reject होती है। एक ही immutable release slot पर concurrent activation regression test source जोड़ा। Commits: `df37d9b6de937e32826971324eba730f96cd2e99`, Windows lock-byte correction `206b632aa1f7003903c071b5932376c4bb71e6d0`, test `fc858d70494963545fd645cca8f0ffe6c953c76c`. Tests run नहीं किए।

- Android Universal Operator के model-planned visible workflows की सीमा 16 से 32 steps की; existing per-step UI evidence, runtime target re-resolution, whole-plan validation और high-impact action approval gates बरकरार। 32 accepted / 33 rejected regression test source जोड़ा। Commits: `9d7085e1fddce6f86cb9f07410e2a47baaf87e83`, `302a844f56ceb6107833099273abdfae7bdb60db`. Tests/build नहीं चलाए।

- PortableMemoryArchive encryption अब archive assemble करते समय intermediate encrypted payload को हर exit path पर wipe करती है; archive को fixed-size output array में बनाती है और plaintext JSON, derived key, salt, IV व ciphertext intermediates finally में clear करती है। इससे पहले केवल successful assembly पर ciphertext wipe होने की स्थिति हटाई। Source commit: `a7ed59bda62d07013ac440b8fa3dceac6afcf29d`. Tests अभी नहीं चलाए।

- Windows release activation lock अब `os.open(..., O_NOFOLLOW)` (जहाँ उपलब्ध) और `fstat` regular-file validation के साथ खुलती है; symlink/अन्य file target reject होते हैं, ताकि check-then-open symlink race घटे। POSIX symlink regression test source जोड़ा। Commits: `d0c9a51ecfc076779fb6bc39a32c80fae4499ba7`, `0edffc039f4bfff4bbae1df69e59ed9f0d4c168c`. Tests run नहीं किए।

- Windows VerifiedReleaseActivator अब APK/release digest को `read_bytes()` से memory में लोड नहीं करता; 64 KiB streaming SHA-256, temporary buffer wipe और 200 MiB hard cap लागू। Activation copy तथा rollback integrity check भी इसी bounded helper का उपयोग करते हैं। Oversized sparse artifact regression test source जोड़ा। Commits: `0d4367829286da2bcefcc64ea290cc40602ca32e`, `5abeb9894bbd1978e6de0b63c86bf3f5461be84e`. Tests run नहीं किए।

- Desktop signed-release verifier और staging path भी अब उसी streaming 200 MiB bounded SHA-256 validation का उपयोग करते हैं; staging से पहले source और copy के digest check होते हैं तथा failure पर temporary staging directory हटती है। Oversized source regression test source जोड़ा। Commits: `8cde59e1da8b9b8b396c4950a9c3d64d7fa00953`, `80b552228621953c89ebdc6ce684efa4006cecd6`. Tests run नहीं किए।

- Desktop Ed25519 release verifier में public key/signature base64 input lengths और decoded 32-byte/64-byte sizes strict validate; canonical signed manifest 64 KiB से अधिक हो तो reject; malformed types/encoding को controlled DigitalLifeError में बदला। Regression tests for oversized signed manifest and malformed key/signature encoding जोड़े। Commits: `d5a60b5adbe8dcce3731ad0e37e2717d82d7ef8d`, cleanup semantics correction `e6e2147a2dc769a9cdbf2ad1e083063d1cdaf989`, `e41891f52ee66ccc54cdc337bfbc97ba8dac5a25`. Tests run नहीं किए।

- PortableMemoryArchive में PBKDF2 key derivation को भी cleanup-protected try/finally के अंदर लाया; key derivation/provider failure होने पर भी salt, IV, ciphertext और उपलब्ध derived key buffers wipe होते हैं। Kotlin cipher initialization में non-null local derived key रखा। Commits: `5b5e39717706944a6fdd0058f2ac2418429ad5a0`, `79166fc7943cddf826c213cd3293f1935164b199`. Tests run नहीं किए।

- Portable backup encryption का plaintext JSON size-check और random salt/IV generation अब भी cleanup-protected block के भीतर है; oversize input या RNG/provider failure पर भी JSON तथा जो intermediate buffers बन चुके हों वे wipe होते हैं। Commit: `7253bd3aa1f996581d12f5b3d93fe77f3c022be4`. Tests run नहीं किए।

- Android release manager और PackageInstaller handoff में Java NIO `Files.isSymbolicLink(Path)` checks लगाए (minSdk 26 compatible); पहले मौजूद `File.isSymbolicLink()` calls standard Java `File` API में उपलब्ध नहीं थे। Release manager के 9 storage/artifact/state checks बदले। Symlink APK rejection instrumented regression test source जोड़ा। Commits: `edac846adca9e6263c887305e9cf4d492788eb50`, `3070210601c1db1a8676e96736c15debe74766ca`, `d3e10214d1f1dba885935e62e371b3767f5c462b`.
- ReleaseKeyPinStore में corrupt trust-store JSON से आंशिक रूप से decode हुए public-key buffers अब failure पर wipe होते हैं; encrypted pin/revocation persistence में random-IV generation, encryption या preference commit failure पर plaintext/IV/ciphertext cleanup सुनिश्चित किया। Commits: `8d6f00d45c9059ec6069454496cba5ac43d46daa`, `d7980eb4ce20a43f54359c0f248ddfa86f56c4cd`. Tests/build नहीं चलाए।

- ReleaseKeyPinStore अब `init`, `trustedKeys()` और `releaseSigningKeys()` के दौरान decrypt हुए temporary public-key arrays को caller के लिए सुरक्षित copies बनाने/तुलना करने के बाद wipe करता है; exception path में भी cleanup। Commit: `4cdd235222e8835562126e68c538cc74970605e8`. Tests/build नहीं चलाए।

- Android ReleaseKeyPinStore अब trust-store/revocation Base64 payload decode करने से पहले encoded length bound करता है; key rotation और revocation signatures पर भी input length caps हैं। Decryption/authentication failure तथा invalid decoded lengths पर IV/ciphertext buffers wipe होते हैं। Oversized rotation/revocation payload regression test source जोड़ा। Commits: `e962d71b9d6bfd1c99dd52f0e5a36e739c43e192`, `1098bc6699f079aa47542763587311c0fb6d12ea`, `6f02edea3036ab73a72bfacf284121ef38dec28f`. Tests/build नहीं चलाए।

- Portable Memory Backup UI अब EditText passphrase को immutable `String` बनाए बिना सीधे char array में पढ़कर field clear करती है; import के लिए 4 MiB fixed upper-bound buffer उपयोग होता है और success/failure/cancel पर read buffer तथा full archive staging buffer wipe होते हैं। Commit: `af244f21ca5bfa13337aedaf4086a6fff83766f6`. Tests/build नहीं चलाए।

- Android PackageInstaller handoff में symbolic-link APK reject होने का instrumented regression test source जोड़ा; यह जाँच package metadata parse/installer session बनाने से पहले होनी चाहिए। Commit: `a2a01348458b10b8c5ef7d170224bf544a62e1bc`. Tests/build नहीं चलाए।

- AndroidSignedReleaseManager में पुराने local symlink extension को हटाकर Java NIO `Files.isSymbolicLink(Path)` calls पर standard API उपयोग सुनिश्चित किया; source review में regex migration से बचा हुआ invalid extension declaration भी हटाया। Commit: `01449e3dd1263e7dbac55ce050a2f499976728ec`. Build/test अभी नहीं चलाए।

- Emergency revocation membership check के दौरान decrypt हुए temporary pinned public-key arrays अब key-ID validation के बाद, unknown-key exception सहित, wipe होते हैं। Commit: `0d749c5705207ebfa388de0c11fdce398c00d7c8`. Tests/build नहीं चलाए।

- Android signed-release bootstrap gap बंद करने के लिए trusted build में routine release RSA public key + offline-root-signed rotation envelope के BuildConfig pins जोड़े। Fresh install पर ReleaseKeyPinStore root signature verify करके immutable release key pin करता है; existing key ID पर अलग bytes, partial config या revoked key fail closed। GitHub Actions अब DER RSA key types, private/public pair match और root-signed rotation payload verify करता है। Provisioning guide अपडेट। Commits: `08ced4c1851f8c1983128a0b559e82149e387115`, `5f961dd3baa5ba3148306dae0475481e05f4c9e4`, `9cdffad442432ef3aed086b6ac96dd6c44547b58`, `7bfc78ec7081ffcc6b3e561feddd9580903ac18c`, `bc2fbd73d5e044edbd0649bc4772a3e85f43db5e`, `db479db6a9b10858727c08d396c3a79482365ffa`. Tests/build/CI नहीं चलाए।

- Release provisioning guide में offline root private key से exact newline-canonical rotation payload की RSA/SHA-256 signature बनाने के commands जोड़े; private key केवल offline workstation पर रहती है, GitHub Environment में public key और signature ही जाते हैं। Commit: `e624a58c776faee7774d5414b346f2008f685066`.

- Signed-release CI में root public key को inline shell interpolation के बजाय validated environment variable से pass किया, ताकि protected config value shell source में embed न हो। Commit: `e82b5e1460abda861bdf21c80d34d65b83ad57ed`.

- Release-key bootstrap में decrypted existing pins पढ़ते समय failure आने पर decoded provisioned public-key buffer भी finally में wipe होता है। Commit: `6ba95d9a9f01ad5d96cc8ed73bc8071ff0eaf548`.

- Official Library Center download worker में 64 KiB streaming buffer अब हर success/failure/cancel path पर wipe होता है; cumulative size check overflow-safe subtraction से पहले होता है; Activity destroy/finish के बाद stale UI Toast callbacks suppress होते हैं। URL host spoofing, Unicode lookalike, non-standard port, path-like filename, control character और filename-length boundary के regression test source जोड़े। Commits: `8901711a0c74be622ec77a0b3b856c16f374f322`, `26c78a4f2556d9e8d2ea66953a79b8f4f766f56d`. Tests/build नहीं चलाए।

- Windows browser page reader अब URL length 4096 chars तक सीमित करता है, control characters और malformed authority/port reject करता है तथा केवल HTTPS default/443 port स्वीकार करता है। Standard port, alternate port, malformed port, control-char और oversized URL regression test source जोड़े। Commits: `9ad1bf1c0b843e5d9dc8286d80364f76fec70b17`, `f63b5407e51fa65574cf082f2547672897e10a13`, `5d37e4788740e2b0c66588e4b98263f05e8a8040`. Tests/build नहीं चलाए।

- Message approval के stable idempotency hash में transient UTF-8 request bytes और SHA-256 digest arrays अब finally में wipe होते हैं; hex encoding के लिए locale/formatting आधारित allocation हटाई। Commit: `2c34636060a8351eda71675df273f42121877b78`. Existing stable-ID regression tests मौजूद; कोई test/build नहीं चलाया।

- MainActivity के System Health section में user-triggered refresh control जोड़ा; encrypted storage/scheduler/WorkManager/accessibility की नई snapshot background thread में चलती है और UI Activity बंद होने पर update नहीं होती। AndroidHealthSupervisor.run को synchronized किया ताकि startup और manual probes एक-दूसरे के साथ overlap न करें। Commits: `cdbe8ef1e204521f8246731ea948f548a1e9a215`, `072933b747a366645ab23fd7c5800d1a8df058f3`, `56e66fb909a7f70b665e25f9cefce98e1936a933`. Tests/build नहीं चलाए।

- PortableMemoryArchive.encrypt में ciphertext nullable cleanup reference अलग रखते हुए encryption output के लिए non-null local `encryptedBytes` इस्तेमाल किया; इससे Kotlin nullable smart-cast ambiguity हटती है और finally में वही buffer wipe होता है। Commit: `dbf2add3e4d6166afaf4d1d1a363bf532c24ca27`. Build/test नहीं चलाए।

- Android signed update UI में previous verified release चुनने का explicit approval dialog जोड़ा। यह केवल verified previous slot को active बनाता है; वास्तविक APK downgrade/update के लिए अलग `INSTALL VERIFIED UPDATE` और Android PackageInstaller confirmation अनिवार्य रखी। Commit: `a368d1080543ef16611f30bde652406cc6565975`. Tests/build नहीं चलाए।

- Android PackageInstaller APK handoff में streaming SHA-256 output bytes अब hex digest बनने के बाद finally में wipe होते हैं; certificate fingerprint helper भी digest buffer साफ़ करता है और locale-dependent formatter allocation हटाता है। Commit: `a6b3a329316cb2c336b7722c03e3d3f1966a17c0`. Tests/build नहीं चलाए।

- Release trust में embedded root और rotated/bootstrap release keys के लिए RSA public key modulus कम-से-कम 2048-bit अनिवार्य किया; Android trust store और signed-release GitHub Actions दोनों अब weak RSA key reject करते हैं। Workflow bit-length extraction regex भी सुधारा। Commits: `f1ffc05ea445445bb6e3cd27c52d95410e0f0c48`, `d1b22ffbb0bf972facf733f99ba8628eec0ed42a`, `8c149a9655b4ec83114d142337b93dec8063c12f`. Tests/build/CI नहीं चलाए।

- Portable encrypted memory backup को SAF destination पर save करते समय write/flush/close failure होने पर अधूरी document file delete करने का best-effort cleanup जोड़ा; ताकि truncated archive को सफल backup न समझा जाए। Commit: `fcf4b994b0e3aa91cb6685877b32e8cf6427988b`. Tests/build नहीं चलाए।

- ReleaseKeyPinStore के instrumented regression test source में 1024-bit RSA root और 1024-bit rotated release key reject होने का case जोड़ा। Commit: `a46a174cf65060df65a1e8331108963f0aa318e0`. Test/build नहीं चलाए।

- CI परीक्षण के बाद Android compile के चार source errors ठीक किए: `PortableMemoryArchive.encrypt` का return, APK signer lineage return, unsupported tethering Settings constant, और Operator tools row में अतिरिक्त argument। Python release-trust regression tests में missing `ReleaseTrustStore` import जोड़ा। साथ में integration `git diff --check` के दो whitespace findings साफ़ किए। Commits: `05e26440431c3cd3243a80b6a56f45f50d906515`, `08b5c2a9e011c09d003e855ce1feec23b25a7495`, `f92ee6e6c6dca34776837e92b7c140a035d712ff`, `c033619e7baadd97fe69828d75a2755d8e1c7b2b`, `937423e500a150a86ef4583f169a22ba09eb6f61`, `4fad2ab1465d46c8d7cf8642c629d24c5919fbf3`, `50f71bd1f83f167c176c0ec474b6a141b3ca364d`. इन fixes के बाद CI पुनः चलना बाकी है।

- Windows desktop companion CI में browser exact-click branch का indentation error ठीक किया; pointer gesture validation अब string/boolean coordinates स्वीकार नहीं करती; Windows-only active-window unit test platform patch को module-scoped किया; temporary SQLite test databases अब connection close करते हैं; sensitive-path rejection message test expectation के case से मेल खाता है। Commits: `a1432dbbd2c17a0a4b494c34e260869cf379329a`, `418a808e6be1dd784a2712bf08f186933761c4fa`, `958c77548d282fb8facab417c742a5e2a3e26648`, `9271142ef617baa7ca93475378d85e8f5d38c4f7`. इन नए commits का CI परिणाम अभी प्रतीक्षित है।

- Windows test rerun में बची active-window assertion को production code में अलग pure `_validated_window_rect` geometry policy बनाकर ठीक किया; Win32 monitor/cloaking checks अब उसके बाद अलग चलते हैं। Test portable geometry helper को सीधे validate करता है। SQLite test connection cleanup और privacy error case भी align किए। Commits: `19618e51d3f8860fa1a7bc0bfd3b6e46e4edeb21`, `af266e45006e6932ca0dd7c78ce388baa733343e`, `99316e82bbe1436fe06177f862d609870f66cae3`, `38bc618319694831bfd473704f600d1e64d4e906`. CI पुनः चल रहा है।

- Test status (PR #394 head `50f71bd1f83f167c176c0ec474b6a141b3ca364d`): Digital Life Core Tests PASS; Android release security audit PASS; Android CI unit tests + debug APK build PASS; Windows PC companion tests/EXE packaging PASS; Windows desktop companion tests/package PASS; both All Branches Test Matrix workflows PASS. Integration verification has passed backend tests, voice-engine syntax, Firebase security rules, Windows companion policy tests and Android debug build; optimized arm64 release APK packaging and emulator/instrumentation phase were still running at last check. PR #393 latest corrective commit tests were still running; previous run had one remaining active-window geometry test failure, now corrected with portable `_validated_window_rect` helper. No merge or deploy performed.

- PR #393 Windows companion में duplicate `test_active_window_capture_fails_closed` definition भी मिला; दूसरी copy पुराने platform-dependent assertion का उपयोग कर रही थी। उसे भी pure `_validated_window_rect` validator पर बदला। Commit: `726810e34f213cfc9b34c53ea3a36855b6a3df9a`. नया CI परिणाम प्रतीक्षित।
- नवीन PR #393 test round में मिले Android compile errors ठीक किए: ActionExecutor में runLearnedWorkflow का onEvent named callback स्पष्ट किया और UniversalCommandAdapterRegistry की exhaustive when में LONG_CLICK तथा चारों SWIPE actions जोड़े। Commits: `0a3a0c9a552ab9ae8695bb8709d24e00e60d8dee`, `fc69eff3f04388f7fa9be159163f00277bea853c`.
- Browser workspace regression fixes: Windows filename validation अब एकल backslash भी reject करती है; Hindi “जारी रखें” generic click से blocked है; page-inspection test में सुरक्षित select/checkbox controls सहित expected count 3 किया। Commits: `160ec168c4ed9ac9cf86c796c880892ff76ab0bb`, `ca722c78476e175ee0d36c6137b99d9268270679`.
- Desktop companion policy tests अब Windows-only action validation को Linux CI में deterministic Windows host shim के साथ चलाते हैं; अलग fail-closed test स्पष्ट रूप से Linux host patch करता है। Production Windows-only guard नहीं हटाया। Commit: `daecdb455124a388a8450623d719326b6e11eacd`.
- इन commits के बाद PR #393 workflows नए head `daecdb455124a388a8450623d719326b6e11eacd` पर फिर से शुरू हुए: Android release security audit PASS; Windows desktop companion, Android CI/build, hardware agent, branch matrix और integration verification अभी queued/in progress थे जब tracker अपडेट किया गया। अभी कोई merge/deploy नहीं किया गया。
- Android unit-test compilation में TaskPlannerOperatorBridgeTest ने `result.audit` पर गलत `outcome` property पढ़ी; dispatch outcome वास्तव में bridge के audit callback से आता है। Test को callback capture/assertion पर बदला। Commit: `7279957b766399ba3ff081bd29c1728227164e6c`. इस latest commit का CI पुनः शुरू होना प्रतीक्षित है।
- Integration rerun में पता चला कि test file में PcCompanionPolicyTests की duplicate दूसरी class declaration बची थी और वही Windows-host shim से वंचित थी; दोनों declarations अब shared WindowsHostValidationTestCase से inherit करती हैं। Commit: `491d2b56a6b60d7d4918d1331d6cf3df184a319e`. अगला CI run प्रतीक्षित।

## 2026-12-14 — Language routing and sandbox workflow source audit (coding only)

- AUTO language detection no longer treats every Devanagari message as Hindi or every Latin-script message as English. Hindi, Marathi and Sanskrit use distinct script-word markers; Latin detection distinguishes Hinglish, Marathi transliteration and English markers. Unresolved Devanagari/Latin input is explicitly marked UNKNOWN and the prompt instructs the model to ask rather than guess.
- Added regression-test source for Devanagari Marathi/Sanskrit, ambiguous Powari, Romanized Marathi, foreign Latin-language rejection, and unsupported TTS language routing. These tests have **not** been run.
- TTS routing now accepts only the currently configured Hindi and English model identifiers. Hinglish requires a bilingual Hindi-English model and is not sent to the English-only model; Marathi, Sanskrit, Powari and UNKNOWN also do not silently fall back to Hindi/English. Their text response remains available; verified matching voice models are still not installed.
- Indic tokenization now preserves Unicode combining marks (vowel signs, virama and nasalization), which were previously split away by a letters-only regex and could prevent Hindi/Marathi/Sanskrit marker matches. A dedicated regression test source was added; not run.
- Earlier AUTO voice routing required medium-confidence evidence, which blocked short clear turns. Follow-up correction now allows uniquely identified Hindi/English turns (even one marker) while ties, mixed scripts/language markers and unsupported languages remain UNKNOWN/text-only; unsupported TTS never falls back. Regression-test source added; not run.
- Preserved Powari's legacy internal identifier `pav` separately from its ISO 639-3 identifier `pwr`; corrected the registry test so the two identifiers are not incorrectly equated.
- Sandbox workflow source audit corrected API 34/API 35 diagnostic log references, captures the actual SDK license-command exit status instead of suppressing SDK failures, prefers the current command-line-tools SDK manager path, and limits each emulator to 2 GB RAM. Windows PC job remains opt-in and is not part of the Android jobs.
- Run #43's API 34 and API 35 jobs both stopped in the SDK package-install step before AVD creation, emulator boot or Gradle tests; the old log did not expose the SDK install output. The current shared `.github/scripts/prepare-android-emulator.sh` captures and prints the SDK install log on failure, so the next approved attempt will show the actual package-manager error. No rerun has been started.
- Further static review found two setup defects before the next attempt: the emulator-readiness script ignored the workflow's configured 1,200-second timeout, and the prepare script required `adb`/emulator binaries before running the SDK command that installs them. The timeout now has one validated source of truth, and the binary checks occur after SDK installation. SDK license acceptance is capped at 5 minutes and package installation at 35 minutes with exact exit codes/logs.
- Full integration/security/placeholder matrix workflows are manual-only during this coding/audit phase to avoid repeated automatic test runs. No test, build, emulator, PC-device or release workflow was started for these latest changes. Main-branch CI run count for the latest source head was zero at the time of this update.
- Remaining limitation: marker-based language detection is a conservative heuristic, not a native-language classifier. Powari ASR/TTS and locality-verified conversational fluency still require licensed, community-validated Balaghat/Seoni/Gondia/Bhandara data and models. No native-speaker accuracy claim is made.

## 2026-12-14 — अतिरिक्त भाषा/TTS और emulator तैयारी सुधार (केवल coding)

- AUTO भाषा पहचान अब Indic Unicode vowel signs/virama को शब्द से अलग नहीं करती; Hindi/Marathi/Sanskrit के वास्तविक शब्द-चिह्न सही tokenize होते हैं।
- AUTO voice में छोटे लेकिन स्पष्ट Hindi/English turns (जैसे `हैं`, `hello`) को केवल एक शब्द होने के कारण रोका नहीं जाता। Mixed-script या एक turn में कई language-marker families मिलने पर primary language UNKNOWN रहती है, इसलिए unsupported single-language voice नहीं चुनी जाती।
- Backend और voice-engine दोनों में TTS language अब स्पष्ट रूप से देना आवश्यक है; missing/unsupported language को default Hindi/English में map नहीं किया जाता। Voice-engine request schema अलग module में है, Docker image में शामिल है, और required-language/blank-text/audio-contract के regression-test source जोड़े गए हैं।
- Backend voice tests को explicit-language contract के अनुरूप अपडेट किया गया। Android build और Android CI workflow में voice-engine schema checks जोड़े गए हैं।
- API 34 और API 35 emulator jobs अब एक साथ नहीं चलेंगे: API 34, API 35 job के पूरा होने के बाद ही चलेगा; input से किसी एक target को अलग चुना जा सकता है। SDK bootstrap अब target API platform और compile API 35 दोनों install करता है तथा modern SwiftShader renderer चुनता है।
- ये सभी source/workflow changes हैं। User के निर्देशानुसार कोई नया build, unit test, backend test, emulator test, PC test या release test शुरू नहीं किया गया। पुराने API 34/35 sandbox run में दोनों emulator setup steps fail हुए थे; PC job skipped था और उसे दोबारा चलाने की जरूरत नहीं है।
- शेष सत्यापन: Kotlin/Gradle compilation, backend Node tests, Pydantic voice schema tests, Docker build/import, Firebase emulator rules tests, API 34/35 full instrumentation और app launch। इनका क्रमिक consolidated run तभी होगा जब source audit और correction pass पूरा होगा।

- Sandbox workflow को consolidated बनाया: backend tests + Firebase Firestore/Storage/RTDB emulator rules + voice schema checks एक बार; Android unit tests और debug/instrumentation APK build एक बार; उसी APK को पहले API 35 और फिर API 34 emulator पर full instrumentation/app-launch के लिए reuse किया जाएगा। API 35 fail होने पर भी API 34 अलग से चलेगा; केवल selected API target चलाया जा सकता है। इससे दोनों emulators पर unit/build tests दोहराने की जरूरत नहीं।
- Android emulator script अब connected device के वास्तविक SDK level को requested API 34/35 से match करता है। KVM उपलब्ध होने पर enable होगा; अन्यथा स्पष्ट software-acceleration fallback रहेगा। Windows PC job default रूप से बंद है और पहले से सफल PC test को बिना चुने दोबारा नहीं चलाएगा।

## 2026-12-14 — CameraX virtual camera और passive biometric PAD (केवल coding)

- Android virtual devices अब `emulated` front/back camera के साथ boot होंगे; camera को `none` रखकर CameraX tests को असंभव नहीं बनाया जाएगा।
- नया `CameraXVirtualCameraSmokeTest` virtual back camera bind करके JPEG frame capture करता है, CAMERA permission केवल test के लिए देता है और अंत में permission/file/camera resources साफ करता है।
- पहले biometric face flow में MiniFASNet anti-spoof model डाउनलोड तो होता था, लेकिन SFace face-capture path में उसका inference नहीं होता था। अब face flow में pinned MiniFASNet-V2 model load होता है; 2.7× face-context BGR crop बनाकर ONNX inference चलती है और face enrollment/matching से पहले class-1 live score >= 0.70 तथा अन्य classes से अधिक होना आवश्यक है। Active blink/head-turn challenge भी अनिवार्य है।
- MiniFASNet model smoke test अब checksum/size के साथ model load, BGR crop (edge-boundary सहित), ONNX inference और normalized 3-class output की जाँच के लिए लिखा गया है। Probability validation और fail-closed behavior के unit-test source भी जोड़े गए।
- महत्त्वपूर्ण सीमा: Hugging Face model-card prose में class ordering और upstream Minivision test implementation में class-1-real mapping का विरोध है। कोड upstream test mapping का पालन करता है; model catalog में यह विरोध और production से पहले labeled real/print/screen samples से सत्यापन की आवश्यकता स्पष्ट दर्ज है। MiniFASNet/active challenge को certified PAD या identity proof नहीं कहा गया है।
- User के निर्देशानुसार इन नए Kotlin, Android instrumentation, ONNX, CameraX या workflow changes पर अभी कोई build/test/emulator run नहीं किया गया है।
- Powari preference parsing में एक और source gap मिला: केवल enum name `PAWARI` स्वीकार होता था; `Powari`, `pav`, ISO `pwr` और `पोवारी` को AUTO में गिराया जा सकता था। अब सभी नाम/code aliases `LanguagePreference.PAWARI` पर resolve होते हैं और regression-test source जोड़ा गया है; run नहीं किया।
- Live Eyes में एक और fault-isolation bug मिला: Latin OCR, Devanagari OCR और object detector में से कोई एक ML Kit task fail होता तो `Task.result` exception के कारण बाकी सफल results भी discard हो जाते थे। अब successful tasks के partial OCR/object results रखे जाते हैं और केवल तीनों task fail होने पर frame analysis failure देता है; partial-success/all-failed unit-test source जोड़ा गया है। Run नहीं किया।
- Download URL security audit में bypass मिला: `127.1`, integer/hex/octal IPv4 forms और `*.internal`/`host.docker.internal` जैसे reserved hosts पुराने dotted-IPv4 checks से निकल सकते थे। अब IP-literal/numeric host forms, reserved internal suffixes, fragments और non-443 HTTPS ports reject होते हैं; regression-test source जोड़ा गया। DNS rebinding को client-side URL validation अकेले पूरी तरह रोक नहीं सकती—इसलिए यह boundary server-side SSRF guarantee नहीं है। Run नहीं किया।
- Official-library WebView audit में `data:image/*` blanket allow से SVG data URL भी खुल सकता था। अब data URLs केवल PNG/JPEG/GIF/WebP/AVIF raster images और known font MIME types तक सीमित हैं; SVG/HTML data URLs block हैं। Public subresource host checks में `.localdomain` और `.arpa` भी block किए गए; numeric IP alternate-form और SVG regression tests जोड़े गए। Download URL policy में `.corp`/`.intranet` reserved suffix भी block हैं। Run नहीं किया।

## 2026-12-14 — अगली code-review corrections (tests अभी नहीं चलाए)

- Backup restore में task title/note और active project JSON पर graph records जैसी hidden bidi/control-character जाँच नहीं थी। इससे imported backup के जरिए deceptive text UI में आ सकता था। अब restore इन fields को validate करता है; ordinary whitespace वाले वैध task titles को preserve करता है। Instrumentation regression cases भी जोड़े।
- MiniFASNet ONNX integration में एक वास्तविक contract mismatch मिला: ONNX model के output को सीधे normalized probabilities माना जा रहा था, जबकि upstream inference pipeline logits पर softmax लगाती है। अब model-load probe और हर inference पर logits को softmax करके validate किया जाता है; raw logits और temporary probabilities दोनों साफ किए जाते हैं। Unit-test source में logits→probabilities case जोड़ा और model catalog contract सुधारा।
- MiniFASNet class-1 live mapping upstream Minivision `test.py` से मेल खाती है; model-card class-order prose में अंतर दर्ज है। यह एक single 2.7× model है, upstream multi-scale ensemble नहीं; labeled genuine/print/screen dataset पर calibration और PAD evaluation अभी बाकी है।
- कोई Gradle, JVM, instrumentation, emulator या PC test इस सुधार के दौरान नहीं चलाया गया।
- Backup migration audit में legacy `EncryptedBackupCodec` (authenticated JSON v2 envelope) restore path में कहीं call नहीं हो रहा था; नया `SBA1` decoder ही हर file पर चलता था। अब restore envelope format पहचानकर पुराने authenticated v2 और नए SBA1 दोनों decode करता है; legacy restore instrumentation case जोड़ा गया। Run नहीं किया।
- Biometric ONNX instrumentation test पहले `filesDir/biometric-models` को delete करके मॉडल डाउनलोड करता था; किसी real device पर यह user के पहले से installed biometric models मिटा सकता था। अब test-only `ContextWrapper` के isolated `filesDir` में models install होते हैं, temporary test directory और embeddings/crops cleanup किए जाते हैं। कोई test run नहीं किया।

## 2026-12-14 — Instrumentation data-safety audit (tests नहीं चलाए)

- Instrumentation review में कई tests वास्तविक app preferences/Keystore namespace को साफ या अस्थायी रूप से overwrite कर रहे थे: biometric profiles, People Memory, Pawari speaker phrasebook, encrypted local notes, conversation recap और API-key vault।
- `EncryptedFeatureStore`, `SecureMemoryVault`, `PersonMemoryStore`, `LocalAiMemoryStore` और `PersistentChatMemory` में configurable storage namespace/key-alias support जोड़ा; production defaults पुराने नाम/aliases ही रखते हैं।
- Biometric, People Memory, encrypted memory, conversation memory, Pawari phrasebook और API-key vault instrumentation अब test-only preference names और अलग test-only Keystore aliases इस्तेमाल करते हैं; teardown केवल test namespace हटाता है।
- Biometric model-download test भी isolated `filesDir` में काम करता है, इसलिए real app के ONNX models नहीं हटाता।
- यह physical-device data-loss risk कम करने के लिए किया गया source-level hardening है; अभी कोई instrumentation/build/emulator test run नहीं किया गया।
- अतिरिक्त instrumentation audit: People Memory, SecureMemoryVault, LocalAiMemoryStore और PersistentChatMemory के tests भी पहले production preference/Keystore slots में test data लिखते थे। अब इन्हें unique test-only prefs और Keystore aliases दिए गए; test teardown केवल वही temporary namespaces हटाता है।
- Backup, conversation-history backup, reminder restore, command journal, Online AI consent और wellbeing presence जैसे global-state integration tests पर sandbox-emulator guard जोड़ा, ताकि physical phone पर गलती से destructive test न चले।
- API-key storage refactor में पुराने Java-facing one-argument/two-argument method और constructor signatures सुरक्षित रखने के लिए `@JvmOverloads` जोड़ा; production default preference names और Keystore aliases बदले नहीं हैं। Test-specific vault sessions अब पूरी storage configuration के हिसाब से अलग रहते हैं।
- Biometric vault audit में पुरानी/बिना version वाली consent entry को अभी भी match या extend किया जा सकता था। अब enrollment, matching, counts और calibration current consent version + valid consent timestamp माँगते हैं; profile names में bidi/control characters भी reject होते हैं। Regression-test source जोड़ा, run नहीं किया।
- People Memory और Pawari phrasebook में भी bidi-format characters (जैसे right-to-left override) user-entered या पुराने stored text के जरिए UI/prompt में आ सकते थे। अब नए और legacy-stored names/phrases/notes में unsafe format controls reject/skip होते हैं; Indic ZWJ/ZWNJ सुरक्षित रखे गए। Regression-test source जोड़ा, run नहीं किया।
- Biometric ONNX downloader में HTTPS final URL जाँचने से पहले `HttpURLConnection` automatic redirects follow कर रहा था; इससे intermediate HTTP/untrusted host को request जा सकती थी। अब redirects manual हैं: हर hop HTTPS, no user-info, standard port और Hugging Face के documented storage/CDN host allowlist से validate होता है; redirect count सीमित है। URL-policy unit-test source जोड़ा, run नहीं किया।
- Voice output audit में explicit language preference केवल Pawari के लिए लागू थी; Marathi/Sanskrit/English चुनने पर भी detected text के आधार पर दूसरी भाषा बोल सकता था। AUTO/unknown/mixed पर default Hindi fallback भी था। अब explicit selection voice language तय करती है; Hinglish Hindi voice लेता है; AUTO केवल uniquely detected Hindi/English पर बोलता है; ambiguous/unsupported/Powari पर दूसरी भाषा की आवाज़ substitute नहीं होती। Policy unit-test source जोड़ा, run नहीं किया।

## 2026-12-14 — अतिरिक्त source और instrumentation safety सुधार (कोई test run नहीं)

- Android E2E crypto को backend relay और Windows PC contract के अनुरूप किया: session ID 16–64 base64url characters, device IDs 24 lowercase hex, frame AAD पर वही strict binding, AES-GCM AAD 1 KB cap और Base64 decode से पहले encoded payload size/canonical form checks।
- Android E2E JVM tests में canonical fixtures और delimiter injection, duplicate peer IDs, wrong-case IDs, invalid session IDs, oversized AAD/ciphertext के regression cases जोड़े।
- Persistent chat memory में email address और hidden Unicode/control characters को save/restore से रोकने की validation जोड़ी; test cases जोड़े।
- PC approved-folder search में `os.walk` हटाकर incremental `scandir` traversal किया। इससे एक बहुत बड़ी single directory के सभी entries को एक साथ memory में materialize करने का जोखिम घटा; regression test अब इसी case को simulate करता है।
- Instrumentation storage audit में Local Knowledge Documents, Personal Knowledge, Project Plan/Workflow, Council Evidence, Integration Hub, Knowledge Graph और Curriculum Progress stores को injectable test-only storage namespaces दिए। इनके tests अब production preferences/Keystore slots को overwrite/clear नहीं करते।
- Conversation-memory consent tests को भी unique preferences और Keystore alias पर migrate किया; अब production `nova_prefs` और secure-vault records का snapshot/restore नहीं करते।
- पूरे Android instrumentation APK के लिए `SandboxOnlyAndroidJUnitRunner` लगाया। Physical Android device पर कोई instrumentation suite शुरू होने से पहले runner fail-closed रोकता है; disposable emulator ही स्वीकार है। यह API 34/35 sandbox tests शुरू करने की अनुमति नहीं है—वे अभी नहीं चलाए गए।
- अभी तक किए गए सभी बदलाव source-level audit और code edits हैं। कोई Gradle build, unit test, emulator test या PC test इस चरण में manually शुरू नहीं किया गया।
- Windows companion audit में पता चला कि वास्तविक Windows app की `shraddha_pc_companion.py` E2E implementation अलग थी और Android के strict session/device binding तथा unpadded Base64 envelope से पूरी तरह aligned नहीं थी। अब P-256 peer/session IDs, request correlation, AES-GCM AAD/payload bounds, canonical Base64 और encrypted visual-frame replay checks को Android contract के अनुरूप किया; regression cases जोड़े। Presence heartbeat के खाली correlation को explicit allow किया।
- Windows companion में Android द्वारा भेजा जा सकने वाला `remote_workflow_control` route relay allowlist/PC executor में मौजूद नहीं था। Android API अब इसे चुपचाप भेजने के बजाय स्पष्ट रूप से unavailable बताकर fail-closed रहता है; unsupported E2E kind PC allowlist से हटाया।
- Sandbox workflow में Windows job अब desktop companion tests के अतिरिक्त साझा `pc_companion/tests` भी चलाने के लिए configured है, ताकि E2E helper और approved-path/file-security code छूटे नहीं। Android emulator setup अब सिर्फ चुने हुए API level का SDK platform install करता है; API 34 job में अनावश्यक API 35 platform download नहीं होगा।

## 2026-12-22 — coding continuation, UI media fit and final-test gating

- Home dashboard और Profile avatar में selected image/GIF/video को circle के किनारों पर काटने से बचाने के लिए media viewport को circular frame के अंदर inset किया। Home पर responsive 15% inset और Profile पर 20 dp inset है; AssistantAvatarMedia में unavailable/broken image URI पर default avatar fallback भी जोड़ा। यह source change है; visual/device verification अभी बाकी है।
- UI audit: PR #421 के 55-file UI source changes में Home, Chat, Agent Council, People Memory, Personality और About की जाँची गई files active branch feat/charvi-main-integration से byte-for-byte समान हैं। इसलिए PR #421 को दोबारा merge/cherry-pick नहीं करना। उसका source branch main से बहुत diverged है; wholesale merge नहीं करना।
- Chat, Agent Council, Visual Lens और People Memory के प्रमुख inputs खाली value + placeholder से शुरू होते हैं; source inspection में user text को initial value के रूप में inject करने का प्रमाण नहीं मिला।
- Android test workflow बदला: सामान्य push/PR coding पर Android unit/build और API 34/35 emulator jobs स्वतः नहीं चलेंगे। Final run के लिए manual workflow_dispatch में run_final_emulator_matrix=true आवश्यक है। API 34 फिर API 35 क्रम से चलेंगे (max-parallel: 1)।
- Android APK Size Audit भी सामान्य PR update पर नहीं चलेगा; final verification में manual run_final_android_size_audit=true आवश्यक है।
- पुराने Android CI run 51119491022 का अब final result SUCCESS है: API 34 PASS, API 35 PASS, Android unit tests/APK-AAB build PASS, backend tests PASS और Windows companion tests/package PASS। यह केवल SHA 98bde04 का प्रमाण है; इसके बाद के avatar/workflow commits पर कोई नया Android/emulator test नहीं चलाया।
- Open PR audit: #423 current Charvi/local voice integration branch है; #422 में 1,998 changed files और 473,243 deletions दिखते हैं, इसलिए उसे बिना विस्तृत review merge नहीं करना। ULTRON PR #424 unmergeable है; #426, #428 और #429 क्रमशः #424 → #426 → #428 पर stacked हैं, इसलिए base conflict ठीक किए बिना इन्हें Main में merge नहीं करना। #428 अभी preview-only macro planner है; #429 transcript processor है, microphone/meeting UI integration नहीं।
- इस entry में कोई feature DONE-VERIFIED घोषित नहीं किया गया। API 34/35, full Android build, physical-device UI और consolidated module verification अंतिम चरण के लिए pending हैं।

### PR dependency status correction — 2026-12-22

- Fresh GitHub API check: PR #424 `feat/ultron-capability-integration` currently reports `mergeable=true` (previous tracker note saying unmergeable is stale and superseded). Its digital-life unit tests and backend syntax/unit tests are PASS; arm64 release APK size/audit job is still IN_PROGRESS at run 51123409313. Do not merge until that required release job reaches a successful conclusion and the full diff has been reviewed.
- PR #426 remains based on #424, #428 remains based on #426, and #429 remains based on #428. They are all currently mergeable against their declared parent branches; preserve the dependency order if these PRs are integrated.
- Current active branch head is d51ebcb5e489e5870fd3cfca1b1f1f1f6b5dd4a7. Confirmed that final-test workflow gates, sequential API matrix setting, Home/Profile avatar inset and broken-image fallback are still present on this head.

### 2026-12-23 — Charvi model downloader hardening और CAD/Engineering input guards (केवल coding)

- Charvi/Mithi Tiny model downloader में OkHttp automatic redirects बंद किए। अब हर redirect को manually resolve करके HTTPS, standard port 443, no user-info और Hugging Face / hf.co / raw.githubusercontent.com host allowlist पर validate किया जाता है; redirect chain अधिकतम 5 hops है। इससे untrusted redirect target पर request भेजने का जोखिम घटता है।
- PinnedDownloadPolicyTest में accepted official model/CDN hosts और HTTP, lookalike host, untrusted host, non-standard port तथा user-info URL rejection के regression cases जोड़े गए।
- PR #430 के source audit में Engineering Workbench के BOM export में blank inputs को 0.0 मानने और CAD XYZ Move/Scale/Rotate में blank inputs को NaN के रूप में भेजने के paths मिले; guards जोड़े गए। ये changes अभी PR #430 branch पर हैं और main में merge नहीं हुए।
- PR #421 stale/conflicted है (main से बहुत पीछे); उसे wholesale merge नहीं करना। UI changes को current main-compatible source पर selectively reconcile करना होगा।
- Final Android workflow gate PR #423 में है: API 34/35 emulator matrix और APK/AAB final build manual dispatch के explicit boolean opt-in के बिना नहीं चलेंगे। Coding phase में emulator matrix शुरू नहीं करनी है।
- इस entry के लिए कोई API 34/35 emulator, APK/AAB final build या physical-device test manually शुरू नहीं किया गया। New source/test files का consolidated verification अंतिम coding-complete phase में बाकी है।


### 2026-12-23 — ULTRON Git Sentinel selective integration (coding only)

- PR #424 का ARM64 release APK audit run 51123409313 अब SUCCESS है; यह केवल उस PR head का APK audit प्रमाण है, API 34/35 emulator या physical-device verification नहीं।
- PR #426 के read-only Git Sentinel को active branch `feat/charvi-main-integration` में selectively port किया: `git_sentinel.py`, `git_inspection_adapter.py`, `universal_task_planner.py` और `universal_automation.py` में integration।
- अब PC workflow explicit absolute repository path के साथ `inspect git repository <path>` plan कर सकता है। केवल Git status, diff summary और recent commit summary पढ़े जाते हैं; arbitrary shell, push/pull/commit/checkout/stash/network operations allow नहीं हैं। Output bounded है, timeout bounded है, repository root explicit होना जरूरी है और Windows process environment के आवश्यक variables preserve होते हैं।
- Regression tests जोड़े: Git command allowlist/read-only boundary, invalid root/timeout, planner absolute-path requirement, adapter verification और forged-observation rejection। ये tests अभी source में जोड़े गए हैं; final consolidated test result pending है।
- PR #424 का full capability branch अभी active branch पर wholesale merge नहीं किया गया; active branch और PR branch diverged हैं। PR #428 Macro Protocol और #429 Meeting Scribe की source files भी अभी active branch पर integrate नहीं हुईं। उनके dependencies और actual host/UI wiring अलग से audit होंगे।
- इस coding step में API 34/35 emulator, Android final build या physical-device test start नहीं किया गया। कोई feature DONE-VERIFIED mark नहीं किया गया।

- अतिरिक्त host integration: Windows PC Companion में अलग `Read-only Git Audit` button जोड़ा। User स्वयं repository root चुनता है; inspection background thread में चलता है, UI freeze नहीं करता, और result/error existing UI event queue से दिखता है। Cancel करने पर कोई inspection नहीं चलता।


### 2026-12-23 — ULTRON Macro Protocol + Meeting Scribe host wiring (coding; final Android verification pending)

- PR #428 के Macro Protocol catalog को active branch में जोड़ा: allowlisted `open_app`, `back`, scroll, `click_text`, `type_text`; max 24 steps; invalid IDs/titles/actions reject; प्रत्येक step approval-required workflow snapshot में map होता है।
- MainActivity के Future Intelligence workspace में Macro Protocol preview और first-step approval-state UI जोड़ा। यह UI approval state दर्ज करता है, पर device/app action execute नहीं करता क्योंकि इस path में approved execution adapter अभी connected नहीं है। इसे पूर्ण autonomous macro execution नहीं कहा जाएगा।
- Macro Protocol के unit tests जोड़े: allowlist, invalid inputs, sensitive-step approval gate और WorkflowEngine lifecycle।
- PR #429 के Meeting Scribe transcript-only parser को integrate किया और existing Meeting Intelligence workspace में speaker/timestamp turns तथा suggested action/decision extraction दिखाया। Existing encrypted local notes save flow बरकरार है।
- Meeting Scribe input cap 100,000 characters और 2,000 turns; microphone/call recording, attendee identity inference और upload शामिल नहीं हैं। Marker-label parsing ठीक की ताकि `Action item:` और `Decision:` labels text extraction में न खोएँ।
- Meeting Scribe unit tests जोड़े; tests अभी source में मौजूद हैं, final Android Gradle/unit test result pending है। Android API 34/35 और Android build इस coding phase में नहीं चलाए गए।
- Windows PC Companion + backend tests (run 51150381086) SUCCESS; Digital Life Core Tests (run 51150396255) SUCCESS; multilingual Pawari validator (run 51150396332) SUCCESS। Android emulator/unit-test jobs run 51150381086 में SKIPPED रहे।


### 2026-12-23 — Knowledge Graph privacy + semantic retrieval integration (coding; Android tests deferred)

- PR #424 के offline semantic retrieval को active branch में selectively port किया: `KnowledgeGraphSemanticSearch.kt` और regression tests।
- Search Unicode word features + character n-grams + relationship context से Hindi/Devanagari और English local notes match करता है। यह remote embeddings/LLM नहीं है और कोई note/query upload नहीं करता।
- Personal Knowledge Graph UI अब पुराने plaintext SharedPreferences write path के बजाय `PersistentKnowledgeGraph` / Android Keystore encrypted slot से load/save करता है। Existing legacy `nodes` data मिलने पर class का migration path encrypted save के बाद plaintext cleanup करता है।
- UI search semantic retrieval से results दिखाता है; empty query/no match safe empty result देता है।
- Unit tests जोड़े: Hindi retrieval, English title ranking, relationship context, empty query/graph और limit validation। Android Gradle tests अभी नहीं चलाए गए; final consolidated Android verification बाकी है।


### 2026-12-23 — ULTRON PC workspace profiles + Chronos one-shot briefing

- PR #424 के `WorkspaceProfilePolicy` को active PC Companion में selectively integrate किया: general, research, communications, social और creative profiles।
- `CapabilityRegistry.resolve()` अब selected profile की allowlist लागू करता है। Profile केवल पहले से registered capability को narrow कर सकता है; कोई adapter या OS permission grant नहीं करता। Universal automation में optional `workspace_profile` parameter जोड़ा; default general behavior बना रहता है।
- Chronos-inspired one-shot workstation briefing जोड़ा। Local user confirmation के बाद aggregate CPU/memory/battery और GPU/temperature availability पढ़ता है; clipboard, process list, active-window title, file paths, activity history या background monitoring शामिल नहीं।
- PC Companion UI में `Chronos • One-time Workspace Briefing` button जोड़ा; no background watchdog, no power/performance change.
- Workspace profile registry और briefing के unit tests जोड़े। Tests source में हैं; Windows test run for these latest commits pending. No Android API 34/35 test started.

### 2026-12-23 — PR #430 UI/input fixes का selective integration

- PR #430 branch Main से diverged था (current compare: 13 commits ahead, 142 behind); इसलिए उसे wholesale merge नहीं किया।
- PR #430 के non-overlapping सात screens को active integration branch में port किया: CAD Export, Engineering Workbench, Forge, Onboarding, Communication Hub, Smart Home और Social Publishing। इनमें blank numeric/model fields, Hindi status/help text और compact-screen layout adjustments शामिल हैं।
- Home, Profile, Offline Model और Voice screens में पुराने Charvi/media/voice बदलाव सुरक्षित रखते हुए केवल compatible fixes manually merge किए: short-screen hero height, responsive avatar size (full-frame inset कायम), Hindi offline-model status, responsive voice orb तथा narrow-screen status text wrapping।
- PR #430 के WhatsApp Web adapter regression tests और private-connection Hindi guide भी active branch में जोड़े। Guide स्पष्ट करता है कि PC path visible WhatsApp Web UI, explicit user confirmation और post-send verification पर निर्भर है; ambiguous result पर automatic retry नहीं होता।
- Commits: `006aec7` (7 non-overlap screens), `022cff5` (4 overlap screens का safe manual merge), `e428c6d` (WhatsApp adapter tests + Hindi guide)।
- PR #430 head `250b9a5` पर Branch CI और APK Size Audit SUCCESS थे। Active branch के नए head `022cff5` पर multilingual voice validation SUCCESS; Windows Companion और Digital Life Core Tests अभी IN_PROGRESS; Android APK Size Audit SKIPPED; API 34/35 final emulator matrix शुरू नहीं की गई।
- कोई UI visual/device result या पूरा module DONE-VERIFIED mark नहीं किया गया। Active branch के current commits पर source/Windows checks पूरे होने के बाद ही अगला code batch लिया जाएगा; API 34/35 और final APK/AAB अभी भी consolidated अंतिम चरण में रहेंगे।

### 2026-12-23 — Android personal WhatsApp no-Business-API handoff

- Android Message Review में WhatsApp channel अब provider/Twilio send path पर निर्भर नहीं है। अंतिम confirmation के बाद official `https://wa.me/<E164 digits>?text=<encoded exact message>` link खुलता है।
- नया `WhatsAppMessageLink` builder E.164 recipient, nonblank message और 4,000-character cap validate करता है; Hindi और reserved URL characters encode करता है।
- नया `WhatsAppMessageLinkTest` valid number/link, Hindi UTF-8 encoding, reserved characters और invalid recipient/blank message regression cases रखता है।
- Communication Hub guidance सुधारी: personal WhatsApp के लिए Business API नहीं; सही chat/message खुलने के बाद user को WhatsApp में स्वयं Send दबाना है। SMS अभी अलग provider-gateway path पर है।
- सुरक्षा/सीमा: SHRADDHA AI WhatsApp में silently या background auto-send नहीं करता; message delivery WhatsApp app और user की अंतिम Send action पर निर्भर है।
- Commits: `de29bcf` review-screen route, `51aafb3` URL builder, `1a400a7` tests, `62168d3` Communication Hub copy.
- Targeted Android unit test source जोड़ा गया है; इस coding step में Gradle/APK/API 34/35 tests नहीं चलाए गए। Automatic CI result आने के बाद tracker update होगा।

### 2026-12-23 — Active branch CI reconciliation (8d8c015)

- Active branch head: `8d8c015e40dce4b5d21eca8eb957528a631fef99`.
- इस head पर Branch CI run `51217151792` SUCCESS; Digital Life Core Tests run `51217157940` SUCCESS; multilingual voice data validation run `51217157938` SUCCESS; Windows Desktop Companion run `51217157999` SUCCESS।
- Android APK Size Audit run `51217157925` SKIPPED (final audit opt-in नहीं दिया गया)। इस head पर API 34/35 final matrix या नया Android Gradle build run नहीं हुआ; पुराने Android CI result को इस head का प्रमाण नहीं माना जाएगा।
- यह CI reconciliation है, नया feature verification नहीं। Macro Protocol अभी preview/approval-state तक सीमित है; real approved-action adapter इस UI path में connected नहीं। Meeting Scribe transcript-only है।
- Android unit/build, API 34 फिर API 35 sequential matrix और APK/AAB size audit अभी coding-complete अंतिम verification के लिए pending हैं। कोई module DONE-VERIFIED mark नहीं किया गया।


### 2026-12-23 — responsive UI source audit batch 1 (source inspection only)

- Chat: message list is a weighted `LazyColumn`, input is a separate bottom row, keyboard handling uses `imePadding()`; input starts as an empty string and shows placeholder.
- Agent Council: page scrolls vertically; goal input starts empty and shows placeholder. Goal editor currently has a fixed 112 dp height; keep under review for compact-height visual verification rather than changing without screenshot evidence.
- Visual Lens: page scrolls vertically; preview height scales to 28% of screen height and clamps to 160–240 dp; question input starts empty. Result text has bounded 72–140 dp scrollable area.
- People Memory: page scrolls vertically; name/relationship/notes start empty and show placeholders; consent toggles start false.
- Voice, Device Center, Engineering Workbench, Communication Hub, Smart Home and Social Publishing source scan: main page containers use vertical scrolling; Chat and Visual Lens also have bounded inner scroll regions where needed.
- This batch found no source-level evidence of placeholder text being injected as actual user input. This is not a screenshot/device overlap verification; actual 360 dp/short-height, keyboard-open and large-font checks remain pending.
- No code/test changes were made in this audit batch; final Android tests remain deferred until coding completion.


### 2026-12-23 — Responsive UI audit batch 2 + keyboard visibility fixes

- Source audit: About, Offline Task Handoff, App Builder Studio, Offline Model, CAD Export, Data Vault, Debug, Forge, History, Onboarding, Orb Style, Permissions, Personality, Phone Call Agent, Plugin Manager, Privacy, Project Lab, Quick Actions, API Keys, Command Recovery, Settings, Matter Commissioning, YouTube Publishing और AR Mapping screens.
- अधिकांश audited long-form pages में verticalScroll/LazyColumn/LazyVerticalGrid मिला। Personality screen का LazyVerticalGrid weighted height में है; यह scroll container के भीतर nested नहीं है और list खुद scroll करती है।
- Input वाले scrollable screens में keyboard inset gap मिला। `imePadding()` जोड़ा: PhoneCallAgentScreen, PluginManagerScreen, ProjectLabScreen, ApiKeysScreen, SettingsScreen, MatterCommissioningScreen, YouTubePublishScreen.
- ये source-level changes हैं; अभी device screenshot/keyboard-open test नहीं हुआ। Compose compile और UI regression verification pending है।
- Latest CI trigger on latest commits: Branch CI run `51218485775` pending; Android CI run `51218485838` pending. Earlier overlapping runs cancelled by newer commits; do not interpret cancelled as pass. Android APK size audit still intentionally skipped; API 34/35 final matrix not started.
- No feature/module marked DONE-VERIFIED.


### 2026-12-23 — Responsive UI audit batch 3 + keyboard visibility fixes

- Input-heavy scrollable screens में keyboard inset handling जोड़ा: Agent Council, Visual Lens, People Memory, Device Center, Smart Home, Social Publishing और Engineering Workbench, Communication Hub.
- पिछले batch के साथ कुल 15 forms/screens में `imePadding()` जोड़ा गया: Phone Call Agent, Plugin Manager, Project Lab, API Keys, Settings, Matter Commissioning, YouTube Publishing, Agent Council, Visual Lens, People Memory, Device Center, Smart Home, Social Publishing, Engineering Workbench, Communication Hub.
- Chat पहले से `imePadding()` उपयोग कर रहा था।
- Source edits compile/device verified नहीं हैं। कई commit के बीच auto-cancel हुए Branch CI/Android CI runs को PASS नहीं माना गया। Latest stable combined run को अंतिम tracker refresh में दर्ज करना है।
- Android API 34/35 final matrix और APK size audit अभी deferred हैं। No module marked DONE-VERIFIED.


### 2026-12-23 — latest CI + Android WhatsApp deep-link audit

- Active PR #423 head `a9ba69215dbae0282e1a394ec0349a9671bbe8fd` पर Branch CI SUCCESS (run `51218671708`), Digital Life Core Tests SUCCESS (`51218681450`), multilingual voice data validation SUCCESS (`51218681361`) और Windows Desktop Companion SUCCESS (`51218681344`)। Android APK Size Audit SKIPPED; यह API 34/35 या Android build का pass नहीं है।
- Android PR #427 source audit: `MainActivity.onCreate()` और `onNewIntent()` दोनों deep link handle करते हैं; इसलिए app पहले से foreground/singleTop होने पर भी compose handoff route मौजूद है। Deep link exact `shraddha://whatsapp/compose` तक सीमित है और query/fragment/userinfo reject करता है।
- PR #427 का WhatsApp path केवल MessageCompose खोलता है; recipient/message user स्वयं भरता है, SHRADDHA review करता है, फिर WhatsApp में अंतिम Send user दबाता है। Inbox reading, background auto-send और Business API integration नहीं है। PR #427 अलग open PR है; इसे #423 में merged नहीं माना जाए।
- #424 source audit: semantic retrieval existing Android-Keystore encrypted Knowledge Graph पर wired है; `PersistentKnowledgeGraph.search()` → `KnowledgeGraphSemanticSearch.search()` → `LocalKnowledgeConversationBridge.retrieve()` flow मिला। इसे neural embedding/LLM search नहीं, deterministic Unicode word + character n-gram retrieval कहना सही है।
- API 34/35 emulator matrix, consolidated Android Gradle/unit build, APK/AAB final audit और physical-device checks अभी pending हैं; user preference के अनुसार coding/integration पूरा होने से पहले इन्हें शुरू नहीं करना है।


### 2026-12-23 — PC WhatsApp command-to-send flow audit

- `universal_task_planner.py` में explicit one-recipient WhatsApp command (English + Hindi pattern) recipient और exact quoted message निकालकर `whatsapp.messaging/send_message` step बनाता है; message limit 1,000 chars है।
- `WhatsAppWebAdapter` केवल official HTTPS `web.whatsapp.com` origin पर चलता है; exact unique visible chat row और active chat heading verify करता है; composer में exact message भरने के बाद unique enabled Send button क्लिक करता है।
- Post-send verification के लिए composer empty, message count increase और sent indicator आवश्यक हैं। इनमें से कोई प्रमाण न मिले तो workflow VERIFIED नहीं होगा; adapter स्वयं retry नहीं करता।
- यह PC Companion का visible WhatsApp Web UI automation path है; Business API नहीं। इसे Android `wa.me` handoff से अलग समझें: Android पर user स्वयं WhatsApp Send दबाता है, जबकि PC path explicit send command पर visible UI में Send click करता है।
- सीमाएँ: recipient का exact chat label/number visible list में होना चाहिए; WhatsApp Web में पहले user sign-in करे। Chat reading/searching और bulk messaging इस adapter में implemented नहीं हैं।
- यह source audit है; live WhatsApp account पर कोई message नहीं भेजा गया और कोई runtime send test नहीं किया गया।
- Latest active branch head `be7c696f0c3a6c7be3bfffdeace44105de0d3971`: Branch CI `51219193913` SUCCESS, Digital Life Core `51219200288` SUCCESS, Windows Companion `51219200422` SUCCESS, multilingual voice validation `51219200463` SUCCESS; APK Size Audit `51219200243` SKIPPED।


### 2026-12-23 — Message Review chooser status correction

- `MessageReviewActivity` `Intent.createChooser()` खोलने के तुरंत बाद status पहले सीधे “WhatsApp/Email app खुला है” कह रहा था, जबकि उस समय केवल app chooser खुला होता है।
- Status copy को ठीक किया: अब Email/WhatsApp/SMS chooser खुलने की बात बताता है और स्पष्ट करता है कि सही app चुनकर recipient/message जाँचने के बाद user स्वयं Send दबाए। इससे UI delivery/launch state को बढ़ा-चढ़ाकर नहीं बताता।
- Commit: `1e9d196048e351f95d1cfe0fcab1d5b2ce33eb6a`। Source fetch से updated strings की पुष्टि की। Android Gradle/unit/device test अभी नहीं चला; latest code commit पर CI trigger/result pending है।
- पिछले code+tracker head `cf2076ea199cd6b133eb8f3aebed6e880ca3a20a` पर Branch CI, Digital Life Core, Windows Companion और multilingual validation queued/in progress थे; APK Size Audit SKIPPED। इस result को नए commit का PASS न माना जाए।


### 2026-12-23 — latest PR #423 CI recheck + Macro Protocol execution-boundary audit

- PR #423 head `be7c696f0c3a6c7be3bfffdeace44105de0d3971` पर दोबारा authoritative run records जाँचे:
  - Branch CI `51219193913`: SUCCESS
  - Digital Life Core Tests `51219200288`: SUCCESS
  - Windows Desktop Companion `51219200422`: SUCCESS
  - Multilingual voice data validation `51219200463`: SUCCESS
  - Android APK Size Audit `51219200243`: SKIPPED
- Earlier Windows companion failure run `51115721835` में 129 tests में 2 failures + 1 error थे। बाद के Windows runs `51218652737` और `51219200422` SUCCESS हैं; इसलिए पुराने failures को current failure नहीं माना जाए। Android API 34/35 emulator matrix इस batch में नहीं चला।
- Macro Protocol integration audit: `OperatorActivity` में पहले से live-screen observe → resolve → execute → verify वाला `OperatorEngine` path और `MainBrain` में encrypted action/command journals, typed `OperatorStep`, per-step approval तथा `UniversalCommandAdapterRegistry` मौजूद हैं। MainActivity का Macro Protocol अभी केवल preview/WorkflowEngine approval-state है; यह MainBrain/Operator path को invoke नहीं करता।
- वर्तमान macro input `action_key|title` केवल label देता है; `type_text` जैसे action के लिए target field और value अलग-अलग संरचित रूप में उपलब्ध नहीं। इसलिए raw title को action target/value मानकर execution bridge जोड़ना unsafe होगा। कोई arbitrary macro execution या permission bypass नहीं जोड़ा गया।
- अगला implementation gate: Macro Protocol के लिए structured, typed step schema (target/value/context), explicit Android-vs-Windows route, action-by-action fresh confirmation, live target resolution, existing MainBrain journals, postcondition verification और cancellation/stop integration; इसके बाद UI को वास्तविक execution path से जोड़ना और focused tests लिखना।
- ये source/CI audits हैं; कोई live external action execute नहीं किया गया। APK size audit, consolidated Android Gradle/unit build, API 34 फिर API 35 sequential emulator tests और physical-device checks अभी pending हैं। No module marked DONE-VERIFIED.


### 2026-12-23 — Macro Protocol typed-step contract implementation

- `MacroProtocolCatalog.kt` में structured `MacroProtocolStepInput` जोड़ा: action key, display title, target, value, visible postcondition, required context और explicit Android/Windows platform अलग fields हैं। Display title को target/value की तरह interpret नहीं किया जाता।
- Legacy `action_key|title` builder अभी भी केवल preview-only plan बनाता है; इससे पुराने UI को accidental executable permissions नहीं मिलतीं।
- Typed plan strict validation करता है: allowlisted action, target/value requirements, input size/control-character bounds और supported platform route। Browser route को Android पर silently fallback नहीं किया जाता।
- Typed plan का pure conversion `PlannedOperatorAction` बनाता है, लेकिन हर step approval-required रहता है और `explicitlyAuthorizedByUser=false`; conversion स्वयं queue या execute नहीं करता।
- Saved macro destructive controls (जैसे Send/Pay/Publish) को अपने-आप pre-authorize नहीं कर सकता। ऐसे actions के लिए अलग explicit user-intent flow आवश्यक है; इस macro contract से send permission नहीं मिलती।
- Focused tests जोड़े: title/target/value separation, missing target/value rejection, unsupported platform/formatting-control rejection और destructive Send pre-authorization rejection।
- Commits: typed contract `1a16692e22dede08b5ee9b65753bf8da52ecd497`; tests `49960e1d0f013c8fb6db87dc7740450d9e606779`; destructive-action gate `1175d500b6670b2da18e5a43dd33baf43e2ce799`.
- Digital Life Core Tests run `51231230185` on test commit `49960e1d0f013c8fb6db87dc7740450d9e606779` was IN_PROGRESS at last check; earlier core run `51231182232` on prior source/test commit `1868d3f91ec9ebf03af036a03e8f4847fd5930a7` was SUCCESS. The final safety-gate commit `1175d500...` was newer than those runs and therefore is NOT yet verified by CI.
- Android APK Size Audit remained SKIPPED; API 34/35 final matrix and final consolidated Android build remain deferred. Macro UI is not yet wired to MainBrain; no live app/device action was executed. No module marked DONE-VERIFIED.


- Verification refresh (2026-12-23): latest safety-gate commit `1175d500b6670b2da18e5a43dd33baf43e2ce799` पर Digital Life Core Tests run `51231266067`: SUCCESS; multilingual validation run `51231265898`: SUCCESS. Windows Companion `51231265851`, Branch CI `51231258402` और Android CI `51231258394` last check पर IN_PROGRESS थे। APK Size Audit `51231265814`: SKIPPED. Android API 34/35 emulator matrix को इससे PASS नहीं माना जाए।


### 2026-12-23 — Macro Protocol → Main Brain → Operator handoff

- Typed macro plans अब JSON transport के साथ भेजे जा सकते हैं। `MacroProtocolCatalog.fromJson()` untrusted JSON को strict typed-step validation से गुजारता है; `toJson()` केवल validated plan fields serialize करता है।
- `toMainBrainRequest()` typed steps को ordered `MainBrain.WorkflowRequest` में बदलता है। हर step पर approval-required रहता है; sequence dependency भी explicit है।
- MainActivity Future Intelligence workspace में typed JSON editor + review summary + explicit OPEN OPERATOR confirmation जोड़ा। Confirmation से पहले कोई Activity handoff या action नहीं होता।
- OperatorActivity अब `macro_protocol_json` receive करके दोबारा strict parse करता है, full-plan review dialog दिखाता है, फिर MainBrain में queue करता है। MainBrain के existing Android/Windows routing, encrypted journals, live screen capture/target resolution, postcondition verification और per-step approval flow reuse होते हैं।
- Operator screen में active Android Operator/Macro के लिए Stop control जोड़ा; यह engine cancellation request भेजता है, जिससे current safe boundary के बाद future steps रुकते हैं। Approval dialog खुला हो तो cancellation को प्रभावी करने के लिए उस step को decline करना होगा; approval prompt को Stop button अपने-आप dismiss नहीं करता।
- Tests added for typed-plan JSON round-trip, invalid JSON/action rejection, MainBrain request ordering, target/value separation and approval/authorization boundaries.
- Latest verified Digital Life Core Tests run `51259979019` on source commit `d81f46c61be45fe8a735ac81facf26a6cf210b15`: SUCCESS; multilingual validation `51259978974`: SUCCESS. These runs predate final UI/Operator handoff commits `b1fa02e...`, `da58e2e...`, `d81f46c...` and `32aabea...`; therefore latest handoff code is NOT yet CI-verified.
- Android CI run `51259972152` and Branch CI `51259972275` were IN_PROGRESS on older commit `d81f46c...`; APK Size Audit `51259979050`: SKIPPED. API 34/35 sequential final matrix remains deferred. No live app action was executed; no module marked DONE-VERIFIED.


### 2026-12-23 — Macro UI → OperatorActivity handoff wiring audit/fix

- MainActivity में पहले से typed JSON review + explicit handoff था और OperatorActivity में typed JSON parser, final review dialog, MainBrain queue तथा per-step approval UI मौजूद थे।
- Critical wiring gap मिला: OperatorActivity के `onCreate` में `handleMacroProtocolIntent(intent)` call नहीं था। इससे MainActivity से भेजा गया `macro_protocol_json` receive तो होता, लेकिन actual macro review/execution flow शुरू नहीं होता।
- Fix commit `5318af20c90815cd5a7c02099a62cc16f7a0aac5`: `setContentView` के बाद `handleMacroProtocolIntent(intent)` invoke किया जाता है; Council intent handler अलग रखा गया है।
- Existing Stop active Android Operator/Macro control active engine को cancel करता है; MainBrain cancellation predicate उसी engine state से जुड़ा है। प्रत्येक step का MainBrain approval अलग रहता है।
- Current head पर earlier same-batch Digital Life Core Tests `51260288687`: SUCCESS; multilingual voice validation `51260288635`: SUCCESS. ये runs head `d0c6c29...` पर हैं, wiring fix commit `5318af2...` के बाद के नहीं; इसलिए fix अभी CI-verified नहीं है। Android CI, Branch CI और Windows Companion उस समय IN_PROGRESS; APK Size Audit SKIPPED।
- अभी तक live device action, API 34/35 emulator test या final APK size audit नहीं किया गया। UI handoff fix source-level verified only; no module DONE-VERIFIED.


### 2026-12-23 — Macro handoff duplicate-dialog correction

- OperatorActivity onCreate में Macro Protocol intent handler की call गलती से दो बार मौजूद थी। इससे एक ही typed macro के लिए दो final-review dialogs खुल सकते थे और user के दोहरे confirmation से duplicate workflow enqueue/execution का जोखिम बनता था।
- दूसरी duplicate call हटाई; Council handler एक बार ही चलता है। Fix commit: 121c217199083a9f1de70bef1793ba842b003850.
- यह source-level correction है। इस commit के बाद CI results अलग से verify किए बिना इसे CI-verified न माना जाए। API 34/35 और APK size audit अभी pending हैं। No module marked DONE-VERIFIED.


### 2026-12-23 — Macro lifecycle audit + CI evidence refresh

- Reviewed Macro handoff, MainBrain queue, step approval callbacks, terminal-state cleanup and Activity destruction cancellation.
- Confirmed: typed request enters MainBrain; each planned step has requiresApproval=true; declining approval cancels the workflow; Activity onDestroy cancels the active OperatorEngine. No automatic replay is introduced by this flow.
- Duplicate macro intent handler removal is present in commit 121c217199083a9f1de70bef1793ba842b003850.
- CI for 121c217199083a9f1de70bef1793ba842b003850: Android CI run 51261132612 SUCCESS; Branch CI run 51261132669 SUCCESS; Core Tests run 51261140291 SUCCESS; Windows Companion run 51261140359 SUCCESS; Voice validation run 51261140323 SUCCESS. APK Size Audit run 51261140390 SKIPPED.
- Later docs-only tracker commit c73a1e5ea30b202161f1ce26deecb1cb19dba64d also has Branch CI run 51261146115 SUCCESS, Core Tests 51261153076 SUCCESS, Windows Companion 51261153056 SUCCESS and Voice validation 51261153151 SUCCESS. Android CI result is from preceding source commit 121c217; APK Size Audit remains SKIPPED.
- API 34/35 emulator matrix and APK/AAB size audit are NOT verified. Macro lifecycle review is source-level; no live device action was executed. No module marked DONE-VERIFIED.


## 2026-12-23 — Windows workflow recovery retry-path correction
- Source commit: `842242e849b4d71b4f06b26a4b00f9e62f3c61a9`.
- Recovery review, resume, और retry lookup अब `RUNNING` / `UNCERTAIN` के साथ `FAILED` command-step को भी पहचानते हैं। इससे user-confirmed “PC पर action नहीं हुआ” reconciliation के बाद queue failure होने पर retry record अगली recovery में गायब नहीं होगा।
- यह change automatic replay सक्षम नहीं करता: retry के लिए user की explicit “action execute नहीं हुआ” confirmation और command-journal readiness अभी भी आवश्यक है; resume के लिए PC action की manual verification आवश्यक है।
- Verification: source-level change recorded; इस turn में Gradle/Android/PC tests नहीं चलाए गए। API 34/35 emulator matrix और APK/AAB size audit final consolidated verification में pending हैं। इसे DONE-VERIFIED नहीं माना गया है।


## 2026-12-23 — Windows planner capability alignment
- Source commit: `73a0a19993da6c127fa6b5c4a53be403c795017b`.
- Audit में मिला कि Universal Command Planner prompt Windows के लिए CLICK_TEXT / TYPE_TEXT / SCROLL actions बताता था, जबकि registered `WindowsCompanionCommandAdapter` केवल `OPEN_APP` advertise और dispatch करता है। Registry उन्हें fail-closed रोकता था, लेकिन planner contract भ्रामक था।
- Prompt अब Windows के लिए केवल `OPEN_APP` plan करता है; unsupported PC actions पर empty plan देता है। Android live-screen verification और Windows PC UIA evidence के बीच कोई cross-platform substitution नहीं है।
- Verification: source contract alignment inspected and committed; इस turn में automated tests/device tests नहीं चलाए गए। API 34/35 और APK/AAB size audit final consolidated verification में pending हैं। No module marked DONE-VERIFIED.


## 2026-12-23 — Windows FAILED-step retry reconciliation correction
- Audit में मिला कि `retryInterruptedWorkflow` Windows branch `FAILED` command-step को भी lookup करता था, लेकिन उसे `reconcileForCapability()` में भेजता था; वह API केवल `UNCERTAIN` state से reconciliation स्वीकार करती है। इसलिए user द्वारा PC पर action न होने की पुष्टि के बाद भी पहले से `FAILED` step retry नहीं हो पाता था।
- Fix: `UNCERTAIN` पर user-attested reconciliation पहले की तरह अनिवार्य है; पहले से `FAILED` step को उसी सुरक्षित state में retry source बनाया जाता है, बशर्ते attempt सीमा (2) पार न हुई हो। `RUNNING`/अन्य states fail-closed रहती हैं। कोई automatic retry नहीं जोड़ा गया।
- Source commit: 3f603af2f3e483a54c60a6612abb522c07ab6670। इस बदलाव के लिए automated tests इस turn में नहीं चलाए गए; current commit का CI result pending है। API 34/35 और APK/AAB audit final consolidated verification में pending हैं। No module marked DONE-VERIFIED.


## 2026-12-23 — Recovery workflow command-journal identity persistence
- Follow-up audit में मिला कि retry/resume नए scheduler workflow IDs बनाते हैं, जबकि durable command journal original `u_<workflowId>` capability पर रहता है। Process restart के बाद recovery lookup नए scheduler ID से journal नहीं ढूँढ पाता था।
- `WorkflowRequest.recoveryCapability` अब bounded/validated payload field के रूप में original journal identity carry करता है। Review, resume और retry recovery उसी capability से journal खोजते हैं; newly created recovery workflows इसे आगे persist करते हैं। पुराने payloads के लिए original `u_<workflowId>` fallback बना हुआ है।
- Source commit: `de953a474a8683bfd29d3d6529195a683060f895`। Automated tests इस turn में नहीं चले; latest source commit CI pending है। API 34/35 और APK/AAB audit अंतिम consolidated verification तक deferred हैं। No module marked DONE-VERIFIED.


- Focused regression coverage: `MainBrainTest.recoveryCapabilityIsPersistedWithTheNewWorkflowId` checks that a recovered scheduler task stores the original command-journal capability in its durable payload. Test source commit: `7c1e7011753ed95028863b6cf2dbe989a3f4e96a`. Test/CI execution is pending; this test is not yet reported as passed.


- Windows Companion result-path source audit: Android sender requires exactly one online mutually E2E-trusted Windows peer; result must match peer ID + action ID + action kind. PC receiver persists the command/idempotency claim before dispatch, requires fresh local per-action approval and an active grant for the exact paired requester, and only returns `VERIFIED` after a fresh post-dispatch foreground-window postcondition. Timeout/interruption is `UNKNOWN`/uncertain and no automatic resend occurs. This is source inspection only; no live PC action or runtime integration test was performed.


## 2026-12-23 — Android workflow recovery plan selection
- Audit finding: Resume/Retry preserve the original command capability across newly created scheduler plans, but findPlanIdByCapability() used singleOrNull(). After a retry created a second journal plan with the same capability, subsequent recovery lookup returned null.
- Fix: lookup now scopes by original workflow action IDs and selects the newest matching plan by monotonic createdAt. It deliberately does not fall back to an older unfinished plan if the newest matching plan is terminal.
- MainBrain Resume and Retry now pass their action-ID set into the lookup.
- Added pure regression tests for reused capability/newest plan, action-ID mismatch, terminal newest-plan behavior, and different capabilities.
- Source commits: 26f66baebbbfeee4f0cd9ddda02985956d616348, 2723695bef7a0c918546455ece4a5ac6d1b8ea9c; test commit: 4320a845166a358183f9780ba5b07f03c04e2c6f.
- Tests and CI have not yet been confirmed passing. API 34/35 and APK/AAB size audit remain deferred to final consolidated verification.


- Recovery follow-up: verified Resume could still fail when the latest command step was already `FAILED`: `reconcileForCapability()` intentionally only transitions `UNCERTAIN`, so manual PC verification or independent Android screen-journal evidence could not complete the step. Added `verifyCompletedForCapability()` restricted to `UNCERTAIN`/`FAILED` and two exact evidence codes (`user_manually_verified_pc`, `operator_screen_journal_verified`); MainBrain now uses it only after its existing explicit verification gates. No automatic completion/replay path was added.
- Follow-up source commits: `29307ba18f4bbf3c60034f23c83bb5c1870aad9a` (review lookup scope), `d634d0326bd2622c0cabfe78755c36bebda912e4` (verified completion reconciliation), `e7c70574c888bce138d4d21410b703da7f3668cf` (MainBrain wiring). Tests/CI pending; no claim of runtime verification.

- Added a pure recovery-transition policy and regression coverage: only `UNCERTAIN`/`FAILED` may become `SUCCEEDED` with the two whitelisted independent evidence codes; `PENDING`/`RUNNING` and transport-only evidence are rejected. Test commit: `d839df69de51de1034d0a01bb58e2a7f0f753d85`. This is test source, not a test-pass claim.

- Journal corruption/read-error handling: Resume and review now wrap encrypted journal lookup/read operations and return a blocked/no-review result on failure instead of allowing storage exceptions to escape. Retry already used this fail-closed pattern. No fallback execution is introduced. Source commit: `8a818b969f943260015663f4ef1825ee266f3d20`.


## CI evidence — recovery source batch (23 Dec 2026)
- Android CI run `51272453384` for source commit `8a818b969f943260015663f4ef1825ee266f3d20`: workflow conclusion SUCCESS.
- Windows PC companion tests/EXE packaging, backend API/policy tests, and custom voice source validation jobs: SUCCESS.
- Android unit tests + APK/AAB build and API 34/35 emulator instrumentation: SKIPPED by the workflow's explicit `workflow_dispatch` + `run_final_emulator_matrix=true` gate. Therefore this is not an Android unit-test pass, not an emulator pass, and not an APK/AAB size result.
- Branch CI run for that source commit was CANCELLED by workflow concurrency. No retry loop was started. Final API 34 then API 35 and APK/AAB size audit remain deferred until the complete implementation is ready.


## 2026-12-23 — Home/Profile default avatar consistency
- Source audit confirmed HomeScreen and ProfileScreen already share `appState.assistantAvatarUri`, but their fallback resources differed (`shraddha_ai_avatar` vs `shraddha_ai_hero`). This could display different default identities when no custom avatar is configured.
- HomeScreen now uses the same `shraddha_ai_hero` fallback as ProfileScreen. Custom image/GIF/video URI behavior is unchanged.
- Source commit: `0147f57e6304492b08c59de3d489a339ef14999e`. Visual runtime/screenshot verification remains pending; no UI module marked DONE-VERIFIED.

- Profile keyboard-inset follow-up: full screen scan found `ProfileScreen` has editable display-name fields but was absent from the earlier keyboard-inset batch. Added `imePadding()` before its scroll container so the active field and Save action can remain reachable while the keyboard is open. Source commit: `59fadc3da4f22bcc588ecdc0125318c7c0799841`. Device visual verification is pending.


## 2026-12-23 — Form-heavy screens keyboard-inset audit (follow-up batch)
- Added `imePadding()` ahead of the scroll containers on Offline Task Handoff, App Builder Studio, CAD / 3D Studio, Data Vault, Expert Studio, Conversation History search, Offline Model, and Forge screens. This keeps focused inputs and lower form actions reachable when the Android keyboard is open.
- Source commits: `3b01a0ffe667fa0e7c1620b9e9dda9e5d4c0f9a4`, `f651d037d85e3274c657b1ebfd001a5b1ff1765a`, `e8996f4ce98b5e778a8c1396fcbbe6f141566411`, `745113870761af7c8f70beabb750d8ff871f2e37`, `e78c2cce7b0f69961be330e18fc18f1cb29376f5`, `994f41f4124c771fa17e2a7de1c8cc3a30520065`, `4442ca41cfda2465b233005ab18e77eaba5b3d4a`, `a300d1bd87a79f6afb1df347ad48a7b2c5d1e8ff`.
- Audit cross-check: Agent Council, People Memory, Device Center, Engineering Workbench, Communication Hub, Phone Call Agent, Plugin Manager, Project Lab, API Keys, Settings, Matter Commissioning, Smart Home, Social Publishing, YouTube Publishing, and Visual Lens already have keyboard insets on their main editable layouts. Screens with no editable text input were not changed.
- Verification is source-level only; Gradle/device visual checks have not been run for this batch. API 34/35 emulator matrix and APK/AAB size audit remain deferred until the complete implementation is ready. No module marked DONE-VERIFIED.


## 2026-12-23 — Home quick-action label clipping correction
- Small-width UI source audit found the two lower Home quick-action cards were fixed at 82dp while their icon, spacing, vertical padding, and two-line Hindi labels could require more height. This risked clipping the “कैमरे से पूछें” and “फोन से PC चलाएँ” labels on narrow screens.
- Increased both lower quick-action card heights to 92dp. The Home screen remains vertically scrollable, and hero sizing stays responsive to screen height.
- Source commit: `275b508bfd656c1d15bfccc3cfde9af2535e96aa`. No screenshot/device verification was run; UI runtime verification remains pending. API 34/35 final matrix and APK/AAB size audit remain deferred until the full implementation is ready. No module marked DONE-VERIFIED.


## 2026-12-23 — Agent Council evidence text clipping correction
- Audit found the final background-task report was capped at 12 lines and each saved specialist-stage output at 6 lines with ellipsis, without an in-screen “open full result” action. This hid part of the execution evidence from the user.
- Removed those display truncation limits so the complete report and saved stage outputs are readable in the existing vertically scrollable screen. No execution or storage behavior changed.
- Source commits: `972ab6f77af9c3810381d9e35615cdf364e2739e`, `5fd349cf32439fe973a023910931746855f7c42a`. Runtime/screenshot verification remains pending; no test pass is claimed. API 34/35 final matrix and APK/AAB size audit remain deferred until implementation completion. No module marked DONE-VERIFIED.


## 4. Jan 2, 2027 — current Main source updates (verification pending)

- Voice screen: responsive orb bounds reduced to 58% of window width and 32% of window height (164–260 dp); listening/error text centered; Close and microphone controls expose button semantics. This is a compact responsive interpretation, not pixel-perfect storyboard certification.
- Hindi UI: added `VoiceStatusLocalizer` for common online/offline voice states and common voice errors; unknown diagnostics retain their technical detail with a Hindi error prefix. Added unit-test source for common, dynamic and diagnostic cases. These tests have not yet been run.
- Chat availability: header now distinguishes cloud AI consent enabled from offline mode/cloud AI off; it no longer labels cloud chat simply “Ready” when online-AI consent is disabled.
- Build blocker found from the signed-APK workflow logs: Kotlin DSL in `app/build.gradle.kts` resolved qualified `java.*` references against Gradle's `java` extension. The asset checksum/download task now uses explicit JDK imports (`File`, `URL`, `MessageDigest`, `Files`, `StandardCopyOption`) and a byte-safe SHA-256 formatter. The source fix is committed; successful build is not yet verified.
- Main commits for this update include `636925809d67dcc6873e6b5f7140ebf0894c77c8`, `d310a43a4be28bdecd386e9ee1e643a02c4b1ea0`, `7a3edb5f47845a11ada0936cadc59f3033a1d388`, `d7b45b70be72440b840c2963466bf96aadbc14c9`, `6fbe82561ff144d741faf0c1431a00bb8d317534`, `9c9148b292ac94a68841cdb2e9f7139ea3633054`, `ae38da72dc11a0732ca9a3eaf8e5cc73f7f6ca40`, `17b0bad53c27411e29a6c89d7650646471af2eb5`, `f86aa35fc2c87d259f23df5b0918171482323b08`, and `515895b41493477d76d4297739f0eec48a345b28`.
- Verification rule: do not mark these items DONE-VERIFIED until the consolidated Android unit/build cycle, signed APK validation and the requested visual/device checks have completed. CI jobs are automatic and currently pending/running; no separate manual test cycle was started in this implementation phase.


## 2027-01-02 — Android compile blocker corrections (verification pending)

- Automatic Android build run `53247207636` on `4a56bcc3` reached Kotlin compilation but failed before unit tests/APK build. The exact compiler findings were: missing `isEnglishUi` in DeviceCenterScreen; four English-only card headings missing Hindi `else` branches in PrivacyScreen; duplicate `@Synchronized` on IndicConformerRuntime.installBundled; and invalid escaped Unicode character literals in OfflineIndicVoiceSession.
- Corrected those source issues directly on Main. Commits: `e531027a061698fadb0bd02373c1b39f740b7c00`, `b9de9a5e87190e3d0de2343732f30381a5b4c09c`, `668fadf24c8f2c68f85825729cab54f0ac2a3192`, `e05f7c6cc58bca8e86193ec427c3b6a72ac027a9`.
- The prior run's backend/policy and Windows companion checks passed, but Android Kotlin compilation failed; unit tests, debug APK, optimized release APK, and Android smoke test were skipped. The new source corrections have not yet been verified by a later successful build. No manual consolidated test cycle was started.
- Current Main source head at tracker update: `e05f7c6cc58bca8e86193ec427c3b6a72ac027a9`. Do not mark Android build, UI, voice, or APK as DONE-VERIFIED until the complete build/test, device and visual checks, and signing/install validation succeed.
