package com.Lia.assistant.ui.screens.devices

import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryPickerPreviewPolicyTest {
    private val id = "a".repeat(64)

    @Test
    fun acceptsOnlyBoundedPreviewAndKeepsExecutionUnapproved() {
        val payload = """{"recovery_id":"$id","state":"interrupted","completed_steps":2,"total_steps":4,"remaining_steps":2,"next_operation":"xlsx_chart","requires_inspection":true,"execution_approved":false}"""
        val summary = RecoveryPickerPreviewPolicy.summarize("RECOVERY_PREVIEW:$payload")
        assertEquals(
            "Resume preview • interrupted\n2/4 steps पूरे • 2 बाकी\nअगला operation: xlsx_chart\n" +
                "रुके हुए step का manual inspection जरूरी है।\n" +
                "यह केवल preview है। Windows पर अलग approval के बिना कोई step execute नहीं होगा।",
            summary
        )
    }

    @Test
    @Test
    fun separatesInitialPickerAcknowledgementFromFinalResponse() {
        assertEquals(false, RecoveryPickerPreviewPolicy.isFinalResponse(
            "Windows Office recovery list opened. Select a workflow locally."
        ))
        assertEquals(true, RecoveryPickerPreviewPolicy.isFinalResponse(
            """{"status":"empty","execution_approved":false}"""
        ))
        assertEquals(true, RecoveryPickerPreviewPolicy.isFinalResponse("RECOVERY_PREVIEW:{}"))
    }

    fun recognizesEmptyListResponseWithoutPreviewPrefix() {
        assertEquals(
            "Windows पर कोई recoverable Office workflow नहीं मिला।",
            RecoveryPickerPreviewPolicy.summarize("""{"status":"empty","execution_approved":false}""")
        )
    }

    @Test
    fun rejectsMalformedCountsIdsAndRemoteApprovalClaims() {
        val valid = """{"recovery_id":"$id","state":"interrupted","completed_steps":2,"total_steps":4,"remaining_steps":2,"next_operation":"xlsx_chart","requires_inspection":false,"execution_approved":false}"""
        val invalidId = valid.replace(id, "not-a-journal-id")
        val wrongRemaining = valid.replace("\"remaining_steps\":2", "\"remaining_steps\":1")
        val approved = valid.replace("\"execution_approved\":false", "\"execution_approved\":true")
        val decimalCount = valid.replace("\"completed_steps\":2", "\"completed_steps\":2.5")
        val expected = "Windows से आया recovery preview अमान्य था; इसे स्वीकार नहीं किया गया।"
        listOf(invalidId, wrongRemaining, approved, decimalCount, "{bad json}")
            .forEach { assertEquals(expected, RecoveryPickerPreviewPolicy.summarize("RECOVERY_PREVIEW:$it")) }
    }

    @Test
    fun rejectsUnprefixedNonEmptyPreviewAndOversizedPayload() {
        val payload = """{"recovery_id":"$id","state":"interrupted","completed_steps":0,"total_steps":1,"remaining_steps":1,"next_operation":"docx_create","requires_inspection":false,"execution_approved":false}"""
        val expected = "Windows से आया recovery preview अमान्य था; इसे स्वीकार नहीं किया गया।"
        assertEquals(expected, RecoveryPickerPreviewPolicy.summarize(payload))
        assertEquals(expected, RecoveryPickerPreviewPolicy.summarize("x".repeat(1_201)))
    }
}
