# Shraddha AI language module — implementation status

**Audit date:** 2026-12-23  
**Repository:** `inde2021-coder/SHRADDHA-AI-v0.19.0`  
**Release status:** partially implemented; do not mark the full five-language module complete yet.

## Latest implementation changes (2026-12-23)

- Android AUTO prompt hints now distinguish a clearly detected code-switch from an unresolved single-language message. A clear Hindi/English or Hinglish/English mixture is mirrored instead of triggering an unnecessary language clarification; unresolved words are preserved.
- Android AUTO speech routing now maps uniquely detected Marathi and Sanskrit to their own configured voice paths. Playback still depends on a verified local voice pack or an installed offline Android TTS voice; this change does not guarantee that either voice is installed on a device.
- Backend AUTO policy now explicitly mirrors clear configured-language code-switching without asking the user to restate the language.
- Web speech output now refuses to use a manually selected browser voice when that voice does not match the detected/selected reply language; it chooses a matching locale voice and fails closed to text if none is installed or the reply is mixed-language (until bilingual segmented TTS exists).
- Web Voice Studio now explains that AUTO speech input follows the browser/device locale rather than performing acoustic language identification, that Hinglish/Powari remain text-first without verified voices, and that Marathi/Sanskrit require matching installed browser voices.
- Windows PC Language Lab now offers an Auto source option for local translation. Its conservative detector recognizes only clearly evidenced Hindi, English, Marathi or Sanskrit; mixed, unclear and Powari input requires manual source selection and never silently falls back. Regression tests cover these cases, and Windows CI now runs the root `pc_companion` Language Lab tests and compile checks as well as the packaged desktop companion checks.
- PC source detection now rejects any text with evidence for more than one source language, so an English-dominant Hinglish phrase cannot be misrouted as English for translation. Common Hindi/Marathi/Sanskrit Devanagari markers were expanded, with mixed Romanised Hindi-English regression cases.
- Web now has a conservative per-message detector for Hindi, English, Marathi and Sanskrit, reports code-switching in AUTO voice transcripts, and preserves unknown/Powari text as unresolved. Browser TTS now stays text-only for Hinglish until a bilingual voice exists instead of sending mixed output to a Hindi-only voice.
- Web now exposes the four separate Pawari locality profiles and persists the selected profile. Chat requests carry the profile to Backend, where only the four allowlisted IDs are accepted and injected as a locality hint only when PAWARI is selected; the prompt explicitly forbids generalising one district's forms to another.
- Language preference aliases are now aligned across Android, Web and Backend, including Pawari/Powari spellings and the Devanagari display names. Web and Android chat prompts share an explicit translation policy that distinguishes transliteration from translation and preserves names, local terms and code-switching.
- Language preference normalization now also accepts ISO 639-3 aliases (`hin`, `eng`, `mar`, `san`) and common explicit Hinglish spellings (`hindi-english`, `hindi english`, `hindi+english`) consistently on Android, Web and Backend; regression assertions have been added but remain unexecuted until the final test phase.
- Android, Web and Backend now normalize underscore-form locale tags (for example `mr_IN`) to the same hyphenated aliases before lookup; tests cover locale and Hinglish underscore variants. Android language analysis also rejects messages above 5,000 characters before token scoring, matching the Web/PC input bound.
- Standalone Devanagari `नमस्ते` is now recognized as a Hindi greeting by Android, Web and PC auto-detection; regression coverage has been added on all three paths and remains pending the final test phase.
- The Android language capability catalog now includes a distinct Hinglish row instead of omitting it from the six configured modes; it explicitly records no dedicated bilingual ASR model, no verified Hinglish TTS voice (text-only), and Hindi/English translation routing. Catalog regression coverage was added but is pending final tests.
- Capability-catalog lookup now resolves common display names, ISO codes, locale tags and Pawari/Powari aliases to canonical entries, including Hinglish; tests cover alias lookups.
- Android, Web and Backend language preferences now accept regional BCP 47 variants such as `en-US`, `mr-MH` and `hi-Latn` by resolving a known primary language tag only after exact aliases are checked; tests were added but remain unexecuted.
- Android and Backend chat prompts now define structured dictionary answers (headword, script/transliteration, part of speech, meanings, inflections, register/region and reliable examples), with explicit uncertainty and no fabricated regional entries.
- PC Language Lab exposes `pav` as an explicit unavailable translation choice, so a user can avoid accidental Hindi/Marathi substitution; the runtime rejects it with a clear message. Auto source detection remains limited to clear Hindi/English/Marathi/Sanskrit text.
- Added a graded offline language-pathways curriculum for Hindi, English, Marathi and Sanskrit, plus a community-led Pawari lesson workflow that does not invent dialect content. Registered it in the APK curriculum installer, offline encrypted Knowledge Library, review registry and retrieval coverage. The curriculum is authored starter material and remains pending human review.
- Android and Web Hinglish speech output now fail closed to text when no verified bilingual voice is available; no Hindi-only voice substitution is made.

