# Shraddha AI — Windows PC Companion

यह अलग Windows companion, Android Shraddha AI के Device Universe relay से pair होता है।

## Requirements
- Windows 10/11
- Python 3.10+
- Deployed Shraddha relay with HTTPS/WSS
- Android Shraddha AI app में Device Universe से बनाया गया single-use QR / छह-अंकों का pairing code


## Feature-wise installation (modular PC build)

PC companion के core और optional features अलग dependency packs में हैं। सामान्य pairing/secure relay के लिए OCR, screen capture, clipboard, desktop automation या offline LLM packages install करने की जरूरत नहीं है। Optional libraries feature इस्तेमाल होने पर ही import होती हैं।

Core secure pairing/relay:

```powershell
py -m pip install -r requirements.txt
```

केवल जरूरत के अनुसार अतिरिक्त pack install करें:

| PC feature | Install command |
|---|---|
| Browser automation (Edge persistent profile) | `py -m pip install -r requirements-browser.txt; py -m playwright install msedge` |
| Mouse/keyboard/app control | `py -m pip install -r requirements-control.txt` |
| Active-window screenshot, OCR और screen share | `py -m pip install -r requirements-vision.txt` |
| Clipboard transfer | `py -m pip install -r requirements-clipboard.txt` |
| Offline voice commands | `py -m pip install -r requirements-voice.txt` |
| QR pairing camera | `py -m pip install -r requirements-qr.txt` |
| Local GGUF model inference (बड़ा optional runtime) | `py -m pip install -r requirements-offline.txt` |

सभी PC features चाहिए हों तभी `requirements-all.txt` install करें। GGUF model weights इसमें शामिल नहीं हैं; वे PC पर अलग से चुने जाते हैं। Missing optional package होने पर संबंधित feature unavailable रहेगा; core pairing को crash नहीं करना चाहिए।

## Install & run
PowerShell में:

```powershell
py -m venv .venv
.\.venv\Scripts\Activate.ps1
py -m pip install -r requirements.txt
# click_text के लिए Windows UI Automation dependency pywinauto भी requirements में शामिल है
py shraddha_pc_companion.py --base-url https://YOUR-RELAY-DOMAIN --pairing-code 123456 --device-name "Office PC"

# या Android Shraddha AI के QR को PC camera से scan करें
py -m pip install -r requirements-qr.txt
py shraddha_pc_companion.py --scan-pairing-qr --device-name "Office PC"
```

पहली pairing के बाद device credentials Windows Credential Manager में सुरक्षित रखे जाते हैं। अगली बार केवल यह चलाएँ:

```powershell
py shraddha_pc_companion.py
```

Pairing हटाने के लिए:

```powershell
py shraddha_pc_companion.py --forget-pairing

```

Text entry enable करना हो तो `--allow-typing` जोड़ें। Text paste के लिए हर बार PC पर अलग confirmation आएगा।

## Consent & limits
- PC user के स्पष्ट Yes के बिना remote-control permission enable नहीं होगी।
- हर remote-control session के लिए PC पर अलग approval dialog आएगा; approval अधिकतम 5 मिनट का है।
- Tap, swipe, scroll, Back और Desktop actions supported हैं।
- Text paste default में disabled है; enabled होने पर हर paste की पुष्टि जरूरी है।
- Password, login, banking, OTP, PIN और payment जैसे window titles में text paste block किया जाता है। यह heuristic है, perfect detector नहीं।
- App launching, arbitrary shell commands, file access, remote webcam and PC screen streaming इस first bridge में enabled नहीं हैं।
- Windows UAC secure desktop, lock screen, protected apps और elevated windows को control करने का दावा नहीं है।
- Companion बंद करने के लिए Ctrl+C करें; Android से device unpair करने पर access revoke करें।

PC पर control permission को ON रखना तभी चुनें जब यह आपका भरोसेमंद PC हो।


## Optional live PC screen sharing
Install the additional `mss` and `Pillow` dependencies (included in requirements), then run with `--share-screen`. The PC user must confirm sharing locally every session. Frames are JPEG-compressed and relayed only to paired devices in the same Shraddha session; use `--screen-target DEVICE_ID` to target one paired device instead of broadcasting. The stream captures only the active application window and pauses when its title matches password, sign-in, bank, OTP, PIN, payment or credential patterns. If the active window or its geometry cannot be identified, capture fails closed. Title matching is still a best-effort guard: sensitive content shown inside an ordinary-titled window may not be detected; close sensitive windows before enabling sharing. Stop the companion to revoke the stream.


