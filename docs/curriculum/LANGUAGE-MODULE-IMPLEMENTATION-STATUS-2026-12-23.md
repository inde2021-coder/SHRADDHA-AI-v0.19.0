# Shraddha AI language module — implementation status

**Audit date:** 2026-12-23  
**Repository:** `inde2021-coder/SHRADDHA-AI-v0.19.0`  
**Release status:** partially implemented; do not mark the full five-language module complete yet.

## Latest implementation changes (2026-12-23)

- Fixed the primary Compose launcher integration for paired-PC translation responses: the app now registers a live response consumer, validates peer/request/source/target/result against the pending request, and presents the result with a copy action. The encrypted transport previously removed the pending request before the UI could consume it; that premature removal is corrected. The legacy Device Center consumer uses the same strict validation contract. This is code integration only; no tests or APK builds have been run.
- Separated encrypted PC translation-response delivery from the legacy Device Center `onPeerMessage` listener. The primary Compose launcher now uses a dedicated callback, while legacy peer-message consumers remain intact; this avoids replacing the broad legacy callback when the Compose activity starts. The PC local translation runtime also checks that the installed checkpoint tokenizer explicitly contains both requested language tokens before inference, so an unsupported Sanskrit direction (or any other unsupported pair) fails clearly instead of being silently substituted. These are implementation safeguards only; tests and APK builds remain unrun.

- The primary Compose launcher now releases its dedicated translation-response callback in `onDestroy` only when it still owns that callback, preventing the process-wide device-link manager from retaining a destroyed Activity. This is lifecycle hardening only; no tests or APK builds have been run.

