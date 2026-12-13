package `in`.shraddha.ai.future

import org.junit.Assert.*
import org.junit.Test

class SharedTaskSchedulerTest {

    @Test
    fun restoringEmptySnapshotClearsQueue() {
        val scheduler = SharedTaskScheduler()
        scheduler.submitAll(listOf(SharedTaskScheduler.Task("old_task", "Old task")))

        scheduler.restore(emptyList())

        assertTrue(scheduler.snapshot().isEmpty())
    }

    @Test
    fun restoreRejectsInvalidOrDuplicateSubmissionOrder() {
        val scheduler = SharedTaskScheduler()
        val first = SharedTaskScheduler.Snapshot(
            SharedTaskScheduler.Task("one", "One"),
            SharedTaskScheduler.State.PENDING,
            1L
        )
        val duplicateOrder = SharedTaskScheduler.Snapshot(
            SharedTaskScheduler.Task("two", "Two"),
            SharedTaskScheduler.State.PENDING,
            1L
        )
        assertTrue(runCatching { scheduler.restore(listOf(first, duplicateOrder)) }.isFailure)
        assertTrue(runCatching {
            scheduler.restore(listOf(first.copy(submittedOrder = 0L)))
        }.isFailure)
    }

    @Test fun singleTaskUsesTheSameQueueAndMustBeClaimedBeforeCompletion() {
        val scheduler = SharedTaskScheduler()
        scheduler.submitAll(listOf(SharedTaskScheduler.Task("one", "Single task")))
        assertEquals(SharedTaskScheduler.State.PENDING, scheduler.get("one")?.state)
        assertEquals(listOf("one"), scheduler.claimReady().map { it.task.id })
        assertEquals(SharedTaskScheduler.State.SUCCEEDED, scheduler.complete("one").state)
    }

    @Test fun batchHonorsDependenciesAndPriority() {
        val scheduler = SharedTaskScheduler(maxParallel = 2)
        scheduler.submitAll(listOf(
            SharedTaskScheduler.Task("low", "Low priority", priority = 5),
            SharedTaskScheduler.Task("high", "High priority", priority = 1),
            SharedTaskScheduler.Task("child", "Depends on high", dependsOn = setOf("high"), priority = 1)
        ))
        val first = scheduler.claimReady()
        assertEquals(listOf("high", "low"), first.map { it.task.id })
        scheduler.complete("high")
        scheduler.complete("low")
        assertEquals(listOf("child"), scheduler.claimReady().map { it.task.id })
    }

    @Test fun concurrencyLimitIsEnforcedAcrossClaims() {
        val scheduler = SharedTaskScheduler(maxParallel = 2)
        scheduler.submitAll((1..5).map { SharedTaskScheduler.Task("t$it", "Task $it") })
        assertEquals(2, scheduler.claimReady().size)
        assertEquals(0, scheduler.availableSlots())
        assertTrue(scheduler.claimReady().isEmpty())
        scheduler.complete("t1")
        assertEquals(1, scheduler.claimReady().size)
    }

    @Test fun failedDependencyImmediatelyFailsItsQueuedDescendants() {
        val scheduler = SharedTaskScheduler()
        scheduler.submitAll(listOf(
            SharedTaskScheduler.Task("parent", "Parent"),
            SharedTaskScheduler.Task("child", "Child", dependsOn = setOf("parent"))
        ))
        scheduler.claimReady()
        scheduler.fail("parent", "worker crashed")
        assertTrue(scheduler.claimReady().isEmpty())
        assertEquals(SharedTaskScheduler.State.FAILED, scheduler.get("child")?.state)
        assertTrue(scheduler.get("child")?.error?.contains("dependency") == true)
    }

    @Test fun cancelledDependencyImmediatelyFailsItsQueuedDescendants() {
        val scheduler = SharedTaskScheduler()
        scheduler.submitAll(listOf(
            SharedTaskScheduler.Task("parent", "Parent"),
            SharedTaskScheduler.Task("child", "Child", dependsOn = setOf("parent")),
            SharedTaskScheduler.Task("grandchild", "Grandchild", dependsOn = setOf("child"))
        ))
        scheduler.cancel("parent")
        assertEquals(SharedTaskScheduler.State.CANCELLED, scheduler.get("parent")?.state)
        assertEquals(SharedTaskScheduler.State.FAILED, scheduler.get("child")?.state)
        assertEquals(SharedTaskScheduler.State.FAILED, scheduler.get("grandchild")?.state)
        assertTrue(scheduler.claimReady().isEmpty())
    }

