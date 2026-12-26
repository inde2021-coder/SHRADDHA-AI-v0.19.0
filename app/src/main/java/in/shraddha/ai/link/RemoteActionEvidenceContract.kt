package `in`.shraddha.ai.link

import org.json.JSONObject
import java.net.URI

/**
 * Versioned evidence envelope shared by Android and the Windows companion.
 *
 * Authentication proves who sent the report. This contract separately binds the report
 * to one action and one observed target-application state. It does not turn a relay ACK
 * or a companion assertion into Android-side independent verification.
 */
object RemoteActionEvidenceContract {
    const val VERSION = 1
    private val actionIdPattern = Regex("[A-Za-z0-9_-]{12,64}")
    private val fingerprintPattern = Regex("[a-fA-F0-9]{64}")
    private val allowedSources = setOf("windows_accessibility", "windows_browser_dom")
    private val allowedKinds = setOf(
        "VISIBLE_STATE_CHANGED", "MESSAGE_VISIBLE_IN_TARGET", "SENT_ITEM_VISIBLE",
        "FORM_SUBMISSION_CONFIRMED", "RECORD_ID_CONFIRMED", "UPLOAD_RESPONSE_CONFIRMED",
        "POST_RELOAD_STATE_CONFIRMED"
    )

    data class Evidence(
        val actionId: String,
        val actionKind: String,
        val targetApplication: String,
        val targetWindow: String,
        val source: String,
        val kind: String,
        val observedAtEpochMs: Long,
        val beforeFingerprint: String,
        val afterFingerprint: String,
        val stateSummary: String,
        val recordId: String = "",
        val parentRecordId: String = ""
    )

    private val allowedOperations = setOf(
        "inspect_map", "verify_map_layers", "add_awd_row", "fill_awd_row",
        "autocomplete", "activate_map_tool", "attach_document", "upload_document",
        "attach_boundary_kml", "upload_boundary_kml", "reopen_plot_after_boundary_upload"
    )

    fun isKnownOperation(operation: String): Boolean =
        operation.length in 1..64 && operation in allowedOperations

    fun requiresTargetEvidence(operation: String): Boolean =
        operation in setOf(
            "upload_document", "upload_boundary_kml", "reopen_plot_after_boundary_upload",
            "add_awd_row", "fill_awd_row", "autocomplete", "activate_map_tool"
        )

    private fun hasUnsafeText(value: String): Boolean = value.any {
        val type = Character.getType(it.code)
        type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
    }

    private fun isApprovedTargetApplication(value: String): Boolean = runCatching {
        if (value.length !in 1..200 || value.any {
                it.isWhitespace() || Character.getType(it.code) == Character.CONTROL.toInt() ||
                    Character.getType(it.code) == Character.FORMAT.toInt()
            }) return@runCatching false
        val uri = URI(value)
        val host = uri.host?.lowercase() ?: return@runCatching false
        val authority = uri.rawAuthority.orEmpty()
        val rawPath = uri.rawPath ?: return@runCatching false
        val segments = rawPath.split('/').drop(1)
        uri.scheme.equals("https", ignoreCase = true) &&
            host in setOf("akkps.ngo", "www.akkps.ngo") &&
            (authority.equals(host, true) || authority.equals("$host:443", true)) &&
            uri.userInfo == null && uri.rawUserInfo == null &&
            uri.port in setOf(-1, 443) && uri.rawQuery == null && uri.fragment == null &&
            '\\' !in rawPath && '%' !in rawPath &&
            segments.isNotEmpty() && segments.first() == "runner" &&
            segments.drop(1).all { it.isNotEmpty() && it != "." && it != ".." }
    }.getOrDefault(false)

    fun parse(payload: JSONObject, expectedActionId: String, expectedActionKind: String): Evidence? {
        val raw = payload.optJSONObject("targetEvidence")
            ?: payload.optJSONObject("evidence")
            ?: return null
        val expectedKeys = setOf(
            "contract_version", "action_id", "action_kind", "target_application",
            "target_window", "source", "kind", "observed_at_epoch_ms",
            "before_fingerprint", "after_fingerprint", "state_summary",
            "record_id", "parent_record_id"
        )
        val actualKeys = mutableSetOf<String>()
        val keyIterator = raw.keys()
        while (keyIterator.hasNext()) actualKeys += keyIterator.next()
        val contractVersion = raw.opt("contract_version")
        val observedAt = raw.opt("observed_at_epoch_ms")
        val stringKeys = expectedKeys - setOf("contract_version", "observed_at_epoch_ms")
        if (actualKeys != expectedKeys ||
            (contractVersion !is Int && contractVersion !is Long) ||
            (contractVersion as Number).toLong() != VERSION.toLong() ||
            (observedAt !is Int && observedAt !is Long) ||
            stringKeys.any { raw.opt(it) !is String }) return null
        val evidence = Evidence(
            actionId = raw.getString("action_id"),
            actionKind = raw.getString("action_kind"),
            targetApplication = raw.getString("target_application").trim(),
            targetWindow = raw.getString("target_window").trim(),
            source = raw.getString("source"),
            kind = raw.getString("kind"),
            observedAtEpochMs = (observedAt as Number).toLong(),
            beforeFingerprint = raw.getString("before_fingerprint"),
            afterFingerprint = raw.getString("after_fingerprint"),
            stateSummary = raw.getString("state_summary"),
            recordId = raw.getString("record_id"),
            parentRecordId = raw.getString("parent_record_id")
        )
        val now = System.currentTimeMillis()
        val evidenceTimeFresh = evidence.observedAtEpochMs in (now - 10 * 60 * 1000L)..(now + 2 * 60 * 1000L)
        val approvedTarget = isApprovedTargetApplication(evidence.targetApplication)
        return evidence.takeIf {
            approvedTarget && it.source == "windows_browser_dom" &&
                it.actionId == expectedActionId && actionIdPattern.matches(it.actionId) &&
                it.actionKind == expectedActionKind && it.actionKind.length in 1..32 &&
                it.targetApplication.length in 1..200 && it.targetWindow.length in 1..240 &&
                !hasUnsafeText(it.targetWindow) && !hasUnsafeText(it.stateSummary) &&
                !hasUnsafeText(it.recordId) && !hasUnsafeText(it.parentRecordId) &&
                it.source in allowedSources && it.kind in allowedKinds &&
                evidenceTimeFresh &&
                fingerprintPattern.matches(it.beforeFingerprint) &&
                fingerprintPattern.matches(it.afterFingerprint) &&
                (it.beforeFingerprint != it.afterFingerprint ||
                    it.kind == "POST_RELOAD_STATE_CONFIRMED") &&
                it.stateSummary.isNotBlank() && it.stateSummary.length <= 1000 &&
                it.recordId.length <= 160 && it.parentRecordId.length <= 160
        }
    }

    fun toJson(evidence: Evidence): JSONObject = JSONObject()
        .put("contract_version", VERSION)
        .put("action_id", evidence.actionId)
        .put("action_kind", evidence.actionKind)
        .put("target_application", evidence.targetApplication)
        .put("target_window", evidence.targetWindow)
        .put("source", evidence.source)
        .put("kind", evidence.kind)
        .put("observed_at_epoch_ms", evidence.observedAtEpochMs)
        .put("before_fingerprint", evidence.beforeFingerprint)
        .put("after_fingerprint", evidence.afterFingerprint)
        .put("state_summary", evidence.stateSummary)
        .put("record_id", evidence.recordId)
        .put("parent_record_id", evidence.parentRecordId)
}
