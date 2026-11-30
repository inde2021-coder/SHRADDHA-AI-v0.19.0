package `in`.shraddha.ai.link

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowProgressSnapshotTest {
    @Test fun parsesBoundedProgressAndOutputNames() {
        val envelope = WorkflowSyncEnvelope.create("a".repeat(64), "office-run", 7,
            WorkflowSyncEnvelope.Event.STEP_RESULT,
            JSONObject().put("status", "running").put("completed_steps", 2).put("total_steps", 4)
                .put("remaining_steps", 2).put("active_step", 3).put("next_step", 4)
                .put("outputs", org.json.JSONArray().put(JSONObject()
                    .put("file_name", "C:\\Users\\Demo\\Documents\\report.xlsx"))),
            1_800_000_000_000L)
        val snapshot = WorkflowProgressSnapshot.fromEnvelope(envelope)
        assertEquals(50, snapshot.percent)
        assertEquals(2, snapshot.completedSteps)
        assertEquals(3, snapshot.activeStep)
        assertEquals(listOf("report.xlsx"), snapshot.outputNames)
        assertEquals("running", snapshot.status)
    }


    @Test fun delayedCheckpointFromOlderRunCannotReplaceNewerProgress() {
        val newer = WorkflowProgressSnapshot(
            runId = "b".repeat(64), workflowId = "office-run", revision = 2,
            event = "STEP_RESULT", status = "running", completedSteps = 1,
            totalSteps = 3, remainingSteps = 2, activeStep = null, nextStep = 2,
            recoverable = false, outputNames = emptyList(), updatedAtMillis = 2_000L
        )
        val delayedOldRun = WorkflowProgressSnapshot(
            runId = "a".repeat(64), workflowId = "office-run", revision = 9,
            event = "STEP_RESULT", status = "running", completedSteps = 2,
            totalSteps = 3, remainingSteps = 1, activeStep = null, nextStep = 3,
            recoverable = false, outputNames = emptyList(), updatedAtMillis = 1_000L
        )
        val newerRevision = newer.copy(revision = 3, updatedAtMillis = 2_100L)
        val unannouncedRun = newer.copy(runId = "c".repeat(64), revision = 0, event = "STEP_RESULT", updatedAtMillis = 3_000L)
        val newPlan = unannouncedRun.copy(event = "PLAN_SNAPSHOT")
        assertFalse(delayedOldRun.supersedes(newer))
        assertFalse(unannouncedRun.supersedes(newer))
        assertTrue(newPlan.supersedes(newer))
        assertTrue(newerRevision.supersedes(newer))
    }


    @Test fun persistedSnapshotRoundTripsAndSanitizesOutputNames() {
        val snapshot = WorkflowProgressSnapshot(
            runId = "d".repeat(64), workflowId = "office-run", revision = 12,
            event = "STEP_RESULT", status = "running", completedSteps = 2,
            totalSteps = 5, remainingSteps = 3, activeStep = null, nextStep = 3,
            recoverable = false,
            outputNames = listOf("C:\\Users\\Demo\\report.xlsx", "notes\\u0000.txt"),
            updatedAtMillis = 1_800_000_000_000L
        )
        val restored = WorkflowProgressSnapshot.fromJson(snapshot.toJson())
        assertEquals(snapshot.copy(outputNames = listOf("report.xlsx", "notes.txt")), restored)
    }

    @Test fun persistedSnapshotRejectsInvalidIdentityAndCounters() {
        val valid = WorkflowProgressSnapshot(
            runId = "e".repeat(64), workflowId = "office-run", revision = 0,
            event = "PLAN_SNAPSHOT", status = "queued", completedSteps = 0,
            totalSteps = 2, remainingSteps = 2, activeStep = null, nextStep = 1,
            recoverable = false, outputNames = emptyList(), updatedAtMillis = 1_800_000_000_000L
        ).toJson()
        val invalid = org.json.JSONObject(valid.toString()).put("completedSteps", 3)
        var rejected = false
        try {
            WorkflowProgressSnapshot.fromJson(invalid)
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test fun savedProgressRoundTripsWithOnlySafeOutputBasenames() {
        val original = WorkflowProgressSnapshot(
            runId = "d".repeat(64), workflowId = "office-run", revision = 12,
            event = "STEP_RESULT", status = "running", completedSteps = 2,
            totalSteps = 5, remainingSteps = 3, activeStep = null, nextStep = 3,
            recoverable = false,
            outputNames = listOf("C:\\Users\\Demo\\Documents\\summary.xlsx", "nested/report.docx"),
            updatedAtMillis = 1_800_000_000_000L
        )
        val restored = WorkflowProgressSnapshot.fromJson(original.toJson())
        assertEquals(12L, restored.revision)
        assertEquals(2, restored.completedSteps)
        assertEquals(listOf("summary.xlsx", "report.docx"), restored.outputNames)
        assertEquals(original.runId, restored.runId)
    }

    @Test fun clampsInvalidCountersAndDoesNotExposeUnapprovedStatus() {
        val envelope = WorkflowSyncEnvelope.create("b".repeat(64), "office-run", 1,
            WorkflowSyncEnvelope.Event.PLAN_SNAPSHOT,
            JSONObject().put("status", "arbitrary").put("completed_steps", 99)
                .put("total_steps", 3).put("remaining_steps", -2),
            1_800_000_000_000L)
        val snapshot = WorkflowProgressSnapshot.fromEnvelope(envelope)
        assertEquals(3, snapshot.completedSteps)
        assertEquals(0, snapshot.remainingSteps)
        assertEquals("needs_review", snapshot.status)
        assertTrue(snapshot.percent in 0..100)
    }
}