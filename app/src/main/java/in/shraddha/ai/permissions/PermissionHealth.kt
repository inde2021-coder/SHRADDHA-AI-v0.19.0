package `in`.shraddha.ai.permissions

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.keyboard.ShraddhaKeyboardService
import `in`.shraddha.ai.future.ShraddhaNotificationListener

/** Read-only snapshot of Android access. It never requests or changes a permission. */
data class PermissionHealthItem(val id: String, val title: String, val enabled: Boolean, val detail: String)

object PermissionHealth {
    fun collect(context: Context): List<PermissionHealthItem> {
        fun runtime(id: String, title: String, permission: String, unavailableBefore: Int? = null): PermissionHealthItem {
            if (unavailableBefore != null && Build.VERSION.SDK_INT < unavailableBefore) return PermissionHealthItem(id, title, true, "इस Android version पर अलग runtime permission जरूरी नहीं")
            val granted = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            return PermissionHealthItem(id, title, granted, if (granted) "चालू" else "बंद — Android Settings में अनुमति दें")
        }
        fun special(id: String, title: String, enabled: Boolean, action: String) = PermissionHealthItem(id, title, enabled, if (enabled) "चालू" else "बंद — " + action)
        val resolver = context.contentResolver
        fun enabledComponent(setting: String, component: ComponentName): Boolean {
            val expected = component.flattenToString()
            return Settings.Secure.getString(resolver, setting).orEmpty()
                .split(':')
                .mapNotNull(ComponentName::unflattenFromString)
                .any { it == component && it.flattenToString().equals(expected, ignoreCase = true) }
        }
        val accessibilityEnabled = enabledComponent(
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ComponentName(context, ShraddhaAccessibilityService::class.java)
        )
        val keyboardEnabled = enabledComponent(
            Settings.Secure.ENABLED_INPUT_METHODS,
            ComponentName(context, ShraddhaKeyboardService::class.java)
        )
        val notificationListenerEnabled = enabledComponent(
            "enabled_notification_listeners",
            ComponentName(context, ShraddhaNotificationListener::class.java)
        )
        return listOf(
            runtime("microphone", "माइक्रोफोन", Manifest.permission.RECORD_AUDIO),
            runtime("camera", "कैमरा", Manifest.permission.CAMERA),
            runtime("contacts", "Contacts", Manifest.permission.READ_CONTACTS),
            runtime("phone", "Phone calling", Manifest.permission.CALL_PHONE),
            runtime("sms", "SMS sending", Manifest.permission.SEND_SMS),
            runtime("notifications", "Notifications", Manifest.permission.POST_NOTIFICATIONS, 33),
            special("overlay", "Floating AI Orb", Settings.canDrawOverlays(context), "Display over other apps खोलें"),
            special("accessibility", "App control", accessibilityEnabled, "Accessibility settings खोलें"),
            special("keyboard", "Shraddha keyboard", keyboardEnabled, "On-screen keyboard settings खोलें"),
            special("notification_listener", "Notification reading", notificationListenerEnabled, "Notification access settings खोलें")
        )
    }
}
