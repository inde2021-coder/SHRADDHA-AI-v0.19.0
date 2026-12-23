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

## Android voice control for websites and Windows documents

The Android Device Center can route Hindi/English PC commands through the paired, mutually verified encrypted companion link:
- `GitHub kholo`, `open Vercel`, or `website workspace खोलो` opens the visible General Website Workspace at the selected public HTTPS site.
- Repository navigation: `open GitHub repo`, `GitHub issues खोलो`, `open GitHub pull requests`, `branches खोलो` and `GitHub actions खोलो` open the corresponding pages of the configured Shraddha AI repository.
- Vercel navigation: `Vercel dashboard खोलो` and `open Vercel projects` open the signed-in Vercel dashboard entry point. Select the intended project manually before inspecting its deployments or settings.
- `पेज पढ़ो` / `read current page` returns a bounded, redacted summary of the current visible page (title, headings, text, safe links and visible controls). It does not read passwords, OTPs, cookies, browser storage, hidden content or form values.
- Page fact extraction: `extract price from page`, `निकालो date`, `find contact`, or `इस पेज से कीमत तारीख और संपर्क निकालो` extracts only allow-listed price/date/contact/link/heading facts from the already-redacted visible page snapshot. It does not submit forms or inspect hidden data; verify important values on the source page.
- Guarded field entry: `fill field Title with Release notes` or `फील्ड Title में मेरी रिपोर्ट भरो` targets one exact accessible label on a visible text/search/email/URL field or textarea. The physical PC user must confirm the exact label and value locally. Password, OTP, token and other sensitive fields/text are rejected. It only fills the field; it never clicks Submit, Save, Create, Deploy or Merge. Review and submit manually on the website if desired.
- `list files in Downloads` lists one approved workspace folder; `read document Documents/notes.txt` reads supported text formats; `create document Documents/new.txt content ...` creates a new small text document.
- These actions run as sequential, individually approved PC actions and their authenticated results return to Android. A missing/uncertain result stops the workflow; it is not automatically replayed.

The generic browser agent is currently a guarded website workspace, not an unrestricted GitHub/Vercel API operator. It can inspect visible page content, click one exact unique non-sensitive button/link after local confirmation, and fill one exact accessible non-sensitive text field after a separate local confirmation. Field filling never submits a form. It does not yet create GitHub issues/branches/PRs, edit repository files, change Vercel settings, or deploy. Windows document actions are limited to Documents, Downloads and Desktop; only TXT, Markdown, CSV, JSON, LOG and INI are supported for reading/creation. Existing files cannot be overwritten or deleted. A user must sign in manually in Edge.

## General website workspace

The workspace supports up to 30 named website profiles. Use **Save current** to save the current safe HTTPS route, **Open profile** to switch the visible Edge workspace to a saved site, and **Remove** to delete a profile. Profiles store only a label and a validated HTTPS origin/path; query strings, fragments, credentials, cookies and form values are not saved or restored. Opening a profile repeats URL validation and public-IP pinning.

The Windows companion also provides a visible **General Website Workspace** for public HTTPS sites such as GitHub, Vercel and other dashboards. Open it from the companion window, navigate to the site, and sign in manually in Microsoft Edge. **Read current page** extracts visible page text, headings, safe links and visible control labels; it does not read form values, passwords, OTPs, cookies, hidden content or browser storage. **Click exact button/link** requires one unique exact visible label and a separate local confirmation. Sensitive and high-impact labels (including payment, delete, publish, deploy and merge) are blocked in this generic click flow. Re-read the page after an action; a click is not proof that a server-side change succeeded. The browser profile is local under the current Windows user's AppData. This general workspace is currently read/inspect plus guarded exact click; it does not yet provide unrestricted website form editing, repository operations, deployment or merge automation.

## Universal command automation core (issue #131)

The Python companion now contains a training-free intent planner, explicit capability registry, and a durable verified workflow engine:

- `plan_command(command, request_id)` creates structured WhatsApp/email send, Instagram-Reels-like/comment/follow/share and public-HTTPS navigation plans from supported Hindi/English instructions; it does not require an App Training profile for those patterns.
- `CapabilityRegistry` preflights every requested capability before the first side effect. Missing provider/API/UI adapters are reported as unsupported rather than silently downgraded.
- `UniversalWorkflowEngine` re-observes immediately before each action, requires adapter-supplied independent postcondition verification, records per-step metadata in SQLite with durable writes, blocks duplicate idempotency keys, supports cancellation and safe-boundary pause/resume, marks crash-interrupted or unverified mutations UNKNOWN/uncertain, and enforces a per-capability rate limit. `WorkflowContext` supports bounded `${variable}` follow-up references in short-lived session memory only; values are cleared when the browser workspace closes and are never written to the journal. It never blindly retries a send or social mutation.
- An explicit uniquely targeted WhatsApp message plan includes the Send action; a provider adapter must still resolve exactly one recipient and verify the sent state before the engine can return VERIFIED. Instagram batch-like adapters must verify every requested item separately.
- Secrets, OTP/PIN/CAPTCHA text, ambiguous commands and out-of-range batch counts are rejected. The planner does not bypass account login, permissions, CAPTCHA, 2FA, provider policies or OS controls.

**Integration boundary:** this is the Python planning/registry/execution foundation, not a claim that every provider or Android Accessibility adapter is already connected. Only capabilities with a registered adapter can execute. The visible General Website Workspace is now wired to a guarded Playwright adapter for redacted page reading, exact unique safe button/link clicks, and exact labelled text-field entry. Click/fill require a local PC confirmation; high-impact labels remain blocked, fields are never submitted, and cross-origin navigation must be opened through the workspace so the origin can be re-pinned. A WhatsApp Web adapter is registered only when the visible workspace is on the official `web.whatsapp.com` origin. It requires one exact visible chat, performs the explicitly requested Send action, and returns VERIFIED only when a new matching message appears, the composer clears, and an outgoing sent-status indicator is present. If the UI changes or the indicator cannot be found, the result is UNKNOWN and must be inspected before any retry. Instagram and email provider adapters are still not connected; their plans are understood but fail capability preflight until an approved adapter is supplied. Provider UI changes and actual account delivery still require sanctioned test-account validation. Do not report a plan as completed unless the adapter's independent verification succeeds.

Run the added tests with:

```powershell
py -3.12 -m unittest pc_companion.tests.test_universal_command_automation -v
```

## Universal command automation core (issue #131)

The Python companion now exposes a training-free Hindi/English planner, an explicit adapter registry, and a durable verified workflow engine.

Supported visible-session actions currently wired into the runtime:
- WhatsApp Web: one exact visible chat/contact, compose, Send, then verify the new message and sent indicator.
- Gmail Web: compose/send to one exact address, reply to one uniquely visible exact sender, or forward the currently open email to one exact address; each path verifies a new Gmail "Message sent" confirmation and forwarding preserves the original body.
- Instagram Web: like exactly the requested first 1–10 visible Reels (verify each Reel individually), comment on the uniquely open post, and follow the exact profile whose URL matches the requested username.
- Facebook/X: publish one explicit text post from a manually authenticated official-origin session after local confirmation, then verify the new post in the provider UI.
- YouTube Studio: upload one approved local video file with explicit title, description, audience (made for kids/not made for kids), and visibility (public/unlisted/private); publication requires confirmation and provider confirmation.
- General HTTPS browser workspace: inspect the current page, open an HTTPS URL on the already-pinned origin, click one exact safe accessible button/link, or fill one exact non-sensitive text field. Browser mutations require local review.
- Explicit multi-step instructions can be separated with semicolons or "then"/"फिर". Short-lived follow-up context supports explicit variables and "same person"/"उसी को" references after a verified recipient action. Context is in-memory only, peer-isolated, expires, and rejects sensitive values.