## Active-window OCR and safe file previews

Optional Windows OCR is enabled only when the companion is started with `--allow-ocr`. Install the Tesseract OCR engine separately and install Python dependencies from `requirements-vision.txt` (or `requirements-all.txt`); Hindi OCR additionally requires the Tesseract Hindi language data (`hin`). At runtime the companion checks the installed Tesseract language packs: it uses both English and Hindi when available, gracefully falls back to whichever of those packs is installed, and returns an explicit partial-language status instead of failing the entire OCR request. If neither pack is installed, it reports the exact language-data requirement. Every OCR request requires confirmation in the Windows console and refuses unknown or sensitive active windows. OCR reads only the active window capture, not the whole desktop.

Safe file and Office operations are disabled unless you explicitly set `--file-root "C:\\Users\\YourName\\Documents"`. Every workflow step still requires local PC confirmation. Text/code operations reject path traversal and symlinks, cap listings at 100 entries, search at most 500 files, and cap individual text files at 256 KB. The Independent Brain adapter can list/read/search/write/copy/move supported text/code files, and (when Microsoft Office plus the optional `requirements-office.txt` dependency are installed) read bounded PDF text (unencrypted, up to 100 pages/50 MB), read/write Word `.docx` plus header/footer formatting, create Excel `.xlsx` workbooks, read/write bounded ranges/formulas, and create column/line/bar/pie charts, and read/append PowerPoint `.pptx` slides with selectable layouts (1–11). Writes create a backup before modifying an existing Office file. PDF editing/creation is not implemented by these adapters.

Example:

```powershell
python shraddha_pc_companion.py --allow-ocr --file-root "$HOME\\Documents"
```

Remote OCR and file-preview results are relayed only to the paired requester while its temporary PC-control grant remains active.


## Local offline AI inference (GGUF)

The Windows companion can run a real local language model through `llama.cpp`. Model inference happens on the paired Windows PC; the companion does not call a cloud AI provider for `offline_chat`. Model weights are not bundled in this repository: download a compatible instruct GGUF file yourself and verify its license and source.

Install the optional CPU runtime:

```powershell
python -m pip install -r requirements-offline.txt
```

Start the companion with your local model:

```powershell
python shraddha_pc_companion.py --offline-model "C:\\Models\\assistant-instruct-q4.gguf"
```

The first startup loads the model into memory and may take time. CPU speed and memory depend on the model size and quantization. The Android Devices workspace can send a prompt to the paired PC; the PC console asks for local confirmation before inference. The answer returns over the authenticated, paired-device relay. This is PC-local inference, not Android on-device inference. The model generation itself makes no cloud AI request, but sending a prompt from Android to a paired PC still needs the authenticated device relay network; it is not a fully disconnected phone-to-PC workflow. If no model path is configured, the offline action is unavailable.

The companion binds no inference HTTP port and exposes no unauthenticated local model server.


## OCR privacy and approved-folder search

- Active-window OCR requires `--allow-ocr` and a separate local PC confirmation for each request.
- OCR output is redacted before it is returned to the paired device: credential-labelled lines, nearby value lines, and long numeric identifiers are hidden. This is a defensive filter, not a guarantee that every secret can be detected; avoid OCR on sensitive screens.
- Optional file browsing uses only the folder explicitly selected with `--file-root`. Listing, reading, and text search each require local PC confirmation.
- File search is restricted to text/code formats, skips hidden files and symlinks, and enforces depth, file-count, file-size, result-count, and total-read limits.
- The local GGUF Code Assistant can optionally read one selected approved text/code file as context after a separate PC confirmation; it returns a proposal only and never writes the file itself.\n- Android can request a bounded text/code file create or update inside that root. The PC owner must confirm each write locally; updates require an explicit overwrite flag and create a timestamped backup under the hidden `.shraddha-backups` folder before atomic replacement. Only selected text/code extensions and files up to 256 KB are supported by the legacy remote file panel. The Independent Brain typed adapter additionally supports bounded copy/move and approved Office operations; it still does not execute files or expose arbitrary shell commands.


