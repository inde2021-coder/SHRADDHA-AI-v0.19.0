# Approved Powari corpus intake — 36-kul Parmar/Powar/Panwar community

This directory is the controlled intake location for authorised Powari/Pawari material. It currently contains a TSV header template only; it does not contain a licensed language corpus.

## Source identity

- Product language name: **पोवारी (Powari)**.
- Target: the Powari language of the 36-kul Parmar (परमार) / Powar (पोवार) / Panwar (पंवार) community in the Wainganga region.
- Keep BALAGHAT_MP, SEONI_MP, GONDIA_MH and BHANDARA_MH as four separate locality partitions; do not merge locality variants.
- Do not merge Bhoyari, Datia/Bundeli Pawari, or other similarly named varieties without evidence and community confirmation.
- Record tehsil/village when contributors permit it. Do not infer a speaker's locality from a book title or publisher address.

## Mandatory fields before import

Every entry must have a stable entry_id and locality_id; district and state must match the selected locality partition (Balaghat/Seoni + MP, Gondia/Bhandara + MH); exact source text, Powari form, meaning/context and source provenance; contributor consent and licence identifiers; separate explicit permissions for commercial app use, model training and offline redistribution; review status and reviewer identity/code; audio consent identifiers for any recording.

commercial_use_allowed, model_training_allowed, and offline_redistribution_allowed are independent gates. A yes in one column does not imply a yes in another. Unknown, blank, non-commercial-only, or disputed rights mean DO NOT IMPORT into the production app or training pipeline.

## LDC-IL source lead

The CIIL/LDC-IL catalogue page for The Mother Tongue Parallel Text Corpus of India Vol. I lists Pawari/Powari as language component 113, catalogue 1501. The catalogue describes 5,332 sentences for each language component and 152 grammatical categories. These are catalogue-wide design/count claims, not a verified Powari-only word count or a Balaghat/Seoni-specific corpus size.

- Product page: https://data.ldcil.org/the-mother-tongue-parallel-text-corpus-of-india-vol-I
- Access process: https://data.ldcil.org/accessing-data
- Contact: oic-ldcil@gov.in
- The portal has separate commercial and non-commercial acquisition routes. For a commercial product, request the commercial licence and confirm in writing that model training/fine-tuning and embedding/redistribution inside an offline Android application are permitted. The non-commercial route cannot be used as a shortcut for commercial product use.
- The catalogue listing alone does not establish that its Pawari component is specifically Balaghat or Seoni. Obtain locality/provenance documentation from LDC-IL.

## Import procedure

1. Obtain data and written licence/consent documents.
2. Verify exact dialect/locality with a fluent Balaghat, Seoni, Gondia or Bhandara speaker.
3. Populate a copy of approved-corpus-template.tsv; never overwrite the header template.
4. Validate all permission columns and source metadata.
5. Run duplicate, encoding, script, empty-field and locality-leakage checks.
6. Have a second local reviewer approve each batch.
7. Only then build the app asset and update the language pack's corpus version/hash.
8. Preserve licence, consent and takedown records with the release.

## Current status

- Template: added.
- LDC-IL Pawari/Powari catalogue entry: identified.
- Commercial corpus licence: not yet acquired.
- Exact Balaghat/Seoni/Gondia/Bhandara provenance from LDC-IL: not yet confirmed.
- Seoni dictionary and published books/audio: permission not yet obtained.
- Production corpus import: NONE.
- ASR/TTS: not enabled; native speech data and rights are not verified.

## Automated preflight validator

Use the companion's standard-library validator on a completed copy of the TSV:

```powershell
python -m pc_companion.powari_corpus_intake path\to\reviewed-powari-batch.tsv --json
```

The validator blocks rows with missing consent/licence identifiers, any non-affirmative commercial-use, model-training or offline-redistribution permission, unknown locality partitions, mismatched district or state labels, duplicate IDs, blank source/content fields, or a review status other than `approved`. Audio assets additionally require a separate audio-consent identifier. It reports line-level issues and returns a non-zero exit code when blocked.

A passing preflight is **not** permission to import or train. It does not inspect legal documents, authenticate reviewers, prove that a contributor is a native speaker, or grant rights. The release owner must separately verify the actual signed licence/consent, locality provenance, community approval and batch sign-off. The validator always reports `production_import_authorized: false`; no automatic production import is performed.
