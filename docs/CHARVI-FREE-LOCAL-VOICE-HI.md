# Shraddha AI — Free Local Charvi Voice (Hindi and English)

## What this feature does

- Uses the female Charvi speaker from Oomni Mithi Tiny for Hindi and English speech output.
- The same local voice engine speaks text replies from the online AI session and the offline AI session.
- No Google/Android system TTS fallback, paid TTS API, hosted TTS endpoint, or TTS API key is used.
- Once the voice pack is downloaded, speech synthesis runs locally and continues to work without internet.

## Installation and first use

- The APK build bundles the pinned ONNX model and English pronunciation dictionaries.
- On the first Hindi or English speech request, the app copies the bundled files into app-private storage and verifies every model SHA-256 and dictionary Git blob hash before enabling Charvi.
- This first-use installation does not download voice files or require internet access. Later speech synthesis runs locally.
- If a bundled asset is missing or fails verification, Charvi is not activated; the app reports the failure and uses another available offline speech path.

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
