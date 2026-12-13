# Shraddha AI — Pawari/Powari field collection kit

**Scope confirmed by the user:** Powari of the 36-kul Parmar (परमार) / Powar (पोवार) / Panwar (पंवार) community in Balaghat and Seoni (Madhya Pradesh), Gondia and Bhandara (Maharashtra).

## District profiles

| Profile ID | State | District | Current status |
|---|---|---|---|
| `pawari-balaghat-mp` | Madhya Pradesh | Balaghat | Awaiting community speakers and validation |
| `pawari-seoni-mp` | Madhya Pradesh | Seoni | Awaiting community speakers and validation |
| `powari-gondia-mh` | Maharashtra | Gondia | Awaiting community speakers and validation |
| `powari-bhandara-mh` | Maharashtra | Bhandara | Awaiting community speakers and validation |

These are operational collection labels, not a claim that each district has one uniform or formally classified dialect. Let speakers name their own variety. Preserve intra-district differences.

## Collection rules

1. Recruit consenting adult fluent speakers from each district. Include multiple localities and age bands where feasible; do not let one speaker represent a whole district.
2. Record the speaker's own name for their speech variety and preferred script. Do not force Devanagari or standard Hindi spelling if the speaker prefers another representation.
3. Collect read prompts, natural conversation, question/answer, numbers, names/places, everyday instructions and code-switching. Keep the utterance type labelled.
4. Never normalize local vocabulary into Hindi. Store original transcript and Hindi/English gloss in separate fields.
5. Each recording must have a random record ID. Do not put a person's name, phone number, Aadhaar, or precise home address in filenames or record IDs.
6. Obtain separate explicit consent for transcription, research, public release, commercial model training and voice synthesis. Each permission defaults to **NO**. Voice synthesis is not implied by permission to record speech.
7. Keep raw recordings access-controlled. Public release and model training are blocked until rights are documented and a responsible community reviewer approves the release.
8. Two independent fluent local reviewers must review every transcript. Record disagreement; do not silently choose a spelling or pronunciation.
9. Keep speaker-disjoint train/dev/test splits. A speaker must never appear in more than one split.
10. Provide a withdrawal route. Honour takedown requests for data where legally and technically possible, and document model/data limitations.

## Audio capture guidance

- Preferred master: WAV, PCM, mono, 16-bit or better, 16 kHz or higher.
- Record in a quiet room; keep microphone distance consistent; avoid aggressive noise suppression.
- Keep original unprocessed master. If a cleaned derivative is made, retain both and record the processing steps.
- Record clipping, background noise, device and sample-rate metadata. Do not discard dialectal pauses or pronunciation as "errors".
- Obtain a separate consent decision before recording any child; this initial collection kit is adult-speaker only.

## Suggested starter prompt categories

Create locally reviewed prompts rather than translating a Hindi list mechanically:
- Greetings and introductions
- Family and relationships
- Farming, seasons, crops and animals
- Markets, prices, weights and counting
- Travel, directions and place names
- Household objects, food and cooking
- Health and emergency phrases (reviewed carefully; not medical advice)
- School, work and daily routines
- Questions, requests, negation, tense and plural forms
- Natural code-switching with Marathi/Hindi and neighbouring varieties

Do not publish these categories as Pawari translations. They are elicitation topics only.

## CSV schema

Use `PAWARI-FIELD-COLLECTION-TEMPLATE.csv`. One row represents one utterance. The `profile_id` must be one of the four IDs above. `speaker_id` must be a random pseudonymous ID (never a name, phone number or Aadhaar); `dataset_split` must be `train`, `dev` or `test`. Every recording from one speaker must use the same split. The validator rejects speaker leakage across splits. Consent columns must contain `YES`, `NO` or `WITHDRAWN`; blank consent is treated as NO. Do not ingest records into training unless the exact intended use has affirmative consent and both reviewer statuses are APPROVED.

## Release gates

A district profile remains **COLLECTION / NOT MODEL-VERIFIED** until:
- local speakers confirm the variety label and the profile boundaries;
- data provenance and licence/consent cover the exact use;
- two reviewers approve transcripts and documented variants;
- speaker-disjoint splits and deduplication are complete;
- ASR/TTS/translation evaluation is run on held-out local data;
- community reviewers approve the specific dataset and model version.

Shraddha may offer clearly labelled best-effort text replies through its general language model, but this is experimental and is not a trained or verified Pawari model. No Pawari ASR, TTS or translation capability should be advertised as verified before these gates pass.


## In-app speaker corrections (experimental)

The Android Settings screen includes a local Pawari phrase-correction form. It stores only the locality profile, source/meaning phrase, speaker-supplied Pawari wording and optional pronunciation note on the device. It does not silently add generated AI text to the phrasebook, and it does not convert these entries into a training dataset.

Phrasebook entries are excluded from live cloud voice prompts by default. A separate Settings control must be explicitly enabled before the selected locality's speaker-corrected examples are shared with the cloud AI. Turning that control off keeps future prompts from including the phrasebook; it does not delete locally stored corrections. Users should not enter identifying or sensitive personal information in phrase notes.

These in-app corrections are reference hints, not a substitute for the formal consent, dual-review, provenance and release gates above. They must not be described as verified training data or proof of ASR/TTS capability.

## Metadata validation before review or training

The CSV template includes separate `consent_model_training` and `consent_commercial_training` fields, plus `audio_sha256`. Do not treat commercial-training permission as a substitute for general model-training permission. Validate a collection export with:

```bash
python docs/curriculum/validate_pawari_dataset.py docs/curriculum/PAWARI-FIELD-COLLECTION-TEMPLATE.csv
```

To additionally verify that referenced audio files exist and match their SHA-256 digests, run the validator with `--audio-root /path/to/private/audio`. Keep raw audio in access-controlled storage; do not commit recordings to the public repository. The validator checks metadata and split leakage only. It cannot establish that consent is authentic, the licence is sufficient, the transcript is correct, or the community has approved a release.

The in-app phrasebook can be reviewed and individual entries deleted from Settings for the selected locality. Corrections remain on-device unless the separate cloud-sharing switch is enabled; deleting a phrase removes it from future prompt context but does not recall text already sent to a provider.

Validator unit tests are provided in `docs/curriculum/test_validate_pawari_dataset.py`. Run them only during the consolidated verification phase with `python -m unittest discover -s docs/curriculum -p 'test_validate_pawari_dataset.py'`.