## Bidirectional Android control and screen viewing

Install the optional camera/preview dependency once:

~~~powershell
py -m pip install -r requirements-qr.txt
~~~

Pair by scanning the QR shown by Android Shraddha AI:

~~~powershell
py shraddha_pc_companion.py --scan-pairing-qr --device-name "Office PC"
~~~

The QR scanner asks for local PC confirmation before opening the webcam. The QR contains a five-minute, single-use invitation; it does not contain a device token. After joining, the PC credentials are stored in Windows Credential Manager.

To request control of the paired Android phone, use its device ID shown in the Android Device Universe peer list:

~~~powershell
py shraddha_pc_companion.py --control-phone ANDROID_DEVICE_ID --phone-action back
py shraddha_pc_companion.py --control-phone ANDROID_DEVICE_ID --phone-action tap --phone-x 0.5 --phone-y 0.5
py shraddha_pc_companion.py --control-phone ANDROID_DEVICE_ID --phone-action type --phone-text "Hello"
py shraddha_pc_companion.py --control-phone ANDROID_DEVICE_ID --phone-action open_app --phone-app "Settings"
~~~

Each command asks the PC user for local confirmation, then sends a short control request. The Android owner must also have Remote Control permission enabled and accept the Android approval dialog. Actions are sent only after both approvals; the companion reports the Android accessibility service's acceptance or rejection. This acknowledgement means the service accepted/rejected the request, not that the app's business task was independently verified. Main-phone-only mode may block a PC member from initiating control.

To view an Android screen stream on Windows, start the companion with:

~~~powershell
py shraddha_pc_companion.py --view-phone-screen
~~~

On Android, enable Screen sharing in its permissions, select the paired PC, then press Share This Phone Screen and accept Android's system MediaProjection prompt. The PC preview uses the optional OpenCV window; press Q or stop the companion to close it. Sharing is targeted to the selected paired PC, not broadcast to the whole session.

To share the active Windows app window back to Android, use --share-screen; the PC user must separately confirm sharing at startup. Sensitive-looking window titles are excluded, but title matching is only a best-effort guard. Close private windows before sharing.

## File transfer, clipboard, voice commands and recovery

File transfer supports 48 KiB chunks, files up to 100 MiB, a SHA-256 manifest, per-chunk acknowledgements, pause/resume and cancellation. A device must first request and receive the receiver's one-time Documents share approval. Android now provides a SAF file picker, app-private disk-backed receive staging, persisted source/destination URI grants, chunk-index checkpoints, resume after activity/process recreation and final SHA-256 verification. The relay keeps transfer metadata only in memory for up to 30 minutes, so a relay restart or expired transfer still requires a new transfer. Physical Android↔Windows reconnect, interruption and 100 MiB throughput tests remain required before production sign-off.

Windows clipboard sync is a one-shot operation and requires the receiver to approve the Clipboard share request. Install `pyperclip` on Windows:

~~~powershell
py -m pip install pyperclip
~~~

Send the current Windows text clipboard to a paired Android device (replace the device ID):

~~~powershell
py shraddha_pc_companion.py --send-clipboard-to ANDROID_DEVICE_ID
~~~

Receiving clipboard text on Windows asks for a separate local confirmation before copying it. Likely password, OTP, PIN and recovery phrase content is blocked. Clipboard history is not uploaded or retained.

Offline voice control uses a local Vosk model; no cloud speech recognition is used. Install `vosk` and `sounddevice`, download an appropriate Hindi/English Vosk model, then run:

~~~powershell
py -m pip install -r requirements-voice.txt
py shraddha_pc_companion.py --voice-control-phone ANDROID_DEVICE_ID --vosk-model C:\\Models\\vosk-model-small-en-us
~~~

Only allowlisted commands such as `go back`, `go home`, `scroll up`, `scroll down`, and `open app Settings` are accepted. The PC asks for confirmation and Android must separately approve remote control.

Automatic reconnect uses bounded exponential backoff up to 60 seconds. Reconnection reuses the saved pairing token but asks for fresh local sharing/control consent; temporary control grants are not silently restored.

