# Shraddha AI Windows PC Companion

This is a separate Windows desktop companion for the Android Shraddha AI app. It joins the same HTTPS relay session and exposes only an allowlisted set of desktop actions.

## Pairing

1. On the Android phone, open **Device Universe** and create the main phone session.
2. Copy the six-digit pairing code (valid for five minutes).
3. Run `ShraddhaAI-PC-Companion.exe` on Windows.
4. Enter the same HTTPS relay URL, a PC device name and the pairing code, then choose **Join & Connect**.
5. On the PC, explicitly enable **Allow remote mouse / keyboard** and/or **Share this PC screen**.
6. On Android, select the Windows PC and request remote control. On Windows, enable **Allow paired-device PC + AKKPS actions** and approve the incoming control request. The PC displays a local approval dialog for every control session and a separate confirmation showing the exact action payload before each remote action executes.

The PC device token is stored in Windows Credential Manager only after the relay accepts the authenticated WebSocket connection. An HTTP pairing response alone is not treated as proof of a valid pairing. The configuration file in %APPDATA% contains only the relay URL, session ID and device ID.

## Controls and safety

- Supported: normalized mouse click, drag/swipe, bounded text paste, Start Menu shortcut launch, open a relative file/folder inside Documents, Downloads or Desktop, show desktop, browser-style back and bounded scroll.
- **Text-based click:** exact, unique visible Button/Hyperlink/Tab/Menu/CheckBox/RadioButton controls can be activated through Windows UI Automation. Ambiguous labels, hidden/disabled controls and unknown/sensitive active windows fail closed.
- **Active-window OCR:** `read screen` / `स्क्रीन पढ़ो` captures only the current non-sensitive window and runs local Tesseract OCR. OCR text is redacted for credential labels and long number strings before being returned over the encrypted peer channel. It is never silently uploaded to a cloud OCR provider.
- `pytesseract` is included in the companion Python requirements; install the Windows Tesseract engine separately. The companion uses both `eng` and `hin` packs when installed, gracefully falls back to either available pack, and reports which language is missing. If neither supported pack exists, OCR returns a setup error.
- Voice commands `open file Reports/summary.pdf` and `open folder Projects` resolve only inside the current Windows user's Documents, Downloads or Desktop. Absolute paths, drive letters, network shares, `..`, symlink escapes and ambiguous matches are rejected. Opening uses the OS file association; it never invokes a shell.
- The agent never executes arbitrary shell commands, PowerShell, scripts or unrestricted file operations.
- **Revoke PC Pairing** asks for explicit confirmation, revokes this device on the relay, and deletes its Windows Credential Manager token. A new six-digit code is required to pair again.
- Screen sharing is off by default and sends JPEG frames only while the local checkbox is enabled.
- Android and Windows now exchange P-256 ECDH public keys through the authenticated relay, derive a session- and peer-bound AES-256-GCM key, and require both users to confirm the same short fingerprint out-of-band before visual sharing. Screen/camera frames use per-peer ciphertext envelopes with monotonically increasing sequence numbers; the relay forwards opaque ciphertext and rejects plaintext JPEG frames. A peer that is not mutually verified receives no visual frames.
- Fingerprint confirmation is not automatic identity proof: compare the exact fingerprint on both devices through a separate trusted channel. If it differs or cannot be checked, reject the peer. Keys are ephemeral and must be verified again after reconnect/restart; the relay does not persist private keys.
- This protocol is source-integrated but still requires Android↔Windows physical-device verification, replay/tamper tests and reconnect tests before production use. WSS alone is not end-to-end privacy.
- Every remote-control session requires approval on the physical PC, and every individual remote action displays its exact validated operation for a separate local Yes/No confirmation. The PC user can disable permission, click Disconnect, or press F12 while the companion window is focused.
- The PC user can choose the virtual desktop (all displays) or an individual monitor for screen sharing and normalized mouse coordinates. The selected monitor is stored locally; changing it affects the next capture/action.
- Android keyboard shortcuts use a strict allowlist (Enter, Escape, Tab, Ctrl+C/F/Z/S/A/V/X, Alt+Tab/Left/Right and Shift+Tab). Arbitrary key names and shell commands are rejected.
- Remote action IDs are deduplicated per peer for a bounded ten-minute replay window; the Windows companion persists the bounded receipt ledger so restarting the app does not immediately reopen replay of accepted actions. If receipt persistence fails, the remote action is rejected. Encrypted receipts carry explicit success/failure state.
- PyAutoGUI's top-left fail-safe is enabled.
- File transfer is bidirectional: use **Send File to Phone** on Windows or **CHOOSE FILE & SEND** on Android. The receiving device must approve the transfer and choose its save location; chunks are E2E encrypted and the final file is SHA-256 verified. The Android transfer screen stores chunk checkpoints and offers Resume / Retry after reconnect.\n- The companion does not capture microphone audio, read files, or silently send messages.

