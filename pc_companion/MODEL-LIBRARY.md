# Shraddha AI PC Model Library

The Windows PC companion includes a local-only model library in **Offline Language Lab → Model Library**.

## Import contract

A pack is a user-selected local folder containing `shraddha-model-pack.json` and every file declared in its `files` map. Example:

```json
{
  "schema": "shraddha-model-pack/v1",
  "id": "hi-asr-provider-release-1",
  "name": "Hindi ASR model",
  "task": "asr",
  "language": "hi",
  "engine": "sherpa-onnx-nemo-ctc",
  "version": "1.0.0",
  "license": "REPLACE_WITH_EXACT_UPSTREAM_LICENSE",
  "source_url": "https://publisher.example/model-release",
  "files": {
    "model.int8.onnx": "64-character-publisher-published-sha256",
    "tokens.txt": "64-character-publisher-published-sha256"
  }
}
```

Replace the example values with real upstream metadata and exact SHA-256 digests. The example is a schema illustration, not a real model or a license recommendation.

- `schema` must be `shraddha-model-pack/v1`.
- `id` is a stable 2–64 character lowercase ID and is also the installed folder name.
- `task`: `asr`, `translation`, `tts`, `llm` or `biometric`.
- `language`: `hi`, `en`, `mr`, `sa` or `pav`. Accepting a metadata code does not mean a runtime exists for it.
- `engine` must be one of: `sherpa-onnx-nemo-ctc`, `indictrans2`, `indicf5`, `piper-vits`, `litert-lm` or `onnx-runtime`.
- `license` must name the exact upstream license; `source_url` must be HTTPS.
- IndicTrans2 translation packs must also declare `direction`: `en-indic`, `indic-en` or `indic-indic`; each direction is activated independently.
- Every regular payload file must appear in `files` with its publisher-published SHA-256. Extra undeclared files, symlinks, traversal paths and executable/script formats are rejected.
- Maximum pack size is 10 GiB and maximum declared file count is 512. Installation also requires a 100 MiB free-space reserve; executable, script and unsafe serialized-code extensions are rejected.

## What the manager does

- Imports only after validating the manifest and every declared file digest.
- Exports a verified installed pack to a portable ZIP and imports that ZIP on another PC through the same manifest, path, size and SHA-256 checks. ZIP traversal, duplicate paths, directory entries, symlinks/special files and oversized archives are rejected.
- Copies to a per-user application-data folder through a staging directory and atomic rename.
- Never overwrites an installed pack ID. Remove the old pack explicitly before importing a replacement.
- Re-verifies files on refresh and before session activation.
- Removes only the selected exact pack ID after a local confirmation.
- Portable ZIP transfer copies model files; it does not synchronize active runtime state, user preferences or chat data between devices. The receiving PC must explicitly import and activate the pack.
- Activates supported model paths only in the current PC companion process environment. It does not write system/user environment variables or auto-download anything.
- ASR, translation and TTS activations are isolated by task family: changing an ASR model does not deactivate the selected translation or TTS model. Selecting a different model within the same family replaces the prior route.
- Removing a pack clears only session variables that still point to that exact pack; it does not clear a newer selection or another task family.
- Runtime activation re-verifies the pack and requires its directory to be an immediate child of the trusted per-user Library root; a valid manifest in an arbitrary folder is not enough.

## Current runtime adapters

| Task | Supported by existing PC runtime | Notes |
|---|---|---|
| ASR | Hindi, Marathi, English | Sherpa-ONNX NeMo CTC; model and matching token files required. Sanskrit/Pawari are not enabled. |
| Translation | Hindi, English, Marathi, Sanskrit | IndicTrans2 needs separate `en-indic`, `indic-en`, and `indic-indic` checkpoints. |
| TTS | Hindi, Marathi | IndicF5 requires a licensed local checkpoint and explicit consent for any reference voice. |
| Piper/VITS TTS | Not connected to PC Language Lab playback | Imported metadata/files may be stored, but this manager does not claim a working PC Piper playback adapter. |
| LLM / biometric | Not activated by this manager | Stored packs are not loaded or executed by the manager. |

Pawari remains unavailable until locality-specific, community-consented data, licensing and native-speaker review are completed. The manager may store a pack whose manifest declares `pav`, but it will not activate an unsupported runtime.

## Trust and licensing limits

A matching SHA-256 proves that a local file matches the digest written in the manifest. It does **not** prove who published the manifest, who owns the model, whether the license statement is true, whether the model is safe, or whether recognition/synthesis quality is acceptable. Obtain digests and license terms from the upstream publisher through an independent trusted channel. Review model-card restrictions, attribution, commercial-use clauses, dataset consent and redistribution terms before use.

The manager never imports Python modules from a pack, invokes model files as executables, installs packages, runs scripts, downloads from `source_url`, or silently falls back to cloud inference. Model activation only supplies local paths to the existing, separately configured runtime adapters.