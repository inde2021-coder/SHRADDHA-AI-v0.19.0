package `in`.shraddha.ai.link

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowSyncEnvelopeTest {
    private val runId = "a".repeat(64)

    @Test fun roundTripsVersionedCheckpoint() {
        val envelope = WorkflowSyncEnvelope.create(
            runId, "workflow_123", 7,
            WorkflowSyncEnvelope.Event.CHECKPOINT,
            JSONObject().put("completedSteps", 2).put("nextStep", 3),
            1_800_000_000_000L
        )
        val decoded = WorkflowSyncEnvelope.parse(envelope.toJson().toString())
        assertEquals(envelope.messageId, decoded.messageId)
        assertEquals(runId, decoded.runId)
        assertEquals(7L, decoded.revision)
        assertEquals(WorkflowSyncEnvelope.Event.CHECKPOINT, decoded.event)
        assertEquals(2, decoded.payload.getInt("completedSteps"))
    }

    @Test fun rejectsWrongProtocolVersionAndRunIdentity() {
        val valid = WorkflowSyncEnvelope.create(
            runId, "workflow_123", 0,
            WorkflowSyncEnvelope.Event.PLAN_SNAPSHOT, JSONObject(), 1_800_000_000_000L
        ).toJson()
        assertThrows(IllegalArgumentException::class.java) {
            WorkflowSyncEnvelope.parse(valid.put("version", 2).toString())
        }
        assertThrows(IllegalArgumentException::class.java) {
            WorkflowSyncEnvelope.parse(valid.put("version", 1).put("runId", "wrong").toString())
        }
    }

    @Test fun rejectsNegativeRevisionAndOversizedPayload() {
        val valid = WorkflowSyncEnvelope.create(
            runId, "workflow_123", 0,
            WorkflowSyncEnvelope.Event.PLAN_SNAPSHOT, JSONObject(), 1_800_000_000_000L
        )
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(revision = -1).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(payload = JSONObject().put("blob", "x".repeat(70_000))).validate()
        }
    }

    @Test fun rejectsUnknownEvents() {
        val valid = WorkflowSyncEnvelope.create(
            runId, "workflow_123", 0,
            WorkflowSyncEnvelope.Event.PLAN_SNAPSHOT, JSONObject(), 1_800_000_000_000L
        ).toJson().put("event", "EXECUTE_ANYTHING")
        assertThrows(IllegalArgumentException::class.java) {
            WorkflowSyncEnvelope.parse(valid.toString())
        }
    }
}
