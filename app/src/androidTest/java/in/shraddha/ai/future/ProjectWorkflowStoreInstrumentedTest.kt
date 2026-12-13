package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectWorkflowStoreInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val plans = mutableListOf<ProjectPlan>()
    private val planStore by lazy { ProjectPlanStore(context) }
    private val workflowStore by lazy { ProjectWorkflowStore(context) }

    private fun newPlan(): ProjectPlan = ProjectWorkspace.create(
        "Workflow test ${System.currentTimeMillis()}",
        listOf("First milestone", "Second milestone"),
        sequentialDependencies = true
    ).also { plans += it }

    @After
    fun tearDown() {
        plans.forEach { runCatching { planStore.delete(it.id) } }
    }

    @Test
    fun checkpointPreparationDoesNotWriteUntilPlanAndJournalCommitTogether() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        assertEquals(ProjectWorkflowState.RUNNING, workflowStore.start(plan).getOrThrow().state)

        val prepared = workflowStore.prepareCheckpoint(plan, "m1", "First milestone verified").getOrThrow()
        assertEquals(listOf("m1"), prepared.completedMilestoneIds)
        assertEquals(
            ProjectWorkflowState.RUNNING,
            workflowStore.load(plan.id).getOrThrow()?.state
        )
        assertTrue(planStore.loadAll().getOrThrow().first { it.id == plan.id }
            .milestones.none { it.id == "m1" && it.state == MilestoneState.DONE })

        val updatedPlan = ProjectWorkspace.update(
            plan, "m1", MilestoneState.DONE, "Checkpoint verified by user."
        )
        planStore.saveWithWorkflow(updatedPlan, prepared).getOrThrow()

        assertEquals(
            MilestoneState.DONE,
            planStore.loadAll().getOrThrow().first { it.id == plan.id }.milestones.first().state
        )
        assertEquals(prepared, workflowStore.load(plan.id).getOrThrow())
    }

    @Test
    fun planOnlySaveCannotBypassAnExistingWorkflowJournal() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        workflowStore.start(plan).getOrThrow()
        val completedPlan = ProjectWorkspace.update(
            plan, "m1", MilestoneState.DONE, "Completed through the workflow checkpoint."
        )
        val checkpoint = workflowStore.prepareCheckpoint(plan, "m1", "First milestone verified").getOrThrow()

        assertTrue(planStore.save(completedPlan).isFailure)
        assertTrue(planStore.saveWithWorkflow(completedPlan, checkpoint).isSuccess)
        assertEquals(
            ProjectWorkflowState.RUNNING,
            workflowStore.load(plan.id).getOrThrow()?.state
        )
    }

    @Test
    fun onlyCurrentMilestoneCanBeCheckpointed() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        workflowStore.start(plan).getOrThrow()

        assertTrue(workflowStore.prepareCheckpoint(plan, "m2", "Out of order").isFailure)
        assertTrue(workflowStore.prepareCheckpoint(plan, "m1", "Current step").isSuccess)
    }

    @Test
    fun recoveryPausesInterruptedWorkOnceAndResumeChecksThePlan() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        workflowStore.start(plan).getOrThrow()

        val recovered = workflowStore.recoverInterrupted(plan).getOrThrow()
        assertEquals(ProjectWorkflowState.PAUSED, recovered?.state)
        val revision = recovered?.revision
        val secondRead = ProjectWorkflowStore(context).recoverInterrupted(plan).getOrThrow()
        assertEquals(ProjectWorkflowState.PAUSED, secondRead?.state)
        assertEquals("Ordinary screen re-entry must not pause or rewrite the journal again.", revision, secondRead?.revision)

        val resumed = workflowStore.resume(plan).getOrThrow()
        assertEquals(ProjectWorkflowState.RUNNING, resumed.state)
        assertEquals("m1", resumed.currentMilestoneId)
    }

    @Test
    fun mismatchedPlanCannotMutateAnInterruptedWorkflowJournal() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        workflowStore.start(plan).getOrThrow()
        val mismatched = plan.copy(milestones = plan.milestones.mapIndexed { index, milestone ->
            if (index == 0) milestone.copy(id = "different-milestone") else milestone
        })

        assertTrue(workflowStore.recoverInterrupted(mismatched).isFailure)
        assertEquals(ProjectWorkflowState.RUNNING, workflowStore.load(plan.id).getOrThrow()?.state)
    }

    @Test
    fun rollbackCommitsPlanAndWorkflowCheckpointTogether() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        workflowStore.start(plan).getOrThrow()
        val checkpoint = workflowStore.prepareCheckpoint(plan, "m1", "First milestone complete").getOrThrow()
        val completedPlan = ProjectWorkspace.update(plan, "m1", MilestoneState.DONE, "Verified.")
        planStore.saveWithWorkflow(completedPlan, checkpoint).getOrThrow()
        workflowStore.pause(plan.id).getOrThrow()

        val (rolledBackPlan, rolledBackWorkflow) =
            workflowStore.prepareRollbackLastCheckpoint(completedPlan).getOrThrow()
        planStore.saveWithWorkflow(rolledBackPlan, rolledBackWorkflow).getOrThrow()

        val storedPlan = planStore.loadAll().getOrThrow().first { it.id == plan.id }
        val storedWorkflow = workflowStore.load(plan.id).getOrThrow()
        assertEquals(MilestoneState.TODO, storedPlan.milestones.first().state)
        assertTrue(storedWorkflow?.completedMilestoneIds.isNullOrEmpty())
        assertEquals("m1", storedWorkflow?.currentMilestoneId)
        assertEquals(ProjectWorkflowState.PAUSED, storedWorkflow?.state)
    }

    @Test
    fun versionTwoBackupRoundTripsWorkflowAndNeverRestoresRunningState() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        workflowStore.start(plan).getOrThrow()
        val checkpoint = workflowStore.prepareCheckpoint(plan, "m1", "First milestone complete").getOrThrow()
        val completedPlan = ProjectWorkspace.update(plan, "m1", MilestoneState.DONE, "Verified.")
        planStore.saveWithWorkflow(completedPlan, checkpoint).getOrThrow()

        val backup = planStore.exportJson().getOrThrow()
        val root = JSONObject(backup)
        assertEquals(2, root.getInt("version"))
        assertEquals(1, root.getJSONArray("workflows").length())
        assertTrue(planStore.validateJsonBackup(backup).isSuccess)

        planStore.delete(plan.id).getOrThrow()
        planStore.importJson(backup).getOrThrow()

        val restoredPlan = planStore.loadAll().getOrThrow().first { it.id == plan.id }
        val restoredWorkflow = workflowStore.load(plan.id).getOrThrow()
        assertEquals(MilestoneState.DONE, restoredPlan.milestones.first().state)
        assertEquals(ProjectWorkflowState.PAUSED, restoredWorkflow?.state)
        assertEquals(listOf("m1"), restoredWorkflow?.completedMilestoneIds)
        assertEquals("m2", restoredWorkflow?.currentMilestoneId)
    }

    @Test
    fun legacyVersionOnePlansOnlyBackupRemainsImportable() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        val versionOneRoot = JSONObject(planStore.exportJson().getOrThrow())
            .put("version", 1)
        versionOneRoot.remove("workflows")
        val versionOne = versionOneRoot.toString()

        planStore.delete(plan.id).getOrThrow()
        assertTrue(planStore.validateJsonBackup(versionOne).isSuccess)
        assertNotNull(planStore.importJson(versionOne).getOrThrow().firstOrNull { it.id == plan.id })
        assertNull(workflowStore.load(plan.id).getOrThrow())
    }

    @Test
    fun rejectsHiddenControlsAndOversizedProjectWorkflowText() {
        val plan = newPlan()
        assertTrue(planStore.save(plan.copy(title = "Hidden\\u202Etitle")).isFailure)
        assertTrue(planStore.save(plan.copy(milestones = plan.milestones.mapIndexed { index, milestone ->
            if (index == 0) milestone.copy(note = "bad\\u0000note") else milestone
        })).isFailure)
        assertTrue(planStore.save(plan.copy(milestones = plan.milestones.mapIndexed { index, milestone ->
            if (index == 0) milestone.copy(note = "x".repeat(501)) else milestone
        })).isFailure)

        planStore.save(plan).getOrThrow()
        workflowStore.start(plan).getOrThrow()
        assertTrue(workflowStore.prepareCheckpoint(plan, "m1", "bad\\u202Emessage").isFailure)
        assertTrue(workflowStore.prepareCheckpoint(plan, "m1", "x".repeat(1001)).isFailure)
    }

    @Test
    fun deletingProjectAlsoDeletesItsWorkflowJournal() {
        val plan = newPlan()
        planStore.save(plan).getOrThrow()
        workflowStore.start(plan).getOrThrow()
        assertNotNull(workflowStore.load(plan.id).getOrThrow())

        planStore.delete(plan.id).getOrThrow()

        assertFalse(planStore.loadAll().getOrThrow().any { it.id == plan.id })
        assertNull(workflowStore.load(plan.id).getOrThrow())
    }
}
