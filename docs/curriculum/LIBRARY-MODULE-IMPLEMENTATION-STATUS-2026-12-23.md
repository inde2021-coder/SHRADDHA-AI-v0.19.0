# Library Module Implementation Status — 2026-12-23

## Work completed in this coding pass

- Added a dedicated Android Library hub reachable directly from Home, with real installed-state and integrity details for ASR, TTS, local LLM and biometric models.
- The hub links to existing canonical screens instead of creating duplicate model stores: IndicConformer offline ASR, Shraddha Piper/VITS voice packs, LiteRT-LM local model import, official library downloads, ML Kit translation and biometric models.
- The hub reads actual app-private ASR and TTS runtime status on Dispatchers.IO; it does not infer installation from catalog labels.
- Added a user-triggered refresh action to the hub; status also refreshes automatically when the screen resumes.
- Added checksum-pinned English NeMo Conformer-CTC small ASR alongside Hindi, Marathi and Sanskrit packs. English model/token files are pinned to the sherpa-onnx Hugging Face export revision; NVIDIA model weights are attributed under CC BY 4.0.
- Added explicit user-confirmed removal for Hindi, English, Marathi and Sanskrit ASR packs. The active recognizer is released before files are removed and cached integrity fingerprints are cleared.
- Added explicit user-confirmed removal for imported Hindi, Marathi, Sanskrit and English Piper/VITS packs. Playback is stopped, app-private pack files and recovery/import staging directories are removed, and the committed local pack fingerprint is cleared.
- Added explicit confirmation for biometric ONNX model removal. Deletion is blocked while a local biometric inference engine remains open; the live-engine counter is released only after ONNX sessions close.
- Existing safety remains: pinned SHA-256 for ASR and Hindi voice archive; per-file manifest digests for imported voice packs; app-private storage; bounded file sizes; no automatic cloud fallback; no automatic execution of downloaded third-party binaries.
- Pawari/Powari remains unavailable for offline ASR/TTS until community-consented speech data, locality provenance and native-speaker review are available.

## Existing capabilities reused (not duplicated)

- Hindi, English, Marathi and Sanskrit offline ASR runtime and checksum-verified model download pipeline. English is NeMo Conformer-CTC small; the model and token SHA-256 pins are recorded in the runtime catalogue.
- Piper/VITS voice-pack importer, manifest verification and local playback.
- PC Language Lab ASR runtime remains limited to Hindi, English and Marathi; Sanskrit ASR packs can be stored as metadata but are deliberately not activated until a compatible PC runtime is integrated. PC translation supports Hindi, English, Marathi and Sanskrit with direction-specific IndicTrans2 checkpoints.
- Hindi Priyamvada archive download flow, gated by the documented private/non-commercial attestation because the ONNX weights' independent licence status is unresolved.
- LiteRT-LM .litertlm manual import and device preflight.
- Official library download browser with explicit confirmation and download history.
- Biometric ONNX model installer with source pins and SHA-256 checks.
- PC Model Library now exposes imported pack provenance (license, publisher URL, per-file SHA-256 digests and translation direction), enforces a free-space reserve, rejects executable/serialized-code extensions, and re-verifies copied assets before activation.
- Added on-demand Android-requested PC Library status sharing over the mutually fingerprint-verified encrypted peer channel. The PC asks for local approval before sharing a bounded, path-free inventory; Android validates peer, request correlation, age, schema and every pack field. Only pack name/task/language/version/integrity status is returned; model binaries, paths and file contents are never transferred.
- PC runtime activation is restricted to immediate children of the trusted Library root; ASR, translation and TTS model selections remain independently active, and changing a model replaces only the selected task family's previous route.
- Removing an activated PC model pack clears only environment variables that still point to that exact pack; unrelated active task families and newer model selections are preserved.
- Added portable PC model-pack ZIP export/import. Export verifies the installed manifest and all file digests; import rejects traversal, duplicate paths, directory/special-file entries and oversized archives, then uses the normal staged installer and digest verification. This transfers model files only, not active state or chat data.
- ML Kit English/Hindi/Marathi offline translation screen.

## Remaining blockers — do not mark Library complete yet

1. **ASR quality validation:** English, Hindi, Marathi and Sanskrit models are now wired with pinned digests, but real-speaker WER/CER, accent coverage, latency, memory and microphone behavior still need the single consolidated device-validation cycle.
2. **TTS pack supply and licensing:** the runtime accepts Hindi/Marathi/Sanskrit/English imports, but the repository does not provide a verified default voice pack for each language. Hindi Priyamvada's upstream dataset is marked CC BY-NC-SA 4.0 and the ONNX weight licence is not independently established. Do not claim commercial redistribution rights.
3. **Native-language quality:** English/Hindi/Marathi/Sanskrit ASR and imported TTS require native-speaker intelligibility, pronunciation, latency and device-memory evaluation before release claims.
4. **Pawari:** requires district/locality-specific, consented community speech and text data, licensing review and native-speaker validation. No synthetic model or unverified corpus should be presented as ready.
5. **Cross-platform state sync:** On-demand read-only PC inventory sharing initiated from Android is now implemented with explicit PC consent and encrypted peer authentication. Automatic background sync, shared install/uninstall state, and model-binary transfer into Android are not implemented; PC ZIP export/import remains a separate explicit manual workflow.
6. **Model provenance and licensing:** Android ASR pinned sources/digests and the English CC BY 4.0 attribution are displayed; imported TTS manifest metadata and PC pack provenance are also visible. Publisher identity, exact upstream model-card/license verification and quality evaluation remain manual blockers. A manifest SHA-256 alone is not publisher authentication.
7. **PC model supply:** the PC manager is a secure import/activation layer, not a verified catalogue of ready-to-use downloadable weights. Real upstream model packs still need their publisher-provided manifests and digest pins.

## Test policy

No Gradle test, Android instrumented test, APK build, API 34/35 run or device validation was started in this coding pass. These remain deferred until all requested Library coding and integration work is complete, followed by one consolidated validation cycle.