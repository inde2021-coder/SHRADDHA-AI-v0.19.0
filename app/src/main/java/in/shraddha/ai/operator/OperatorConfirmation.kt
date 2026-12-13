package `in`.shraddha.ai.operator

import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A short-lived, single-use approval bound to the exact operation the user saw.
 * It cannot be reused for a different target/value or replayed after 30 seconds.
 */
class OperatorConfirmation private constructor(
    private val fingerprint: String,
    private val issuedAtElapsedMs: Long,
    private val nonce: String
) {
    private val consumed = AtomicBoolean(false)

    internal fun consume(step: OperatorStep, nowElapsedMs: Long): Boolean {
        // nanoTime has an arbitrary origin and may be negative, so compare with
        // checked subtraction rather than assuming a non-negative clock value.
        val age = runCatching { Math.subtractExact(nowElapsedMs, issuedAtElapsedMs) }.getOrNull()
            ?: return false
        if (age !in 0..MAX_AGE_MS) return false
        if (fingerprint != fingerprint(step)) return false
        if (nonce.isBlank()) return false
        return consumed.compareAndSet(false, true)
    }

    companion object {
        private const val MAX_AGE_MS = 30_000L

        private fun hasBoundedInput(step: OperatorStep): Boolean {
            val fields = listOf(
                step.target to 200,
                step.value to 2000,
                step.expectedVisibleText to 500,
                step.expectedMessageText to 2000,
                step.requiredContextText to 1000
            )
            return fields.all { (value, maxLength) ->
                value.length <= maxLength && value.none {
                    val type = Character.getType(it.code)
                    it.code == 0 || it.code == 127 ||
                        (it.code < 32 && it.code != 10 && it.code != 9) ||
                        type == Character.FORMAT.toInt()
                }
            }
        }

        /** Call only from the positive button handler after a visible user approval dialog. */
        internal fun afterExplicitUserApproval(
            step: OperatorStep,
            nowElapsedMs: Long = System.nanoTime() / 1_000_000L
        ): OperatorConfirmation {
            require(hasBoundedInput(step)) { "Operator action input is invalid or exceeds its safety limits" }
            return OperatorConfirmation(fingerprint(step), nowElapsedMs, UUID.randomUUID().toString())
        }

        private fun fingerprint(step: OperatorStep): String {
            // Bind consent to every field that can change the side effect or its
            // evidence. In particular, a Send approval must not survive a recipient,
            // message, platform, or explicit-authorization change.
            val canonical = listOf(
                step.action.name,
                step.target,
                step.value,
                step.expectedVisibleText,
                step.requiresConfirmation.toString(),
                step.explicitlyAuthorizedByUser.toString(),
                step.requiredContextText,
                step.expectedMessageText,
                step.preferredPlatform?.name.orEmpty()
            ).joinToString("\u0000")
            return MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