- Android now includes an offline translation screen integrated into the Home action and chat composer. Android-local Google ML Kit translation supports English, Hindi and Marathi after users explicitly download both language packs; packs can be removed and translated text can be returned to the chat composer without being sent automatically. The same screen also supports an end-to-end encrypted paired-Windows translation route for Hindi, English, Marathi and Sanskrit using the PC's local IndicTrans2 runtime; the Windows user must approve each request and have the direction-specific checkpoint installed. The PC route has conservative Auto-source detection and rejects mixed/ambiguous/Hinglish/Powari input rather than guessing. Neither route has a cloud translation fallback. Sanskrit is therefore available through a paired, model-equipped Windows PC, not as an Android-resident translation model. Pawari translation remains unavailable pending licensed community data.
- Android AUTO detection now returns HINGLISH for clear Hindi-English code-switches only when both language marker sets are present and no Marathi/Sanskrit evidence conflicts; Marathi-English and ambiguous script mixtures remain unresolved. This aligns the Android, Web and PC language identity while preserving the richer Android marker list in prompt hints. Android AUTO prompt hints distinguish a clearly detected code-switch from an unresolved single-language message. A clear Hindi/English or Hinglish/English mixture is mirrored instead of triggering an unnecessary language clarification; unresolved words are preserved.
- Android AUTO speech routing now maps uniquely detected Marathi and Sanskrit to their own configured voice paths. Playback still depends on a verified local voice pack or an installed offline Android TTS voice; this change does not guarantee that either voice is installed on a device.
- Backend AUTO policy now explicitly mirrors clear configured-language code-switching without asking the user to restate the language.
- Web speech output now refuses to use a manually selected browser voice when that voice does not match the detected/selected reply language; it chooses a matching locale voice and fails closed to text if none is installed or the reply is mixed-language (until bilingual segmented TTS exists).
- Web Voice Studio now explains that AUTO speech input follows the browser/device locale rather than performing acoustic language identification, that Hinglish/Powari remain text-first without verified voices, and that Marathi/Sanskrit require matching installed browser voices.
- PC locale normalization now accepts supported BCP-47 variants such as `mr-Deva-IN`, `hi-Latn-IN` and `en-AU`; an invalid explicit preference no longer silently falls back to detected language. Regression cases also cover code-switched PC input and explicit Powari preservation. Tests are authored but not run.
- Windows PC now has a shared language alias normalizer (ISO/BCP-47/display names), conservative reply-language resolver and same-language reply instruction policy. The paired-device encrypted translation request path uses the same alias normalization and supports Auto only when detection is unambiguous; unsupported/mixed/Powari requests fail closed. The MYRA Windows/Linux assistant prompt assembly consumes this policy through `myra_lang.prompt_block()`; this is the integrated PC conversational/voice-assistant path. The separate Language Lab remains a model-management and translation tool, not a standalone chat screen.
- Windows PC Language Lab now includes a Language & Reply tab that runs the shared local detector/resolver and displays the actual same-language reply instruction for Auto, Hindi, Hinglish, English, Marathi, Sanskrit and Powari preferences. PC detector marker coverage, NFC normalization and repeated-token scoring have now been aligned with Android's conservative detector; parity regression vectors cover Hindi, Hinglish, English, Marathi, Sanskrit and ambiguous mixed turns. The Language & Reply tab remains a policy preview in the optional Language Lab; the live MYRA assistant is the PC conversational path and consumes the shared same-language prompt policy. Clear Hindi-English code-switches (including Romanized Hindi mixed with English and Hindi/English mixed scripts when both marker sets are present) now resolve to Hinglish instead of being left unresolved or misclassified as English. Marathi-English mixtures remain unresolved rather than being mislabeled Hinglish. Regression vectors cover both mixed-script cases; tests remain intentionally unexecuted.
- Windows PC Language Lab now offers an Auto source option for local translation. Its conservative detector recognizes only clearly evidenced Hindi, English, Marathi or Sanskrit; mixed, unclear and Powari input requires manual source selection and never silently falls back. Regression tests cover these cases, and Windows CI now runs the root `pc_companion` Language Lab tests and compile checks as well as the packaged desktop companion checks.
- PC source detection now treats Romanized Hindi and clear Hindi-English mixtures as Hinglish, so neither can be misrouted as English for translation; mixed Marathi-English remains unresolved. Common Hindi/Marathi/Sanskrit Devanagari markers were expanded, with mixed Romanised Hindi-English regression cases.
- Cross-platform parity coverage now uses the same regression vectors in Android, Web and PC for Romanized Hindi/Hinglish, Hindi-English code-switching, Marathi Devanagari, Sanskrit Devanagari, Marathi-English ambiguity, unknown Latin text and unverified Powari text. Android, Web and PC detector tests have been authored; they remain unexecuted as requested until the implementation phase is complete.
- Web now has a conservative per-message detector for Hindi, English, Marathi and Sanskrit, reports code-switching in AUTO voice transcripts, treats Romanized Hindi as text-first Hinglish, and preserves unknown/Powari text as unresolved. Its marker inventories, repeated-token scoring, NFC normalization, and conservative mixed-script handling now match the Android detector; Web regression vectors cover Hindi, Hinglish, English, Marathi, Sanskrit, mixed and unresolved input. It now labels only clear Hindi-English mixtures as Hinglish when both language marker sets are present; mixed-script alone is not sufficient, and Marathi-English remains a generic mixed turn. Regression vectors were updated but not run. Browser TTS now stays text-only for Hinglish until a bilingual voice exists instead of sending mixed output to a Hindi-only voice.
- Web now exposes the four separate Pawari locality profiles and persists the selected profile. Chat requests carry the profile to Backend, where only the four allowlisted IDs are accepted and injected as a locality hint only when PAWARI is selected; the prompt explicitly forbids generalising one district's forms to another.
- Language preference aliases are now aligned across Android, Web and Backend, including Pawari/Powari spellings and the Devanagari display names. Web and Android chat prompts share an explicit translation policy that distinguishes transliteration from translation and preserves names, local terms and code-switching.
- Language preference normalization now also accepts ISO 639-3 aliases (`hin`, `eng`, `mar`, `san`) and common explicit Hinglish spellings (`hindi-english`, `hindi english`, `hindi+english`) consistently on Android, Web and Backend; regression assertions have been added but remain unexecuted until the final test phase.
- Android, Web and Backend now normalize underscore-form locale tags (for example `mr_IN`) to the same hyphenated aliases before lookup; tests cover locale and Hinglish underscore variants. Android language analysis also rejects messages above 5,000 characters before token scoring, matching the Web/PC input bound.
- Standalone Devanagari `नमस्ते` is now recognized as a Hindi greeting by Android, Web and PC auto-detection; regression coverage has been added on all three paths and remains pending the final test phase.
- The Android language capability catalog now includes a distinct Hinglish row instead of omitting it from the six configured modes; it explicitly records no dedicated bilingual ASR model, no verified Hinglish TTS voice (text-only), and Hindi/English translation routing. Catalog regression coverage was added but is pending final tests.
- Capability-catalog lookup now resolves common display names, ISO codes, locale tags and Pawari/Powari aliases to canonical entries, including Hinglish; tests cover alias lookups.
- Android, Web and Backend language preferences now accept regional BCP 47 variants such as `en-US`, `mr-MH` and `hi-Latn` by resolving a known primary language tag only after exact aliases are checked; tests were added but remain unexecuted.
- Android and Backend chat prompts now define structured dictionary answers (headword, script/transliteration, part of speech, meanings, inflections, register/region and reliable examples), with explicit uncertainty and no fabricated regional entries.
- PC Language Lab exposes `pav` as an explicit unavailable translation choice, so a user can avoid accidental Hindi/Marathi substitution; the runtime rejects it with a clear message. Auto source detection remains limited to clear Hindi/English/Marathi/Sanskrit text; newly detected Hinglish is explicitly rejected for single-language translation rather than falling through to an unsupported model route.
- Added a graded offline language-pathways curriculum for Hindi, English, Marathi and Sanskrit, plus a community-led Pawari lesson workflow that does not invent dialect content. Registered it in the APK curriculum installer, offline encrypted Knowledge Library, review registry and retrieval coverage. The curriculum is authored starter material and remains pending human review.
- Android and Web Hinglish speech output now fail closed to text when no verified bilingual voice is available; no Hindi-only voice substitution is made.

