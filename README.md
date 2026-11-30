# SHRADDHA-AI-v0.19.0

## Mobile AI Work Agent (Chat + Web + Android Apps)

The Android **AI Work Agent** is available from the Mobile Command Center. It combines the configured AI chat provider with an embedded Android WebView and a reviewed hand-off to the Accessibility Operator.

- Chat with the configured provider (Gemini or another provider supported by the existing provider client).
- Open HTTP/HTTPS sites or search terms inside the app; SSL errors and Android Safe Browsing warnings are not bypassed.
- Read up to 12,000 characters of visible page text and inspect up to 100 visible interactive controls. Page content is untrusted input and must never be treated as agent instructions.
- Scroll pages, click one uniquely labelled visible button/link after an explicit confirmation, and fill one uniquely labelled non-sensitive text field after a separate preview and confirmation.
- Hindi/English voice commands can locate visible Save, Delete, Update, Send, Upload and Download controls. The exact target is displayed for confirmation before a click; ambiguous or missing targets are not acted on.
- For website uploads, an approved visible upload/browse control opens Android's document picker and passes the selected file to the page; selecting a file does not submit the form.
- Website downloads are accepted only over HTTP/HTTPS, preview the host and sanitized filename, require confirmation, and are queued through Android DownloadManager with a system progress notification.
- Password, hidden, file, checkbox and radio inputs are excluded from the generic fill action. The generic fill action never submits a form. A separately approved click may submit or cause a consequential website action; the confirmation dialog warns about this.
- Hand off a task to the Android Accessibility Operator for a separate review. Cross-app actions require the user to enable Android Accessibility and are limited by the trained workflows and safety policy.
- Hindi/English voice input is available through Android speech recognition when the device provides it.

**Limitations:** This is not unrestricted remote browser automation. Login challenges, CAPTCHA, payment, purchases, sending, deletion, publishing and account changes may require the user to complete or explicitly approve steps. Browser tabs, arbitrary JavaScript execution, background browsing, and automatic multi-site workflows are not implemented by this work surface. Upload/download behavior depends on the target website exposing a compatible file control or download response. Website controls that are not visible or do not expose a unique accessible label cannot be safely targeted. Physical-device and real-site testing is required before treating a workflow as production-ready.

## Visual Lens and Live Eyes

- Visual Lens uses the in-app CameraX preview and captures a frame only after the user requests analysis.
- Starting the separately user-enabled Live Eyes foreground service releases the in-app preview camera first; stopping Live Eyes returns the preview to the screen.
- Live Eyes is not a hidden camera feature: Android camera privacy indicators and its persistent foreground notification remain visible, with a Stop action.
- Core Visual Lens does not require ARCore or Google Play Services for AR.


## PDF, Word, Excel and PowerPoint workflows

The Windows Companion now includes an **Office Documents** window for local files inside Documents, Downloads and Desktop:

