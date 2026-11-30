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


## Universal Website Reader (read-only)

The optional universal reader opens a visible Chromium browser for GitHub, Vercel and other public HTTPS websites. The account owner signs in manually in that browser. It can extract bounded page text, headings, visible links, visible buttons and HTML table rows for review. A separate approval gate can click one exact, unique visible button only after a preview and a local Yes/No confirmation. Submit/form/high-impact buttons additionally require typing the exact `CONFIRM <button label>` phrase. The gate never retries a click automatically; an interrupted click is reported as uncertain and must be checked manually.

Install the companion dependencies and Chromium once:

```powershell
py -3.12 -m pip install -r pc_companion/requirements.txt
py -3.12 -m playwright install chromium
py -3.12 -m pc_companion.universal_website_reader_ui
```

Paste a public HTTPS URL such as `https://github.com` or `https://vercel.com`, sign in yourself if required, then choose **पेज पढ़ें**. Browser profile data remains under the current Windows user's local AppData. The reader does not collect form input values, cookies or browser storage. Local/private-network addresses, non-HTTPS URLs, custom ports and credentials embedded in URLs are blocked; each browser request is checked again to reduce redirect-based access to private hosts. Page output is bounded and common token patterns and email addresses are redacted. Redaction is defensive, not a guarantee that every sensitive value can be detected.

This is a read-only first phase. A separate permission-gated action workflow is required before any GitHub write, Vercel deployment, file upload, form submission or other external mutation can be performed.


## Approved Windows multi-step file workflows

Run the optional local file workflow window from the repository root:

```powershell
py -3.12 -m pc_companion.approved_file_workflows_ui
```

Choose one folder as the workflow root, enter a JSON list of up to 12 steps, preview the exact source/destination paths and source fingerprints, then approve each step separately in a Windows confirmation dialog. Supported operations are `read_text`, `read_document`, `create_text`, `create_document`, `copy_file`, `move_file`, `rename_file` and `make_directory`. Text reading/creation is limited to UTF-8 text formats such as TXT, Markdown, CSV, JSON, YAML, XML, HTML and source files. PDF/DOCX/XLSX reading and creation is supported with bounded local extraction/creation. Copy/move/rename is limited to regular files up to 20 MB.

The workflow rejects absolute paths, traversal, symlinks, paths outside the selected root, unsupported text formats and existing destinations. It does not expose delete, overwrite, arbitrary shell execution, program execution, network paths or remote file access. A source fingerprint is rechecked before each approved step, and a one-time expiring preview token prevents replay. A workflow stops when a step is declined or a source/destination changes. A completed step is not automatically retried.

PDF reading extracts embedded text only; scanned-image OCR is not included. Encrypted PDFs, legacy DOC/XLS and macro-enabled files are not supported. XLSX formulas are returned as formula text and are not recalculated. Document processing is local and does not upload files. PDF creation uses built-in ReportLab fonts; Hindi/Devanagari PDF font rendering is not guaranteed.


### Website action approval boundary

The Website Reader window includes an **अनुमति-आधारित Website Action** section. Enter the exact visible button label and choose **Action Preview** first. The preview binds the approval token to the current page URL, button label and unique visible control. **Approve & Click** asks for a local confirmation. A button associated with a form, a submit button, or a label containing a high-impact operation (for example Create, Merge, Deploy, Publish, Delete, Payment or Send) requires an additional exact typed phrase. The one-time preview expires after three minutes and is consumed before the click to prevent replay.

The gate reports only that a click was dispatched and whether the visible page changed. It does not claim that GitHub/Vercel accepted or completed the operation. After a click, manually inspect the resulting PR/deployment/status before treating the task as complete. If the click times out, the outcome is uncertain: do not retry until the website is checked. Never approve an action you did not request. Password, OTP, file upload and credential inputs are not read by the reader; the user continues to handle sign-in manually.


Both tools are also exposed as separate buttons in the main Windows PC Companion window: **Universal Website Reader** and **Windows File Workflows**. They run locally on the PC; they are not yet exposed as remote Android voice commands.


## PDF, Word and Excel document workflows

The approved Windows file workflow now supports `read_document` for PDF, DOCX and XLSX, and `create_document` for new PDF, DOCX and XLSX files. Both operations are part of the same preview-first, per-step approval workflow. Example read step:

```json
{"operation":"read_document","path":"Reports/quarterly.pdf"}
```

Example DOCX creation step:

