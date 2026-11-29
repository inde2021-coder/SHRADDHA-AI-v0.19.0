# Android offline Shraddha voice-pack format

The Android Piper/VITS runtime imports one language pack from a user-selected folder. It copies the pack into app-private storage and does not download weights or use Android/Google TTS.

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

`voice-pack.json` is UTF-8 JSON. The `files` object must list every payload file other than the manifest itself, using paths relative to the pack root and lowercase SHA-256 hex digests.

```json
{
  "voice_name": "Shraddha",
  "language": "hi",
  "authorized_use": true,
  "license": "Apache-2.0",
  "files": {
    "model.onnx": "<64-character SHA-256>",
    "model.onnx.json": "<64-character SHA-256>",
    "tokens.txt": "<64-character SHA-256>",
    "LICENSE": "<64-character SHA-256>",
    "espeak-ng-data/phondata": "<64-character SHA-256>"
  }
}
```

The example digest placeholders are not valid values. Pack publishers must generate the real SHA-256 values from the exact files being distributed. The importer rejects missing, extra, malformed or mismatched file digests. It also checks the voice name, language, authorization declaration, license label, file sizes and folder limits.

## Trust and licensing

- A manifest hash proves that the imported bytes match the hashes declared in that manifest. It does not authenticate the publisher or independently prove the license.
- Distribute manifests through a trusted project release or provide an independently signed manifest before treating a pack as publisher-authenticated.
- Do not redistribute a voice without permission for the intended commercial/non-commercial use.
- Sanskrit and other low-resource language voices require native-speaker pronunciation and intelligibility review before release claims.
- Pawari remains disabled until community-specific voice data, consent and review exist.