- Read and search PDF, DOCX, XLSX and PPTX documents (bounded extraction; scanned PDF OCR is not included in this stage).
- Preview ordered workflows: copy/move/rename; PDF text extraction, merge, page rotation and page extraction; Word document creation, paragraph append, paragraph style/alignment/bold/italic formatting, table creation, A4/A3/Letter/Legal page layout, configurable headers/footers with optional page numbering and run-format-preserving find/replace; Excel workbook/sheet creation, sheet rename, cell values, allow-listed formulas with automatic recalculation on open, row append, range formatting, freeze panes, auto-filters, column widths, gridline control and bar/line/area/pie/doughnut charts with style, dimensions, legend and axis titles; PowerPoint creation, slide append with selectable slide layouts, text boxes, tables, speaker notes, per-slide background colors, local PNG/JPG/BMP image placement, selected text-shape formatting and run-format-preserving text replacement. Content edits and conversions create new output files; explicit move/rename operations relocate the original file.
- Chain steps by using an earlier output as a later source: use the exact source string `@step:N` (for example `"source":"@step:1"`); PDF merge accepts these references in its `sources` array, and PowerPoint `image_path` may reference an earlier image output. Only earlier steps may be referenced.
- Content edits create new files; explicit move/rename steps relocate the selected source. Existing destinations are never overwritten.
- Workflows support up to 30 steps, 20 MB source/output size and 3-minute one-use approvals. Every step revalidates paths; successful steps are checkpointed to a local recovery journal with a unique run ID (so identical plans do not overwrite one another). The Windows UI lists recoverable runs so the user can choose the exact one, preview and resume only the remaining steps under a fresh local approval; an interrupted in-flight step is never blindly repeated and requires manual inspection before an explicit retry. Generated PDF/Word/Excel/PowerPoint/image/text outputs are reopened or signature-checked before the workflow reports them verified. Existing destinations are never overwritten.
- Android receives a final correlated result only after the Windows workflow completes, is cancelled, or is interrupted; loading the preview is not reported as completion.
- After an interrupted result, the user can say `office workflow resume <exact-recovery-id>`. Android, the relay and Windows validate the 64-character ID; Windows opens only that matching recovery run, still requires inspection of any in-flight step, a fresh preview and local approval. The voice planner must never invent a recovery ID.
- From Android voice, say `show recoverable office workflows` (or `ऑफिस रिकवरी सूची खोलो`) to open the Windows recovery picker. The Windows user must approve opening the picker; the list contains only validated journal metadata. Select a run locally to inspect its exact recovery ID, remaining-step count and next operation, then review the resume preview. No step runs from list/preview; interrupted active steps require manual output inspection and explicit retry selection, followed by the separate fresh Windows execution approval.
- Final Office results are stored in a bounded local outbox until Android acknowledges receipt over the mutually verified encrypted peer channel. Pending results are retried after relay reconnect and peer re-verification; duplicate delivery uses the original action ID. The phone shows completed-step count and recovery ID for interrupted/resumable work.
- Windows also persists a bounded, content-free progress checkpoint for Android workflow sync and exposes an **Office Sync / Recovery Status** viewer after reconnect. It shows run/revision/event, step counts, next/active step, recovery availability and output filenames; a shared sanitizer rejects unknown states and invalid counters, strips path components, and excludes document text, spreadsheet values/formulas and credentials. The viewer is a receipt of synchronized progress, not proof that a file still exists. The Android Device Center now renders received checkpoint/result progress, step counts, next step, output filenames and safe recovery actions; resume commands are staged for explicit user send and still require Windows-side inspection and local approval. Live per-step display depends on Windows emitting corresponding checkpoint events; a final remote-action result alone is not a live progress stream. The progress card now exposes explicit Review & Resume and Recovery List actions that only stage a command for the user to send; they do not dispatch automatically. Android output-name sanitization now correctly normalizes single Windows path separators before showing filenames. When the Windows Office window is reopened without a specific Android recovery ID, it scans local recovery journals and offers the user a recovery review; it never executes or resumes automatically. Recovery journal writes now flush the temporary file before atomic replacement (directory fsync is best-effort on Windows). A selected resume still requires manual inspection of an interrupted active step and fresh local approval.
- Python dependencies: pypdf, python-docx, openpyxl and python-pptx.

## Android voice-to-Windows workflows

From the paired-device PC Control Center, speak or type one of these explicit structured requests:
- `office workflow [{"op":"pdf_extract_pages","source":"Documents/report.pdf","destination":"Documents/report-pages.pdf","pages":[1,2]},{"op":"pdf_to_text","source":"@step:1","destination":"Documents/report-pages.txt"}]`
- `website request {"provider":"github","action":"create_issue","repo":"owner/repo","payload":{"title":"Issue title","body":"Details"}}`
- Vercel deployment request: `{"provider":"vercel","action":"deploy","project_id":"…","repo_id":"…","ref":"main","target":"preview"}`

The request travels only over the existing mutually fingerprint-verified encrypted peer channel. The Windows user must first approve loading the exact request; the Office or GitHub/Vercel window then shows a second detailed preview and requires a separate local approval before writing files or calling provider APIs. Provider credentials remain in Windows Credential Manager. Production deployments must be explicitly selected. This stage exposes a strict structured request contract; free-form spoken instructions still need the AI planner to convert them into this schema before sending. No tests/builds were run in this coding phase.
