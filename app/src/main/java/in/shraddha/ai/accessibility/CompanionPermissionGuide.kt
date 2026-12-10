package `in`.shraddha.ai.accessibility

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Central permission gate for user-visible Android UI automation.
 * Accessibility is an explicit special-access grant; it is never silently enabled.
 */
object CompanionPermissionGuide {
    fun isServiceEnabled(enabledServices: String?, componentName: String): Boolean {
        if (componentName.isBlank()) return false
        val shortName = componentName.replace('/', '/')
        return enabledServices.orEmpty().split(':').any { entry ->
            entry.trim().equals(componentName, ignoreCase = true) ||
                entry.trim().equals(shortName, ignoreCase = true)
        }
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        val component = ComponentName(context, ShraddhaAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        return isServiceEnabled(enabled, component.flattenToString()) ||
            isServiceEnabled(enabled, component.flattenToShortString())
    }

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun statusMessage(context: Context): String =
        if (isAccessibilityEnabled(context)) {
            "Accessibility चालू है। Android स्क्रीन observation और UI actions उपलब्ध हैं।"
        } else {
            "Accessibility बंद है। इसे Settings में स्वयं चालू करें; अनुमति के बिना UI automation नहीं चलेगा।"
        }
}
