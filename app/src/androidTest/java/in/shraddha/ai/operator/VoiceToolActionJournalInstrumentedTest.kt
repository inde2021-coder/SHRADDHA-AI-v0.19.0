package `in`.shraddha.ai.operator

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceToolActionJournalInstrumentedTest {
    private lateinit var context: Context
    private lateinit var commandJournal: CommandExecutionJournal
    private lateinit var voiceJournal: VoiceToolActionJournal

    private val commandKey = "command_execution_journal_plans_v1"
    private val voiceKey = "voice_tool_action_journal_latest"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EncryptedFeatureStore(context).remove(commandKey)
        EncryptedFeatureStore(context).remove(voiceKey)
        commandJournal = CommandExecutionJournal(context)
        voiceJournal = VoiceToolActionJournal(context)
    }

    @After
    fun tearDown() {
        EncryptedFeatureStore(context).remove(commandKey)
        EncryptedFeatureStore(context).remove(voiceKey)
    }

    private fun beginUncertainVoiceAction(command: String): String {
        val plan = requireNotNull(commandJournal.createPlan(
            command,
            listOf(CommandTaskStep("voice-action", "voice_tool", "external_action"))
        ))
        assertNotNull(commandJournal.markRunning(plan.id, "voice-action"))
        assertEquals(
            CommandStepState.UNCERTAIN,
            requireNotNull(commandJournal.finish(
                plan.id, "voice-action", CommandStepState.UNCERTAIN, "dispatch_acknowledgement"
            )).state
        )
        return plan.id
    }

    @Test
    fun manualVerificationUpdatesBothJournalsAndNeverReplaysTheAction() {
        val planId = beginUncertainVoiceAction("publish an approved social post")
        val taskId = "voice_0123456789abcdef0123456789abcdef"
        assertTrue(voiceJournal.begin(taskId, "execute_social_media_task"))
        assertTrue(voiceJournal.finish(
            taskId,
            JSONObject().put("status", "success").put("action", "social_post_published")
        ))
        assertEquals("UNCERTAIN", requireNotNull(voiceJournal.latest()).state)

        assertTrue(voiceJournal.markManuallyVerified(taskId))
        assertEquals("MANUALLY_VERIFIED", requireNotNull(voiceJournal.latest()).state)
        assertFalse(commandJournal.hasUnresolvedSideEffects())
        assertEquals(
            CommandStepState.SUCCEEDED,
            requireNotNull(commandJournal.get(planId)).steps.single().state
        )
    }

    @Test
    fun userConfirmedNotExecutedMarksBlockedWithoutStartingARetry() {
        beginUncertainVoiceAction("send an approved WhatsApp message")
        val taskId = "voice_fedcba9876543210fedcba9876543210"
        assertTrue(voiceJournal.begin(taskId, "execute_whatsapp_task"))
        assertTrue(voiceJournal.finish(
            taskId,
            JSONObject().put("status", "queued").put("action", "message_review_opened")
        ))

        assertTrue(voiceJournal.markManuallyNotExecuted(taskId))
        assertEquals("MANUALLY_NOT_EXECUTED", requireNotNull(voiceJournal.latest()).state)
        assertFalse(commandJournal.hasUnresolvedSideEffects())
        assertNull(commandJournal.recoverablePlans().firstOrNull())
    }

    @Test
    fun reconciliationCannotMatchAnOlderHistoricalTask() {
        val capability = "voice_tool"
        val older = requireNotNull(commandJournal.createPlan(
            "older voice task",
            listOf(CommandTaskStep("voice-action", capability, "external_action"))
        ))
        assertNotNull(commandJournal.markRunning(older.id, "voice-action"))
        assertEquals(
            CommandStepState.UNCERTAIN,
            requireNotNull(commandJournal.finish(
                older.id, "voice-action", CommandStepState.UNCERTAIN, "dispatch_acknowledgement"
            )).state
        )
        assertEquals(
            CommandStepState.SUCCEEDED,
            requireNotNull(commandJournal.reconcile(
                older.id, "voice-action", CommandStepState.SUCCEEDED, "user_checked_target_app"
            )).state
        )

        val latest = requireNotNull(commandJournal.createPlan(
            "newer voice task",
            listOf(CommandTaskStep("voice-action", capability, "external_action"))
        ))
        assertTrue("Journal creation order must remain deterministic.", latest.createdAt > older.createdAt)
        assertNotNull(commandJournal.markRunning(latest.id, "voice-action"))
        assertEquals(
            CommandStepState.BLOCKED,
            requireNotNull(commandJournal.finish(
                latest.id, "voice-action", CommandStepState.BLOCKED, "user_declined"
            )).state
        )

        assertNull(commandJournal.reconcileForCapability(
            capability,
            "voice-action",
            CommandStepState.SUCCEEDED,
            "user_checked_target_app"
        ))
        assertEquals(
            CommandStepState.BLOCKED,
            requireNotNull(commandJournal.get(latest.id)).steps.single().state
        )
    }
}
