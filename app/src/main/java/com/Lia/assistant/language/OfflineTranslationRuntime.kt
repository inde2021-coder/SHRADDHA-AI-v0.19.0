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
        // English is the built-in pivot language in ML Kit and has no downloadable pack.
        return setOf(Language.ENGLISH) + Language.entries.filter { it != Language.ENGLISH && it.code in codes }
    }

    suspend fun status(): List<PackStatus> {
        val installed = installedPacks()
        return Language.entries.map { PackStatus(it, it in installed) }
    }

    /** Invoked only after an explicit user action; no silent model downloads. */
    suspend fun download(language: Language) {
        require(language != Language.ENGLISH) { "English ML Kit में built-in है; अलग डाउनलोड की आवश्यकता नहीं है।" }
        manager.download(model(language), DownloadConditions.Builder().requireWifi().build()).await()
    }

    suspend fun delete(language: Language) {
        require(language != Language.ENGLISH) { "Built-in English model हटाया नहीं जा सकता।" }
        manager.deleteDownloadedModel(model(language)).await()
    }

    /** Both source and target packs must be installed before translation starts. */
    suspend fun translate(text: String, source: Language, target: Language): String {
        val input = OfflineTranslationPolicy.normalizeInput(text)
        val installed = installedPacks()
        check(OfflineTranslationPolicy.canTranslate(source.code, target.code, installed.map { it.code }.toSet())) {
            "ऑफ़लाइन अनुवाद के लिए अलग-अलग ${source.label} और ${target.label} भाषा पैक डाउनलोड करें।"
        }

        val sourceCode = requireNotNull(TranslateLanguage.fromLanguageTag(source.code))
        val targetCode = requireNotNull(TranslateLanguage.fromLanguageTag(target.code))
        val translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(sourceCode).setTargetLanguage(targetCode).build()
        )
        return try {
            OfflineTranslationPolicy.validateOutput(translator.translate(input).await())
        } finally {
            translator.close()
        }
    }

    const val MAX_INPUT_CHARS = 5_000
    private const val MAX_OUTPUT_CHARS = 10_000
}
