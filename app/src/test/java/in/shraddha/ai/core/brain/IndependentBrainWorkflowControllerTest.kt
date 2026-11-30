package in.shraddha.ai.core.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class IndependentBrainWorkflowControllerTest {
    private fun fixture(): Triple<IndependentBrainWorkflowController, InMemoryTaskJournal, TaskPlan> {
        val clock = object : BrainClock {
            override fun nowEpochMs() = 1_700_000_000_000L
        }
        val journal = InMemoryTaskJournal()
        val capabilities = object : CapabilityRegistry {
            override fun isAvailable(capability: String, context: BrainContext) = true
        }
        val brain = IndependentBrain(
            IndependentIntentInterpreter(),
            object : ReasoningProvider {
                override fun refine(frame: IntentFrame, context: BrainContext) = frame
            },
            IndependentTaskPlanner(clock, capabilities),
            journal,
            clock
        )
        val step = TaskStep(
            id = "write-document",
            capability = "office.word.write",
            instruction = "path=report.docx",
            risk = RiskLevel.HIGH,
            approval = ApprovalPolicy.ASK_BEFORE_EXECUTION,
            expectedOutcome = "The document is saved",
            idempotencyKey = "a".repeat(64)
        )
        val intent = IntentFrame(
            kind = IntentKind.FILE_OPERATION,
            language = BrainLanguage.ENGLISH,
            originalText = "create a document",
            normalizedText = "create a document",
            confidence = 1.0
        )
        val plan = TaskPlan(
            id = "workflow-1",
            conversationId = "conversation-1",
            userId = "local-device",
            sourceText = intent.originalText,
            intent = intent,
            steps = listOf(step),
            createdAtEpochMs = clock.nowEpochMs(),
            planHash = "b".repeat(64)
        )
        journal.save(TaskJournalEntry(plan, TaskStatus.WAITING_APPROVAL, emptyMap(), clock.nowEpochMs()))
        return Triple(
            IndependentBrainWorkflowController(brain, journal, InMemoryStepApprovalLedger(), clock),
            journal,
            plan
        )
    }

    @Test fun confirmedNotExecutedStepResumesOnlyAfterFreshApproval() {
        val (controller, journal, plan) = fixture()
        controller.approve(plan.id, setOf("write-document"), explicitlyConfirmed = true)
        controller.recordResult(plan.id, "write-document", "uncertain adapter result",
            object : OutcomeVerifier {
                override fun verify(step: TaskStep, rawResult: String) =
                    Verification(false, "Outcome uncertain", null)
            })

        val reviewed = controller.reconcileInterrupted(
            plan.id,
            "write-document",
            observedCompleted = false,
            evidence = "Inspected destination; the document was not created.",
            explicitlyConfirmed = true
        )
        assertEquals(TaskStatus.NEEDS_REVIEW, reviewed.entry.status)
        assertEquals(TaskStatus.NOT_EXECUTED, reviewed.entry.receipts.getValue("write-document").status)

        val resumed = controller.resumeAfterReview(plan.id, explicitlyConfirmed = true)
        assertEquals(TaskStatus.RUNNING, resumed.entry.status)
        assertNull(resumed.readyStep)
        assertEquals(listOf("write-document"), resumed.pendingApprovalSteps.map { it.id })
        assertEquals(emptyMap<String, StepReceipt>(), journal.get(plan.id)!!.receipts)

        val approvedAgain = controller.approve(plan.id, setOf("write-document"), explicitlyConfirmed = true)
        assertNotNull(approvedAgain.readyStep)
        assertEquals("write-document", approvedAgain.readyStep!!.id)
    }

    @Test fun completedWorkflowCannotBeChangedToCancelled() {
        val (controller, journal, plan) = fixture()
        controller.approve(plan.id, setOf("write-document"), explicitlyConfirmed = true)
        controller.recordResult(plan.id, "write-document", "verified document save",
            object : OutcomeVerifier {
                override fun verify(step: TaskStep, rawResult: String) =
                    Verification(true, "Document saved", "sha256=verified")
            })
        assertEquals(TaskStatus.COMPLETED, journal.get(plan.id)!!.status)

        try {
            controller.stop(plan.id)
            throw AssertionError("Completed workflow must remain terminal")
        } catch (_: IllegalArgumentException) {
            // Expected: terminal workflow states cannot be rewritten.
        }
        assertEquals(TaskStatus.COMPLETED, journal.get(plan.id)!!.status)
    }

    @Test fun neverStartedDependentStepCannotBeManuallyMarkedComplete() {
        val (controller, journal, plan) = fixture()
        val later = plan.steps.single().copy(
            id = "later-step",
            capability = "office.word.read",
            approval = ApprovalPolicy.AUTO,
            dependsOn = setOf("write-document"),
            idempotencyKey = "c".repeat(64)
        )
        journal.save(TaskJournalEntry(
            plan.copy(steps = plan.steps + later),
            TaskStatus.WAITING_APPROVAL,
            emptyMap(),
            1_700_000_000_000L
        ))
        controller.approve(plan.id, setOf("write-document"), explicitlyConfirmed = true)
        controller.recordResult(plan.id, "write-document", "uncertain adapter result",
            object : OutcomeVerifier {
                override fun verify(step: TaskStep, rawResult: String) =
                    Verification(false, "Outcome uncertain", null)
            })

        try {
            controller.reconcileInterrupted(
                plan.id, "later-step", observedCompleted = true,
                evidence = "This dependent step was never dispatched.",
                explicitlyConfirmed = true
            )
            throw AssertionError("An unstarted step must not be reconciled as completed")
        } catch (_: IllegalArgumentException) {
            // Expected: only a step carrying a NEEDS_REVIEW receipt can be reconciled.
        }
    }

    @Test fun uncertainReceiptCannotBeResumedWithoutTargetSideReconciliation() {
        val (controller, _, plan) = fixture()
        controller.approve(plan.id, setOf("write-document"), explicitlyConfirmed = true)
        controller.recordResult(plan.id, "write-document", "uncertain adapter result",
            object : OutcomeVerifier {
                override fun verify(step: TaskStep, rawResult: String) =
                    Verification(false, "Outcome uncertain", null)
            })

        try {
            controller.resumeAfterReview(plan.id, explicitlyConfirmed = true)
            throw AssertionError("Expected uncertain workflow resume to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: the NEEDS_REVIEW receipt has not been reconciled.
        }
    }
}
