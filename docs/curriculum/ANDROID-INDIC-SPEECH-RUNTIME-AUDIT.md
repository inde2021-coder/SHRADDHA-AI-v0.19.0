# Android Indic Speech Runtime Feasibility Audit

Status: English, Hindi, Sanskrit and Marathi offline ASR model wiring is implemented on the current integration branch. English uses a pinned NeMo Conformer-CTC small export; the other Indic packs use their pinned IndicConformer artifacts. Build, unit-test execution, and end-to-end Android device validation remain deliberately deferred until the full coding phase is declared complete.

## 1. ASR runtime selected

- Runtime: sherpa-onnx Android artifact, pinned to v1.13.5 through JitPack (the Android-specific Maven coordinate).
- Android API: `OfflineRecognizer` + `OfflineNemoEncDecCtcModelConfig`, matching the IndicConformer CTC exports.
- Audio contract: mono Float32 PCM, 16 kHz.
- Model files are downloaded to app-private storage, written as `.part`, checked against source-controlled SHA-256 pins, then installed. Unpinned artifacts are blocked.
- Hindi and Sanskrit use pinned model digests and the shared IndicConformer tokenizer digest.
- English uses sherpa-onnx NeMo Conformer-CTC small, pinned to Hugging Face revision `808a1d9d688b060b008b4fb50817e0b1cb51e572`; model SHA-256 `66cfde4ce0b6da9e1a4352e58f0c968f87da23070cf229c81ae0d520cddad2a2`; tokenizer SHA-256 `1adce7866285e6a4aac6208b120d5b8e4302b7cae5f2ae541c343097773fd988`. NVIDIA model weights are attributed under CC BY 4.0.
- Marathi uses the pinned sherpa-onnx `indic-v1` release model and its matching language-specific token file; both exact SHA-256 digests are recorded in the third-party notice and source code.
- No model weights are bundled in the APK.

Sources: sherpa-onnx Android/JitPack documentation; IndicConformer Android model card and Xet file metadata. See links in PR notes.

## 2. Live microphone and Brain routing

The Android implementation now has an explicit offline microphone pipeline:
- User selects English, Hindi, Marathi, or Sanskrit; the chosen language is not auto-switched silently.
- AudioRecord input is captured by the existing 16 kHz LiveAudioIO layer.
- Speech segments use a bounded primitive PCM buffer, support utterances up to 60 seconds, and close after a configurable silence tail before being sent to the local IndicConformer recognizer.
- A bounded two-segment decode queue prevents silent overwrite; overflow is surfaced to the user. PCM buffers are cleared after use or cancellation.
- SHA-256 verification is cached only against file size, modification time, and the exact expected digest. The recognizer is serialized to prevent concurrent native access races.
- Model download has progress reporting, a 350 MB per-file cap, a 100 MB free-space reserve, partial-file verification, and backup recovery for interrupted replacement.
- Hindi/Marathi/Sanskrit offline command proposals are normalized locally. Explicit app-launch and Home/Back commands are routed to the compact Operator review screen; no device action executes automatically. The microphone stops after a recognized command while the user reviews it.
- Model source, pinned revisions, hashes, and attribution are recorded in `app/src/main/assets/indicconformer/THIRD_PARTY_NOTICES.txt`.
- Recognized text is stored in local chat memory and, when a verified/imported LiteRT-LM model exists, passed to LocalOfflineLlm.
- This offline class has no network client and no cloud fallback.
- If the ASR model is missing or not verified, the service does not start.
- If the local text model is not imported, the transcript is shown and the app explains that a local Brain model is still required.

Still pending as validation (not implementation): Android build verification, execution of the added JVM and device smoke tests, real microphone tests on Hindi/Marathi/Sanskrit speakers, device memory/latency measurements, and a UI pass across lifecycle edge cases. These checks must be run only after all module coding is complete, per the project workflow.

## 3. Translation implementation and Android feasibility

Android now exposes a separate ML Kit on-device translation screen for English, Hindi and Marathi. English is the built-in pivot language; Hindi and Marathi model packs are downloaded explicitly and retained for local inference. Translation does not silently fall back to a cloud translator. Sanskrit and Pawari translation are not advertised as supported by this Android screen.

Windows PC Language Lab uses the local IndicTrans2 Transformers adapter with separate `en-indic`, `indic-en` and `indic-indic` checkpoints and supports Hindi, English, Marathi and Sanskrit tags. No network download or cloud fallback is used. Do not silently wire the older one-way Hindi/Tamil candidate as a general-purpose translator.

## 4. TTS implementation and model availability

sherpa-onnx supports Android VITS/Piper-style TTS. Community Indic packs demonstrate that Hindi/Marathi voices can run locally, but some available MMS voice packs are marked CC-BY-NC 4.0 (non-commercial). A different pack advertises Indic-TTS FastPitch + HiFi-GAN exports, but its per-voice model provenance and licence must be checked before redistribution.

Sanskrit: no verified, appropriately licensed, device-ready voice has been selected in this audit.

Android now exposes user-imported Piper/VITS voice-pack profiles for Hindi, Marathi, Sanskrit and English. The offline microphone response path selects the corresponding pack and invokes only the local sherpa-onnx runtime. The user must supply a licensed compatible pack; the repository does not claim that Marathi/Sanskrit voice weights are bundled or quality-validated. Do not replace Shraddha's configured custom voice or use Android/Google TTS as a hidden fallback.

## 5. Release gates

1. Download and verify the pinned Marathi model/tokenizer artifacts on a physical Android device.
2. Run Gradle dependency resolution and `assembleDebug` on CI.
3. Test Hindi, Marathi and Sanskrit on a real Android phone with airplane mode enabled after model/voice-pack import.
4. Test checksum mismatch, missing model, permission denial, service stop, and app background/foreground transitions.
5. Measure peak RAM, download size, real-time factor, and battery use.
6. Integrate translation only after bidirectional language coverage and licence review.
7. Integrate TTS only after per-voice licence review, SHA-256 pinning, and offline playback tests.


## 6. Imported voice-pack filesystem boundary hardening (2026-11-29)
- Voice-pack verification now enumerates bounded entries and rejects symbolic links in the pack root, descendants, and manifest before hashing payloads.
- Every entry's normalized absolute path must equal its canonical path and remain under the canonical approved root, preventing a pack from redirecting checksum reads to external files.
- Runtime/build verification and targeted filesystem regression tests remain deferred until the coding phase is complete.
