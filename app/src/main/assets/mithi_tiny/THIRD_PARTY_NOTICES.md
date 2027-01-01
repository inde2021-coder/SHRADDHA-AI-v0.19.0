# Charvi / Mithi Tiny local voice notices

- Model and ONNX graphs: Oomni, Oomni/mithi-tiny, pinned revision 7015ece3e202cac76dfb12e1c73bf8225570666a. Upstream catalog identifies the model as Apache-2.0. Charvi is the female speaker in the model. Files are SHA-256 verified.
- Mithi inference pipeline, Misaki G2P Kotlin port and tokenizer tables: adapted from NekoSpeak, pinned commit 758a327e60f99e5849eeaf5910432c73e964a1fc, MIT licensed. The English G2P architecture and dictionaries are attributed to hexgrad/misaki; dictionary files are pinned to exact Git blobs and verified using Git blob SHA-1.
- Hindi G2P: original Shraddha Kotlin Devanagari-to-IPA implementation with Shraddha-specific pronunciation tests and roman-Hindi vocabulary; no third-party Hindi G2P source code is copied.
- Not included: eSpeak-NG source or binaries, Google/Android system TTS, hosted TTS, or paid speech APIs.

The full Apache License 2.0 text is included in LICENSE-APACHE-2.0.txt; the NekoSpeak MIT license is included separately.

The Android build packages about 10.3 MB of compressed model files and about 6.1 MB of English pronunciation dictionaries into the APK after checksum verification. On first use, the app copies the bundled files into private storage and verifies them again; no model download is needed on the phone. After successful installation, Hindi and English speech synthesis run locally. Online AI supplies text only; the same local Charvi engine speaks it.
