# Android Indic Speech Runtime Feasibility Audit

Status: Hindi/Sanskrit offline ASR implementation is code-complete on the current integration branch. Build, unit-test execution, and end-to-end Android device validation remain deliberately deferred until the full coding phase is declared complete.

## 1. ASR runtime selected

- Runtime: sherpa-onnx Android artifact, pinned to v1.13.5 through JitPack (the Android-specific Maven coordinate).
- Android API: `OfflineRecognizer` + `OfflineNemoEncDecCtcModelConfig`, matching the IndicConformer CTC exports.
- Audio contract: mono Float32 PCM, 16 kHz.
- Model files are downloaded to app-private storage, written as `.part`, checked against source-controlled SHA-256 pins, then installed. Unpinned artifacts are blocked.
- Hindi and Sanskrit have pinned model digests and the shared tokenizer digest in the current implementation.
- Marathi model digest is not yet independently pinned; its download/load remains blocked.
- No model weights are bundled in the APK.

Sources: sherpa-onnx Android/JitPack documentation; IndicConformer Android model card and Xet file metadata. See links in PR notes.

## 2. Live microphone and Brain routing

The Android implementation now has an explicit offline microphone pipeline:
- User selects Hindi, Marathi, or Sanskrit; the chosen language is not auto-switched silently.
- AudioRecord input is captured by the existing 16 kHz LiveAudioIO layer.
- Speech segments use a bounded primitive PCM buffer, support utterances up to 60 seconds, and close after a configurable silence tail before being sent to the local IndicConformer recognizer.
- A bounded two-segment decode queue prevents silent overwrite; overflow is surfaced to the user. PCM buffers are cleared after use or cancellation.
- SHA-256 verification is cached only against file size, modification time, and the exact expected digest. The recognizer is serialized to prevent concurrent native access races.
- Model download has progress reporting, a 350 MB per-file cap, a 100 MB free-space reserve, partial-file verification, and backup recovery for interrupted replacement.
- Hindi/Sanskrit/English offline command proposals are normalized locally. Explicit app-launch and Home/Back commands are routed to the compact Operator review screen; no device action executes automatically. The microphone stops after a recognized command while the user reviews it.
- Model source, pinned revisions, hashes, and attribution are recorded in `app/src/main/assets/indicconformer/THIRD_PARTY_NOTICES.txt`.
- Recognized text is stored in local chat memory and, when a verified/imported LiteRT-LM model exists, passed to LocalOfflineLlm.
- This offline class has no network client and no cloud fallback.
- If the ASR model is missing or not verified, the service does not start.
- If the local text model is not imported, the transcript is shown and the app explains that a local Brain model is still required.

Still pending as validation (not implementation): Android build verification, execution of the added JVM and device smoke tests, real microphone tests on Hindi/Sanskrit speakers, device memory/latency measurements, and a UI pass across lifecycle edge cases. These checks must be run only after all module coding is complete, per the project workflow.

## 3. Translation feasibility

A small Android-oriented IndicTrans2 ONNX export is available as a technical candidate:
- INT8 encoder/decoder files total about 333 MB, plus tokenizer metadata.
- Its documented language direction is Indic-to-English and the published tested languages are Hindi and Tamil.
- The repository includes a Kotlin/JVM reference implementation, but this is not yet an Android integration or a validated Hindi↔Marathi/Sanskrit translator.
- The larger general IndicTrans2 ONNX export is multi-gigabyte and is not a sensible default APK payload.

Decision: do not silently wire this one-way Hindi/Tamil candidate as a general-purpose multilingual translator. A separate, explicitly selected, direction-aware Android translation runtime and per-language test corpus are required.

## 4. TTS feasibility

sherpa-onnx supports Android VITS/Piper-style TTS. Community Indic packs demonstrate that Hindi/Marathi voices can run locally, but some available MMS voice packs are marked CC-BY-NC 4.0 (non-commercial). A different pack advertises Indic-TTS FastPitch + HiFi-GAN exports, but its per-voice model provenance and licence must be checked before redistribution.

Sanskrit: no verified, appropriately licensed, device-ready voice has been selected in this audit.

Decision:
- Hindi/Marathi: technically feasible to prototype with sherpa-onnx after licence and checksum review.
- Sanskrit: remain clearly unavailable until a verified voice pack is identified.
- Do not replace Shraddha's configured custom voice or use Android/Google TTS as a hidden fallback.

## 5. Release gates

1. Pin the Marathi ONNX model SHA-256 and verify the shared tokenizer hash against the exact pinned repository revision.
2. Run Gradle dependency resolution and `assembleDebug` on CI.
3. Test Hindi and Sanskrit on a real Android phone with airplane mode enabled after download.
4. Test checksum mismatch, missing model, permission denial, service stop, and app background/foreground transitions.
5. Measure peak RAM, download size, real-time factor, and battery use.
6. Integrate translation only after bidirectional language coverage and licence review.
7. Integrate TTS only after per-voice licence review, SHA-256 pinning, and offline playback tests.