## AKKPS website operator

Open **AKKPS Website Operator** in the Windows companion to launch a visible Microsoft Edge session for the approved AKKPS portal. Sign in manually in Edge; passwords, OTPs and CAPTCHA answers are never read or stored by Shraddha AI. After login, open Runner and use the allow-listed Farmers, Plots, AWD Reports, Profile and Data Sync module buttons. Inspect shows only safe page structure and field labels; dropdown option contents (which may contain farmer names) are not exported, only their counts are retained. A single exact field or a batch JSON map of exact visible labels to text values can be previewed and filled after local confirmation. The entire batch is validated before any field is changed; ambiguous, duplicate, sensitive, file, checkbox/radio, hidden, disabled and unsupported fields are rejected. Batch fill never submits. Submit requires a separate local confirmation and is never treated as saved until the account owner reopens and verifies the record.

From the paired Android device, voice commands include `Open AKKPS`, `Open AKKPS Runner`, `Inspect AKKPS`, and `Open AKKPS Farmers/Plots/AWD Reports/Profile/Data Sync`. Every remote command requires the existing local PC approval and per-action confirmation. The encrypted `akkps_workflow` command kind additionally routes AWD row add/fill, exact autocomplete, map inspection/Draw/Edit, local document/KML attach, separate upload, and same-Plot reopen verification into the same Windows operator. For voice commands, use natural wording such as `akkps awd add Drying events button Add row` and `akkps autocomplete Village search Jabalpur choose Jabalpur`. For typed commands, use `akkps map inspect`, `akkps map verify`, `akkps awd add <section> | <Add button>`, `akkps awd fill {"Exact field label":"value"}`, `akkps autocomplete <field> | <query> | <exact option>`, `akkps map draw <exact button>` or `edit`, `akkps document attach <field>`, `akkps document upload <button>`, `akkps boundary attach <field>`, `akkps boundary upload <button>`, and `akkps boundary reopen <verified-record-id>`. The Windows PC shows the exact payload before execution; file paths are never sent from Android. AWD JSON text is supported up to the bounded remote payload size. KML attachment must be made on the exact Plot page, its filename must contain that Plot ID, and upload rechecks the same field, file name, size and modification time within ten minutes before allowing the upload. Local file selection/upload/reopen has separate confirmations. A reopen fingerprint is only supporting visual evidence and does not independently prove server-side polygon persistence. The browser profile stays under the current Windows user's local AppData and must not be copied or uploaded. If Edge offers to save a password, choose Never unless you explicitly want Edge's password manager to retain it. Only HTTPS on `akkps.ngo` / `www.akkps.ngo` is accepted; the unverified `akps.ngo` lookalike is blocked.

The Windows operator also supports reviewed multi-field form entry: paste a JSON object whose keys are exact visible field labels and whose values are strings, preview all changes, then confirm the batch. This avoids typing every ordinary field separately while keeping attachments, nested repeaters, autocomplete, checkboxes/radios and boundary drawing outside generic auto-fill. Dedicated AWD/autocomplete/document controls and guarded Plot-map Draw/Edit entry points are separate workflows; map vertices are placed or moved by the user on the official AKKPS map, and map activation is never treated as a server save. The Android Main Brain also exposes `open_akkps_runner`, `inspect_akkps_runner` and `get_akkps_runner_inventory`. The native Android Runner is the primary form-entry workflow: it supports Farmer/Plot/AWD field mapping, missing-field checks, explicit submit confirmation and server-response verification. No API key or website password is required by the connector; the account owner signs in directly in the website.

## Offline Language Lab (optional)

Open **Offline Language Lab** in the Windows companion to use locally installed models for speech-to-text, translation, or consented reference-voice synthesis. This is a separate optional environment; it is not installed into the default companion EXE and does not add model weights to the Android APK.

Install only on a PC that will run the models:

