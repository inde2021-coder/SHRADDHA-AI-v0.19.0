package `in`.shraddha.ai.future

import android.content.Context

/**
 * Explicit local consent for proactive desktop return nudges.
 * Disabled by default; disabling takes effect immediately.
 */
object ProactiveReturnConsent {
    private const val PREFS = "shraddha_proactive_return"
    private const val KEY_ENABLED = "notifications_enabled"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }
}