These are implementation changes, not a module-completion claim. The consolidated Android/API 34/API 35 run and separate backend/Web/PC verification must pass before release status can change. Regression tests have been updated for the new code paths but have deliberately not been executed yet, in line with the requested test-last workflow.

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
- The optional lab is not yet a unified conversational auto-language router for the PC companion.

## Capability truth table

| Language | Text chat | ASR | TTS | Translation |
|---|---|---|---|---|
| Hindi | Supported by configured chat providers | Android/PC model path; installation/device validation required | Android local pack or installed offline system voice; PC IndicF5 requires consented reference voice | PC local IndicTrans2; Android native translation model not integrated |
| English | Supported by configured chat providers | PC local model path; Android/browser support depends on installed recognizer | Android local pack/system voice; PC IndicF5 does not provide English | PC local IndicTrans2 |
| Hinglish | Prompt-policy support; mixed-language replies follow the user's mixture | Uses Hindi/English recognition locale; no separate verified bilingual ASR model | Text-only until a verified bilingual voice exists; no Hindi-only substitution | Translate through Hindi/English routes, not a separate Hinglish model |
| Marathi | Supported by configured chat providers | Android/PC model path; installation/device validation required | Android imported pack/system voice; PC IndicF5 with consent | PC local IndicTrans2 |
| Sanskrit | Prompt-policy support; grammar accuracy still needs specialist review | Android candidate/model path and device validation required; PC ASR disabled | Android imported pack/system voice; PC IndicF5 does not provide Sanskrit | PC local IndicTrans2; specialist evaluation required |
| Powari / Pawari | Experimental text mode only; locality-aware prompt and reviewed/reference resources | Not available / community validation required | Not available; never substitute Hindi or Marathi | Community validation and licensed corpus required |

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
- Android now has an explicit ML Kit offline translation screen and chat handoff for English, Hindi and Marathi. English is ML Kit's built-in pivot language; Hindi and Marathi models are explicitly downloaded over Wi-Fi. Both source and target must be available locally; no cloud translation fallback is used. Sanskrit and Pawari remain unavailable in this Android engine.
- Unified PC conversational language preference/auto-detection if PC chat is part of the release promise.
- Consolidated Android, Web/backend and Windows PC tests after the final implementation commit, followed by device/native-speaker validation.

**Completion rule:** the full Language Module remains incomplete until all release blockers that are part of the promised product scope are resolved. Unsupported capabilities must remain explicitly unavailable rather than silently falling back to another language.
# Shraddha AI language module — implementation status

**Audit date:** 2026-12-23  
**Repository:** `inde2021-coder/SHRADDHA-AI-v0.19.0`  
**Release status:** partially implemented; do not mark the full five-language module complete yet.

## Latest implementation changes (2026-12-23)

