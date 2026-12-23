package com.Lia.assistant.language

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await

/** User-managed on-device translation. No cloud fallback is performed. */
object OfflineTranslationRuntime {
    enum class Language(val code: String, val label: String) {
        ENGLISH("en", "English"),
        HINDI("hi", "हिन्दी"),
        MARATHI("mr", "मराठी")
    }

    data class PackStatus(val language: Language, val downloaded: Boolean)
    private val manager: RemoteModelManager get() = RemoteModelManager.getInstance()
    private fun model(language: Language) = TranslateRemoteModel.Builder(language.code).build()

    suspend fun installedPacks(): Set<Language> {
        val models = manager.getDownloadedModels(TranslateRemoteModel::class.java).await()
        val codes = models.map { it.language }.toSet()
        return Language.entries.filter { it.code in codes }.toSet()
    }

    suspend fun status(): List<PackStatus> {
        val installed = installedPacks()
        return Language.entries.map { PackStatus(it, it in installed) }
    }

    /** Invoked only after an explicit user action; no silent model downloads. */
    suspend fun download(language: Language) {
        manager.download(model(language), DownloadConditions.Builder().build()).await()
    }

    suspend fun delete(language: Language) {
        manager.deleteDownloadedModel(model(language)).await()
    }

    /** Both source and target packs must be installed before translation starts. */
    suspend fun translate(text: String, source: Language, target: Language): String {
        val input = text.trim()
        require(input.isNotEmpty()) { "अनुवाद के लिए पहले टेक्स्ट लिखें।" }
        require(input.length <= MAX_INPUT_CHARS) { "एक बार में अधिकतम $MAX_INPUT_CHARS अक्षर अनुवाद किए जा सकते हैं।" }
        require(source != target) { "स्रोत और लक्ष्य भाषा अलग चुनें।" }
        val installed = installedPacks()
        check(source in installed && target in installed) {
            "ऑफ़लाइन अनुवाद के लिए ${source.label} और ${target.label} दोनों भाषा पैक डाउनलोड करें।"
        }

        val sourceCode = requireNotNull(TranslateLanguage.fromLanguageTag(source.code))
        val targetCode = requireNotNull(TranslateLanguage.fromLanguageTag(target.code))
        val translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(sourceCode).setTargetLanguage(targetCode).build()
        )
        return try {
            translator.translate(input).await().also {
                check(it.isNotBlank()) { "स्थानीय अनुवाद ने खाली परिणाम दिया।" }
                check(it.length <= MAX_OUTPUT_CHARS) { "अनुवाद परिणाम निर्धारित सीमा से बड़ा है।" }
            }
        } finally {
            translator.close()
        }
    }

    const val MAX_INPUT_CHARS = 5_000
    private const val MAX_OUTPUT_CHARS = 10_000
}
