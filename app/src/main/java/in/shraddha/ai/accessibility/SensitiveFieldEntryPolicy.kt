package `in`.shraddha.ai.accessibility

/** Pure validation for the short-lived, user-approved sensitive-field handoff. */
internal object SensitiveFieldEntryPolicy {
    fun isValidPackageName(value: String): Boolean =
        value.length <= 255 && value.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))

    fun isValidTargetLabel(value: String): Boolean =
        value.isNotBlank() && value.trim().length <= 128 &&
            value.none { it.isISOControl() }

    fun isValidSecretLength(length: Int): Boolean = length in 1..512

    fun shouldAttempt(
        eventPackage: String,
        activeWindowPackage: String,
        expectedPackage: String,
        expiresAt: Long,
        now: Long
    ): Boolean =
        isValidPackageName(expectedPackage) &&
            eventPackage == expectedPackage &&
            activeWindowPackage == expectedPackage &&
            now <= expiresAt
}
