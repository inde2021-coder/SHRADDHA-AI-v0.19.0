package com.Lia.assistant.ui.screens.devices

import org.json.JSONObject

/** Validates the bounded Windows recovery response before it reaches the Android UI. */
object RecoveryPickerPreviewPolicy {
    private const val PREVIEW_PREFIX = "RECOVERY_PREVIEW:"

    fun isFinalResponse(result: String): Boolean {\n        if (result.length > 1_200) return result.startsWith(PREVIEW_PREFIX)\n        if (result.startsWith(PREVIEW_PREFIX)) return true\n        return runCatching { JSONObject(result).optString("status") == "empty" }.getOrDefault(false)\n    }\n\n    fun summarize(result: String): String {
        if (result.length > 1_200) return invalid()
        val jsonText = if (result.startsWith(PREVIEW_PREFIX)) {
            result.removePrefix(PREVIEW_PREFIX)
        } else {
            result
        }
        val payload = runCatching { JSONObject(jsonText) }.getOrNull() ?: return invalid()

        if (payload.opt("execution_approved") != false) return invalid()
        if (payload.optString("status") == "empty") {
            return "Windows पर कोई recoverable Office workflow नहीं मिला।"
        }
        if (!result.startsWith(PREVIEW_PREFIX)) return invalid()

        val recoveryId = payload.opt("recovery_id") as? String ?: return invalid()
        val state = payload.opt("state") as? String ?: return invalid()
        val completed = payload.opt("completed_steps") as? Int ?: return invalid()
        val total = payload.opt("total_steps") as? Int ?: return invalid()
        val remaining = payload.opt("remaining_steps") as? Int ?: return invalid()
        val operation = payload.opt("next_operation") as? String ?: return invalid()
        val inspection = payload.opt("requires_inspection") as? Boolean ?: return invalid()

        if (!recoveryId.matches(Regex("[a-f0-9]{64}")) ||
            !state.matches(Regex("[A-Za-z0-9_ -]{1,24}")) ||
            completed !in 0..30 || total !in completed..30 ||
            remaining != total - completed ||
            !operation.matches(Regex("[a-z0-9_]{0,48}"))) return invalid()

        return "Resume preview • $state\n$completed/$total steps पूरे • $remaining बाकी\n" +
            "अगला operation: ${operation.ifBlank { "—" }}\n" +
            (if (inspection) "रुके हुए step का manual inspection जरूरी है।\n" else "") +
            "यह केवल preview है। Windows पर अलग approval के बिना कोई step execute नहीं होगा।"
    }

    private fun invalid() =
        "Windows से आया recovery preview अमान्य था; इसे स्वीकार नहीं किया गया।"
}