```powershell
py -3.12 -m venv .venv-language
.\.venv-language\Scripts\Activate.ps1
py -m pip install -r pc_companion/requirements-language.txt
```

Configure local model paths before use. The ASR adapter currently allows Hindi, Marathi and English only. Translation allows Hindi, English, Marathi and Sanskrit using three separate local IndicTrans2 checkpoints (English→Indic, Indic→English, Indic→Indic). IndicF5 synthesis allows Hindi and Marathi only and requires explicit permission from the reference-voice owner plus the exact reference transcript. Sanskrit and Pawari remain disabled in these PC adapters until the model artifacts, licenses and real-device quality are independently validated. The runtime never downloads or executes remote model code and never falls back to a cloud provider.

Set model paths locally before starting the companion (never paste private model paths into a public issue):

- `SHRADDHA_ASR_MODEL_HI`, `SHRADDHA_ASR_MODEL_MR`, `SHRADDHA_ASR_MODEL_EN`: local Sherpa-ONNX model files.
- `SHRADDHA_ASR_TOKENS_INDIC` and `SHRADDHA_ASR_TOKENS_EN`: matching local token files.
- `SHRADDHA_TRANSLATION_MODEL_DIR`: root directory containing `en-indic/`, `indic-en/` and `indic-indic/` checkpoints; or set `SHRADDHA_TRANSLATION_EN_INDIC_MODEL_DIR`, `SHRADDHA_TRANSLATION_INDIC_EN_MODEL_DIR` and `SHRADDHA_TRANSLATION_INDIC_INDIC_MODEL_DIR` individually.
- `SHRADDHA_INDICF5_MODEL_DIR`: local licensed IndicF5 checkpoint directory. The runtime refuses implicit model IDs, cache lookup and network downloads; the directory must exist and contain model files.

The optional lab's Python unit tests are included in the PC test suite. A successful unit test does not prove that a user's GPU, model files, microphone or speaker produce acceptable inference; validate each installed model locally before relying on it.

## General browser reader

The Windows companion includes an optional **Browser Reader** for user-directed, read-only browsing:

- Open a public HTTPS URL or search the web in a visible Microsoft Edge window.
- Extract the page title, headings, visible text and public links for review.
- Use a separate persistent local browser profile; the user can sign in manually in Edge if needed.
- Do not read form values, fill forms, click controls, upload files or submit records.
- Block non-HTTPS destinations, private/local network hosts, non-standard ports and visible login/security input pages.
- Redact credential-labelled lines and long number sequences from extracted page text.

This is a read-only browser assistant, not a general website automation or account-action tool. GitHub/Vercel changes, publishing and other state-changing operations still require their own explicitly reviewed workflows.

## Windows file workflows and website action approval

The companion now has a **Windows File Workflows** window for bounded, multi-step work inside the current user's Documents, Downloads and Desktop folders:

- Search filenames and read bounded UTF-8 text documents (TXT, MD, CSV, JSON, LOG, XML, YAML and DOCX).
- Preview ordered copy, move, rename, create-folder and new-text-file steps as one plan.
- Require a separate local Windows Yes/No approval before execution; approvals are short-lived, one-use and bound to the exact preview.
- Re-check paths immediately before each step; refuse path traversal, symlink/junction escapes, network/absolute paths and existing destinations. No delete or overwrite operation is exposed.
- Stop the sequence on the first failure and report the outcome of each completed step.

The website_action_gate.py module adds a separate approval boundary for future GitHub/Vercel adapters. It creates a short-lived, one-use approval for an exact action, HTTPS target and payload; it rejects credentials/secrets in payloads and requires the adapter caller to pass the local approval result. It does not itself sign in, deploy, merge, publish or mutate an account. The existing general Browser Reader remains read-only. Provider-specific GitHub/Vercel mutation adapters must be separately integrated before those actions become available.

Example file plan JSON:

```json
[
  {"op":"copy","source":"Documents/report.md","destination":"Documents/report-copy.md"},
  {"op":"create_folder","path":"Documents/Archive"},
  {"op":"move","source":"Documents/report-copy.md","destination":"Documents/Archive/report-copy.md"}
]
```

The file workflow engine is implemented in the Windows companion with an Android paired-device voice entry point. Recovery-list opening, metadata-only resume preview, encrypted progress snapshots and final-result receipt acknowledgements are wired through the peer channel. Physical paired-device end-to-end verification remains pending.

## GitHub and Vercel operator