```json
{"operation":"create_document","path":"Output/summary.docx","document":{"title":"Quarterly Summary","paragraphs":["Revenue increased during the quarter.","Next step: review regional costs."],"tables":[[["Metric","Value"],["Revenue","125000"]]]}}
```

For XLSX creation, provide `document.sheets` as a list of objects with `name` and `rows` (a list of row arrays). For PDF/DOCX, provide `title`, `paragraphs` and optional `tables`. Existing destinations are rejected; the tool creates new files only.

PDF reading extracts embedded text only; scanned-image OCR is not included. Encrypted PDFs are rejected. XLSX formulas are returned as formula text and are not recalculated. Legacy DOC/XLS and macro-enabled formats are not supported. Document inspection is bounded to 25 MB, 100 PDF pages, 5,000 DOCX paragraphs and a limited number of XLSX sheets/rows/cells. This workflow does not upload documents to a cloud service. The content is processed locally on the Windows PC.


## Hindi / English natural-language file workflows

The Windows File Workflows window accepts one explicit instruction per line (up to 12). Examples:

```text
फाइल पढ़ो Notes/todo.md
copy file Reports/monthly.csv to Archive/monthly-copy.csv
फोल्डर बनाओ Reports/Reviewed
read document Reports/quarterly.pdf
create file Notes/summary.md with content Reviewed by Shraddha AI
rename file Notes/old.txt to Notes/new.txt
```

Choose the selected root folder first. The planner converts only clear, allow-listed instructions into the existing workflow JSON; ambiguous commands are rejected rather than guessed. Review the generated plan, press **Preview Workflow**, then approve every step separately. Delete, overwrite, shell execution, arbitrary program execution and paths outside the selected root remain blocked. Android Device Center can also send a single Hindi/English file-workflow voice/text instruction to the paired Windows PC over the mutually verified end-to-end encrypted peer channel. The PC still requires an active local control grant, a fresh local approval, a user-selected root folder, a plan preview and a separate confirmation for each step. The Android command is not a background or unattended execution path. Multi-line batches remain available in the local Windows UI.


## Android voice control for GitHub, Vercel and public websites

From Android **Device Center → connected Windows PC**, after the PC control session and E2E fingerprint are approved, the voice/text command surface supports:

```text
website start
website open https://github.com
website read
website click Sign in
वेबसाइट खोलो https://vercel.com
पेज पढ़ो
वेबसाइट बटन दबाओ Deploy
```

The Windows PC opens a separate visible browser profile under its local AppData. Sign in manually on that PC; Shraddha AI does not read passwords, OTPs, form values, cookies or browser storage. Only public HTTPS hosts are accepted; private/local addresses and unsafe redirects are blocked. Page text, headings, links and table content are bounded and redacted before being returned to Android.

A click command must match exactly one visible button. Windows shows the exact website, page and button, then asks for local confirmation. Form/submit and high-impact buttons require an additional exact typed phrase. The one-time approval is consumed before click; no automatic retry is performed. A click dispatch or visible page change is not proof that GitHub/Vercel completed a PR, merge, deployment or other server-side operation. Always inspect the resulting website status manually. Downloads, file uploads, arbitrary scripts and form-value extraction are not supported by this voice workflow.


### Main Brain tool routing

The Main Brain tool catalog now exposes the same paired-PC workflows through `control_paired_pc`. When the user asks Shraddha AI to work on a paired PC, the assistant must first call `list_paired_devices`, identify the exact online Windows device (ask the user if more than one is available), then pass the explicit `command` with kind `windows_file_workflow` or `website_workflow`. Android opens Device Center and requests a fresh two-minute PC control grant; only after the PC owner approves does it send the E2E-encrypted command. The Windows-side root selection, page preview, local approvals and no-retry rules remain unchanged. The Main Brain must not invent a file path, website target or button label.


### Pausing and resuming Windows file workflows

If the PC user declines a step, that step is marked skipped and the workflow pauses. Shraddha AI returns a one-time resume token for only the later, unexecuted steps:

```text
resume file workflow TOKEN
फाइल workflow जारी रखो TOKEN
```

The PC user must re-select the same root folder, review a fresh preview and approve each remaining step again. Completed and declined steps are excluded from the continuation; there is no automatic replay. Continuations stay only in Windows companion memory for 30 minutes (maximum 25 pending continuations) and are lost when the companion exits or restarts. If a step fails after execution may have started, the workflow does not issue a resume token; inspect the folder before creating a new plan.
