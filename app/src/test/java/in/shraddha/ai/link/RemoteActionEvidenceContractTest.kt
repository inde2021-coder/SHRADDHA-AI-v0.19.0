package `in`.shraddha.ai.link

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RemoteActionEvidenceContractTest {
    private fun payload(
        actionId: String = "0123456789abcdef01234567",
        actionKind: String = "akkps_workflow",
        before: String = "a".repeat(64),
        after: String = "b".repeat(64),
        evidenceKind: String = "POST_RELOAD_STATE_CONFIRMED"
    ) = JSONObject().put("evidence", JSONObject()
        .put("contract_version", 1)
        .put("action_id", actionId)
        .put("action_kind", actionKind)
        .put("target_application", "https://www.akkps.ngo/runner/plots/123")
        .put("target_window", "AKKPS Runner • Plot 123")
        .put("source", "windows_browser_dom")
        .put("kind", evidenceKind)
        .put("observed_at_epoch_ms", System.currentTimeMillis())
        .put("before_fingerprint", before)
        .put("after_fingerprint", after)
        .put("state_summary", "Same Plot route reopened; visible state changed.")
        .put("record_id", "boundary-456")
        .put("parent_record_id", "123"))

    @Test fun acceptsOnlyKnownBoundedAkkpsWorkflowOperations() {
        assertTrue(RemoteActionEvidenceContract.isKnownOperation("inspect_map"))
        assertTrue(RemoteActionEvidenceContract.isKnownOperation("upload_document"))
        assertFalse(RemoteActionEvidenceContract.isKnownOperation(""))
        assertFalse(RemoteActionEvidenceContract.isKnownOperation("upload_document_extra"))
        assertFalse(RemoteActionEvidenceContract.isKnownOperation("x".repeat(65)))
    }

    @Test fun evidenceRequirementIncludesVerifiedMapToolActivation() {
        assertTrue(RemoteActionEvidenceContract.requiresTargetEvidence("upload_document"))
        assertTrue(RemoteActionEvidenceContract.requiresTargetEvidence("upload_boundary_kml"))
        assertTrue(RemoteActionEvidenceContract.requiresTargetEvidence("reopen_plot_after_boundary_upload"))
        assertTrue(RemoteActionEvidenceContract.requiresTargetEvidence("add_awd_row"))
        assertTrue(RemoteActionEvidenceContract.requiresTargetEvidence("fill_awd_row"))
        assertTrue(RemoteActionEvidenceContract.requiresTargetEvidence("autocomplete"))
        assertTrue(RemoteActionEvidenceContract.requiresTargetEvidence("activate_map_tool"))
        assertFalse(RemoteActionEvidenceContract.requiresTargetEvidence("inspect_map"))
        assertFalse(RemoteActionEvidenceContract.requiresTargetEvidence("attach_document"))
    }

    @Test fun acceptsEvidenceBoundToExactActionAndTargetState() {
        val evidence = RemoteActionEvidenceContract.parse(
            payload(), "0123456789abcdef01234567", "akkps_workflow"
        )
        assertNotNull(evidence)
        assertEquals("boundary-456", evidence?.recordId)
    }

    @Test fun acceptsMatchingFingerprintsOnlyForPostReloadEvidence() {
        val matchingReload = RemoteActionEvidenceContract.parse(
            payload(before = "a".repeat(64), after = "a".repeat(64),
                evidenceKind = "POST_RELOAD_STATE_CONFIRMED"),
            "0123456789abcdef01234567", "akkps_workflow"
        )
        val matchingMutation = RemoteActionEvidenceContract.parse(
            payload(before = "a".repeat(64), after = "a".repeat(64),
                evidenceKind = "VISIBLE_STATE_CHANGED"),
            "0123456789abcdef01234567", "akkps_workflow"
        )
        assertNotNull(matchingReload)
        assertNull(matchingMutation)
    }

    @Test fun acceptsUploadAndVisibleStateEvidenceKinds() {
        val upload = RemoteActionEvidenceContract.parse(
            payload(evidenceKind = "UPLOAD_RESPONSE_CONFIRMED"),
            "0123456789abcdef01234567", "akkps_workflow"
        )
        val record = RemoteActionEvidenceContract.parse(
            payload(evidenceKind = "RECORD_ID_CONFIRMED"),
            "0123456789abcdef01234567", "akkps_workflow"
        )
        val visible = RemoteActionEvidenceContract.parse(
            payload(evidenceKind = "VISIBLE_STATE_CHANGED"),
            "0123456789abcdef01234567", "akkps_workflow"
        )
        assertNotNull(upload)
        assertNotNull(record)
        assertNotNull(visible)
    }

    @Test fun serializesTargetEvidenceForPeerForwardingWithoutReplacingProtocolEvidence() {
        val parsed = RemoteActionEvidenceContract.parse(
            payload(), "0123456789abcdef01234567", "akkps_workflow"
        )
        assertNotNull(parsed)
        val forwarded = JSONObject()
            .put("evidence", org.json.JSONArray().put(JSONObject().put("source", "windows_accessibility")))
            .put("targetEvidence", RemoteActionEvidenceContract.toJson(parsed!!))
        val reparsed = RemoteActionEvidenceContract.parse(
            forwarded, "0123456789abcdef01234567", "akkps_workflow"
        )
        assertNotNull(reparsed)
        assertEquals("boundary-456", reparsed?.recordId)
        assertTrue(forwarded.get("evidence") is org.json.JSONArray)
    }

    @Test fun parsesTargetEvidenceBesideTheSharedProtocolEvidenceArray() {
        val combined = JSONObject()
            .put("evidence", org.json.JSONArray().put(JSONObject().put("source", "windows_browser_dom")))
            .put("targetEvidence", payload().getJSONObject("evidence"))
        val parsed = RemoteActionEvidenceContract.parse(combined, "0123456789abcdef01234567", "akkps_workflow")
        assertNotNull(parsed)
        assertEquals("boundary-456", parsed?.recordId)
    }

    @Test fun rejectsMalformedTargetEvidenceWithoutTreatingProtocolEvidenceAsTargetProof() {
        val payload = JSONObject()
            .put("evidence", org.json.JSONArray().put(JSONObject().put("source", "windows_browser_dom")))
            .put("targetEvidence", JSONObject().put("contract_version", 99))
        assertNull(RemoteActionEvidenceContract.parse(payload, "0123456789abcdef01234567", "akkps_workflow"))
    }

    @Test fun rejectsWrongActionCorrelationOrKind() {
        assertNull(RemoteActionEvidenceContract.parse(payload(), "1123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(payload(), "0123456789abcdef01234567", "other_action"))
    }

    @Test fun rejectsUnknownFieldsAndCoercedTargetEvidenceTypes() {
        val base = payload().getJSONObject("evidence")
        assertNull(RemoteActionEvidenceContract.parse(
            JSONObject().put("targetEvidence", JSONObject(base.toString()).put("trusted", true)),
            "0123456789abcdef01234567", "akkps_workflow"
        ))
        assertNull(RemoteActionEvidenceContract.parse(
            JSONObject().put("targetEvidence", JSONObject(base.toString()).put("action_id", 123)),
            "0123456789abcdef01234567", "akkps_workflow"
        ))
        assertNull(RemoteActionEvidenceContract.parse(
            JSONObject().put("targetEvidence", JSONObject(base.toString()).put("contract_version", 4_294_967_297L)),
            "0123456789abcdef01234567", "akkps_workflow"
        ))
        assertNull(RemoteActionEvidenceContract.parse(
            JSONObject().put("targetEvidence", JSONObject(base.toString()).put("observed_at_epoch_ms", "1764650000000")),
            "0123456789abcdef01234567", "akkps_workflow"
        ))
    }

    @Test fun rejectsMissingOrUnchangedTargetStateEvidence() {
        assertNull(RemoteActionEvidenceContract.parse(JSONObject(), "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(
            payload(before = "a".repeat(64), after = "a".repeat(64),
                evidenceKind = "VISIBLE_STATE_CHANGED"),
            "0123456789abcdef01234567", "akkps_workflow"
        ))
    }

    @Test fun rejectsEvidenceOutsideTheAuthenticatedAkkpsRunnerOrigin() {
        val wrongHost = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_application", "https://evil.example/runner/plots/123"))
        val wrongScheme = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_application", "http://www.akkps.ngo/runner/plots/123"))
        val wrongRoute = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_application", "https://www.akkps.ngo/admin"))
        val dotSegmentTraversal = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_application", "https://www.akkps.ngo/runner/../admin"))
        val encodedTraversal = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_application", "https://www.akkps.ngo/runner/%2e%2e/admin"))
        val backslashPath = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_application", "https://www.akkps.ngo/runner\\\\admin"))
        assertNull(RemoteActionEvidenceContract.parse(wrongHost, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(wrongScheme, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(wrongRoute, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(dotSegmentTraversal, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(encodedTraversal, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(backslashPath, "0123456789abcdef01234567", "akkps_workflow"))
    }

    @Test fun rejectsUntrustedSourcesAndMalformedFingerprints() {
        val untrusted = payload().put("evidence", payload().getJSONObject("evidence")
            .put("source", "relay_ack"))
        assertNull(RemoteActionEvidenceContract.parse(untrusted, "0123456789abcdef01234567", "akkps_workflow"))
        val malformed = payload(before = "not-a-fingerprint")
        assertNull(RemoteActionEvidenceContract.parse(malformed, "0123456789abcdef01234567", "akkps_workflow"))
    }
    @Test fun rejectsStaleAndFarFutureEvidenceTimestamps() {
        val stale = payload().put("evidence", payload().getJSONObject("evidence")
            .put("observed_at_epoch_ms", System.currentTimeMillis() - 11 * 60 * 1000L))
        val future = payload().put("evidence", payload().getJSONObject("evidence")
            .put("observed_at_epoch_ms", System.currentTimeMillis() + 3 * 60 * 1000L))
        assertNull(RemoteActionEvidenceContract.parse(stale, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(future, "0123456789abcdef01234567", "akkps_workflow"))
    }
    @Test fun rejectsAmbiguousOriginsAndHiddenEvidenceText() {
        val emptyPort = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_application", "https://www.akkps.ngo:/runner/plots/123"))
        val queryBearing = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_application", "https://www.akkps.ngo/runner/plots/123?next=https://evil.example"))
        val hiddenSummary = payload().put("evidence", payload().getJSONObject("evidence")
            .put("state_summary", "state changed\u202Ehidden"))
        val hiddenWindow = payload().put("evidence", payload().getJSONObject("evidence")
            .put("target_window", "AKKPS\u0000Runner"))
        assertNull(RemoteActionEvidenceContract.parse(emptyPort, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(queryBearing, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(hiddenSummary, "0123456789abcdef01234567", "akkps_workflow"))
        assertNull(RemoteActionEvidenceContract.parse(hiddenWindow, "0123456789abcdef01234567", "akkps_workflow"))
    }

}
