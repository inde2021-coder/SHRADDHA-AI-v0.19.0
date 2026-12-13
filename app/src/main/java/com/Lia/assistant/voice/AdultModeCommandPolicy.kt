package com.Lia.assistant.voice

/**
 * Hidden, voice-command-only Adult Mode gate.
 *
 * State is intentionally in-memory: every fresh voice session starts OFF and stop()
 * clears it. The mode is for consensual adult conversation and remains subject to model/provider safety rules.
 */
class AdultModeCommandPolicy {
    enum class State { OFF, AWAITING_AGE_CONFIRMATION, ON }
    enum class Event { NONE, AGE_CONFIRMATION_REQUIRED, ENABLED, DISABLED }

    var state: State = State.OFF
        private set

    @Synchronized
    fun accept(transcript: String): Event {
        val command = normalize(transcript)
        if (command in OFF_COMMANDS) {
            val wasActive = state != State.OFF
            state = State.OFF
            return if (wasActive) Event.DISABLED else Event.NONE
        }
        if (command in ON_COMMANDS) {
            if (state == State.ON) return Event.NONE
            state = State.AWAITING_AGE_CONFIRMATION
            return Event.AGE_CONFIRMATION_REQUIRED
        }
        if (state == State.AWAITING_AGE_CONFIRMATION && command in AGE_CONFIRMATIONS) {
            state = State.ON
            return Event.ENABLED
        }
        return Event.NONE
    }

    @Synchronized
    fun reset() {
        state = State.OFF
    }

    private fun normalize(value: String): String = value
        .lowercase(java.util.Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{M}\\p{N}+ ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private companion object {
        val ON_COMMANDS = setOf(
            "adult mode on", "adult mode chalu", "adult mode चालू",
            "एडल्ट मोड चालू", "एडल्ट मोड ऑन"
        )
        val OFF_COMMANDS = setOf(
            "adult mode off", "adult mode band", "adult mode बंद",
            "एडल्ट मोड बंद", "एडल्ट मोड ऑफ"
        )
        val AGE_CONFIRMATIONS = setOf(
            "i am 18 or older", "i confirm i am 18 or older",
            "i am 18+", "i confirm i am 18+", "yes i am 18 or older",
            "मैं 18 साल या उससे अधिक का हूं", "मैं 18 साल या उससे अधिक की हूं",
            "मैं 18 वर्ष से अधिक हूं", "मैं 18 वर्ष या उससे अधिक उम्र का हूं",
            "मैं 18 वर्ष या उससे अधिक उम्र की हूं", "मेरी उम्र 18 साल या उससे ज्यादा है",
            "मेरी उम्र 18 वर्ष या उससे अधिक है", "मेरी उम्र कम से कम 18 वर्ष है",
            "मेरी उम्र कम से कम 18 साल है"
        )
    }
}
