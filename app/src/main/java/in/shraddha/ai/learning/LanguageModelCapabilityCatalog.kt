package `in`.shraddha.ai.learning

/** A licensed candidate is not the same as an integrated, evaluated or installed model. */
object LanguageModelCapabilityCatalog {
    enum class State { READY_TO_DOWNLOAD, USER_IMPORT_REQUIRED, CHECKSUM_BLOCKED, CANDIDATE_NOT_INTEGRATED, COMMUNITY_DATA_REQUIRED, NOT_AVAILABLE }
    data class LanguageCapability(
        val code: String, val name: String,
        val asrCandidate: String, val asrState: State,
        val ttsCandidate: String, val ttsState: State,
        val translationCandidate: String, val translationState: State,
        val note: String
    )
    val languages = listOf(
        LanguageCapability("hi", "Hindi", "AI4Bharat IndicConformer / sherpa-onnx", State.READY_TO_DOWNLOAD,
            "Piper/VITS ONNX voice pack (licensed user import)", State.USER_IMPORT_REQUIRED,
            "AI4Bharat IndicTrans2 (MIT)", State.CANDIDATE_NOT_INTEGRATED,
            "Offline ASR runtime is integrated. Local Piper/VITS TTS runtime is integrated; import requires a licensed voice pack with per-file SHA-256 verification. Translation requests can use the configured chat provider while online; a native Android offline translation model is not integrated. Local IndicTrans2 is available in the optional paired-PC Language Lab when installed."),
        LanguageCapability("hi-en", "Hinglish", "Hindi/English recognition locale; no dedicated bilingual ASR model", State.CANDIDATE_NOT_INTEGRATED,
            "No verified bilingual Hinglish voice", State.NOT_AVAILABLE,
            "Route through Hindi/English translation pairs; no separate Hinglish model", State.CANDIDATE_NOT_INTEGRATED,
            "Hinglish text chat is supported by the prompt policy. Speech recognition uses a selected Hindi/English locale and may not preserve all code-switches. Speech synthesis deliberately remains text-only until a verified bilingual voice is available; never substitute a Hindi-only voice. Translation uses Hindi/English routes rather than claiming a standalone Hinglish model."),
        LanguageCapability("en", "English", "sherpa-onnx NeMo FastConformer / Whisper candidate", State.CANDIDATE_NOT_INTEGRATED,
            "Piper/VITS ONNX voice pack (licensed user import)", State.USER_IMPORT_REQUIRED,
            "IndicTrans2 English-Indic", State.CANDIDATE_NOT_INTEGRATED,
            "Offline English ASR is not enabled. Local Piper/VITS TTS can run after importing a licensed English voice pack with per-file SHA-256 verification. Translation is available through a configured online chat provider; offline translation uses the optional paired-PC IndicTrans2 runtime."),
        LanguageCapability("sa", "Sanskrit", "AI4Bharat IndicConformer / sherpa-onnx", State.READY_TO_DOWNLOAD,
            "Piper/VITS ONNX voice pack (licensed user import; specialist review)", State.USER_IMPORT_REQUIRED,
            "No validated Sanskrit translation runtime", State.CANDIDATE_NOT_INTEGRATED,
            "Offline ASR runtime is integrated. Local Piper/VITS TTS runtime is integrated but requires an imported Sanskrit pack and specialist pronunciation review. Translation can use the configured online chat provider; native Android offline translation is not integrated and Sanskrit output needs specialist evaluation."),
        LanguageCapability("mr", "Marathi", "AI4Bharat IndicConformer / sherpa-onnx", State.READY_TO_DOWNLOAD,
            "AI4Bharat IndicF5 (MIT; speaker reference consent required)", State.CANDIDATE_NOT_INTEGRATED,
            "AI4Bharat IndicTrans2 (MIT)", State.CANDIDATE_NOT_INTEGRATED,
            "Marathi ASR model and token SHA-256 pins are source-controlled. Local Piper/VITS TTS requires a licensed imported pack with per-file SHA-256 verification. Device recognition and pronunciation quality still require validation. Translation can use the configured online chat provider; native Android offline translation is not integrated, while the optional paired-PC Language Lab supports local IndicTrans2."),
        LanguageCapability("pav", "Pawari/Powari", "No verified district-variety model", State.COMMUNITY_DATA_REQUIRED,
            "No consented community voice model", State.COMMUNITY_DATA_REQUIRED,
            "LDC-IL Mother Tongue Parallel Text Corpus of India Vol. I — Pawari/Powari component (catalogue 1501; terms and regional fit pending)", State.COMMUNITY_DATA_REQUIRED,
            "Experimental best-effort Pawari/Powari text replies may be attempted by the general language model, but this is not a trained or verified Pawari model. The app now includes a searchable 60-entry historical reference list sourced from LanguageKnow/CLDF LSI v1.1 (Grierson-derived), clearly marked unreviewed and not used as an approved modern dialect corpus; free community reading sources include 24 Balaghat Powari stories listed in Devghar and the separately labelled pwr Open Bible Stories resource (50 audio recordings; current public page has 48 story texts). CIIL/LDC-IL catalogue 1501 (Mother Tongue Parallel Text Corpus of India Vol. I) explicitly lists Pawari/Powari among 147 mother tongues; its catalogue describes 5,332 parallel sentences and 152 grammatical categories. The Pawari component must be requested through LDC-IL and its commercial/non-commercial undertaking and exact locality provenance checked before import or model training. This text corpus is not a speech dataset. Balaghat and Seoni remain separate language-data partitions; ASR/TTS/translation stay blocked until licensed text, consented speech data and native-speaker review pass.")
    )
    fun get(code: String): LanguageCapability? {
        val normalized = code.trim().replace('_', '-').lowercase()
        val canonical = when (normalized) {
            "hindi", "hin", "hi-in" -> "hi"
            "hinglish", "hindi-english" -> "hi-en"
            "english", "eng", "en-us", "en-gb", "en-in" -> "en"
            "marathi", "mar", "mr-in" -> "mr"
            "sanskrit", "san", "sa-in" -> "sa"
            "pawari", "pawri", "powari", "powri", "pav", "pwr" -> "pav"
            else -> normalized
        }
        return languages.firstOrNull { it.code.equals(canonical, true) }
    }
}