These are implementation changes, not a module-completion claim. The consolidated Android/API 34/API 35 run and separate backend/Web/PC verification must pass before release status can change. Regression tests have been updated for the new code paths but have deliberately not been executed yet, in line with the requested test-last workflow.

- PC IndicF5 offline speech output now rejects symbolic-link reference/output paths and writes synthesized WAV data to a temporary sibling file before atomic replacement, so failed synthesis does not leave a truncated destination. This is implementation hardening only; no tests or model inference have been run.

- Added `pc_companion/language_quality_review.py`: a local-only workflow to validate required provenance/licence/consent metadata, prepare blinded Marathi/Sanskrit human-review CSV packets, and summarize 1–5 ratings from independent reviewers. It does not score language quality automatically or claim expert approval; fewer than two distinct reviewers remains explicitly pending. The script has been added but, per the requested test-last workflow, has not been executed.

- Windows PC Model Library activation now updates only the exact runtime keys supplied by a verified pack. Multiple ASR language packs and all three IndicTrans2 translation directions can remain active together; activating one route no longer clears other languages/directions. Regression tests were updated/added but remain unexecuted under the test-last instruction.
- PC IndicF5 offline speech output now rejects symbolic-link reference/output paths and writes synthesized WAV data to a temporary sibling file before atomic replacement. Deferred regression tests cover preserving an existing output on write failure and publishing only complete WAV files; tests remain unrun.

- Expanded deferred PC detector parity vectors to cover Android's unsupported-script cases (Gujarati, Punjabi, Tamil, Telugu, Cyrillic mixed with English), non-English Latin text, romanized Marathi, Sanskrit and ambiguous Powari-like text. These cases are source-level parity coverage only until the final test pass.
- Android offline translation input/output now normalize Unicode to NFC and reject embedded null characters before accepting ML Kit text. Deferred regression coverage includes decomposed Unicode normalization and null-character rejection; tests remain unrun.
- Powari corpus preflight now requires and validates both district and state against each of the four locality partitions (Balaghat/Seoni–MP; Gondia/Bhandara–MH). Added a deferred wrong-state regression case and updated the intake protocol. This prevents a row from passing with a plausible district but the wrong state; tests remain unrun.
- Marathi/Sanskrit review summarization now checks two distinct reviewers for every individual sample, rejects duplicate reviewer/sample submissions and missing reviewer IDs, and reports incomplete rating rows separately per language. Added deferred regression tests for these gates. It still cannot establish reviewer qualifications, specialist sign-off or linguistic correctness; no human reviews or tests have been run.
- The live MYRA Windows/Linux PC assistant prompt assembly calls `myra_lang.prompt_block()`; Auto mode now appends a per-turn same-language policy instead of returning an empty block. It directs the model to answer in the user's single language, mirror genuine code-switching, avoid script-only guesses, preserve uncertain/Powari wording and use Sanskrit only when reliable. Added a selectable Powari preference with explicit no-standardization/no-translation claims. Updated all four mirrored Windows/Linux source copies and added deferred prompt tests; tests remain unrun.
- PC same-language reply policy now has a provider-neutral message adapter that preserves existing system/developer instructions and inserts the detected language policy without mutating caller history. Deferred tests cover policy placement, preservation and malformed-message rejection; no tests run. This is an integration adapter, not a claim that the Windows companion currently exposes a general-purpose conversational chat screen or provider route.
- PC language detection now rejects turns containing unsupported writing systems even when a recognized English fragment is present, matching Android's fail-closed rule. The Sanskrit marker set was aligned with Android and parity vectors were added; tests remain unexecuted.

