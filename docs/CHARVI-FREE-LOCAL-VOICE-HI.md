# Shraddha AI — Free Local Charvi Voice (Hindi and English)

## What this feature does

- Uses the female Charvi speaker from Oomni Mithi Tiny for Hindi and English speech output.
- The same local voice engine speaks text replies from the online AI session and the offline AI session.
- No Google/Android system TTS fallback, paid TTS API, hosted TTS endpoint, or TTS API key is used.
- Once the voice pack is downloaded, speech synthesis runs locally and continues to work without internet.

## One-time setup

1. Open the Voice screen and expand Offline Voice Library.
2. Tap **Download Free Charvi Voice**.
3. The app downloads about 10.3 MB of compressed ONNX model files and about 6.1 MB of English pronunciation data (about 16.4 MB total).
4. Every model file is checked against a pinned SHA-256 hash. English G2P dictionaries are checked against their pinned Git blob hashes.
5. Use **Listen Hindi** and **Listen English** to audition the installed voice.

The model and dictionary files are stored in app-private storage, not bundled in the APK. A failed download is reported and can be retried; incomplete model staging files are not activated.

## Language and cost boundaries

- Charvi Tiny currently routes Hindi and English; Hinglish is routed through the Hindi voice path, with English words processed by the English G2P frontend.
- Marathi and Sanskrit still need their own compatible local voice packs. The app does not silently substitute a Hindi voice for them.
- TTS is free/local after the initial download. Online AI text generation can still use the configured AI provider and may have its own API or internet costs.
- Offline AI reasoning still requires a compatible local LLM. Installing Charvi provides speech synthesis, not a local reasoning model or a complete offline speech-recognition model.

## Implementation details

- Pinned model revision: Oomni/mithi-tiny, 7015ece3e202cac76dfb12e1c73bf8225570666a.
- Pinned inference/G2P source: NekoSpeak, 758a327e60f99e5849eeaf5910432c73e964a1fc.
- Hindi G2P: local Devanagari-to-IPA frontend with Shraddha-specific pronunciation overrides.
- English G2P: local Misaki lexicons, downloaded and integrity-verified.
- ONNX graphs are unpacked to app cache for inference and released with the engine.
- Third-party license texts and attribution are stored beside the feature assets in app/src/main/assets/mithi_tiny/.

## Verification status

The repository includes:
- Unit tests for Hindi phoneme conversion and bilingual language routing.
- An Android instrumentation test that downloads the pinned pack and runs real Hindi and English ONNX inference.

The API 34/API 35 sandbox suite and audible playback on a physical phone still need to be run. The preview buttons allow the installed Charvi voice to be auditioned; do not assume it meets a subjective young, sweet, melodious preference until it has been heard on the target phone.