- Android AUTO prompt hints now distinguish a clearly detected code-switch from an unresolved single-language message. A clear Hindi/English or Hinglish/English mixture is mirrored instead of triggering an unnecessary language clarification; unresolved words are preserved.
- Android AUTO speech routing now maps uniquely detected Marathi and Sanskrit to their own configured voice paths. Playback still depends on a verified local voice pack or an installed offline Android TTS voice; this change does not guarantee that either voice is installed on a device.
- Backend AUTO policy now explicitly mirrors clear configured-language code-switching without asking the user to restate the language.
- Web speech output now refuses to use a manually selected browser voice when that voice does not match the detected/selected reply language; it chooses a matching locale voice and fails closed to text if none is installed or the reply is mixed-language (until bilingual segmented TTS exists).
- Web Voice Studio now explains that AUTO speech input follows the browser/device locale rather than performing acoustic language identification, that Hinglish/Powari remain text-first without verified voices, and that Marathi/Sanskrit require matching installed browser voices.
- Windows PC Language Lab now offers an Auto source option for local translation. Its conservative detector recognizes only clearly evidenced Hindi, English, Marathi or Sanskrit; mixed, unclear and Powari input requires manual source selection and never silently falls back. Regression tests cover these cases, and Windows CI now runs the root `pc_companion` Language Lab tests and compile checks as well as the packaged desktop companion checks.
- PC source detection now rejects any text with evidence for more than one source language, so an English-dominant Hinglish phrase cannot be misrouted as English for translation. Common Hindi/Marathi/Sanskrit Devanagari markers were expanded, with mixed Romanised Hindi-English regression cases.
- Web now has a conservative per-message detector for Hindi, English, Marathi and Sanskrit, reports code-switching in AUTO voice transcripts, and preserves unknown/Powari text as unresolved. Browser TTS now stays text-only for Hinglish until a bilingual voice exists instead of sending mixed output to a Hindi-only voice.
- Web now exposes the four separate Pawari locality profiles and persists the selected profile. Chat requests carry the profile to Backend, where only the four allowlisted IDs are accepted and injected as a locality hint only when PAWARI is selected; the prompt explicitly forbids generalising one district's forms to another.
- Language preference aliases are now aligned across Android, Web and Backend, including Pawari/Powari spellings and the Devanagari display names. Web and Android chat prompts share an explicit translation policy that distinguishes transliteration from translation and preserves names, local terms and code-switching.
- Language preference normalization now also accepts ISO 639-3 aliases (`hin`, `eng`, `mar`, `san`) and common explicit Hinglish spellings (`hindi-english`, `hindi english`, `hindi+english`) consistently on Android, Web and Backend; regression assertions have been added but remain unexecuted until the final test phase.
- Android, Web and Backend now normalize underscore-form locale tags (for example `mr_IN`) to the same hyphenated aliases before lookup; tests cover locale and Hinglish underscore variants. Android language analysis also rejects messages above 5,000 characters before token scoring, matching the Web/PC input bound.
- Standalone Devanagari `नमस्ते` is now recognized as a Hindi greeting by Android, Web and PC auto-detection; regression coverage has been added on all three paths and remains pending the final test phase.
- The Android language capability catalog now includes a distinct Hinglish row instead of omitting it from the six configured modes; it explicitly records no dedicated bilingual ASR model, no verified Hinglish TTS voice (text-only), and Hindi/English translation routing. Catalog regression coverage was added but is pending final tests.
- Capability-catalog lookup now resolves common display names, ISO codes, locale tags and Pawari/Powari aliases to canonical entries, including Hinglish; tests cover alias lookups.
- Android, Web and Backend language preferences now accept regional BCP 47 variants such as `en-US`, `mr-MH` and `hi-Latn` by resolving a known primary language tag only after exact aliases are checked; tests were added but remain unexecuted.
- Android and Backend chat prompts now define structured dictionary answers (headword, script/transliteration, part of speech, meanings, inflections, register/region and reliable examples), with explicit uncertainty and no fabricated regional entries.
- PC Language Lab exposes `pav` as an explicit unavailable translation choice, so a user can avoid accidental Hindi/Marathi substitution; the runtime rejects it with a clear message. Auto source detection remains limited to clear Hindi/English/Marathi/Sanskrit text.
- Added a graded offline language-pathways curriculum for Hindi, English, Marathi and Sanskrit, plus a community-led Pawari lesson workflow that does not invent dialect content. Registered it in the APK curriculum installer, offline encrypted Knowledge Library, review registry and retrieval coverage. The curriculum is authored starter material and remains pending human review.
- Android and Web Hinglish speech output now fail closed to text when no verified bilingual voice is available; no Hindi-only voice substitution is made.

