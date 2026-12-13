package `in`.shraddha.ai.future

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.UUID

/**
 * Local, consent-gated settings for the SIM-only wellbeing check-in.
 * Only coarse activity timestamps and explicitly selected call destinations are stored.
 */
class WellbeingCheckInStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("shraddha_wellbeing_checkin", Context.MODE_PRIVATE)

    data class Settings(
        val enabled: Boolean,
        val thresholdHours: Int,
        val primaryNumber: String,
        val alternateNumber: String,
        val callerDeviceId: String,
        val quietStartMinutes: Int,
        val quietEndMinutes: Int,
        val primaryNumberConfirmed: Boolean,
        val alternateNumberConfirmed: Boolean,
        val callerSimNumber: String,
        val allowStalePeerCheckIn: Boolean
    )

    fun settings() = Settings(
        enabled = prefs.getBoolean("enabled", false),
        thresholdHours = prefs.getInt("threshold_hours", 48).coerceIn(24, 720),
        primaryNumber = prefs.getString("primary_number", "").orEmpty(),
        alternateNumber = prefs.getString("alternate_number", "").orEmpty(),
        callerDeviceId = prefs.getString("caller_device_id", "").orEmpty(),
        quietStartMinutes = prefs.getInt("quiet_start", 22 * 60).coerceIn(0, 1439),
        quietEndMinutes = prefs.getInt("quiet_end", 7 * 60).coerceIn(0, 1439),
        primaryNumberConfirmed = prefs.getString("primary_confirmed_number", "").orEmpty() ==
            prefs.getString("primary_number", "").orEmpty() &&
            prefs.getString("primary_number", "").orEmpty().isNotBlank(),
        alternateNumberConfirmed = prefs.getString("alternate_confirmed_number", "").orEmpty() ==
            prefs.getString("alternate_number", "").orEmpty() &&
            prefs.getString("alternate_number", "").orEmpty().isNotBlank(),
        callerSimNumber = prefs.getString("caller_sim_number", "").orEmpty(),
        allowStalePeerCheckIn = prefs.getBoolean("allow_stale_peer_checkin", false)
    )

    fun configure(
        enabled: Boolean,
        primaryNumber: String,
        alternateNumber: String = "",
        callerDeviceId: String = "",
        thresholdHours: Int = 48,
        quietStartMinutes: Int = 22 * 60,
        quietEndMinutes: Int = 7 * 60,
        confirmPrimaryNumber: Boolean = false,
        confirmAlternateNumber: Boolean = false,
        callerSimNumber: String = "",
        allowStalePeerCheckIn: Boolean = false
    ): Boolean {
        val primary = primaryNumber.trim()
        val alternate = alternateNumber.trim()
        val callerSim = callerSimNumber.trim()
        if (thresholdHours !in 24..720 ||
            (enabled && !WellbeingCheckInPolicy.isValidDeviceId(callerDeviceId)) ||
            (enabled && (!WellbeingCheckInPolicy.validPhoneNumber(primary) || !confirmPrimaryNumber)) ||
            (enabled && alternate.isNotBlank() &&
                (!WellbeingCheckInPolicy.validPhoneNumber(alternate) || !confirmAlternateNumber)) ||
            (primary.isNotBlank() && !WellbeingCheckInPolicy.validPhoneNumber(primary)) ||
            (alternate.isNotBlank() && !WellbeingCheckInPolicy.validPhoneNumber(alternate)) ||
            (callerSim.isNotBlank() && !WellbeingCheckInPolicy.validPhoneNumber(callerSim)) ||
            quietStartMinutes !in 0..1439 || quietEndMinutes !in 0..1439) return false
        prefs.edit()
            .putBoolean("enabled", enabled)
            .putString("primary_number", primary)
            .putString("alternate_number", alternate)
            .putString("primary_confirmed_number", if (confirmPrimaryNumber) primary else "")
            .putString("alternate_confirmed_number", if (confirmAlternateNumber) alternate else "")
            .putString("caller_sim_number", callerSim)
            .putBoolean("allow_stale_peer_checkin", allowStalePeerCheckIn)
            .putString("caller_device_id", callerDeviceId.take(100))
            .putInt("threshold_hours", thresholdHours)
            .putInt("quiet_start", quietStartMinutes)
            .putInt("quiet_end", quietEndMinutes)
            .apply()
        if (enabled) WellbeingCheckInScheduler.schedule(appContext)
        else WellbeingCheckInScheduler.cancel(appContext)
        return true
    }

    fun recordActivity(observedAt: Long = System.currentTimeMillis()) {
        val now = System.currentTimeMillis()
        if (observedAt <= 0L || observedAt > now + 60_000L || observedAt < now - 120_000L) return
        val previous = prefs.getLong("last_activity_at", 0L)
        if (observedAt >= previous) {
            prefs.edit().putLong("last_activity_at", observedAt).apply()
        }
    }

    fun localActivityAt(): Long = prefs.getLong("last_activity_at", 0L)

    /** Store only a bounded, coarse timestamp from a mutually verified paired device. */
    fun recordPeerActivity(peerDeviceId: String, observedAt: Long = System.currentTimeMillis()): Boolean {
        if (!WellbeingCheckInPolicy.isValidDeviceId(peerDeviceId)) return false
        val now = System.currentTimeMillis()
        if (observedAt <= 0L || observedAt > now + 60_000L || observedAt < now - 120_000L) return false
        val key = "peer_activity_$peerDeviceId"
        val previous = prefs.getLong(key, 0L)
        if (observedAt < previous) return false
        prefs.edit().putLong(key, observedAt).apply()
        return true
    }

    /** Record a coarse authenticated-peer liveness timestamp; never stores content or location. */
    fun recordPeerHeartbeat(peerDeviceId: String, observedAt: Long = System.currentTimeMillis()): Boolean {
        if (!WellbeingCheckInPolicy.isValidDeviceId(peerDeviceId)) return false
        val now = System.currentTimeMillis()
        if (observedAt <= 0L || observedAt > now + 60_000L || observedAt < now - 120_000L) return false
        prefs.edit().putLong("peer_seen_$peerDeviceId", observedAt).apply()
        return true
    }

    /** A linked device with no authenticated packet for 15 minutes is stale, not inactive. */
    fun stalePeerDeviceIds(
        now: Long = System.currentTimeMillis(),
        staleAfterMillis: Long = 15L * 60L * 1000L
    ): Set<String> {
        if (now <= 0L || staleAfterMillis <= 0L) return emptySet()
        return prefs.all.mapNotNull { (key, value) ->
            if (!key.startsWith("peer_seen_") || value !is Long) return@mapNotNull null
            val peerId = key.removePrefix("peer_seen_")
            if (!WellbeingCheckInPolicy.isValidDeviceId(peerId)) return@mapNotNull null
            if (value > now + 60_000L || now - value > staleAfterMillis) peerId else null
        }.toSet()
    }

    /** Emit at most one stale-peer warning per local calendar day. */
    fun markStalePeerWarning(now: Long = System.currentTimeMillis()): Boolean {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date(now))
        if (prefs.getString("stale_peer_warning_day", "") == day) return false
        prefs.edit().putString("stale_peer_warning_day", day).apply()
        return true
    }

    fun removePeerActivity(peerDeviceId: String) {
        if (WellbeingCheckInPolicy.isValidDeviceId(peerDeviceId)) {
            prefs.edit()
                .remove("peer_activity_$peerDeviceId")
                .remove("peer_seen_$peerDeviceId")
                .apply()
        }
    }

    /** Latest activity on this phone or any paired phone that has reported recently. */
    fun lastActivityAt(): Long {
        val peerTimestamps = prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith("peer_activity_") && value is Long) value else null
        }
        return WellbeingCheckInPolicy.latestActivityAt(localActivityAt(), peerTimestamps)
    }

    fun shouldPrompt(now: Long = System.currentTimeMillis()): Boolean {
        val s = settings()
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val minutes = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val quiet = WellbeingCheckInPolicy.quietHoursContains(minutes, s.quietStartMinutes, s.quietEndMinutes)
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(now))
        val attempts = if (prefs.getString("attempt_day", "") == day) prefs.getInt("attempts_today", 0) else 0
        val decision = WellbeingCheckInPolicy.evaluate(
            enabled = s.enabled,
            lastActivityAt = lastActivityAt(),
            now = now,
            thresholdMillis = s.thresholdHours.toLong() * 60L * 60L * 1000L,
            quietHours = quiet,
            promptsToday = attempts,
            dailyLimit = 1
        )
        return decision == WellbeingCheckInPolicy.Decision.READY
    }

    fun markPrompted(now: Long = System.currentTimeMillis()) {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(now))
        val previous = if (prefs.getString("attempt_day", "") == day) prefs.getInt("attempts_today", 0) else 0
        prefs.edit().putString("attempt_day", day).putInt("attempts_today", previous + 1).putLong("last_prompt_at", now).apply()
    }

    fun callIntent(context: Context, destination: String): Intent? {
        if (!WellbeingCheckInPolicy.validPhoneNumber(destination)) return null
        val clean = destination.filter { it.isDigit() || it == '+' }
        // Always open the system dialer: the user chooses the SIM and confirms the call.
        // This deliberately avoids READ_PHONE_STATE and prevents unattended carrier calls.
        return Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun requestId(): String = UUID.randomUUID().toString().replace("-", "")
}