The **GitHub / Vercel Operator** window adds bounded provider API access:

- Save user-owned GitHub and Vercel tokens through Python keyring into Windows Credential Manager; token fields clear after save. Create least-privilege provider tokens yourself and never paste them into chat.
- Read GitHub repository metadata, issues, pull requests, workflows, deployments and releases (bounded list sizes), plus individual issue/PR records.
- Read Vercel teams, projects, deployments and an individual project.
- Preview GitHub issue creation, pull-request creation and issue/PR comments. The full payload and target are shown before a local Yes/No confirmation.
- Preview Vercel Preview or Production deployment from a GitHub repo ID and ref. Production is never selected implicitly.
- Mutation approvals are one-use, short-lived and bound to the exact target/payload. Provider API errors are surfaced; after an uncertain response, reopen the provider page before retrying to avoid duplicates.

The general Browser Reader remains read-only. A separate **Multi-site Browser Workflow** accepts a user-reviewed plan of up to 30 ordered steps across 1–12 exact HTTPS hostnames: navigate, inspect visible page text, extract an exact label, fill a reviewed non-sensitive field, and click exact visible text. Later steps may consume earlier outputs with `@step:N`; forward references are rejected. Every click/fill requires a fresh local Windows approval. Checkpoints persist after each step, the current safe page URL is restored on resume, and content-free progress events plus final results are synchronized to Android with receipt acknowledgement. Sensitive authentication/payment labels and long number strings are redacted or blocked. Login, OTP, CAPTCHA, file uploads/downloads, arbitrary JavaScript, browser extensions, GitHub merge/delete, repository settings, Vercel project settings and rollback are not automated. The user must sign in manually in the visible Edge profile. GitHub/Vercel tokens remain local to Windows; do not sync them to Firebase or Android. CI validation is in progress; paired physical-device E2E testing remains pending.

## PC hardware agent

The Windows companion includes a separate, allowlisted hardware adapter:

- **Telemetry:** CPU utilization/core count, RAM, battery/charging, mounted disk usage and monitor dimensions.
- **Optional GPU telemetry:** NVIDIA name, temperature, utilization and VRAM via the fixed `nvidia-smi` query when installed.
- **Controls:** Windows master volume and supported display brightness (driver/API dependent).
- **Power:** shutdown, restart and sleep are accepted only after a separate confirmation dialog on the physical Windows PC.
- **Unavailable sensors:** CPU temperature and fan speed are not fabricated; they remain unavailable until a supported vendor/LibreHardwareMonitor adapter is configured.
- **Safety:** no arbitrary PowerShell, shell command, process launch or raw hardware register access is exposed. Remote hardware commands are strictly validated, remain behind the PC remote-control permission, and destructive power actions require local confirmation.

Hardware status is also available from the PC companion's **PC Hardware Status** button. The volume and brightness quick controls are local to the Windows PC. The Android-to-PC voice/UI command surface still needs a paired Android build and physical-device verification before remote hardware control can be considered complete.

## Build from source

Requires Python 3.12 and Windows:

```powershell
py -3.12 -m pip install -r pc_companion/requirements.txt
py -3.12 -m unittest discover -s pc_companion/tests -v
py -3.12 -m PyInstaller --noconfirm --clean --onefile --windowed --name ShraddhaAI-PC-Companion --collect-all keyring pc_companion/agent.py
```

The Windows GitHub Actions workflow builds and publishes the EXE as a separate artifact. The PC companion is not part of the Android APK.


CI verification is run on the work branch for the companion's protocol/action unit tests and Windows executable packaging; this does not replace paired physical-device testing.

## Android Office recovery picker and bounded resume preview

The paired Android voice command `office workflow recoveries` opens the Windows recovery picker after the existing local Windows consent gate. The recovery list and full resume plan stay on Windows. After the Windows user selects a recovery and the local preview is prepared, the companion may send Android a separately encrypted, bounded metadata summary: recovery identifier, state, completed/total/remaining step counts, next operation, and whether manual inspection is required.

The preview contract explicitly excludes document contents, source/output paths, error text, approval tokens and workflow plan JSON. Android validates the matching action ID and paired peer before displaying the summary. The preview is informational only: execution remains disabled until the Windows user separately approves the exact resume plan. If a step was interrupted in flight, manual inspection and explicit retry confirmation remain required. A disconnect is an uncertain outcome; Android does not automatically resend the request.
