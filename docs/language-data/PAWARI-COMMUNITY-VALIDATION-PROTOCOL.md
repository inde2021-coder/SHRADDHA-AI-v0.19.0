# Powari/Pawari community validation protocol

Status: **community confirmation not yet obtained; Powari remains experimental and unsupported for production ASR/TTS/translation**.

## Locality separation

Maintain separate review tracks for:
- Balaghat
- Seoni
- Gondia
- Bhandara

Do not assume these local forms are interchangeable. Do not merge entries or infer a common standard without explicit community review.

## Community intake

For each contributor, record only information they consent to provide:
- self-described locality and language variety;
- whether they are a fluent speaker, educator, translator or community reviewer;
- preferred attribution (name, pseudonym or anonymous);
- consent choices, each separately: transcription, internal research, model training, commercial training, public release, and voice synthesis;
- date, version and withdrawal contact/process.

Participation must be voluntary. Do not infer caste, ethnicity, identity or community membership from surname, location or speech. Do not collect sensitive personal information unless it is strictly necessary and separately consented to.

## Corpus workflow

1. Collect only original, permissioned recordings/text or material with a verified licence and provenance.
2. Preserve the source exactly; store normalized/transliterated forms in separate fields.
3. Tag every item with the speaker-confirmed locality; leave it unresolved if the speaker declines or is unsure.
4. Obtain two independent fluent-speaker transcriptions/reviews for each evaluation item.
5. Resolve disagreement with a community-appointed adjudicator; retain an audit trail.
6. Split evaluation by speaker and locality; never let the same speaker leak across train and holdout.
7. Evaluate meaning, naturalness, locality fidelity and harmful substitutions into Hindi/Marathi.
8. Obtain explicit community approval for the exact dataset and model card before public or commercial use.

## Minimum approval gates

- Community-appointed reviewers for all four locality tracks.
- Written permission/licence and documented provenance for every source.
- Separate consent for voice recording, transcription, model training, commercial use and synthetic voice.
- A reviewed gold set with speaker-disjoint holdout data.
- Published limitations, reviewer dissent and withdrawal process.
- Version-specific sign-off by designated community reviewers.

Until all gates are met, preserve Powari text verbatim, do not translate it automatically, do not claim language-model accuracy, and do not substitute Hindi or Marathi.

## Community review record

| Locality | Reviewer-approved variety label | Gold samples reviewed | Disagreements adjudicated | Dataset licence/consent reference | Community sign-off |
|---|---|---:|---|---|---|
| Balaghat | [pending] | 0 | [pending] | [pending] | [pending] |
| Seoni | [pending] | 0 | [pending] | [pending] | [pending] |
| Gondia | [pending] | 0 | [pending] | [pending] | [pending] |
| Bhandara | [pending] | 0 | [pending] | [pending] | [pending] |


## Existing documentary reference and its limitations

- The Linguistic Survey material reproduced by the Indira Gandhi National Centre for the Arts describes historical Pōwārī material from Balaghat and Bhandara, while explicitly warning that the label and boundaries are not straightforward and describing influence from Bagheli, Marathi and western forms: https://ignca.gov.in/Asi_data/23429.pdf#page=193
- That historical account does **not** establish that present-day Balaghat, Seoni, Gondia and Bhandara speech forms are four mutually agreed, standardized varieties. In particular, do not treat its 1891 observations as current community consensus.
- Seoni and Gondia remain separate proposed intake tracks because the project requested those localities, not because this historical source proves a distinct standardized variety in each.
- A 2026 release must rely on contemporary, consented speakers and locally appointed reviewers, not historical labels alone.