## Platform implementation

### Android
- The language selector includes Auto, Hindi, Hinglish, English, Marathi, Sanskrit and Powari.
- The detector analyzes configured language markers and scripts, reports ambiguity/code-switching, and avoids assuming every Devanagari message is Hindi or every Latin message is English.
- Typed chat passes the current user message into `ChatPromptBuilder`, so per-message detection evidence reaches the language policy.
- Explicit language selection is passed into speech output; Auto mode uses the detected reply language.
- Voice UI exposes per-language offline ASR model status/download and separate local TTS pack import/status. Model presence and native-speaker quality are distinct gates.
- Automated coverage exists for language detection, prompt policy, voice routing, model integrity and Powari locality profiles.

### Web
- Voice Studio has a persistent language preference selector for all seven modes.
- Chat requests send the selected preference to the secure backend; the backend adds a language policy for Auto, Hindi, Hinglish, English, Marathi, Sanskrit or Powari.
- Browser speech recognition uses the selected locale; Auto uses a supported browser/device locale, not acoustic automatic language detection. Unsupported device locales fail closed instead of silently selecting Hindi. The recognized transcript is then analysed for a conservative language hint before backend AUTO policy handles the response.
- In AUTO mode, browser speech synthesis chooses a locale only when the output contains recognizable configured-language markers; explicit language selection uses that selected locale. Ambiguous/mixed AUTO text and Hinglish/Powari remain text-only when no verified matching voice exists.
- Powari is text-only in the browser because no verified Powari ASR/TTS model is available.

### Windows PC companion
- An optional Offline Language Lab is available separately from the default companion EXE.
- Local model adapters support configured Hindi/English/Marathi ASR, Hindi/English/Marathi/Sanskrit translation, and Hindi/Marathi IndicF5 synthesis with explicit reference-voice consent.
- Model files must be installed locally; the lab is not evidence that those models are installed on every PC.
- The optional Language Lab is not itself the chat surface; the MYRA assistant uses the shared auto-language prompt policy at session prompt assembly.

## Capability truth table

| Language | Text chat | ASR | TTS | Translation |
|---|---|---|---|---|
| Hindi | Supported by configured chat providers | Android/PC model path; installation/device validation required | Android local pack or installed offline system voice; PC IndicF5 requires consented reference voice | Android ML Kit on-device translation after explicit model download; PC local IndicTrans2 |
| English | Supported by configured chat providers | PC local model path; Android/browser support depends on installed recognizer | Android local pack/system voice; PC IndicF5 does not provide English | Android ML Kit on-device translation after explicit model download; PC local IndicTrans2 |
| Hinglish | Prompt-policy support; mixed-language replies follow the user's mixture | Uses Hindi/English recognition locale; no separate verified bilingual ASR model | Text-only until a verified bilingual voice exists; no Hindi-only substitution | Translate through Hindi/English routes, not a separate Hinglish model |
| Marathi | Supported by configured chat providers | Android/PC model path; installation/device validation required | Android imported pack/system voice; PC IndicF5 with consent | Android ML Kit on-device translation after explicit model download; PC local IndicTrans2 |
| Sanskrit | Prompt-policy support; grammar accuracy still needs specialist review | Android candidate/model path and device validation required; PC ASR disabled | Android imported pack/system voice; PC IndicF5 does not provide Sanskrit | Paired Windows PC local IndicTrans2 from Android, or PC Language Lab; model installation and specialist evaluation required |
| Powari / Pawari | Experimental text mode only; locality-aware prompt and reviewed/reference resources | Not available / community validation required | Not available; never substitute Hindi or Marathi | Community validation and licensed corpus required |

## Human review status and required sign-off

- Added `docs/language-data/MARATHI-SANSKRIT-EXPERT-REVIEW-PROTOCOL.md` with independent reviewer, register, holdout and adjudication requirements, plus references from Cambridge, DSAL, Oxford University Press, Central Sanskrit University, Stanford and University of Delhi. These are reviewer references, not an expert approval. No Marathi/Sanskrit expert sign-off has been received or claimed.
- Added `docs/language-data/PAWARI-COMMUNITY-VALIDATION-PROTOCOL.md` with separate proposed Balaghat, Seoni, Gondia and Bhandara intake tracks, contributor consent, provenance and community sign-off gates. It records the limitations of the historical IGNCA/Linguistic Survey material: its locality evidence is not current consensus and does not prove four standardized varieties. No contemporary community confirmation has been received or claimed.
- These documents prepare the review process; they do not count as completed expert/community review.

