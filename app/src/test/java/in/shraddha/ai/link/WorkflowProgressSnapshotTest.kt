package `in`.shraddha.ai.link

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowProgressSnapshotTest {
    @Test
    fun parsesBoundedProgressAndOutputNames() {
        val envelope = WorkflowSyncEnvelope.create(
            runId = "a".repeat(64),
            workflowId = "office-run",
            revision = 7,
            event = WorkflowSyncEnvelope.Event.STEP_RESULT,
            payload = JSONObject()
                .put("status", "running")
                .put("completed_steps", 2)
                .put("total_steps", 4)
                .put("remaining_steps", 2)
                .put("active_step", 3)
                .put("next_step", 4)
                .put("outputs", org.json.JSONArray().put(
                    JSONObject().put("file_name", "C:\\Users\\Demo\\Documents\\report.xlsx")
                )),
            nowMillis = 1_800_000_000_000L
        )

        val snapshot = WorkflowProgressSnapshot.fromEnvelope(envelope)

        assertEquals(50, snapshot.percent)
        assertEquals(2, snapshot.completedSteps)
        assertEquals(3, snapshot.activeStep)
        assertEquals(listOf("report.xlsx"), snapshot.outputNames)
        assertEquals("running", snapshot.status)
    }

    @Test
    fun clampsInvalidCountersAndDoesNotExposeUnapprovedStatus() {
        val envelope = WorkflowSyncEnvelope.create(
            runId = "b".repeat(64),
            workflowId = "office-run",
            revision = 1,
            event = WorkflowSyncEnvelope.Event.PLAN_SNAPSHOT,
            payload = JSONObject()
                .put("status", "arbitrary")
                .put("completed_steps", 99)
                .put("total_steps", 3)
                .put("remaining_steps", -2),
            nowMillis = 1_800_000_000_000L
        )

        val snapshot = WorkflowProgressSnapshot.fromEnvelope(envelope)

        assertEquals(3, snapshot.completedSteps)
        assertEquals(0, snapshot.remainingSteps)
        assertEquals("needs_review", snapshot.status)
        assertTrue(snapshot.percent in 0..100)
    }
}
