# Android offline Shraddha voice-pack format

The Android Piper/VITS runtime imports one language pack from a user-selected folder. It copies the pack into app-private storage and does not download weights or use Android/Google TTS.

## Priyamvada Hindi preparation

From the repository root on Windows PowerShell:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\prepare-priyamvada-voice-pack.ps1
```

The script downloads the official sherpa-onnx Priyamvada archive, extracts the model and eSpeak data, renames the files to the Android importer's expected layout, writes a licensing/provenance notice, asks the user to confirm authorized private non-commercial use, and generates the SHA-256 manifest. It does not install the pack on a phone or test playback.

Copy the resulting `Shraddha-Priyamvada-Hindi-Voice-Pack` folder to the phone. In Shraddha AI > Voice, choose Import Hindi Voice Pack and select that folder. Keep the phone on Wi-Fi and ensure at least 500 MB of free storage during import.

## Required folder layout

```text
voice-pack/
  model.onnx
  model.onnx.json
  tokens.txt
  LICENSE
  espeak-ng-data/
    ... licensed eSpeak NG data files ...
  voice-pack.json
```

## Manifest

`voice-pack.json` is UTF-8 JSON. The `files` object must list every payload file other than the manifest itself, using paths relative to the pack root and lowercase SHA-256 hex digests. The script generates these digests from the prepared bytes; never copy example hashes.

```json
{
  "voice_name": "Shraddha",
  "language": "hi",
  "authorized_use": true,
  "license": "CC-BY-NC-SA-4.0 dataset provenance; ONNX weight license not independently verified",
  "source": "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-priyamvada-medium.tar.bz2",
  "files": {
    "model.onnx": "<generated SHA-256>",
    "model.onnx.json": "<generated SHA-256>",
    "tokens.txt": "<generated SHA-256>",
    "LICENSE": "<generated SHA-256>",
    "espeak-ng-data/phondata": "<generated SHA-256>"
  }
}
```

The abbreviated example is illustrative; the real manifest must include every file in `espeak-ng-data/` and all generated hashes.

## Trust and licensing

- The upstream Priyamvada model card identifies the training dataset license as CC BY-NC-SA 4.0. That statement does not, by itself, conclusively establish the license for the trained ONNX weights, speaker consent, or terms for generated audio.
- The repository metadata and dataset license are not interchangeable. Review the [upstream model card](https://huggingface.co/rhasspy/piper-voices/blob/main/hi/hi_IN/priyamvada/medium/MODEL_CARD) and obtain any permission needed for the intended use.
- The preparation script asks the user to confirm authorized private, non-commercial use. This is a user attestation, not legal verification, publisher authentication, or a signed license grant.
- A manifest hash proves that imported bytes match the hashes declared in that manifest. It does not authenticate the publisher or independently prove the license.
- Do not redistribute this pack or use it commercially unless the applicable rights are independently clear.
- Sanskrit and other low-resource language voices require native-speaker pronunciation and intelligibility review before release claims.
- Pawari remains disabled until community-specific voice data, consent and review exist.
