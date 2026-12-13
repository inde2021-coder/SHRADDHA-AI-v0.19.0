# Pawari / Powari community data plan for Shraddha AI

**Status: an official Pawari/Powari text-corpus component is listed by LDC-IL; acquisition terms and regional fit still need verification. No Pawari speech dataset or model is verified for ASR/TTS.**

## Important language-identity gate

**Product scope confirmed by the user:** the target is the Powari spoken by the 36-kul Parmar (परमार) / Powar (पोवार) / Panwar (पंवार) community. Shraddha should plan for these regional Pawari/Powari profiles: (1) Balaghat and Seoni districts, Madhya Pradesh; and (2) Gondia and Bhandara districts, Maharashtra. Keep district-level subprofiles inside the two state-level tracks. Treat each district variety as unverified until local fluent speakers confirm it; do not assume all four districts share identical vocabulary or pronunciation. Do not merge transcripts or model labels across districts without community review.

The label Pawari/Powari is not a sufficient training label by itself. Historical linguistic references use Pawari/Pawri in connection with Bareli-Rathwi (Glottolog code shown as `bgd`), while community usage and the Seoni Pawari Dictionary describe a Pawari colloquial dialect used by the Pawar community in Seoni, Madhya Pradesh. The Maharashtra profile must be validated with speakers from the exact locality; do not assume every Maharashtra Pawar/Powari-speaking community uses the same variety. For each speaker, record the self-identified variety, district/tehsil (village only if needed and consented), and preferred writing system. Keep separate profiles until fluent speakers from both regions approve any mapping.

## Publicly discoverable candidate resources

1. **Pawari Dictionary** — a community-created dictionary project whose author identifies Seoni, Madhya Pradesh, and describes Pawari word entries with Hindi/English meanings, usage examples and audio. This is a useful lead for community contact and vocabulary review, not a dataset licence. Do not scrape, redistribute, or train on its audio/text until the creator grants explicit written permission and confirms the licence.
2. **Linguistic Data Consortium for Indian Languages (LDC-IL)** — the official *Mother Tongue Parallel Text Corpus of India Vol. I* catalogue (catalogue no. 1501; released 2025-03-20) lists a Pawari/Powari language component and separate commercial/non-commercial acquisition routes. This is a concrete text-corpus lead, not an ASR/TTS speech dataset. Before integrating it, obtain the Pawari component and its exact terms/undertaking, verify the dialect/district provenance, inspect annotation quality, and confirm whether adaptation, redistribution and commercial model training are permitted. Keep the capability state blocked until those checks are complete.
3. **VAANI / IISc** — a large district-diverse speech resource with district/language filters. It is a discovery lead only. Check whether any records are explicitly labelled Pawari/Powari, inspect the annotation and contributor consent terms, and verify redistribution/training rights. Do not infer Pawari from a district or from generic Bhili/Hindi labels.
4. **People's Linguistic Survey of India, Madhya Pradesh volume** — lists Pawari among documented state language varieties. It can guide orthography and fieldwork, but a book or survey is not automatically an audio corpus or a model-training licence.
5. **Glottolog references** — useful for resolving naming and classification differences; they are metadata/references, not a speech dataset.

## Data collection protocol

- Obtain approval from the community and each speaker before recording. Consent must separately cover: transcription, public release, research, commercial use, model training, voice synthesis, and attribution. Default each optional permission to OFF.
- Recruit fluent adult speakers from Balaghat, Seoni, Gondia and Bhandara, recording each speaker's self-identified variety and district; record age band and broad locality only when consented. Do not collect Aadhaar, phone numbers, precise home coordinates, or unrelated personal details.
- Collect read speech, prompted conversational speech, spontaneous speech and code-switching. Include women and men, different age bands, quiet/noisy environments, and natural speaking pace.
- Each clip must have a unique random ID, WAV PCM metadata, transcript in the speaker-approved script, Hindi/English gloss where approved, speaker-variety tag, recording conditions, consent scope, and reviewer status.
- Two independent fluent speakers review every transcript; disagreements remain as documented variants until resolved. Do not normalize distinctive Pawari words into Hindi.
- Keep speaker-disjoint train/dev/test splits. No speaker may occur across splits. Deduplicate repeated prompts and near-duplicate recordings.
- Publish a dataset card, consent form version, licence, takedown contact, data retention policy, and SHA-256 manifest before any training run.
- Build four district-tagged collection/evaluation profiles: `pawari-balaghat-mp`, `pawari-seoni-mp`, `powari-gondia-mh`, and `powari-bhandara-mh`. Keep them grouped under Madhya Pradesh and Maharashtra in the UI, but preserve district tags in every dataset record. These are provisional product profile IDs, not claims of formally established linguistic classification.
- Until each regional dataset is approved, that profile must remain **community-data required / not supported by a verified ASR, TTS or translation model**. Shraddha's general language model may attempt clearly labelled best-effort Pawari text replies when the user selects Pawari, but this is experimental generation—not a trained or verified dialect model, vetted dictionary, or guaranteed translation. It must preserve the user's local words, ask for corrections when uncertain, and never silently substitute Hindi/Marathi while labelling it Pawari. Dedicated ASR, TTS and translation remain blocked pending consented data and native-speaker review.

## Minimum evaluation gate

- ASR: at least 100 consented utterances per variety for a first smoke test; expand before release. Report WER and CER, named-entity accuracy, code-switch behaviour and results by speaker group.
- TTS: native-speaker listening review for intelligibility, tone, phonology and speaker-consent compliance. Do not clone a community member's voice without explicit voice-synthesis permission.
- Translation: independently authored held-out sentence pairs, reviewed by two fluent speakers. Report meaning preservation and variant disagreements.
- Release requires community reviewer sign-off for the exact dataset/model version and proof that every recording's consent scope permits the intended use.

## Source links

- Pawari Dictionary (creator/about): https://pawaridictionary.rfhindi.com/public/page/about-us
- LDC-IL Mother Tongue Parallel Text Corpus of India Vol. I (catalogue no. 1501; Pawari/Powari component and user-specific terms): https://data.ldcil.org/the-mother-tongue-parallel-text-corpus-of-india-vol-I
- LDC-IL parallel text catalogue: https://www.ldcil.org/resourcesparallel
- VAANI dataset portal: https://vaani.iisc.ac.in/dataset
- PLSI Madhya Pradesh language survey reference: https://dev.orientblackswan.com/pdfs/downloads/ELT_2015.pdf
- Glottolog reference for Pawari/Pawri/Bareli-Rathwi naming: https://glottolog.org/resource/reference/id/318353
