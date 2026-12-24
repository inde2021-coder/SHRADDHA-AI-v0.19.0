package `in`.shraddha.ai.future

import org.junit.Assert.assertEquals
import `in`.shraddha.ai.operator.OperatorActionType
import `in`.shraddha.ai.operator.OperatorStep
import `in`.shraddha.ai.operator.UniversalCommandPlatform
import `in`.shraddha.ai.operator.UniversalVisibleStep
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MacroProtocolCatalogTest {
    @Test fun createsPreviewOnlyPlanUsingAllowlistedActions() {
        val plan = MacroProtocolCatalog.create(
            "research_setup",
            "Research setup",
            listOf("open_app" to "Open selected app", "scroll_forward" to "Review next section")
        )
        assertEquals(2, plan.steps.size)
        assertEquals(MacroAction.OPEN_APP, plan.steps.first().action)
        assertEquals(WorkflowStatus.DRAFT, plan.toWorkflowSnapshot().status)
    }

    @Test fun everyStepRequiresFreshApprovalAndVerificationBeforeNextStep() {
        val engine = WorkflowEngine()
        val snapshot = MacroProtocolCatalog.create(
            "safe_macro",
            "Safe macro",
            listOf(
                "open_app" to "Open selected app",
                "scroll_forward" to "Review next section"
            )
        ).toWorkflowSnapshot()

        val firstApproval = engine.start(snapshot)
        assertEquals(0, firstApproval.currentStep)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, firstApproval.status)

        val firstRunning = engine.approve(firstApproval, true)
        assertEquals(WorkflowStatus.RUNNING, firstRunning.status)
        val firstVerifying = engine.markExecuted(firstRunning)
        assertEquals(WorkflowStatus.VERIFYING, firstVerifying.status)

        val secondApproval = engine.markVerified(firstVerifying, true)
        assertEquals(1, secondApproval.currentStep)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, secondApproval.status)

        val secondRunning = engine.approve(secondApproval, true)
        val secondVerifying = engine.markExecuted(secondRunning)
        val completed = engine.markVerified(secondVerifying, true)
        assertEquals(WorkflowStatus.COMPLETED, completed.status)
    }

    @Test fun typedPlanRetainsTargetValueContextAndPlatformWithoutExecuting() {
        val command = OperatorStep(
            action = OperatorActionType.TYPE_TEXT,
            target = "Message field",
            value = "नमस्ते",
            expectedVisibleText = "नमस्ते",
            requiredContextText = "Shraddha",
            preferredPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
        )
        val plan = MacroProtocolCatalog.createTyped("typed_plan", "Typed plan", listOf(command))
        val step = plan.steps.single()

        assertEquals(MacroAction.TYPE_TEXT, step.action)
        assertEquals("Message field", step.command?.target)
        assertEquals("नमस्ते", step.command?.value)
        assertEquals("Shraddha", step.command?.requiredContextText)
        assertEquals(UniversalCommandPlatform.ANDROID_ACCESSIBILITY, step.command?.preferredPlatform)
        assertEquals(WorkflowStatus.DRAFT, plan.toWorkflowSnapshot().status)
    }

    @Test fun universalAndroidStepsPreserveTypedIntentAndAuthorization() {
        val universal = UniversalVisibleStep(
            action = OperatorActionType.TYPE_TEXT,
            target = "Message field",
            value = "नमस्ते",
            expectedVisibleText = "नमस्ते",
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Shraddha",
            preferredPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
        )

        val step = MacroProtocolCatalog.createFromUniversalSteps(
            "universal_bridge", "Universal bridge", listOf(universal)
        ).steps.single()

        assertEquals(MacroAction.TYPE_TEXT, step.action)
        assertEquals("Message field", step.command?.target)
        assertEquals("नमस्ते", step.command?.value)
        assertEquals("नमस्ते", step.command?.expectedVisibleText)
        assertEquals("Shraddha", step.command?.requiredContextText)
        assertTrue(step.command?.explicitlyAuthorizedByUser == true)
        assertEquals(UniversalCommandPlatform.ANDROID_ACCESSIBILITY, step.command?.preferredPlatform)
    }

    @Test fun universalWindowsStepsAreNotReinterpretedAsAndroidMacros() {
        val windowsStep = UniversalVisibleStep(
            action = OperatorActionType.CLICK_TEXT,
            target = "Save",
            expectedVisibleText = "Saved",
            preferredPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
        )
        try {
            MacroProtocolCatalog.createFromUniversalSteps(
                "windows_bridge", "Windows bridge", listOf(windowsStep)
            )
            fail("Windows UIA steps must remain on the Windows workflow")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun universalBridgeRejectsUnsupportedActionsAndOversizedPlans() {
        val unsupported = UniversalVisibleStep(action = OperatorActionType.HOME)
        val tooMany = List(25) {
            UniversalVisibleStep(action = OperatorActionType.BACK)
        }
        listOf(
            { MacroProtocolCatalog.createFromUniversalSteps("unsupported", "Unsupported", listOf(unsupported)) },
            { MacroProtocolCatalog.createFromUniversalSteps("too_many", "Too many", tooMany) }
        ).forEach { attempt ->
            try {
                attempt()
                fail("Unsafe or oversized universal plan must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun typedPlanRejectsActionsOutsideMacroAllowlist() {
        val unsupported = OperatorStep(action = OperatorActionType.HOME)
        try {
            MacroProtocolCatalog.createTyped("unsafe_typed", "Unsafe typed", listOf(unsupported))
            fail("HOME must not be accepted by the macro allowlist")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun sensitiveActionsRemainApprovalGated() {
        val snapshot = MacroProtocolCatalog.create(
            "typed_macro", "Typed macro", listOf("type_text" to "Enter reviewed text")
        ).toWorkflowSnapshot()
        assertEquals(Risk.SENSITIVE, snapshot.steps.single().risk)
        assertTrue(snapshot.steps.single().requiresApproval)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, WorkflowEngine().start(snapshot).status)
    }

    @Test fun rejectsShellDestructiveAndSystemControlActions() {
        listOf("shell", "run_command", "delete_file", "purge", "lock_screen", "set_power_plan").forEach { key ->
            try {
                MacroProtocolCatalog.create("unsafe", "Unsafe", listOf(key to "Unsafe step"))
                fail("Action must not be allowlisted: $key")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun rejectsInvalidIdsTitlesAndOversizedPlans() {
        val invalid = listOf(
            { MacroProtocolCatalog.create("bad/id", "Title", listOf("back" to "Back")) },
            { MacroProtocolCatalog.create("valid", " ", listOf("back" to "Back")) },
            { MacroProtocolCatalog.create("valid", "Title", emptyList()) },
            { MacroProtocolCatalog.create("valid", "Title", (1..25).map { "back" to "Step $it" }) }
        )
        invalid.forEach { attempt ->
            try {
                attempt()
                fail("Invalid protocol must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun fromJsonBuildsTypedAndroidOnlyMacroAndMainBrainRequest() {
        val plan = MacroProtocolCatalog.fromJson(
            """{"steps":[{"action":"TYPE_TEXT","target":"Message field","value":"hello","expectedVisibleText":"hello","explicitlyAuthorizedByUser":true}]}"""
        )
        val step = plan.steps.single()
        assertEquals(MacroAction.TYPE_TEXT, step.action)
        assertEquals("Message field", step.command?.target)
        assertEquals("hello", step.command?.value)
        assertEquals(UniversalCommandPlatform.ANDROID_ACCESSIBILITY, step.command?.preferredPlatform)
        assertTrue(step.command?.requiresConfirmation == true)
        assertTrue(step.command?.explicitlyAuthorizedByUser == true)

        val request = plan.toMainBrainRequest()
        assertEquals(plan.id, request.id)
        assertEquals(plan.title, request.title)
        assertEquals(step.command, request.actions.single().step)
        assertTrue(request.actions.single().requiresApproval)
    }

    @Test fun fromJsonRejectsUnknownActionsAndNonAndroidPlatforms() {
        val invalid = listOf(
            """{"steps":[{"action":"SHELL","target":"terminal","expectedVisibleText":"done"}]}""",
            """{"steps":[{"action":"CLICK_TEXT","target":"Save","expectedVisibleText":"Saved","platform":"WINDOWS_COMPANION"}]}"""
        )
        invalid.forEach { raw ->
            try {
                MacroProtocolCatalog.fromJson(raw)
                fail("Unsupported macro payload must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }

}