## Powari community gate

The product target is the 36-kul Parmar/Powar/Panwar community's Powari/Powari profiles across Balaghat, Seoni, Gondia and Bhandara. The four locality profiles must remain separate until speakers validate their relationship.

The repository contains locality profiles, phrasebook persistence, historical/reference material and consent-aware dataset tooling. These are not a verified conversational corpus or acoustic model. No Powari ASR, TTS or translation capability may be advertised as shipped until:
1. the exact regional data is obtained under a suitable licence and provenance is checked;
2. adult contributors separately consent to transcription, research, commercial training, public release and voice synthesis as applicable;
3. transcripts receive independent fluent-speaker review and speaker-disjoint evaluation;
4. ASR/TTS/translation pass native-speaker evaluation for each locality and the exact model version.

## Remaining release blockers

- Expand the new graded starter lessons into comprehensive educator-reviewed packs and dictionaries; Pawari entries must remain community-reviewed and locality-tagged rather than fabricated.
- Native-speaker validation for Marathi/Sanskrit speech quality and all Powari locality-specific content.
- Licensed, installed and verified per-language model assets on release devices; a selector entry is not proof of model availability.
- Android-local offline translation is integrated for English, Hindi and Marathi through Google ML Kit and requires explicit download of both language packs. Sanskrit translation is integrated through the existing end-to-end encrypted paired-Windows request path using local IndicTrans2, with per-request Windows approval and installed local checkpoints; it is not an Android-resident Sanskrit model. Pawari translation remains blocked pending licensed regional data and community review.
- The MYRA Windows/Linux assistant is the integrated PC conversational/voice route and consumes the shared same-language policy through its prompt assembly. A separate text-only PC chat screen is not included in this language-module scope; do not confuse that UI omission with the MYRA voice-assistant route.
- Consolidated Android, Web/backend and Windows PC tests after the final implementation commit, followed by device/native-speaker validation.

**Completion rule:** the full Language Module remains incomplete until all release blockers that are part of the promised product scope are resolved. Unsupported capabilities must remain explicitly unavailable rather than silently falling back to another language.


## Latest implementation additions

- `pc_companion/powari_corpus_intake.py` adds a standard-library, fail-closed TSV preflight for the four locality partitions. It checks mandatory provenance/content, exact district-to-locality pairing, unique IDs, independent affirmative commercial/training/offline-redistribution permissions, per-entry reviewer approval and separate audio consent.
- `pc_companion/tests/test_powari_corpus_intake.py` adds deferred unit coverage for valid preflight, missing permissions, wrong locality, unreviewed rows, duplicate IDs, missing audio consent and header-only files. These tests have deliberately not been run under the current no-testing-before-complete instruction.
- PC language normalization now accepts the Powari ISO 639-3 code `pwr` as an alias for the app's internal `pav` identifier; translation remains explicitly disabled for Powari until licensed regional data and community validation exist.
- A passing preflight never grants production-import authority; legal documents, speaker identity/locality, rights-holder permission and community sign-off remain manual release gates.


## Outreach execution package

- Added [REVIEW-OUTREACH-REGISTER-2026-12-23.md](../language-data/REVIEW-OUTREACH-REGISTER-2026-12-23.md), containing public institutional contact routes, ready-to-send Marathi/Sanskrit and Pawari consultation requests, reviewer/community safeguards, and an evidence register.
- This makes outreach operationally ready but does not send messages or create human approvals. The human review/community gates remain open until documented responses, qualifications, consent and sign-off are received.


- Strengthened the Marathi/Sanskrit human-review CSV workflow: every scored row now requires a reviewer qualification declaration, explicit reviewer consent, a controlled verdict, review date, approval reference, and exact model/prompt versions. Added deferred tests for missing qualifications and missing consent. These fields improve auditability but do not independently verify credentials or constitute expert sign-off; tests remain unrun.


- Extended human-review ingestion gates again: review dates must be ISO-formatted; non-correct verdicts require issue notes; major/unsafe verdicts require corrected text. Added deferred regression cases. This improves evidence quality but does not replace independent credential checks or signed expert approval. No tests have been run.
