package `in`.shraddha.ai.learning

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

/** On-device translation for the verified Shraddha language set. */
object OnDeviceTranslationRuntime {
    private val languageCodes = mapOf(
        "en" to TranslateLanguage.ENGLISH,
        "hi" to TranslateLanguage.HINDI,
        "mr" to TranslateLanguage.MARATHI
    )

    internal fun resolveLanguageCode(tag: String): String? =
        languageCodes[tag.trim().lowercase(java.util.Locale.ROOT)]

    fun supportedLanguages(): Set<String> = languageCodes.keys

    fun isSupportedPair(source: String, target: String): Boolean {
        val from = resolveLanguageCode(source)
        val to = resolveLanguageCode(target)
        return from != null && to != null && from != to
    }

    /** Pre-download a language pack; Wi-Fi is required by default. */
    fun downloadLanguageModel(
        context: Context,
        languageTag: String,
        requireWifi: Boolean = true
    ): Task<Void> {
        context.applicationContext
        val language = resolveLanguageCode(languageTag)
            ?: throw IllegalArgumentException("Offline translation is not available for '$languageTag'.")
        val model = TranslateRemoteModel.Builder(language).build()
        val conditions = DownloadConditions.Builder().apply {
            if (requireWifi) this.requireWifi()
        }.build()
        return RemoteModelManager.getInstance().download(model, conditions)
    }

    fun isLanguageModelDownloaded(context: Context, languageTag: String): Task<Boolean> {
        context.applicationContext
        val language = resolveLanguageCode(languageTag)
            ?: throw IllegalArgumentException("Offline translation is not available for '$languageTag'.")
        return RemoteModelManager.getInstance().isModelDownloaded(
            TranslateRemoteModel.Builder(language).build()
        )
    }

    /**
     * Downloads missing language packs (Wi-Fi by default) and then translates locally.
     * Text is passed only to ML Kit and is not sent to Shraddha's backend.
     */
    fun translate(
        context: Context,
        sourceTag: String,
        targetTag: String,
        text: String,
        requireWifiForModelDownload: Boolean = true
    ): Task<String> {
        context.applicationContext
        require(text.isNotBlank() && text.length <= MAX_TEXT_LENGTH) {
            "Translation text must contain 1-$MAX_TEXT_LENGTH characters."
        }
        val source = resolveLanguageCode(sourceTag)
            ?: throw IllegalArgumentException("Offline translation is not available for '$sourceTag'.")
        val target = resolveLanguageCode(targetTag)
            ?: throw IllegalArgumentException("Offline translation is not available for '$targetTag'.")
        require(source != target) { "Source and target languages must be different." }

        val translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()
        )
        val conditions = DownloadConditions.Builder().apply {
            if (requireWifiForModelDownload) this.requireWifi()
        }.build()
        return translator.downloadModelIfNeeded(conditions)
            .continueWithTask { download ->
                if (!download.isSuccessful) {
                    throw download.exception ?: IllegalStateException("Translation model download failed.")
                }
                translator.translate(text)
            }
            .addOnCompleteListener { translator.close() }
    }

    private const val MAX_TEXT_LENGTH = 20_000
}
