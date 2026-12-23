# Library Module Implementation Status — 2026-12-23

## Work completed in this coding pass

- Added a dedicated Android Library hub reachable directly from Home.
- The hub links to existing canonical screens instead of creating duplicate model stores: IndicConformer offline ASR, Shraddha Piper/VITS voice packs, LiteRT-LM local model import, official library downloads, ML Kit translation and biometric models.
- The hub reads actual app-private ASR and TTS runtime status on Dispatchers.IO; it does not infer installation from catalog labels.
- Added explicit user-controlled removal for Hindi, Marathi and Sanskrit IndicConformer ASR packs. The active recognizer is released before files are removed and cached integrity fingerprints are cleared.
- Added explicit user-controlled removal for imported Hindi, Marathi, Sanskrit and English Piper/VITS packs. Playback is stopped, app-private pack files and recovery/import staging directories are removed, and the committed local pack fingerprint is cleared.
- Existing safety remains: pinned SHA-256 for ASR and Hindi voice archive; per-file manifest digests for imported voice packs; app-private storage; bounded file sizes; no automatic cloud fallback; no automatic execution of downloaded third-party binaries.
- Pawari/Powari remains unavailable for offline ASR/TTS until community-consented speech data, locality provenance and native-speaker review are available.

## Existing capabilities reused (not duplicated)

- Hindi, Marathi and Sanskrit IndicConformer ASR runtime and model download pipeline.
- Piper/VITS voice-pack importer, manifest verification and local playback.
- Hindi Priyamvada archive download flow, gated by the documented private/non-commercial attestation because the ONNX weights' independent licence status is unresolved.
- LiteRT-LM .litertlm manual import and device preflight.
- Official library download browser with explicit confirmation and download history.
- Biometric ONNX model installer with source pins and SHA-256 checks.
- ML Kit English/Hindi/Marathi offline translation screen.

## Remaining blockers — do not mark Library complete yet

1. **English offline ASR:** no selected, licensed, pinned, integrated and evaluated English ASR pack/runtime is enabled in the Android library.
2. **TTS pack supply and licensing:** the runtime accepts Hindi/Marathi/Sanskrit/English imports, but the repository does not provide a verified default voice pack for each language. Hindi Priyamvada's upstream dataset is marked CC BY-NC-SA 4.0 and the ONNX weight licence is not independently established. Do not claim commercial redistribution rights.
3. **Native-language quality:** Hindi/Marathi/Sanskrit ASR and imported TTS require native-speaker intelligibility, pronunciation, latency and device-memory evaluation before release claims.
4. **Pawari:** requires district/locality-specific, consented community speech and text data, licensing review and native-speaker validation. No synthetic model or unverified corpus should be presented as ready.
5. **Cross-platform Library:** the Android hub does not yet provide a unified PC/desktop model-pack manager or a shared install-state catalogue across Android and PC.
6. **Model provenance UI:** official source, revision, licence, file size and integrity details should be displayed per model in the UI rather than relying only on documentation and runtime messages.

## Test policy

No Gradle test, Android instrumented test, APK build, API 34/35 run or device validation was started in this coding pass. These remain deferred until all requested Library coding and integration work is complete, followed by one consolidated validation cycle.