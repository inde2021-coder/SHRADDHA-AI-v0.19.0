# Shraddha AI — language review outreach register

**Prepared:** 2026-12-23  
**Branch:** `feat/library-conflict-resolved-main-sync`  
**Purpose:** operationalise independent Marathi/Sanskrit review and Powari community consultation. This register is a contact plan, not evidence that any organisation has agreed to participate.

## 1. Outreach targets and boundaries

| Workstream | Public contact route | Requested role | What must not be inferred |
|---|---|---|---|
| Marathi | Savitribai Phule Pune University, Marathi Department: marathi@unipune.ac.in; hodmarathi@unipune.ac.in; +91-20-25601341 / +91-20-25601342 | Recommend two independent Marathi language reviewers; advise on dialect/register coverage and review protocol | Department contact does not equal reviewer appointment or approval |
| Sanskrit | University of Delhi, Department of Sanskrit: head@sanskrit.du.ac.in; +91-11-27666657 | Recommend two independent Sanskrit specialists; review grammar, register, morphology and translation fidelity | Department contact does not equal specialist sign-off |
| Pawari/Powari | Friends Missionary Prayer Band (FMPB): info@fmpb.org; +91-44-2657-0404 | Ask whether their Pawri translation team can advise on ethical community consultation and identify appropriate independent adult speakers/reviewers | A scripture translation project is not blanket permission to reuse its text, recordings or contributors' data |
| Pawari/Powari | Bible Society of India: bsimdp@biblesociety.in; +91-761-2622255 / +91-761-2628512 | Ask for a referral to the Pawri translation team and clarification of any separate rights/licensing contact | No source text, recording or translation may be copied into Shraddha AI without explicit rights |
| Balaghat community facilitation (not linguistic certification) | SATHEE: satheeorgmp@gmail.com; +91-7999722074 / +91-8770819252 | Ask whether they can refer the project to adult community groups in Balaghat/Seoni and explain a consent-first consultation process | NGO participation or referral is not community consensus |

Public contact details and role descriptions were checked against the linked official/public pages on the preparation date. Contact details can change; confirm on the organisation's own website before sending.

## 2. Required review design

### Marathi and Sanskrit

- Recruit at least two independent, appropriately qualified reviewers for each language.
- Record reviewer identity and qualifications privately; the public review dataset should use reviewer IDs.
- Each sample must be rated by two distinct reviewers. No self-review, duplicate reviewer/sample rows, or invented qualifications.
- Rate meaning fidelity, grammar, naturalness, terminology, register/region, and factual/scriptural accuracy where relevant.
- Preserve reviewer disagreement. A named adjudicator must resolve material disagreements with a written rationale.
- Obtain permission for the sample source and for storage/use of review comments.
- Do not describe a language/model as expert-approved until signed review records identify the exact model/version and evaluation set.

### Pawari/Powari

- Keep Balaghat, Seoni, Gondia and Bhandara recruitment/evaluation tracks separate until speakers themselves validate whether and how forms are shared.
- Recruit adult speakers through community-recommended routes; include different villages, ages and gender perspectives where volunteers choose to participate.
- Ask contributors how they name their language and locality. Do not impose a spelling, standard, caste/community identity or dialect label.
- Separate consent for transcription, research, model training, commercial use, public release, offline redistribution and voice synthesis. Each must be an explicit opt-in.
- Use independently reviewed, speaker-disjoint evaluation. No contributor should be required to provide sensitive identity documents.
- Community consultation must include a documented process for corrections, withdrawal, attribution preferences and benefit/credit decisions.
- No Pawari translation, ASR, TTS or corpus import is enabled by this outreach register.

## 3. Ready-to-send Marathi/Sanskrit request

**Subject:** Request for independent language-quality reviewers for Shraddha AI

Namaskar,

We are developing Shraddha AI, a multilingual assistant, and are seeking independent reviewers for its Marathi and/or Sanskrit language behaviour. We would be grateful if your department could recommend qualified reviewers or advise on an appropriate academic contact.

The proposed review is limited to a blinded sample set and a written rubric covering meaning fidelity, grammar, naturalness, terminology and register. Reviewers will be asked to disclose relevant qualifications and conflicts of interest. We will agree on honorarium, attribution, data handling and permissions before sharing any review material.

Please let us know whether this request can be routed to an appropriate faculty member or research group. This is a request for review, not an assumption of endorsement.

Regards,  
Shraddha AI project team  
Repository: https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0

## 4. Ready-to-send Pawari community consultation request

**Subject:** Request for a consent-first Pawari/Powari language consultation

Namaskar,

We are developing Shraddha AI and want to understand whether and how a responsible, community-led Pawari/Powari language project could be undertaken. We are not claiming that one standard variety exists, and we do not want to copy published translations, recordings or community material without permission.

Could you refer us to adult speakers or community groups willing to advise on a consultation process in Balaghat, Seoni, Gondia and Bhandara? We want each locality to be heard separately at first. Participation would be voluntary, with clear separate choices for transcription, research, model training, commercial use, public release and voice synthesis. Contributors may decline any use.

We would first seek advice on language naming, locality, consent, correction/withdrawal, attribution and community governance. No material would be imported into the product until rights and community approvals are documented.

Regards,  
Shraddha AI project team  
Repository: https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0

## 5. Response and evidence register

Maintain one row per contact attempt. Never mark a gate complete based only on a sent email, referral, meeting, public webpage or verbal expression of interest.

| Field | Required value |
|---|---|
| organisation/contact route | Exact organisation and public contact channel |
| sent date / sender | Date and project representative |
| response date | Blank until received |
| response status | Not sent / sent / acknowledged / declined / referral / agreed |
| named reviewer or community body | Only with permission to record |
| qualifications / representation | Evidence reviewed; do not infer |
| scope and version | Exact model, build, language and sample-set IDs |
| consent / licence | Signed evidence reference and permitted uses |
| decision | Pending / approved with conditions / rejected |
| evidence location | Restricted project record; no public personal data |

## 6. Public references used to identify consultation routes

- [Savitribai Phule Pune University — Marathi Department](https://www.unipune.ac.in/dept/mental_moral_and_social_sciences/marathi/default.htm)
- [University of Delhi — Department of Sanskrit](https://sanskrit.du.ac.in/)
- [Friends Missionary Prayer Band](https://fmpb.org/)
- [Bible Society of India — Pawri New Testament Translation](https://www.bsind.org/pawri-new-testament-translation/)
- [SATHEE — Balaghat community organisation](https://satheefoundation.com/)
- [National Commission for Backward Classes — Powar/Bhoyar community material](https://ncbc.nic.in/Writereaddata/addmh1.pdf)

## 7. Current status

- Outreach package prepared in the repository.
- No emails have been sent by this change.
- No organisation, expert or community body has confirmed participation or approved Shraddha AI.
- Marathi/Sanskrit expert review and Pawari community confirmation remain external human gates.
- Automated tests and device builds remain intentionally deferred until implementation is complete.