## Android-to-Windows desktop actions

When the paired PC has explicitly enabled remote control, the Android Device Universe can request these additional actions. The PC user must still approve each action locally, and the Android side must have the active paired-device control grant:

- **App launcher:** allowlisted Notepad, Calculator, Paint, Explorer, Task Manager, Settings, Edge, Chrome, PowerShell and Terminal. Arbitrary shell commands and arbitrary executable paths are not accepted.
- **System control:** lock workstation, volume keys and supported display brightness controls. Shutdown/restart are deliberately not exposed.
- **Media control:** play/pause, next/previous track, volume up/down and mute.
- **Screenshot AI:** save a JPEG of the active window under Pictures/Shraddha AI Screenshots. Unknown or sensitive-looking window titles are blocked. OCR remains a separate action and requires --allow-ocr.
- **Clipboard transformations:** trim, uppercase/lowercase, collapse whitespace and remove blank lines. Likely credential content is rejected; the PC user confirms returning the transformed text. Clipboard history is not collected or retained.
- **Web search:** live DuckDuckGo HTML search; requires internet access and returns a small bounded set of results.
- **Code assistant:** uses only the configured local GGUF model (--offline-model); it does not silently switch to a cloud provider.

These are bounded desktop actions, not unrestricted remote administration. App launch success is reported as a launch request, not proof that the app finished loading. Screenshot capture and OCR operate on the active window only. Display brightness depends on compatible hardware and the optional screen_brightness_control package. Web search depends on the external search service being reachable. The Android UI exposes the supported actions, but a real paired Windows PC test is still required before describing end-to-end operation as production verified.


## Independent Brain workflow handoff (Android → Windows)

The Device Center can send a versioned Shraddha Independent Brain plan over the already paired, mutually fingerprint-verified E2E channel. The Windows companion validates the plan, stores its workflow journal using Windows DPAPI under the current user's Local AppData, and enforces dependency order, exact-step approval, pause/resume/stop and interrupted-run recovery.

The companion asks the PC owner to accept the handoff and separately confirm the plan and each ready typed action. The dispatcher executes only an explicitly registered capability handler; it has no shell/eval or arbitrary-plan-text fallback. Each handler reports a bounded receipt before the workflow advances. Interrupted RUNNING workflows become NEEDS_REVIEW and are never replayed automatically.

The Android and Windows protocol schema is version 1. Keep independent_brain_protocol.py synchronized with app/src/main/java/in/shraddha/ai/core/brain/BrainInteropProtocol.kt. DPAPI is required; the Windows workflow store refuses plaintext fallback.


## Official account integration setup (Windows Credential Manager)

Install the optional credential helper dependency:

```powershell
py -m pip install keyring
```

Run the local setup helper. Secrets are entered with hidden input and saved to the current Windows user's Credential Manager; they are not written to the workflow plan or repository:

```powershell
py configure_account_integrations.py
```

Configure only the providers you have enabled:

- **WhatsApp Cloud API:** Meta app + WhatsApp Business Account, approved phone number, permanent/long-lived access token with the required WhatsApp messaging permission, and Phone Number ID.
- **Instagram Graph API:** eligible professional Instagram account linked to a Facebook Page, Meta app/token with the required publishing and comment permissions, and Instagram User ID. Personal-account password login and cookie scraping are not supported.
- **Microsoft Graph email:** Entra app registration with delegated Mail.Send permission and a refresh token granted by the account owner.
- **Gmail:** Google OAuth client with Gmail send scope and an owner-authorized refresh token.

The helper stores provider credentials under the service names used by the adapters. OAuth refresh tokens are sensitive; configure them only on the trusted Windows PC. Revoking the provider grant or deleting the matching Windows Credential Manager entry disables that integration. No account is connected automatically by installing Shraddha.

Instagram likes are not exposed as a supported official Graph API action. The `instagram.like_post` capability opens one validated Instagram post/reel URL in the dedicated authenticated Edge profile and asks the local PC operator to click Like manually; it never automates the Like control. The operator types `LIKED` after clicking or `ALREADY_LIKED` if no click was needed. WhatsApp Cloud API acceptance (wamid) is not proof of delivery; configure the backend Meta webhook described in backend/README.md to receive sent, delivered, read and failed events. The Android Device Center can query that webhook receipt by wamid using the signed-in Firebase owner session and the configured HTTPS gateway; the PC workflow result and provider delivery receipt are displayed separately. Email API acceptance is also not proof that the recipient displayed or read the message.

