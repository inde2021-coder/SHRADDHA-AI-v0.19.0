package `in`.shraddha.ai.future

/** Pure decision policy for the opt-in SIM wellbeing check-in. */
object WellbeingCheckInPolicy {
    enum class Decision { DISABLED, ACTIVITY_RECENT, CLOCK_INVALID, QUIET_HOURS, DAILY_LIMIT, NOT_DUE, READY }

    fun evaluate(
        enabled: Boolean,
        lastActivityAt: Long,
        now: Long,
        thresholdMillis: Long = 48L * 60L * 60L * 1000L,
        quietHours: Boolean = false,
        promptsToday: Int = 0,
        dailyLimit: Int = 1
    ): Decision {
        if (!enabled) return Decision.DISABLED
        if (lastActivityAt <= 0L || now < lastActivityAt || thresholdMillis <= 0L) return Decision.CLOCK_INVALID
        if (now - lastActivityAt < thresholdMillis) return Decision.NOT_DUE
        if (quietHours) return Decision.QUIET_HOURS
        if (promptsToday >= dailyLimit.coerceAtLeast(1)) return Decision.DAILY_LIMIT
        return Decision.READY
    }

    fun latestActivityAt(localActivityAt: Long, peerActivityAt: Collection<Long>): Long =
        peerActivityAt.fold(localActivityAt) { latest, candidate -> maxOf(latest, candidate) }

    fun isValidDeviceId(value: String): Boolean =
        value.matches(Regex("[A-Za-z0-9_-]{8,100}"))

    fun isAuthorizedCallerDevice(configuredDeviceId: String, localDeviceId: String): Boolean {
        return isValidDeviceId(configuredDeviceId) &&
            isValidDeviceId(localDeviceId) &&
            configuredDeviceId == localDeviceId
    }

    fun validPhoneNumber(value: String): Boolean {
        val candidate = value.trim()
        if (!candidate.matches(Regex("""\+?[0-9\s().-]+"""))) return false
        val digits = candidate.count(Char::isDigit)
        return digits in 7..15
    }

    /** Compare only normalized digits; no country-code guessing is performed. */
    fun isSamePhoneNumber(first: String, second: String): Boolean {
        val a = first.filter(Char::isDigit)
        val b = second.filter(Char::isDigit)
        return a.length >= 7 && a == b
    }

    /** Ordered, user-confirmed destinations with caller-SIM self-calls removed. */
    fun eligibleDestinations(
        primary: String,
        primaryConfirmed: Boolean,
        alternate: String,
        alternateConfirmed: Boolean,
        callerSimNumber: String
    ): List<String> {
        val candidates = listOf(
            primary.takeIf { primaryConfirmed },
            alternate.takeIf { alternateConfirmed }
        ).filterNotNull().filter(::validPhoneNumber)
        return candidates.filterNot { destination ->
            callerSimNumber.isNotBlank() && isSamePhoneNumber(destination, callerSimNumber)
        }.distinctBy { it.filter(Char::isDigit) }
    }

    fun quietHoursContains(nowMinutes: Int, startMinutes: Int, endMinutes: Int): Boolean {
        if (nowMinutes !in 0..1439 || startMinutes !in 0..1439 || endMinutes !in 0..1439) return false
        if (startMinutes == endMinutes) return false
        return if (startMinutes < endMinutes) nowMinutes in startMinutes until endMinutes
        else nowMinutes >= startMinutes || nowMinutes < endMinutes
    }
}
