# Marathi and Sanskrit language-quality expert review protocol

Status: **awaiting qualified human reviewers; no expert approval is claimed**.

## Review scope

Review each language independently. Do not use Hindi quality as a proxy for Marathi, or classical Sanskrit familiarity as a proxy for all Sanskrit registers.

### Marathi
- Standard written Marathi and the explicitly declared regional/register variants.
- Devanagari spelling, morphology, agreement, postpositions, tense/aspect, honorifics and natural word order.
- Romanized Marathi only as a separate transliteration task; do not score transliteration as Devanagari spelling.
- Code-switching with English/Hindi: preserve intent and named entities, and do not erase Marathi grammar.

### Sanskrit
- Declare the register before review: classical prose, conversational/simple Sanskrit, or educational grammar examples.
- Check sandhi, compounds, case endings, gender/number/case agreement, verb forms, syntax and accent/diacritic policy where applicable.
- Separate grammatical correctness from stylistic preference and from claims about Vedic Sanskrit.
- Do not claim Sanskrit ASR/TTS/translation quality based solely on text-model fluency.

## Required review record

For every reviewed sample, record:
1. immutable sample ID and exact input;
2. expected answer/translation and task type;
3. language, script, register and region;
4. reviewer qualification and consent to be named or remain anonymous;
5. independent reviewer verdict: correct / minor issue / major issue / unsafe;
6. error category and corrected form;
7. adjudication for disagreements;
8. model, prompt and application version;
9. reviewer date and signed approval reference.

## Evaluation design and release gates

- Build a speaker/author-disjoint holdout set; do not train on the holdout.
- Include everyday requests, formal writing, education, agriculture, public-service forms, names, numbers, negation and mixed-language turns.
- Measure task-specific accuracy and serious meaning reversals separately; report sample counts and confidence intervals.
- A single reviewer is not sufficient for high-impact translation examples. Use two independent qualified reviewers and an adjudicator for disagreement.
- Legal, medical and official-document translation must remain labelled as requiring professional review.
- No “expert reviewed” badge or release claim until signed records, dataset provenance and evaluation results are attached to the exact release version.

## Submission template

| Sample ID | Language/register | Task | Reviewer verdict | Correction/error category | Reviewer approval reference |
|---|---|---|---|---|---|
| [ID] | [Marathi/Sanskrit + register] | [chat/translation/lesson/ASR/TTS] | [pending] | [details] | [pending] |