    @Test fun batchRejectsCyclesWithoutPartiallySubmittingTasks() {
        val scheduler = SharedTaskScheduler()
        try {
            scheduler.submitAll(listOf(
                SharedTaskScheduler.Task("a", "A", dependsOn = setOf("b")),
                SharedTaskScheduler.Task("b", "B", dependsOn = setOf("a"))
            ))
            fail("Cycle must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertTrue(scheduler.snapshot().isEmpty())
    }

    @Test fun batchRejectsUnknownDependenciesAndDuplicateIds() {
        val scheduler = SharedTaskScheduler()
        try {
            scheduler.submitAll(listOf(SharedTaskScheduler.Task("a", "A", dependsOn = setOf("missing"))))
            fail("Unknown dependency must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            scheduler.submitAll(listOf(
                SharedTaskScheduler.Task("b", "B"),
                SharedTaskScheduler.Task("b", "Duplicate")
            ))
            fail("Duplicate IDs must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertTrue(scheduler.snapshot().isEmpty())
    }

    @Test fun taskSpecificClaimCannotStealAnotherAdaptersTask() {
        val scheduler = SharedTaskScheduler(maxParallel = 1)
        scheduler.submitAll(listOf(
            SharedTaskScheduler.Task("operator_1", "Operator"),
            SharedTaskScheduler.Task("bg_1", "Background")
        ))
        assertNull(scheduler.claimSpecific("missing"))
        assertNull(scheduler.claimSpecific("bg_1"))
        assertEquals("operator_1", scheduler.claimReadyMatching { it.task.id.startsWith("operator_") }.single().task.id)
        scheduler.complete("operator_1")
        assertEquals("bg_1", scheduler.claimSpecific("bg_1")?.task?.id)
    }

    @Test fun adapterClaimSkipsHigherPriorityTasksOwnedByAnotherAdapter() {
        val scheduler = SharedTaskScheduler(maxParallel = 1)
        scheduler.submitAll(listOf(
            SharedTaskScheduler.Task("operator_urgent", "Operator task", priority = 1),
            SharedTaskScheduler.Task("background_ready", "Background task", priority = 2)
        ))

        val claimed = scheduler.claimReadyMatching { it.task.id.startsWith("background_") }

        assertEquals(listOf("background_ready"), claimed.map { it.task.id })
        assertEquals(SharedTaskScheduler.State.PENDING, scheduler.get("operator_urgent")?.state)
        assertEquals(SharedTaskScheduler.State.RUNNING, scheduler.get("background_ready")?.state)
    }

    @Test fun adapterClaimUsesAllAvailableSlotsForMatchingTasks() {
        val scheduler = SharedTaskScheduler(maxParallel = 2)
        scheduler.submitAll(listOf(
            SharedTaskScheduler.Task("operator_urgent", "Operator task", priority = 1),
            SharedTaskScheduler.Task("background_first", "Background first", priority = 2),
            SharedTaskScheduler.Task("background_second", "Background second", priority = 3),
            SharedTaskScheduler.Task("background_blocked", "Background blocked", dependsOn = setOf("operator_urgent"), priority = 1)
        ))

        val claimed = scheduler.claimReadyMatching { it.task.id.startsWith("background_") }

        assertEquals(listOf("background_first", "background_second"), claimed.map { it.task.id })
        assertEquals(SharedTaskScheduler.State.PENDING, scheduler.get("operator_urgent")?.state)
        assertEquals(SharedTaskScheduler.State.PENDING, scheduler.get("background_blocked")?.state)
        assertEquals(2, scheduler.availableSlots())
    }
    @Test fun pendingForegroundTasksAreFailedClosedWithoutExecution() {
        val scheduler = SharedTaskScheduler()
        scheduler.submitAll(listOf(SharedTaskScheduler.Task("voice", "Voice tool")))
        assertEquals(
            SharedTaskScheduler.State.FAILED,
            scheduler.failPending("voice", "Process stopped before adapter claim").state
        )
        assertNull(scheduler.claimSpecific("voice"))
    }

    @Test fun onlyExplicitlyRetrySafeBackgroundTasksCanBeRequeuedAfterCrash() {
        val source = SharedTaskScheduler()
        source.submitAll(listOf(
            SharedTaskScheduler.Task("background", "Provider-only council", payload = """{"kind":"background_council"}"""),
            SharedTaskScheduler.Task("device", "Device action", dependsOn = setOf("background"), payload = """{"kind":"voice_tool"}""")
        ))
        source.claimReady()
        val restored = SharedTaskScheduler()
        restored.restore(source.snapshot())

        assertEquals(SharedTaskScheduler.State.FAILED, restored.get("background")?.state)
        assertEquals(SharedTaskScheduler.State.FAILED, restored.get("device")?.state)
        assertEquals(SharedTaskScheduler.State.PENDING, restored.requeueInterrupted("background") {
            it.payload.contains("background_council")
        }?.state)
        assertNull(restored.requeueInterrupted("device") { true })
    }

    @Test fun retryableBackgroundCouncilFailureCanBeRequeuedForWorkManagerRetry() {
        val scheduler = SharedTaskScheduler()
        scheduler.submitAll(listOf(
            SharedTaskScheduler.Task("bg_retry", "Provider-only council", payload = """{"kind":"background_council"}""")
        ))
        assertEquals("bg_retry", scheduler.claimSpecific("bg_retry")?.task?.id)
        scheduler.fail(
            "bg_retry",
            "Process stopped during execution; action was not replayed. Provider-only council retry: HTTP 503"
        )

        assertEquals(SharedTaskScheduler.State.FAILED, scheduler.get("bg_retry")?.state)
        assertEquals(
            SharedTaskScheduler.State.PENDING,
            scheduler.requeueInterrupted("bg_retry") { it.payload.contains("background_council") }?.state
        )
        assertEquals("bg_retry", scheduler.claimSpecific("bg_retry")?.task?.id)
    }

    @Test fun schedulerChangeCallbackReceivesDurableTransitions() {
        val updates = mutableListOf<List<SharedTaskScheduler.Snapshot>>()
        val scheduler = SharedTaskScheduler(onChanged = { updates += it })
        scheduler.submitAll(listOf(SharedTaskScheduler.Task("persisted", "Persist me")))
        scheduler.claimReady()
        scheduler.complete("persisted")
        assertEquals(3, updates.size)
        assertEquals(SharedTaskScheduler.State.SUCCEEDED, updates.last().single().state)
    }

    @Test fun restoreResumesOnlyUnclaimedPendingWorkAndNeverReplaysRunningWork() {
        val source = SharedTaskScheduler()
        source.submitAll(listOf(
            SharedTaskScheduler.Task("running", "Interrupted task"),
            SharedTaskScheduler.Task("pending", "Safe queued task", payload = "typed-plan"),
            SharedTaskScheduler.Task("child", "Depends on interrupted task", dependsOn = setOf("running"))
        ))
        source.claimReady()
        val saved = source.snapshot()
        val restored = SharedTaskScheduler()
        restored.restore(saved)

        assertEquals(SharedTaskScheduler.State.PENDING, restored.get("pending")?.state)
        assertEquals("typed-plan", restored.get("pending")?.task?.payload)
        assertEquals(SharedTaskScheduler.State.FAILED, restored.get("running")?.state)
        assertTrue(restored.get("running")?.error?.contains("not replayed") == true)
        assertEquals(SharedTaskScheduler.State.FAILED, restored.get("child")?.state)
        assertEquals(listOf("pending"), restored.claimReady().map { it.task.id })
    }

    @Test fun onlyRunningTasksCanBeCompletedAndCancellationIsExplicit() {
        val scheduler = SharedTaskScheduler()
        scheduler.submitAll(listOf(SharedTaskScheduler.Task("a", "A")))
        try {
            scheduler.complete("a")
            fail("Pending task cannot complete")
        } catch (_: IllegalArgumentException) { }
        assertEquals(SharedTaskScheduler.State.CANCELLED, scheduler.cancel("a").state)
        assertTrue(scheduler.claimReady().isEmpty())
    }

    @Test fun executionAttemptsSurviveRestoreAndIncreaseOnEveryClaim() {
        val original = SharedTaskScheduler()
        original.submitAll(listOf(SharedTaskScheduler.Task("bg_attempts", "Background council")))
        val first = original.claimSpecific("bg_attempts")!!
        assertEquals(1, first.executionAttempts)
        original.fail(
            "bg_attempts",
            "Process stopped during execution; action was not replayed. Provider-only council retry"
        )

        val restored = SharedTaskScheduler()
        restored.restore(original.snapshot())
        assertEquals(1, restored.get("bg_attempts")?.executionAttempts)
        assertEquals(SharedTaskScheduler.State.PENDING,
            restored.requeueInterrupted("bg_attempts") { true }?.state)
        val second = restored.claimSpecific("bg_attempts")!!
        assertEquals(2, second.executionAttempts)

        val afterSecondRestart = SharedTaskScheduler()
        afterSecondRestart.restore(restored.snapshot())
        assertEquals(2, afterSecondRestart.get("bg_attempts")?.executionAttempts)
    }

    @Test fun restoreRejectsNegativeOrExcessiveExecutionAttempts() {
        val task = SharedTaskScheduler.Task("attempts", "Attempt counter")
        val negative = SharedTaskScheduler.Snapshot(
            task, SharedTaskScheduler.State.PENDING, 1L, executionAttempts = -1
        )
        val excessive = SharedTaskScheduler.Snapshot(
            task, SharedTaskScheduler.State.PENDING, 1L, executionAttempts = 1_001
        )
        assertTrue(runCatching { SharedTaskScheduler().restore(listOf(negative)) }.isFailure)
        assertTrue(runCatching { SharedTaskScheduler().restore(listOf(excessive)) }.isFailure)
    }

    @Test fun everySchedulerClaimPathIncrementsTheDurableAttemptCounter() {
        val direct = SharedTaskScheduler()
        direct.submitAll(listOf(SharedTaskScheduler.Task("direct", "Direct claim")))
        assertEquals(1, direct.claimReady().single().executionAttempts)

        val adapter = SharedTaskScheduler()
        adapter.submitAll(listOf(SharedTaskScheduler.Task("adapter", "Adapter claim")))
        assertEquals(
            1,
            adapter.claimReadyMatching { it.task.id == "adapter" }.single().executionAttempts
        )
    }
}