## Independent Brain Android ↔ Windows handoff

The Windows companion now accepts the version-1 Independent Brain envelope only inside the authenticated end-to-end encrypted task-handoff message. It validates the shared schema, journals plans with Windows DPAPI, enforces ordered dependencies and exact-step approval, and recovers interrupted workflows to manual review rather than replaying an uncertain side effect.

The typed capability boundary is in `independent_brain_dispatch.py`. It intentionally has no shell, eval, or arbitrary-command fallback. Built-in adapters are registered for persistent-profile browser workflows, approved-folder text/PDF/Office file operations, one-post authenticated Instagram UI actions, and official WhatsApp Cloud, Instagram Graph, Microsoft Graph and Gmail API operations. A capability is dispatchable only when its exact handler is registered, the step is currently ready, required local configuration exists, and the local Windows user confirms that exact step. Unsupported capabilities are safely reported as unavailable instead of being falsely marked executed.

Workflow lifecycle and recovery are available in `independent_brain_workflow.py`: start, approve, pause, resume, stop, reconcile interrupted side effects with target-side evidence, and resume only after manual review. The encrypted Android/Windows transport also carries expiring pause, resume, stop, start, approval, inspect, and recovery-control requests. Android stores the last-known Windows workflow ID, paired-peer binding and bounded step-result snapshot in its encrypted feature store, so the Device Center can restore the controls after an Android process restart and request a fresh Windows INSPECT snapshot. Windows remains the source of truth. Every state change is shown to the local Windows user for confirmation. Remote reconciliation cannot assert that an external action completed: the Windows user must inspect the target and supply target-side evidence locally.

**Important:** this is implementation work, not a claim of production completion. Android build, Python packaging, real paired-device E2E, DPAPI-on-Windows, and adapter-specific outcome verification have not been run in this coding phase. Keep real device/account testing for the final validation phase.


## Independent Brain: concrete Windows and account adapters

