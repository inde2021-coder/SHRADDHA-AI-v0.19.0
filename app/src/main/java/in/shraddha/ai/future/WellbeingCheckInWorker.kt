package `in`.shraddha.ai.future

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.Lia.assistant.MainActivity
import `in`.shraddha.ai.link.DeviceCredentialStore

/** Periodic, opt-in check-in. Android background restrictions are respected via a tap-to-call notification. */
class WellbeingCheckInWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private fun notifyStalePeerWarning(store: WellbeingCheckInStore, staleCount: Int) {
        if (!store.markStalePeerWarning()) return
        val channelId = "shraddha_wellbeing_checkin"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "Shraddha wellbeing check-ins", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openIntent = PendingIntent.getActivity(
            applicationContext, 4815,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(applicationContext.applicationInfo.icon)
            .setContentTitle("Shraddha AI — linked device offline")
            .setContentText("${staleCount} linked device(s) have stale activity telemetry.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "${staleCount} linked device(s) ने 15 मिनट से authenticated heartbeat नहीं भेजा। सुरक्षा के लिए wellbeing check-in रुका है। Device को reconnect करें या Device Center से unpair करें; missing telemetry को inactivity नहीं माना गया।"
            ))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(4815, notification) }
    }

    override fun doWork(): Result {
        val store = WellbeingCheckInStore(applicationContext)
        val settings = store.settings()
        if (!settings.enabled) return Result.success()
        // WorkManager may start a fresh app process where DeviceLinkManager has not
        // restored its in-memory session. Read only the encrypted, Keystore-backed device ID.
        val localDeviceId = runCatching {
            DeviceCredentialStore(applicationContext).loadResult().getOrNull()?.deviceId.orEmpty()
        }.getOrDefault("")
        if (localDeviceId.isBlank()) return Result.success()
        // Exactly one user-selected SIM caller is permitted. A blank or stale selection
        // must never cause every paired phone to independently offer a check-in.
        if (!WellbeingCheckInPolicy.isAuthorizedCallerDevice(settings.callerDeviceId, localDeviceId)) {
            return Result.success()
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return Result.success()
        if (!NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()) return Result.success()

        val stalePeers = store.stalePeerDeviceIds()
        if (stalePeers.isNotEmpty() && !settings.allowStalePeerCheckIn) {
            notifyStalePeerWarning(store, stalePeers.size)
            return Result.success()
        }
        val hasTelephony = applicationContext.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        if (!hasTelephony) return Result.success()
        if (!store.shouldPrompt()) return Result.success()
        // Only numbers the user explicitly confirmed are eligible. A destination
        // matching the caller SIM is excluded where the user supplied that SIM number.
        val destinations = WellbeingCheckInPolicy.eligibleDestinations(
            primary = settings.primaryNumber,
            primaryConfirmed = settings.primaryNumberConfirmed,
            alternate = settings.alternateNumber,
            alternateConfirmed = settings.alternateNumberConfirmed,
            callerSimNumber = settings.callerSimNumber
        )
        val destination = destinations.firstOrNull() ?: return Result.success()
        val channelId = "shraddha_wellbeing_checkin"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "Shraddha wellbeing check-ins", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val callIntent = store.callIntent(applicationContext, destination) ?: return Result.success()
        val pending = PendingIntent.getActivity(
            applicationContext, 4812, callIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            applicationContext, 4813,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alternate = destinations.drop(1).firstOrNull()
        val notificationBuilder = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(applicationContext.applicationInfo.icon)
            .setContentTitle("Shraddha AI — wellbeing check-in")
            .setContentText(
                if (stalePeers.isNotEmpty()) "⚠️ ${stalePeers.size} linked device(s) offline; last-known activity used."
                else "आपसे काफी समय से बातचीत नहीं हुई। क्या आप ठीक हैं?"
            )
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "आपसे काफी समय से बातचीत नहीं हुई। क्या आप ठीक हैं? चाहें तो नीचे दिए बटन से अपने फोन की SIM से कॉल करें।" +
                    if (stalePeers.isNotEmpty()) "\\n\\n⚠️ ${stalePeers.size} linked device(s) offline हैं। समय की गणना last-known activity से हुई है; inactivity की पुष्टि नहीं है।"
                    else ""
            ))
            .setContentIntent(openIntent)
            .addAction(0, if (destination == settings.primaryNumber) "प्राथमिक नंबर पर SIM कॉल" else "पुष्ट वैकल्पिक नंबर पर SIM कॉल", pending)
            .setAutoCancel(true)
        if (alternate != null) {
            val alternateIntent = store.callIntent(applicationContext, alternate)
            if (alternateIntent != null) {
                val alternatePending = PendingIntent.getActivity(
                    applicationContext, 4814, alternateIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                notificationBuilder.addAction(0, "वैकल्पिक नंबर", alternatePending)
            }
        }
        val notification = notificationBuilder.build()
        return try {
            manager.notify(4812, notification)
            store.markPrompted()
            Result.success()
        } catch (_: SecurityException) {
            Result.success()
        }
    }
}

/** Schedule one periodic check on the Android device explicitly selected as the caller. */
object WellbeingCheckInScheduler {
    private const val UNIQUE_WORK = "shraddha_wellbeing_checkin_48h"

    fun schedule(context: Context) {
        val request = androidx.work.PeriodicWorkRequestBuilder<WellbeingCheckInWorker>(
            15, java.util.concurrent.TimeUnit.MINUTES
        ).build()
        androidx.work.WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            UNIQUE_WORK, androidx.work.ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    fun cancel(context: Context) {
        androidx.work.WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK)
    }
}