Safety and completion rules:
- Account sign-in remains manual in the visible browser; no credentials, OTPs, CAPTCHA, or 2FA are collected or bypassed.
- All capabilities are preflighted before the first side effect. Missing adapters are reported as unavailable.
- A mutation is not reported VERIFIED unless the adapter independently observes its postcondition. Ambiguous dispatch becomes UNKNOWN; the engine never blindly retries.
- Workflow idempotency, per-step SQLite journaling, rate limiting, cancellation, pause/resume at verified step boundaries, and crash recovery are implemented. Command text, recipient names, and message bodies are not written to the workflow journal.
- Instagram Story and Reel publishing now have dedicated visible-session adapters; Facebook and X media uploads now have dedicated visible-session adapters alongside text publishing. All four require explicit confirmation, approved local media paths, and provider-visible postconditions; UI drift fails closed. Live sanctioned-account upload validation remains pending. Additional third-party/API workflows outside these wired adapters remain out of scope for this implementation and must be reported unavailable rather than treated as completed.

Run the companion suite with:

```powershell
py -3.12 -m unittest discover -s pc_companion/tests -v
```

## Windows document workspace core

The PC companion now includes a bounded workspace API for listing approved folders and reading/creating small TXT, Markdown, CSV, JSON, LOG and INI documents. It is restricted to Documents, Downloads and Desktop; absolute paths, traversal, symlink escapes, overwrite and deletion are blocked. Reading is capped at 256 KB and creation at 128 KB. These operations are a local capability foundation and are not yet exposed as arbitrary remote Android file commands.

## AKKPS website operator

Open **AKKPS Website Operator** in the Windows companion to launch a visible Microsoft Edge session for the approved AKKPS portal. Sign in manually in Edge; passwords, OTPs and CAPTCHA answers are never read or stored by Shraddha AI. After login, open Runner and use the allow-listed Farmers, Plots, AWD Reports, Profile and Data Sync module buttons. Inspect shows only safe page structure and field labels; dropdown option contents (which may contain farmer names) are not exported, only their counts are retained. A single exact field or a batch JSON map of exact visible labels to text values can be previewed and filled after local confirmation. The entire batch is validated before any field is changed; ambiguous, duplicate, sensitive, file, checkbox/radio, hidden, disabled and unsupported fields are rejected. Batch fill never submits. Submit requires a separate local confirmation and is never treated as saved until the account owner reopens and verifies the record.

From the paired Android device, voice commands include `Open AKKPS`, `Open AKKPS Runner`, `Inspect AKKPS`, and `Open AKKPS Farmers/Plots/AWD Reports/Profile/Data Sync`. Every remote command requires the existing local PC approval and per-action confirmation. The encrypted `akkps_workflow` command kind additionally routes AWD row add/fill, exact autocomplete, map inspection/Draw/Edit, local document/KML attach, separate upload, and same-Plot reopen verification into the same Windows operator. For voice commands, use natural wording such as `akkps awd add Drying events button Add row` and `akkps autocomplete Village search Jabalpur choose Jabalpur`. For typed commands, use `akkps map inspect`, `akkps map verify`, `akkps awd add <section> | <Add button>`, `akkps awd fill {"Exact field label":"value"}`, `akkps autocomplete <field> | <query> | <exact option>`, `akkps map draw <exact button>` or `edit`, `akkps document attach <field>`, `akkps document upload <button>`, `akkps boundary attach <field>`, `akkps boundary upload <button>`, and `akkps boundary reopen <verified-record-id>`. The Windows PC shows the exact payload before execution; file paths are never sent from Android. AWD JSON text is supported up to the bounded remote payload size. KML attachment must be made on the exact Plot page, its filename must contain that Plot ID, and upload rechecks the same field, file name, size and modification time within ten minutes before allowing the upload. Local file selection/upload/reopen has separate confirmations. A reopen fingerprint is only supporting visual evidence and does not independently prove server-side polygon persistence. The browser profile stays under the current Windows user's local AppData and must not be copied or uploaded. If Edge offers to save a password, choose Never unless you explicitly want Edge's password manager to retain it. Only HTTPS on `akkps.ngo` / `www.akkps.ngo` is accepted; the unverified `akps.ngo` lookalike is blocked.

