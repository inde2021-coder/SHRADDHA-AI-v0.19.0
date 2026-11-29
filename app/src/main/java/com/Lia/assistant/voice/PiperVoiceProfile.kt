package com.Lia.assistant.voice

import org.json.JSONObject

/**
 * Bounded synthesis controls from the imported Piper model metadata.
 * These values tune the selected voice; they do not change or authenticate its identity.
 */
internal data class PiperVoiceProfile(
    val noiseScale: Float,
    val noiseScaleW: Float,
    val lengthScale: Float
) {
    companion object {
        private const val DEFAULT_NOISE_SCALE = 0.667
        private const val DEFAULT_NOISE_SCALE_W = 0.8
        private const val DEFAULT_LENGTH_SCALE = 1.0

        fun fromJson(json: String): PiperVoiceProfile {
            require(json.length in 2..(2 * 1024 * 1024)) {
                "Piper voice metadata is empty or oversized."
            }
            val inference = JSONObject(json).optJSONObject("inference")
                ?: JSONObject()
            val noiseScale = readNumber(inference, "noise_scale", DEFAULT_NOISE_SCALE)
            val noiseScaleW = readNumber(inference, "noise_w", DEFAULT_NOISE_SCALE_W)
            val lengthScale = readNumber(inference, "length_scale", DEFAULT_LENGTH_SCALE)

            require(noiseScale.isFinite() && noiseScale in 0.0..2.0) {
                "Piper metadata noise_scale must be between 0 and 2."
            }
            require(noiseScaleW.isFinite() && noiseScaleW in 0.0..2.0) {
                "Piper metadata noise_w must be between 0 and 2."
            }
            require(lengthScale.isFinite() && lengthScale in 0.5..2.0) {
                "Piper metadata length_scale must be between 0.5 and 2."
            }
            return PiperVoiceProfile(
                noiseScale = noiseScale.toFloat(),
                noiseScaleW = noiseScaleW.toFloat(),
                lengthScale = lengthScale.toFloat()
            )
        }

        private fun readNumber(inference: JSONObject, key: String, fallback: Double): Double {
            if (!inference.has(key)) return fallback
            val value = inference.get(key)
            require(value is Number) { "Piper metadata $key must be a JSON number." }
            return value.toDouble()
        }
    }
}
