package `in`.shraddha.ai.future

import org.junit.Assert.*
import org.junit.Test

class SharedTaskSchedulerRecoveryTest {
    @Test fun interruptedBackgroundCouncilCanBeExplicitlyRequeued() {
        val task = SharedTaskScheduler.Task(
            id = "bg_retry_1",
            title = "Background council",
            payload = """{"kind":"background_council"}"""
        )
        val original = SharedTaskScheduler(1)
        original.submitAll(listOf(task))
        original.claimSpecific(task.id)
        val persisted = original.snapshot()

        val restored = SharedTaskScheduler(1)
        restored.restore(persisted)
        assertEquals(SharedTaskScheduler.State.FAILED, restored.get(task.id)?.state)

        val requeued = restored.requeueInterrupted(task.id) {
            it.payload.contains("\"kind\":\"background_council\"")
        }
        assertEquals(SharedTaskScheduler.State.PENDING, requeued?.state)
        assertEquals(task.id, restored.claimSpecific(task.id)?.task?.id)
    }

    @Test fun interruptedDeviceActionCannotBeRequeuedByBackgroundAdapter() {
        val task = SharedTaskScheduler.Task(
            id = "voice_action_1",
            title = "Send message",
            payload = """{"kind":"voice_device_action"}"""
        )
        val original = SharedTaskScheduler(1)
        original.submitAll(listOf(task))
        original.claimSpecific(task.id)

        val restored = SharedTaskScheduler(1)
        restored.restore(original.snapshot())
        val requeued = restored.requeueInterrupted(task.id) {
            it.payload.contains("\"kind\":\"background_council\"")
        }

        assertNull(requeued)
        assertEquals(SharedTaskScheduler.State.FAILED, restored.get(task.id)?.state)
        assertNull(restored.claimSpecific(task.id))
    }
    @Test fun interruptedOperatorTaskCanCompleteOnlyWithVerifiedEvidence() {
        val task = SharedTaskScheduler.Task(
            id = "operator_recovery_1",
            title = "Operator workflow",
            payload = """{"kind":"operator_workflow"}"""
        )
        val original = SharedTaskScheduler(1)
        original.submitAll(listOf(task))
        original.claimSpecific(task.id)

        val restored = SharedTaskScheduler(1)
        restored.restore(original.snapshot())
        val completed = restored.completeInterrupted(task.id, verified = true)

        assertEquals(SharedTaskScheduler.State.SUCCEEDED, completed.state)
        assertNull(completed.error)
    }

    @Test(expected = IllegalArgumentException::class)
    fun interruptedOperatorTaskCannotCompleteWithoutProof() {
        val task = SharedTaskScheduler.Task(
            id = "operator_recovery_2",
            title = "Operator workflow"
        )
        val original = SharedTaskScheduler(1)
        original.submitAll(listOf(task))
        original.claimSpecific(task.id)
        val restored = SharedTaskScheduler(1)
        restored.restore(original.snapshot())
        restored.completeInterrupted(task.id, verified = false)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aggregateOfflinePayloadIsBoundedBeforePersistence() {
        val scheduler = SharedTaskScheduler(1)
        val tasks = (1..13).map { index ->
            SharedTaskScheduler.Task(
                id = "large_task_$index",
                title = "Large queued task",
                payload = "x".repeat(32_000)
            )
        }
        scheduler.submitAll(tasks)
    }

}