The Windows Independent Brain dispatcher now registers these typed adapters (they still require the exact ready step, the Windows operator's per-step confirmation, and a configured capability):

| Capability | Instruction fields | Effect |
|---|---|---|
| `browser.open_url` | `url=https://...` | Opens an HTTPS page in the Windows default browser |
| `browser.login_setup` | `url=https://...` | Opens the dedicated Edge profile for manual sign-in/MFA; credentials are never read by Shraddha |
| `browser.read_page` | `url=https://...` | Reads bounded visible page text from the dedicated Edge profile |
| `browser.click_text` | `url=https://...`, `target=exact visible text`, expected postcondition | Clicks one uniquely matching visible text element and checks the expected visible result |
| `browser.fill_field` | `url=https://...`, `target=exact label`, `value=...` | Fills one uniquely labelled field and reads the value back without submitting |
| `browser.submit_form` | `url=https://...`, one to ten `fieldN=label` / `valueN=value` pairs, `submit=exact button label` | Fills one to ten labelled fields and submits one uniquely labelled button in the same confirmed step |
| `browser.download_file` | `url=https://...`, `target=exact download link text`, `destination=relative-file` | Downloads at most 100 MB into the approved folder |
| `browser.upload_file` | `url=https://...`, `target=labelled file input`, `path=relative-file`, `submit=button label` | Uploads one approved file and submits the labelled form; expected outcome is checked |
| `windows.files.list` | `path=relative-folder` | Lists up to 100 entries under the explicitly configured `--file-root` |
| `windows.files.create_folder` | `path=relative-folder` | Creates a folder under the approved root without overwriting |
| `windows.files.read` | `path=relative-file` | Reads a bounded text/code file and returns a digest plus preview |
| `windows.files.search` | `path=relative-folder`, `query=text` | Searches bounded text/code files under the approved root |
| `windows.files.write` | `path=relative-file`, optional `overwrite=yes`, then a `content:` line and file body | Atomic bounded text/code write; existing files get a backup |
| `windows.files.copy` | `source=relative-file`, `destination=relative-file` | Copies a supported file without overwriting an existing destination |
| `windows.files.recycle` | `path=relative-file-or-folder` | Moves an approved item to the Windows Recycle Bin, not permanent deletion |
| `windows.files.move` | `source=relative-file`, `destination=relative-file` | Moves/renames a supported text/code/PDF/Office file; existing destination is never overwritten |
| `office.pdf.read` | `path=relative-file.pdf` | Extracts bounded text from an unencrypted PDF |
| `office.word.read/write` | `path=relative-file.docx`, writes also use `content:` | Reads or creates a Word document |
| `office.word.header_footer` | `path=relative-file.docx`, optional `header=` and/or `footer=` | Updates headers and footers in all sections |
| `office.excel.create_workbook` | `path=relative-file.xlsx`, optional `sheet=Sheet1`, optional `overwrite=yes` | Creates a macro-free workbook in the approved folder |
| `office.excel.read/write` | `path=relative-file.xlsx`, `sheet=`, `range=`, writes also use `values:` | Reads formulas/values or writes bounded cell ranges |
| `office.excel.create_chart` | `path=relative-file.xlsx`, `sheet=`, `range=`, `chart_type=column/line/bar/pie`, `title=` | Creates a chart from a bounded range |
| `office.powerpoint.read/append_slide/add_layout_slide` | `path=relative-file.pptx`, writes also use `title=`, `body:` and optional `layout=1..11` | Reads slide text or appends a slide with a chosen layout |
| `whatsapp.send_text` | `to=E.164-number`, `text=message` | Sends a free-form message within the permitted WhatsApp service window |
| `whatsapp.send_template` | `to=E.164-number`, `template=approved_name`, optional `language=en_US`, optional `params=value1|value2` | Sends a pre-approved WhatsApp message template |
| `instagram.like_post` | `url=https://www.instagram.com/p/...` or `/reel/...` | Opens one post in the dedicated Edge profile and requires the Windows operator to Like manually and confirm; no automated click |
| `instagram.comment_on_media` | `media_id=...`, `text=comment` | Posts a comment through Instagram Graph API where the connected account has permission |
| `instagram.comment_on_owned_url` | explicit owned post/reel `url=` and `text=` | Resolves a permalink among the connected account's media, then comments through Graph API |
| `instagram.publish_image` | `image_url=https://...`, optional `caption=...`, optional `media_type=FEED/STORIES` | Validates a public HTTPS image URL, waits up to 30 seconds for Meta's media container to report `FINISHED`, then publishes through Instagram Graph API; timeout/error stops before publish |
| `email.send_graph` | `to=...`, `subject=...`, `body=...` | Sends mail through Microsoft Graph `/me/sendMail` |
| `email.send_gmail` | `to=...`, `subject=...`, `body=...` | Sends mail through the official Gmail API |

### Chained Office workflows

Office plans can use the same approved file as the next step's input. For example, an Excel request can create a workbook, write a bounded data range, create a chart from that range, and read the saved result:

~~~text
path=annual.xlsx
sheet=Sales
range=A1:B3
create workbook
write values:
Month    Revenue
Jan      100
Feb      120
chart_type=line
title=Annual revenue
create chart then read
~~~

The compiler emits ordered dependencies: workbook creation → cell write → chart creation → read-back. The Windows dispatcher will not run a dependent step until the previous step has a verified receipt. A Word chain can similarly create a document, apply headers/footers, and read back the saved document. Every mutating step still requires its own Windows confirmation.

For account APIs, install the optional Credential Manager integration if it is not already present:

~~~powershell
py -m pip install keyring
~~~

Run `py configure_account_integrations.py` to store provider values in Windows Credential Manager; token entry is hidden and values are never printed (never put tokens in the task plan, source code, command-line arguments, or Android messages):

- WhatsApp: service `ShraddhaAI-WhatsApp`, accounts `phone_number_id` and `access_token`
- Instagram: service `ShraddhaAI-Instagram`, accounts `ig_user_id` and `access_token`
- Microsoft Graph mail: service `ShraddhaAI-MicrosoftGraph`, accounts `client_id`, `refresh_token`, optional `client_secret`, optional current `access_token`, and `expires_at`
- Gmail: service `ShraddhaAI-Gmail`, accounts `client_id`, `refresh_token`, optional `client_secret`, optional current `access_token`, and `expires_at`

Email subjects are validated as single-line header values. Instagram image publishing waits for Meta container processing to finish before calling `media_publish`; an error, unknown state or timeout stops the workflow for review rather than retrying the publish automatically. The tokens must be issued by the official provider and have the required app/account permissions. Microsoft Graph requires delegated `Mail.Send`; Gmail requires the `gmail.send` scope. For automatic Graph/Gmail renewal, also store the OAuth `client_id` and `refresh_token` (plus `client_secret` where the provider requires it); the adapter refreshes expired access tokens and rotates a returned refresh token in Credential Manager. Interactive OAuth consent/sign-in is not yet built into the companion, so obtain those values through the provider's official app setup. WhatsApp requires a configured Cloud API phone number and messaging permissions. Instagram requires an eligible professional account and relevant publishing/comment permissions; Meta token renewal remains the account owner's responsibility.

**Important platform limits:** the official Instagram Graph API does not provide a general-purpose Like endpoint. For one explicit post/reel URL, Shraddha opens the post in the dedicated authenticated Edge profile and waits for the operator to perform Like manually and type `LIKED` (or `ALREADY_LIKED`) in the local companion console; it never clicks Like or automates Instagram engagement UI. Comments and publishing use the official Graph API where the account is eligible. It does not scrape cookies, bypass MFA/CAPTCHA, or run bulk-like loops. Graph API comments/publishing remain subject to account eligibility and Meta permissions. WhatsApp API acceptance is not a delivery receipt. The backend now accepts Meta-signed WhatsApp Cloud status webhooks and stores monotonic `sent`, `delivered`, `read`, and `failed` events; configure the webhook and backend credentials described below before relying on those states. Microsoft Graph `sendMail` acceptance is not proof the recipient read the email.

Browser operations use a dedicated Shraddha Edge profile under the current Windows user's Local AppData; sign in to websites manually in that profile first. The profile persists cookies between adapter calls. Every navigation, page read, exact-text click, field fill, and form submission is a separate workflow step with a separate Windows confirmation. Form submission combines up to ten exact labelled fields and one exact button in one step because the browser page is reopened for each operation. The automation refuses non-HTTPS URLs and blocks page titles/URLs that look like sign-in, payment, banking or credential screens. Browser file upload/download capabilities are registered only when `--file-root` is configured; uploads and downloads are capped at 100 MB. It does not solve CAPTCHAs, bypass MFA, extract browser cookies, or run arbitrary page JavaScript. Complex dynamic forms, arbitrary DOM scripts and PDF editing still need dedicated adapters.



### WhatsApp Cloud delivery-status webhook

Configure the Meta App's WhatsApp webhook callback as:

`https://YOUR_PUBLIC_BACKEND/api/webhooks/whatsapp/cloud`

Subscribe the WhatsApp Business Account webhook to the `messages` field. Set these backend environment variables (never put their values in a workflow prompt or commit them):

- `META_APP_SECRET`: the Meta App Secret used to validate `X-Hub-Signature-256`
- `META_WEBHOOK_VERIFY_TOKEN`: a long random verification string entered both in Meta's webhook setup and backend configuration
- `FIREBASE_SERVICE_ACCOUNT_JSON`: service account JSON for durable Firestore status storage
- `GATEWAY_TOKEN` and the configured message-sender owner identity: required for authenticated status lookups

Meta's GET verification challenge is checked against the verify token. POST events are accepted only with a valid HMAC-SHA256 signature over the raw request body. Duplicate/out-of-order events are handled idempotently; a later stale event cannot downgrade a confirmed read receipt. Statuses are keyed by the provider's `wamid`, and a status lookup is available at `POST /api/whatsapp/cloud/status` with `{ "messageId": "wamid..." }` through the authenticated gateway. Before webhook configuration and an actual callback are observed, a send result means **accepted by the API only**, not delivered or read. This webhook endpoint is for Meta WhatsApp Cloud API events; it is separate from the existing Twilio status callback.

### Structured Windows workflow examples

These are examples for the Android Independent Brain command box. Keep the fields on separate lines where shown; the Windows compiler refuses missing targets rather than guessing.

~~~text
WhatsApp send
to=+919876543210
text=नमस्ते, मैं शाम 6 बजे पहुँचूँगा।
~~~

~~~text
Email send
to=person@example.com
subject=Meeting update
body=The meeting is confirmed for tomorrow at 10 AM.
~~~

~~~text
Browser open and read
url=https://github.com
read page
~~~

~~~text
Browser click a specific control
url=https://example.com
click
target=Continue
expected=Welcome
~~~

~~~text
Browser submit a labelled form
url=https://example.com/contact
submit
field1=Name
value1=Indra
field2=Email
value2=person@example.com
submit=Send
expected=Message sent
~~~

~~~text
Instagram like one post
url=https://www.instagram.com/p/POST_CODE/
~~~

~~~text
Instagram comment on permitted media
media_id=123456789012345
text:
A thoughtful comment from my connected professional account.
~~~

~~~text
Instagram publish my image to story
image_url=https://cdn.example.com/public-image.jpg
caption=An update from today.
~~~

~~~text
Windows file search
path=Projects
query=TODO
~~~

~~~text
Recycle a file
path=Reports/old-draft.txt
~~~

~~~text
Read Word document
path=Reports/summary.docx
~~~

~~~text
Write Word document
path=Reports/summary.docx
content:
Project summary goes here.
~~~

~~~text
Read Excel range
path=Reports/budget.xlsx
sheet=Sheet1
range=A1:F30
~~~

~~~text
Update Excel formulas/data
path=Reports/budget.xlsx
sheet=Sheet1
range=G2:G4
values:
=SUM(B2:F2)
=SUM(B3:F3)
=SUM(B4:F4)
~~~

~~~text
Append PowerPoint slide
path=Presentations/review.pptx
title=Next steps
body:
Confirm owners
Complete implementation
Review results
~~~

The shared Android–Windows Brain envelope limits each step instruction to 2,000 characters and each expected outcome to 1,000 characters; large source files should be transferred into the approved folder first rather than embedded in a plan. A browser click/form submit must include an `expected=` visible postcondition. The workflow only marks that step verified when the expected text appears after the action. Each external side effect is separately confirmed on Windows. The browser uses a dedicated persistent Microsoft Edge profile; run a `login_setup` workflow step once and sign in manually in the Edge window before using authenticated sites. It will not automate passwords, MFA, CAPTCHA, payment or banking screens.

**Account API boundaries:** use `whatsapp.send_text` only within Meta's permitted customer-service window; use `whatsapp.send_template` for an approved template when required outside that window. API acceptance is not delivery confirmation. Instagram Graph supports eligible professional-account publishing and permitted comments, but does not expose a general-purpose Like endpoint for arbitrary posts. “Share” here means publish content to the connected account, not impersonate another user or repost arbitrary posts. Microsoft Graph/Gmail success means provider acceptance, not that a recipient read the email. Graph/Gmail OAuth refresh is implemented when client ID and refresh token are stored; interactive OAuth consent and WhatsApp delivery-status events require the backend webhook configuration below. The account owner must maintain Meta tokens in Windows Credential Manager.

## Recoverable Independent Brain workflows

From the paired Android Device Center, say or type **“show recoverable workflows”** (Hindi: **“रुके हुए workflow दिखाओ”**) and send the command. The Windows companion returns a compact list of paused or interrupted workflows over the authenticated E2E channel. Select one and choose **Preview safe resume** to request a read-only preview.

The preview reports whether recovery is currently safe, which steps still need target-side reconciliation, which steps were confirmed not executed, which non-automatic steps need fresh approval, and the next automatic step if one is eligible. Listing and previewing never execute a workflow step or change its state. A resume still requires a separate Android request and local Windows confirmation. Uncertain outcomes must be reconciled on the Windows target first; a confirmed non-executed action is reset only during explicit resume and all pending approvals are revoked so they must be granted again.

After a companion restart, only a step that was eligible to dispatch is marked as potentially in flight and sent for manual reconciliation. If the workflow was simply waiting for a dependent step's approval, it is restored as **PAUSED** instead; no false interrupted receipt is created, and pending approvals are revoked for fresh approval after resume.