These are implementation changes, not a module-completion claim. The consolidated Android/API 34/API 35 run and separate backend/Web/PC verification must pass before release status can change. Regression tests have been updated for the new code paths but have deliberately not been executed yet, in line with the requested test-last workflow.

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
- The optional lab is not yet a unified conversational auto-language router for the PC companion.

## Capability truth table

| Language | Text chat | ASR | TTS | Translation |
|---|---|---|---|---|
| Hindi | Supported by configured chat providers | Android/PC model path; installation/device validation required | Android local pack or installed offline system voice; PC IndicF5 requires consented reference voice | PC local IndicTrans2; Android native translation model not integrated |
| English | Supported by configured chat providers | PC local model path; Android/browser support depends on installed recognizer | Android local pack/system voice; PC IndicF5 does not provide English | PC local IndicTrans2 |
| Hinglish | Prompt-policy support; mixed-language replies follow the user's mixture | Uses Hindi/English recognition locale; no separate verified bilingual ASR model | Text-only until a verified bilingual voice exists; no Hindi-only substitution | Translate through Hindi/English routes, not a separate Hinglish model |
| Marathi | Supported by configured chat providers | Android/PC model path; installation/device validation required | Android imported pack/system voice; PC IndicF5 with consent | PC local IndicTrans2 |
| Sanskrit | Prompt-policy support; grammar accuracy still needs specialist review | Android candidate/model path and device validation required; PC ASR disabled | Android imported pack/system voice; PC IndicF5 does not provide Sanskrit | PC local IndicTrans2; specialist evaluation required |
| Powari / Pawari | Experimental text mode only; locality-aware prompt and reviewed/reference resources | Not available / community validation required | Not available; never substitute Hindi or Marathi | Community validation and licensed corpus required |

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
- Native Android offline translation model remains unintegrated. Translation is available through the configured chat provider while online; local offline IndicTrans2 is available only in the optional paired-PC Language Lab when its licensed checkpoints are installed.
- Unified PC conversational language preference/auto-detection if PC chat is part of the release promise.
- Consolidated Android, Web/backend and Windows PC tests after the final implementation commit, followed by device/native-speaker validation.

**Completion rule:** the full Language Module remains incomplete until all release blockers that are part of the promised product scope are resolved. Unsupported capabilities must remain explicitly unavailable rather than silently falling back to another language.


## Android offline translation implementation (coding only)

- Added the ML Kit on-device translation dependency and app-private runtime for English, Hindi and Marathi.
- English is built into ML Kit and cannot be downloaded or deleted; Hindi and Marathi packs are managed explicitly over Wi-Fi.
- Added a dedicated translation screen with source/target selection, pack status, download/removal, input/output limits and copy action.
- Added Home Screen access and a Chat composer shortcut. Text can be prefilled from Chat, translated locally, and explicitly returned to the Chat composer; sending it then follows the user's normal Chat provider/privacy settings.
- Translation requires both selected languages to be available locally and does not silently fall back to cloud translation. Sanskrit and Pawari are not advertised as supported by this Android engine.
- Policy unit tests were added/updated but have not been run. No APK build, device test, API 34 or API 35 run has been started.
