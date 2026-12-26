package `in`.shraddha.ai.future

import `in`.shraddha.ai.operator.ScreenSnapshot
import java.security.MessageDigest
import java.util.Locale

/**
 * Converts two independently captured Accessibility snapshots into bounded macro evidence.
 * Call only after the action dispatch has returned; the monotonic timestamp is captured here.
 * Sensitive fields are excluded and raw screen text is never persisted by this helper.
 */
object MacroProtocolScreenEvidence {
    private const val MAX_ELEMENTS = 500
    private const val MAX_TEXT_LENGTH = 2_000

    fun fromSnapshots(
        before: ScreenSnapshot,
        after: ScreenSnapshot,
        expectedVisibleText: String
    ): MacroProtocolVerificationEvidence? {
        if (before.elements.size > MAX_ELEMENTS || after.elements.size > MAX_ELEMENTS) return null
        if (expectedVisibleText.length > 120 || expectedVisibleText.any { it.isISOControl() }) return null

        val beforeText = visibleText(before)
        val afterText = visibleText(after)
        if (beforeText == null || afterText == null) return null
        val expected = normalize(expectedVisibleText)
        val absentBefore = expected.isBlank() || beforeText.none { normalize(it).contains(expected) }

        return MacroProtocolVerificationEvidence(
            beforeFingerprint = fingerprint(before, beforeText),
            currentFingerprint = fingerprint(after, afterText),
            expectedTextAbsentBefore = absentBefore,
            visibleText = afterText,
            capturedAtElapsedNanos = System.nanoTime()
        )
    }

    private fun visibleText(snapshot: ScreenSnapshot): List<String>? {
        val result = snapshot.elements.asSequence()
            .filterNot { it.password }
            .flatMap { sequenceOf(it.text, it.description, it.hintText) }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toList()
        if (result.size > MAX_ELEMENTS * 3 || result.any { it.length > MAX_TEXT_LENGTH }) return null
        return result
    }

    private fun fingerprint(snapshot: ScreenSnapshot, visible: List<String>): String {
        val material = buildString {
            append(snapshot.packageName.take(240)).append('|')
            append(snapshot.activityName.take(240)).append('|')
            snapshot.elements.take(MAX_ELEMENTS).forEach { element ->
                if (!element.password) {
                    append(element.id.take(240)).append('|')
                    append(element.className.take(240)).append('|')
                    append(element.screenLeft).append(',').append(element.screenTop).append(',')
                    append(element.screenRight).append(',').append(element.screenBottom).append('|')
                    append(normalize(element.text).take(MAX_TEXT_LENGTH)).append('|')
                    append(normalize(element.description).take(MAX_TEXT_LENGTH)).append(';')
                }
            }
            // Include visible hints as well; this avoids treating a hint-only UI transition as identical.
            visible.forEach { append(normalize(it).take(MAX_TEXT_LENGTH)).append(';') }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
}