The Windows operator also supports reviewed multi-field form entry: paste a JSON object whose keys are exact visible field labels and whose values are strings, preview all changes, then confirm the batch. This avoids typing every ordinary field separately while keeping attachments, nested repeaters, autocomplete, checkboxes/radios and boundary drawing outside generic auto-fill. Dedicated AWD/autocomplete/document controls and guarded Plot-map Draw/Edit entry points are separate workflows; map vertices are placed or moved by the user on the official AKKPS map, and map activation is never treated as a server save. The Android Main Brain also exposes `open_akkps_runner`, `inspect_akkps_runner` and `get_akkps_runner_inventory`. The native Android Runner is the primary form-entry workflow: it supports Farmer/Plot/AWD field mapping, missing-field checks, explicit submit confirmation and server-response verification. No API key or website password is required by the connector; the account owner signs in directly in the website.

## Verified local Model Library

The Offline Language Lab now includes a **Model Library** tab. It imports a user-selected local pack folder only when the folder contains a `shraddha-model-pack.json` manifest and all declared files match their SHA-256 digests. Packs are staged and atomically copied into the current user's ShraddhaAI application-data directory. Existing pack IDs are never overwritten; removal requires a local confirmation.

This manager does not download models, execute pack contents, install Python packages, or change persistent Windows environment settings. **Use for this session** only supplies verified local paths to the existing PC runtime adapters for the current companion process. Current activation support is limited to Hindi/Marathi/English Sherpa-ONNX ASR, IndicTrans2 translation directions, and Hindi/Marathi IndicF5 TTS. Piper/VITS, LLM and biometric packs may be catalogued/stored but are not activated by this PC adapter. Sanskrit ASR, Pawari ASR/translation/TTS and any unverified model remain disabled.

See [MODEL-LIBRARY.md](MODEL-LIBRARY.md) for the manifest contract, runtime mapping, integrity limits and licensing requirements. A matching manifest digest does not independently authenticate the publisher or prove license rights or model quality.

## Offline Language Lab (optional)

Open **Offline Language Lab** in the Windows companion to use locally installed models for speech-to-text, translation, or consented reference-voice synthesis. This is a separate optional environment; it is not installed into the default companion EXE and does not add model weights to the Android APK.

Install only on a PC that will run the models:

```powershell
py -3.12 -m venv .venv-language
.\.venv-language\Scripts\Activate.ps1
py -m pip install -r pc_companion/requirements-language.txt
```

Configure local model paths before use. The ASR adapter currently allows Hindi, Marathi and English only. Translation allows Hindi, English, Marathi and Sanskrit using three separate local IndicTrans2 checkpoints (English→Indic, Indic→English, Indic→Indic). IndicF5 synthesis allows Hindi and Marathi only and requires explicit permission from the reference-voice owner plus the exact reference transcript. Sanskrit and Pawari remain disabled in these PC adapters until the model artifacts, licenses and real-device quality are independently validated. The runtime never downloads or executes remote model code and never falls back to a cloud provider. The translation source selector also offers Auto for clear Hindi/English/Marathi/Sanskrit text; it refuses mixed or uncertain source text and asks for manual selection. Romanised Marathi containing the shared token “nahi” is kept Marathi when other Marathi markers are present. Auto detection is a conservative hint, not a verified Pawari classifier.

Set model paths locally before starting the companion (never paste private model paths into a public issue):

- `SHRADDHA_ASR_MODEL_HI`, `SHRADDHA_ASR_MODEL_MR`, `SHRADDHA_ASR_MODEL_EN`: local Sherpa-ONNX model files.
- `SHRADDHA_ASR_TOKENS_INDIC` and `SHRADDHA_ASR_TOKENS_EN`: matching local token files.
- `SHRADDHA_TRANSLATION_MODEL_DIR`: root directory containing `en-indic/`, `indic-en/` and `indic-indic/` checkpoints; or set `SHRADDHA_TRANSLATION_EN_INDIC_MODEL_DIR`, `SHRADDHA_TRANSLATION_INDIC_EN_MODEL_DIR` and `SHRADDHA_TRANSLATION_INDIC_INDIC_MODEL_DIR` individually.
- `SHRADDHA_INDICF5_MODEL_DIR`: local licensed IndicF5 checkpoint directory. The runtime refuses implicit model IDs, cache lookup and network downloads; the directory must exist and contain model files.

The optional lab's Python unit tests are included in the PC test suite. A successful unit test does not prove that a user's GPU, model files, microphone or speaker produce acceptable inference; validate each installed model locally before relying on it.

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
