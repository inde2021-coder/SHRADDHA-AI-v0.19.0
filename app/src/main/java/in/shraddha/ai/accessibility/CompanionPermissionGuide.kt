package `in`.shraddha.ai.accessibility

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * Central permission gate for user-visible Android UI automation.
 * Accessibility is an explicit special-access grant; it is never silently enabled.
 */
object CompanionPermissionGuide {
    fun isServiceEnabled(enabledServices: String?, componentName: String): Boolean {
        if (componentName.isBlank()) return false
        return enabledServices.orEmpty().split(':').any { entry ->
            entry.trim().equals(componentName, ignoreCase = true)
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

    /** Request only voice/notification runtime permissions from an explicit user action. */
    fun requestVoiceAndNotificationPermissions(activity: Activity, requestCode: Int = 7312): List<String> {
        val required = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = required.filter {
            activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) activity.requestPermissions(missing.toTypedArray(), requestCode)
        return missing
    }

    /** Camera access is requested separately, only when the user enables a camera feature. */
    fun requestCameraPermission(activity: Activity, requestCode: Int = 7313): Boolean {
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) return true
        activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), requestCode)
        return false
    }

    fun statusMessage(context: Context): String =
        if (isAccessibilityEnabled(context)) {
            "Accessibility चालू है। Shraddha सामान्य installed apps की उपलब्ध accessibility screen पढ़कर controls चला सकती है। Secure screens, CAPTCHA, protected windows और custom/canvas controls Android द्वारा सीमित हो सकते हैं।"
        } else {
            "Accessibility बंद है। इसे Settings में स्वयं चालू करें; अनुमति के बिना installed apps की screen observation या UI automation नहीं चलेगा।"
        }
}
