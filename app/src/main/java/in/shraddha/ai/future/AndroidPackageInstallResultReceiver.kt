package `in`.shraddha.ai.future

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.content.pm.PackageManager

/** Persists a bounded, non-sensitive summary and notifies the user when Android needs confirmation. */
class AndroidPackageInstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty().take(240)
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val label = when (status) {
            PackageInstaller.STATUS_SUCCESS -> "SUCCESS"
            PackageInstaller.STATUS_PENDING_USER_ACTION -> "PENDING_USER_ACTION"
            PackageInstaller.STATUS_FAILURE_ABORTED -> "ABORTED"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "BLOCKED"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "CONFLICT"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "INCOMPATIBLE"
            PackageInstaller.STATUS_FAILURE_INVALID -> "INVALID"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "STORAGE"
            else -> "FAILURE"
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("session_id", sessionId)
            .putString("status", label)
            .putString("message", message)
            .apply()

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirmation = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
            } ?: run {
                updateStatus(context, "CONFIRMATION_UNAVAILABLE",
                    "Android requested confirmation but did not provide its confirmation screen.")
                return
            }
            showConfirmationNotification(context, sessionId, confirmation)
        }
    }

    private fun showConfirmationNotification(context: Context, sessionId: Int, confirmation: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: run {
            updateStatus(context, "NOTIFICATION_UNAVAILABLE",
                "Android needs your approval. Open Shraddha AI and check update status.")
            return
        }
        if (!manager.areNotificationsEnabled() ||
            (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
        ) {
            updateStatus(context, "NOTIFICATION_PERMISSION_REQUIRED",
                "Android needs your approval. Enable Shraddha AI notifications, then reopen update status.")
            return
        }
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "App update confirmation", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val launch = Intent(context, AndroidPackageInstallConfirmationActivity::class.java)
            .putExtra(AndroidPackageInstallConfirmationActivity.EXTRA_CONFIRMATION_INTENT, confirmation)
        val pending = PendingIntent.getActivity(
            context, sessionId, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }.setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Shraddha AI update ready")
            .setContentText("Android needs your confirmation to install the update.")
            .setCategory(Notification.CATEGORY_SYSTEM)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        val posted = runCatching { manager.notify(sessionId.coerceAtLeast(1), notification) }.isSuccess
        if (!posted) {
            updateStatus(context, "NOTIFICATION_UNAVAILABLE",
                "Android needs your approval. Open Shraddha AI and check update status.")
        }
    }

    private fun updateStatus(context: Context, status: String, message: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("status", status)
            .putString("message", message.take(240))
            .apply()
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "in.shraddha.ai.action.PACKAGE_INSTALL_STATUS"
        private const val PREFS = "package_install_status"
        private const val CHANNEL_ID = "shraddha_package_update_confirmation"
    }
}
