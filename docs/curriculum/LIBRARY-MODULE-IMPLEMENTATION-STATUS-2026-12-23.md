# Library Module Implementation Status — 2026-12-23

## Work completed in this coding pass

- Added a dedicated Android Library hub reachable directly from Home, with real installed-state and integrity details for ASR, TTS, local LLM and biometric models.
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
5. **Cross-platform state sync:** Android and PC now have their own local libraries, but there is no shared cross-device install-state catalogue or safe model-pack transfer/sync workflow.
6. **Model provenance and licensing:** Android ASR pinned sources/digests and imported TTS manifest metadata are displayed; PC manifest details are visible in its Model Library. Publisher identity, exact upstream model-card/license verification and quality evaluation remain manual blockers. A manifest SHA-256 alone is not publisher authentication.
7. **PC model supply:** the PC manager is a secure import/activation layer, not a verified catalogue of ready-to-use downloadable weights. Real upstream model packs still need their publisher-provided manifests and digest pins.

## Test policy

No Gradle test, Android instrumented test, APK build, API 34/35 run or device validation was started in this coding pass. These remain deferred until all requested Library coding and integration work is complete, followed by one consolidated validation cycle.