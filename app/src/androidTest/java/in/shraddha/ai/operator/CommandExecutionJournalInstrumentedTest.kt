package `in`.shraddha.ai.operator

import `in`.shraddha.ai.test.SandboxOnlyTestGuard
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CommandExecutionJournalInstrumentedTest {
    private lateinit var context: Context
    private lateinit var journal: CommandExecutionJournal

    private val journalKey = "command_execution_journal_plans_v1"

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SandboxOnlyTestGuard.requireVirtualAndroidDevice()
        EncryptedFeatureStore(context).remove(journalKey)
        journal = CommandExecutionJournal(context)
    }

    @After fun tearDown() {
        EncryptedFeatureStore(context).remove(journalKey)
    }

    private fun corruptEncryptedPayload() {
        context.getSharedPreferences("shraddha_feature_store", Context.MODE_PRIVATE)
            .edit().putString(journalKey, "not-an-authenticated-encrypted-payload").commit()
    }

    private fun plan(command: String = "send private message to +919876543210") =
        journal.createPlan(command, listOf(CommandTaskStep("step-1", "messaging", "send")))

    @Test fun startupGateOpensOnlyAfterSuccessfulJournalRecovery() {
        assertTrue(CommandExecutionJournalStartup.recover(context))
        assertTrue(CommandExecutionJournalStartup.isReady())

        corruptEncryptedPayload()
        assertFalse(CommandExecutionJournalStartup.recover(context))
        assertFalse(CommandExecutionJournalStartup.isReady())
    }

    @Test fun startupKeepsExternalAdaptersGatedWhenProcessDeathLeavesAnUncertainAction() {
        val created = requireNotNull(plan("interrupted send needs manual review"))
        assertNotNull(journal.markRunning(created.id, "step-1"))

        assertFalse(CommandExecutionJournalStartup.recover(context))
        assertFalse(CommandExecutionJournalStartup.isReady())
        assertEquals(
            CommandStepState.UNCERTAIN,
            requireNotNull(journal.get(created.id)).steps.single().state
        )
        assertNull("An uncertain external action must never be replayed automatically.",
            journal.markRunning(created.id, "step-1"))
    }

    @Test fun persistsPlanAndDeduplicatesIdenticalRecentCommand() {
        val first = requireNotNull(plan())
        val second = requireNotNull(plan())
        assertEquals(first.id, second.id)
        assertEquals(CommandStepState.PENDING, requireNotNull(journal.get(first.id)).steps.single().state)
    }

    @Test fun freshUniversalSubmissionRejectsAnIdenticalRecentCommand() {
        val first = requireNotNull(journal.createPlanIfNew(
            "WhatsApp पर Rahul को नमस्ते भेजो",
            listOf(CommandTaskStep("step-1", "android_accessibility", "CLICK_TEXT"))
        ))
        assertNull(journal.createPlanIfNew(
            "WhatsApp पर Rahul को नमस्ते भेजो",
            listOf(CommandTaskStep("step-1", "android_accessibility", "CLICK_TEXT"))
        ))
        assertEquals(CommandStepState.PENDING, requireNotNull(journal.get(first.id)).steps.single().state)
    }

    @Test fun universalPlanCanReconcileOnlyItsTaggedInterruptedStep() {
        val capability = "u_visible_0123456789abcdef0123456789abcdef"
        val created = requireNotNull(journal.createPlanIfNew(
            "Open browser and send approved message",
            listOf(CommandTaskStep("visible_step_0", capability, "CLICK_TEXT"))
        ))
        assertNotNull(journal.markRunning(created.id, "visible_step_0"))
        assertEquals(created.id, journal.findPlanIdByCapability(capability))
        assertNotNull(journal.finish(
            created.id, "visible_step_0", CommandStepState.UNCERTAIN, "process_interrupted"
        ))

        val reconciled = journal.reconcileForCapability(
            capability, "visible_step_0", CommandStepState.SUCCEEDED, "operator_screen_journal_verified"
        )
        assertEquals(CommandStepState.SUCCEEDED, requireNotNull(reconciled).state)
        assertFalse(journal.hasUnresolvedSideEffects())
    }

    @Test fun repeatedCrossJournalReconciliationIsIdempotentForTheLatestTask() {
        val capability = "u_visible_0123456789abcdef0123456789abcdef"
        val created = requireNotNull(journal.createPlanIfNew(
            "Recover one interrupted task exactly once",
            listOf(CommandTaskStep("visible_step_0", capability, "CLICK_TEXT"))
        ))
        assertNotNull(journal.markRunning(created.id, "visible_step_0"))
        assertNotNull(journal.finish(
            created.id, "visible_step_0", CommandStepState.UNCERTAIN, "process_interrupted"
        ))

        val first = journal.reconcileForCapability(
            capability, "visible_step_0", CommandStepState.SUCCEEDED, "user_checked_target_app"
        )
        assertEquals(CommandStepState.SUCCEEDED, requireNotNull(first).state)

        // If the companion journal write was interrupted after the command journal
        // committed, the same attestation can safely be replayed as a metadata update.
        val repeated = journal.reconcileForCapability(
            capability, "visible_step_0", CommandStepState.SUCCEEDED, "user_checked_target_app"
        )
        assertEquals(CommandStepState.SUCCEEDED, requireNotNull(repeated).state)
        assertEquals(first.resultCode, repeated.resultCode)
        assertFalse(journal.hasUnresolvedSideEffects())
    }

    @Test fun recoveryLookupIgnoresHistoricalCompletedPlansWithTheSameCapability() {
        val capability = "u_visible_0123456789abcdef0123456789abcdef"
        val completed = requireNotNull(journal.createPlanIfNew(
            "Historical workflow with a shared capability",
            listOf(CommandTaskStep("visible_step_old", capability, "CLICK_TEXT"))
        ))
        assertNotNull(journal.markRunning(completed.id, "visible_step_old"))
        assertNotNull(journal.finish(
            completed.id, "visible_step_old", CommandStepState.SUCCEEDED, "verified"
        ))

        val interrupted = requireNotNull(journal.createPlanIfNew(
            "Current interrupted workflow with the shared capability",
            listOf(CommandTaskStep("visible_step_new", capability, "CLICK_TEXT"))
        ))
        assertNotNull(journal.markRunning(interrupted.id, "visible_step_new"))
        assertNotNull(journal.finish(
            interrupted.id, "visible_step_new", CommandStepState.UNCERTAIN, "process_interrupted"
        ))

        assertEquals(interrupted.id, journal.findPlanIdByCapability(capability))
    }

    @Test fun repeatedCapabilityAcrossHistoryReconcilesTheExactUncertainStep() {
        val capability = "u_visible_0123456789abcdef0123456789abcdef"
        val completed = requireNotNull(journal.createPlanIfNew(
            "First workflow using shared capability",
            listOf(CommandTaskStep("visible_step_old", capability, "CLICK_TEXT"))
        ))
        assertNotNull(journal.markRunning(completed.id, "visible_step_old"))
        assertNotNull(journal.finish(
            completed.id, "visible_step_old", CommandStepState.SUCCEEDED, "verified"
        ))

        val interrupted = requireNotNull(journal.createPlanIfNew(
            "Second workflow using shared capability",
            listOf(CommandTaskStep("visible_step_new", capability, "CLICK_TEXT"))
        ))
        assertNotNull(journal.markRunning(interrupted.id, "visible_step_new"))
        assertNotNull(journal.finish(
            interrupted.id, "visible_step_new", CommandStepState.UNCERTAIN, "process_interrupted"
        ))

        val reconciled = journal.reconcileForCapability(
            capability, "visible_step_new", CommandStepState.SUCCEEDED, "operator_screen_journal_verified"
        )
        assertEquals(CommandStepState.SUCCEEDED, requireNotNull(reconciled).state)
        assertEquals(CommandStepState.SUCCEEDED,
            requireNotNull(journal.get(completed.id)).steps.single().state)
        assertFalse(journal.hasUnresolvedSideEffects())
    }

    @Test fun runningStepMustBeDurablyClaimedAndCannotBeClaimedTwice() {
        val created = requireNotNull(plan())
        assertEquals(CommandStepState.RUNNING, requireNotNull(journal.markRunning(created.id, "step-1")).state)
        assertNull(journal.markRunning(created.id, "step-1"))
    }

    @Test fun processRestartConvertsRunningStepToUncertainWithoutReplaying() {
        val created = requireNotNull(plan())
        assertEquals(CommandStepState.RUNNING, requireNotNull(journal.markRunning(created.id, "step-1")).state)

        // A new journal instance simulates a fresh process reading the durable store.
        val restarted = CommandExecutionJournal(context)
        assertTrue(restarted.recoverInterruptedSteps())
        assertEquals(CommandStepState.UNCERTAIN, requireNotNull(restarted.get(created.id)).steps.single().state)
        assertNull(restarted.markRunning(created.id, "step-1"))
    }

    @Test fun corruptedJournalBlocksStartupRecoveryInsteadOfSilentlyDroppingPlans() {
        corruptEncryptedPayload()

        val restarted = CommandExecutionJournal(context)
        assertFalse(restarted.recoverInterruptedSteps())
        var blocked = false
        try {
            restarted.createPlan("new command", listOf(CommandTaskStep("step-2", "files", "upload")))
        } catch (_: Exception) {
            // Authenticated-store decoding can reject a malformed payload with
            // IllegalArgumentException before the journal wraps it as a state error.
            blocked = true
        }
        assertTrue("Corrupted durable state must not be treated as an empty journal.", blocked)
    }

    @Test fun storagePruningNeverEvictsAnUnresolvedPlan() {
        // Pending plans are durable but do not yet block new work. Fill/prune history
        // first, then mark the protected plan RUNNING to model an in-flight side effect.
        val active = requireNotNull(journal.createPlan(
            "critical action one",
            listOf(CommandTaskStep("critical-step", "messaging", "send"))
        ))

        for (index in 1..105) {
            val completed = requireNotNull(journal.createPlan(
                "completed independent task $index",
                listOf(CommandTaskStep("step-$index", "files", "read"))
            ))
            assertEquals(CommandStepState.RUNNING, requireNotNull(journal.markRunning(completed.id, "step-$index")).state)
            assertEquals(CommandStepState.SUCCEEDED,
                requireNotNull(journal.finish(completed.id, "step-$index", CommandStepState.SUCCEEDED, "done")).state)
        }

        assertEquals(CommandStepState.RUNNING, requireNotNull(journal.markRunning(active.id, "critical-step")).state)
        val restarted = CommandExecutionJournal(context)
        assertNotNull("Unresolved plan must survive history pruning.", restarted.get(active.id))
        assertTrue(restarted.recoverInterruptedSteps())
        assertEquals(CommandStepState.UNCERTAIN,
            requireNotNull(restarted.get(active.id)).steps.single().state)
    }

    @Test fun exhaustedVerifiedFailuresArePrunedSoJournalDoesNotFillPermanently() {
        repeat(105) { index ->
            val created = requireNotNull(journal.createPlan(
                "verified failure task $index",
                listOf(CommandTaskStep("step-1", "files", "read"))
            ))
            assertNotNull(journal.markRunning(created.id, "step-1", maxAttempts = 2))
            assertNotNull(journal.finish(created.id, "step-1", CommandStepState.FAILED, "verified_no_side_effect"))
            assertNotNull(journal.markRunning(created.id, "step-1", maxAttempts = 2))
            assertNotNull(journal.finish(created.id, "step-1", CommandStepState.FAILED, "verified_no_side_effect"))
        }

        val next = journal.createPlan(
            "fresh independent task after old failures",
            listOf(CommandTaskStep("step-1", "files", "read"))
        )
        assertNotNull("Exhausted, verified failures must not permanently fill the bounded journal.", next)
    }

    @Test fun malformedJournalEntryBlocksRecovery() {
        assertTrue(EncryptedFeatureStore(context).put(journalKey, """[{"id":"invalid"}]""").isSuccess)
        assertFalse(CommandExecutionJournal(context).recoverInterruptedSteps())
    }

    @Test fun fullyBlockedActionCanBeRetriedAfterUserFixesTheBlocker() {
        val first = requireNotNull(plan())
        assertNotNull(journal.markRunning(first.id, "step-1"))
        assertEquals(
            CommandStepState.BLOCKED,
            requireNotNull(journal.finish(first.id, "step-1", CommandStepState.BLOCKED, "permission_required")).state
        )

        val retry = requireNotNull(plan())
        assertNotEquals("A blocked action with no side effect must be retryable.", first.id, retry.id)
        assertEquals(CommandStepState.PENDING, retry.steps.single().state)
    }

    @Test fun userCancellationSkipsOnlyUndispatchedStepsAndKeepsCompletedEffects() {
        val command = "Open WhatsApp and send the approved message"
        val created = requireNotNull(journal.createPlanIfNew(
            command,
            listOf(
                CommandTaskStep("step-1", "android_accessibility", "OPEN_APP"),
                CommandTaskStep("step-2", "android_accessibility", "SEND_MESSAGE")
            )
        ))
        assertNotNull(journal.markRunning(created.id, "step-1"))
        assertNotNull(journal.finish(created.id, "step-1", CommandStepState.SUCCEEDED, "verified"))
        assertTrue(journal.cancelPending(created.id))

        val saved = requireNotNull(journal.get(created.id))
        assertEquals(CommandStepState.SUCCEEDED, saved.steps[0].state)
        assertEquals(CommandStepState.SKIPPED, saved.steps[1].state)
        // A partially executed workflow must not be replayed as a fresh duplicate.
        assertNull(journal.createPlanIfNew(command, listOf(
            CommandTaskStep("step-1", "android_accessibility", "OPEN_APP"),
            CommandTaskStep("step-2", "android_accessibility", "SEND_MESSAGE")
        )))
    }

    @Test fun declinedApprovalCancelsUntouchedStepsAndAllowsSafeResubmission() {
        val command = "Send the approved message after confirmation"
        val first = requireNotNull(journal.createPlanIfNew(
            command,
            listOf(CommandTaskStep("step-1", "android_accessibility", "CLICK_TEXT"))
        ))

        assertTrue(journal.cancelPending(first.id))
        assertEquals(
            CommandStepState.SKIPPED,
            requireNotNull(journal.get(first.id)).steps.single().state
        )

        val retry = requireNotNull(journal.createPlanIfNew(
            command,
            listOf(CommandTaskStep("step-1", "android_accessibility", "CLICK_TEXT"))
        ))
        assertNotEquals("A declined, undispatched command should be safely resubmittable.", first.id, retry.id)
        assertEquals(CommandStepState.PENDING, retry.steps.single().state)
    }

    @Test fun deduplicationDoesNotReuseAPlanWithDifferentActions() {
        val first = requireNotNull(plan())
        val incompatible = journal.createPlan(
            "send private message to +919876543210",
            listOf(CommandTaskStep("step-1", "messaging", "delete"))
        )
        assertNull(incompatible)
        assertEquals("send", requireNotNull(journal.get(first.id)).steps.single().action)
    }

    @Test fun dispatchedActionWithUnverifiedOutcomeStaysUncertainAndBlocksRetries() {
        val created = requireNotNull(plan())
        assertNotNull(journal.markRunning(created.id, "step-1"))

        val saved = journal.finishAfterDispatch(created.id, "step-1", independentlyVerified = false)
        assertEquals(CommandStepState.UNCERTAIN, requireNotNull(saved).state)
        assertEquals("verification_uncertain", saved.resultCode)
        assertTrue(journal.hasUnresolvedSideEffects())
        assertNull("A possibly completed external action must not be retried.", journal.markRunning(created.id, "step-1"))
        assertNull("Unresolved external effects must block a different command too.", journal.createPlan(
            "send a different message to another recipient",
            listOf(CommandTaskStep("step-2", "messaging", "send"))
        ))
    }

    @Test fun uncertainSideEffectCannotBeRetriedUntilIndependentReconciliation() {
        val created = requireNotNull(plan())
        journal.markRunning(created.id, "step-1")
        assertEquals(
            CommandStepState.UNCERTAIN,
            requireNotNull(journal.finish(created.id, "step-1", CommandStepState.UNCERTAIN, "timeout")).state
        )
        assertNull(journal.markRunning(created.id, "step-1"))
        assertEquals(
            CommandStepState.SUCCEEDED,
            requireNotNull(journal.reconcile(created.id, "step-1", CommandStepState.SUCCEEDED, "receipt_verified")).state
        )
    }

    @Test fun unresolvedExternalActionBlocksDifferentCommandsUntilReconciled() {
        val created = requireNotNull(plan())
        assertNotNull(journal.markRunning(created.id, "step-1"))
        assertEquals(
            CommandStepState.UNCERTAIN,
            requireNotNull(journal.finish(created.id, "step-1", CommandStepState.UNCERTAIN, "process_interrupted")).state
        )
        assertTrue(journal.hasUnresolvedSideEffects())
        assertNull(journal.createPlan(
            "send a different message to another recipient",
            listOf(CommandTaskStep("step-2", "messaging", "send"))
        ))

        assertNotNull(journal.reconcile(
            created.id, "step-1", CommandStepState.SUCCEEDED, "receipt_verified"
        ))
        assertFalse(journal.hasUnresolvedSideEffects())
        assertNotNull(journal.createPlan(
            "send a different message to another recipient",
            listOf(CommandTaskStep("step-2", "messaging", "send"))
        ))
    }

    @Test fun failedStepRetriesOnlyWithinAttemptLimit() {
        val created = requireNotNull(plan())
        journal.markRunning(created.id, "step-1", maxAttempts = 2)
        journal.finish(created.id, "step-1", CommandStepState.FAILED, "temporary")
        assertEquals(2, requireNotNull(journal.markRunning(created.id, "step-1", maxAttempts = 2)).attempt)
        journal.finish(created.id, "step-1", CommandStepState.FAILED, "temporary")
        assertNull(journal.markRunning(created.id, "step-1", maxAttempts = 2))
    }

    @Test fun journalStoresFingerprintAndMetadataNotRawCommandOrMessageBody() {
        val raw = "send private message to +919876543210: OTP 123456"
        val created = requireNotNull(journal.createPlan(raw, listOf(CommandTaskStep("step-1", "messaging", "send"))))
        val encrypted = context.getSharedPreferences("shraddha_feature_store", Context.MODE_PRIVATE)
            .getString(journalKey, "").orEmpty()
        val stored = EncryptedFeatureStore(context).get(journalKey).getOrThrow()
        assertTrue(stored.contains(created.commandFingerprint))
        assertFalse(encrypted.contains(created.commandFingerprint))
        assertFalse(encrypted.contains(raw))
        assertFalse(stored.contains(raw))
        assertFalse(stored.contains("+919876543210"))
        assertFalse(stored.contains("123456"))
    }

    @Test fun resultCodeRejectsNumericPayloads() {
        val created = requireNotNull(plan())
        journal.markRunning(created.id, "step-1")
        journal.finish(created.id, "step-1", CommandStepState.FAILED, "http_503")
        val encrypted = context.getSharedPreferences("shraddha_feature_store", Context.MODE_PRIVATE)
            .getString(journalKey, "").orEmpty()
        val stored = EncryptedFeatureStore(context).get(journalKey).getOrThrow()
        assertFalse(encrypted.contains("redacted"))
        // Inspect the exact resultCode field: searching the full JSON for a short
        // number is flaky because createdAt/updatedAt timestamps are numeric too.
        val resultCode = org.json.JSONArray(stored)
            .getJSONObject(0).getJSONArray("steps").getJSONObject(0).getString("resultCode")
        assertEquals("redacted", resultCode)
        assertFalse(resultCode.contains("503"))
    }

    @Test fun invalidAndDuplicateStepIdsAreRejected() {
        assertNull(journal.createPlan("command", listOf(
            CommandTaskStep("same", "one", "send"), CommandTaskStep("same", "two", "save")
        )))
        assertNull(journal.createPlan("command", listOf(CommandTaskStep("", "one", "send"))))
        assertNull(journal.createPlan("command", listOf(CommandTaskStep("step-1", "+919876543210", "send"))))
        assertNull(journal.createPlan("command", listOf(CommandTaskStep("step-1", "messaging", "send_OTP_123456"))))
        assertNull(journal.createPlan("command", (1..51).map {
            CommandTaskStep("step-$it", "files", "read")
        }))
    }
}
