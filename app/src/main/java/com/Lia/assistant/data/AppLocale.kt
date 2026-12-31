package com.Lia.assistant.data

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** Applies the selected app-interface locale independently from AI conversation auto-detection. */
object AppLocale {
    fun wrap(base: Context): Context {
        val selected = NovaPreferences.getString(
            base, NovaPreferences.Keys.LANGUAGE, LanguagePreference.HINDI.name
        )
        val locale = if (selected == LanguagePreference.ENGLISH.name) Locale.ENGLISH else Locale("hi")
        Locale.setDefault(locale)
        val configuration = Configuration(base.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
        return base.createConfigurationContext(configuration)
    }
}
