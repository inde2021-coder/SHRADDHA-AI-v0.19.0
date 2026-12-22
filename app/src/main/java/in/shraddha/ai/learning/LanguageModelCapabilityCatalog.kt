package `in`.shraddha.ai.learning

/** A licensed candidate is not the same as an integrated, evaluated or installed model. */
object LanguageModelCapabilityCatalog {
    enum class State { READY_TO_DOWNLOAD, USER_IMPORT_REQUIRED, CHECKSUM_BLOCKED, CANDIDATE_NOT_INTEGRATED, COMMUNITY_DATA_REQUIRED }
    data class LanguageCapability(
        val code: String, val name: String,
        val asrCandidate: String, val asrState: State,
        val ttsCandidate: String, val ttsState: State,
        val translationCandidate: String, val translationState: State,
        val note: String
    )
    val languages = listOf(
        LanguageCapability("hi", "Hindi", "AI4Bharat IndicConformer / sherpa-onnx", State.READY_TO_DOWNLOAD,
            "Oomni Mithi Tiny Charvi Hindi-English ONNX voice (pinned, one-tap download)", State.READY_TO_DOWNLOAD,
            "Google ML Kit on-device translation (Hindi)", State.READY_TO_DOWNLOAD,
            "Offline ASR runtime is integrated. Local Piper/VITS TTS runtime is integrated; import requires a licensed voice pack with per-file SHA-256 verification. Hindi offline ASR and Charvi Hindi TTS have pinned download/runtime paths. Hindi translation uses an on-demand ML Kit model."),
        LanguageCapability("en", "English", "sherpa-onnx NeMo Parakeet TDT-CTC 110M int8 (official archive SHA-256 pinned)", State.READY_TO_DOWNLOAD,
            "Oomni Mithi Tiny Charvi Hindi-English ONNX voice (pinned, one-tap download)", State.READY_TO_DOWNLOAD,
            "Google ML Kit on-device translation (English)", State.READY_TO_DOWNLOAD,
            "English offline ASR uses the official sherpa-onnx NeMo Parakeet TDT-CTC 110M int8 pack; archive SHA-256 is pinned and only the model/token files are extracted. Charvi English TTS and on-device English translation are integrated; translation model downloads on demand."),
        LanguageCapability("sa", "Sanskrit", "AI4Bharat IndicConformer / sherpa-onnx", State.READY_TO_DOWNLOAD,
            "Piper/VITS ONNX voice pack (licensed user import; specialist review)", State.USER_IMPORT_REQUIRED,
            "No validated Sanskrit translation runtime", State.CANDIDATE_NOT_INTEGRATED,
            "Offline ASR runtime is integrated. Local Piper/VITS TTS runtime is integrated but requires an imported Sanskrit pack and specialist pronunciation review."),
        LanguageCapability("mr", "Marathi", "AI4Bharat IndicConformer / sherpa-onnx", State.READY_TO_DOWNLOAD,
            "Piper/VITS ONNX voice pack (licensed user import; SHA-256 manifest required)", State.USER_IMPORT_REQUIRED,
            "Google ML Kit on-device translation (Marathi)", State.READY_TO_DOWNLOAD,
            "Marathi ASR model and token SHA-256 pins are source-controlled. Local Piper/VITS TTS runtime and secure folder import are available; Marathi requires a compatible licensed ONNX voice pack with per-file SHA-256 manifest and native-speaker audition. AI4Bharat IndicF5 is a separate 0.4B-parameter reference-audio model and is not represented as an Android Piper/VITS pack. Marathi on-device translation is integrated with on-demand model download."),
        LanguageCapability("pav", "Pawari/Powari", "No verified district-variety model", State.COMMUNITY_DATA_REQUIRED,
            "No consented community voice model", State.COMMUNITY_DATA_REQUIRED,
            "LDC-IL Mother Tongue Parallel Text Corpus of India Vol. I — Pawari/Powari component (catalogue 1501; terms and regional fit pending)", State.COMMUNITY_DATA_REQUIRED,
            "Experimental best-effort Pawari/Powari text replies may be attempted by the general language model, but this is not a trained or verified Pawari model. The app now includes a searchable 60-entry historical reference list sourced from LanguageKnow/CLDF LSI v1.1 (Grierson-derived), clearly marked unreviewed and not used as an approved modern dialect corpus; free community reading sources include 24 Balaghat Powari stories listed in Devghar and the separately labelled pwr Open Bible Stories resource (50 audio recordings; current public page has 48 story texts). CIIL/LDC-IL catalogue 1501 (Mother Tongue Parallel Text Corpus of India Vol. I) explicitly lists Pawari/Powari among 147 mother tongues; its catalogue describes 5,332 parallel sentences and 152 grammatical categories. The Pawari component must be requested through LDC-IL and its commercial/non-commercial undertaking and exact locality provenance checked before import or model training. This text corpus is not a speech dataset. Balaghat and Seoni remain separate language-data partitions; ASR/TTS/translation stay blocked until licensed text, consented speech data and native-speaker review pass.")
    )
    fun get(code: String): LanguageCapability? = languages.firstOrNull { it.code.equals(code, true) }
}
