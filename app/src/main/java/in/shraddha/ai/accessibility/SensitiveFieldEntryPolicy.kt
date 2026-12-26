package `in`.shraddha.ai.accessibility

/** Pure validation for the short-lived, user-approved sensitive-field handoff. */
internal object SensitiveFieldEntryPolicy {
    fun isValidPackageName(value: String): Boolean =
        value.length in 3..255 && value.split('.').size >= 2 &&
            value.split('.').all { segment ->
                segment.length in 1..63 && segment.matches(Regex("[A-Za-z][A-Za-z0-9_]*"))
            }

    fun isValidTargetLabel(value: String): Boolean =
        value.isNotBlank() && value.trim().length <= 128 &&
            value.none { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }

    fun isValidSecretLength(length: Int): Boolean = length in 1..512

    fun isValidSecret(secret: CharArray): Boolean =
        isValidSecretLength(secret.size) && secret.none { character ->
            val type = Character.getType(character.code)
            type == Character.CONTROL.toInt() ||
                (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
        }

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
            now < expiresAt
}
