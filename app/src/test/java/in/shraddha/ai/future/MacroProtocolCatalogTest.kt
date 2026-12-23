package `in`.shraddha.ai.future

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MacroProtocolCatalogTest {
    @Test fun createsPreviewOnlyPlanUsingAllowlistedActions() {
        val plan = MacroProtocolCatalog.create(
            "research_setup", "Research setup",
            listOf("open_app" to "Open selected app", "scroll_forward" to "Review next section")
        )
        assertEquals(2, plan.steps.size)
        assertEquals(MacroAction.OPEN_APP, plan.steps.first().action)
        assertEquals(WorkflowStatus.DRAFT, plan.toWorkflowSnapshot().status)
    }

    @Test fun everyStepRequiresFreshApprovalThroughWorkflowEngine() {
        val snapshot = MacroProtocolCatalog.create(
            "safe_macro", "Safe macro", listOf("open_app" to "Open selected app")
        ).toWorkflowSnapshot()
        val waiting = WorkflowEngine().start(snapshot)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, waiting.status)
        assertEquals(WorkflowStatus.RUNNING, WorkflowEngine().approve(waiting, true).status)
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
            try { attempt(); fail("Invalid protocol must be rejected") }
            catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun typedMacroKeepsTargetAndValueSeparateFromPresentationTitle() {
        val plan = MacroProtocolCatalog.createTyped(
            "typed_entry", "Reviewed entry",
            listOf(MacroProtocolStepInput(
                actionKey = "type_text", title = "Enter the reviewed note",
                target = "Notes", value = "Meeting starts at ten",
                expectedVisibleText = "Meeting starts at ten"
            ))
        )
        val action = plan.toOperatorActions().single()
        assertEquals("Enter the reviewed note", action.title)
        assertEquals("Notes", action.step.target)
        assertEquals("Meeting starts at ten", action.step.value)
        assertTrue(action.requiresApproval)
        assertEquals(false, action.step.explicitlyAuthorizedByUser)
    }

    @Test fun typedMacroRejectsMissingTargetOrValueInsteadOfGuessingFromTitle() {
        val invalid = listOf(
            MacroProtocolStepInput("type_text", "Put this somewhere", value = "hello",
                expectedVisibleText = "hello"),
            MacroProtocolStepInput("type_text", "Type a note", target = "Notes",
                expectedVisibleText = "hello")
        )
        invalid.forEach { step ->
            try {
                MacroProtocolCatalog.createTyped("typed_bad", "Bad plan", listOf(step))
                fail("Underspecified typed action must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun typedMacroRejectsUnsupportedPlatformAndFormattingControls() {
        try {
            MacroProtocolCatalog.createTyped(
                "typed_bad", "Bad platform",
                listOf(MacroProtocolStepInput(
                    "back", "Go back",
                    platform = `in`.shraddha.ai.operator.UniversalCommandPlatform.BROWSER
                ))
            )
            fail("Browser platform must not be silently routed to Android")
        } catch (_: IllegalArgumentException) { }

        try {
            MacroProtocolCatalog.createTyped(
                "typed_bad", "Bad text",
                listOf(MacroProtocolStepInput(
                    "type_text", "Type note", target = "Notes",
                    value = "hello" + 0x202E.toChar() + "world",
                    expectedVisibleText = "hello"
                ))
            )
            fail("Formatting controls must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun typedMacroDoesNotPreAuthorizeSensitiveSendActions() {
        try {
            MacroProtocolCatalog.createTyped(
                "typed_send", "Send message",
                listOf(MacroProtocolStepInput(
                    "click_text", "Send message", target = "Send",
                    expectedVisibleText = "Message sent",
                    requiredContextText = "Alex"
                ))
            )
            fail("Macro plan must not self-authorize a send action")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun mainBrainRequestPreservesMacroOrderAndApprovalForEveryStep() {
        val plan = MacroProtocolCatalog.createTyped(
            "ordered_macro", "Ordered macro",
            listOf(
                MacroProtocolStepInput("open_app", "Open app", target = "Notes"),
                MacroProtocolStepInput("type_text", "Write note", target = "Notes",
                    value = "Draft only", expectedVisibleText = "Draft only"),
                MacroProtocolStepInput("back", "Return")
            )
        )
        val request = plan.toMainBrainRequest()
        assertEquals("ordered_macro", request.id)
        assertEquals("Ordered macro", request.title)
        assertEquals(3, request.actions.size)
        assertTrue(request.actions.all { it.requiresApproval })
        assertTrue(request.actions.all { !it.step.explicitlyAuthorizedByUser })
        assertEquals(emptySet<String>(), request.actions[0].dependsOn)
        assertEquals(setOf("step_1"), request.actions[1].dependsOn)
        assertEquals(setOf("step_2"), request.actions[2].dependsOn)
    }

    @Test fun typedMacroJsonRoundTripRetainsExplicitPlatformAndPostcondition() {
        val original = MacroProtocolCatalog.createTyped(
            "json_macro", "JSON macro",
            listOf(MacroProtocolStepInput(
                "type_text", "Write draft", target = "Notes",
                value = "Draft content", expectedVisibleText = "Draft content",
                platform = `in`.shraddha.ai.operator.UniversalCommandPlatform.ANDROID_ACCESSIBILITY
            ))
        )
        val restored = MacroProtocolCatalog.fromJson(original.toJson())
        assertEquals(original.id, restored.id)
        assertEquals(original.title, restored.title)
        assertEquals(original.steps.single().target, restored.steps.single().target)
        assertEquals(original.steps.single().value, restored.steps.single().value)
        assertEquals(original.steps.single().expectedVisibleText, restored.steps.single().expectedVisibleText)
        assertEquals(original.steps.single().platform, restored.steps.single().platform)
        assertTrue(restored.toOperatorActions().single().requiresApproval)
    }

    @Test fun typedMacroJsonRejectsUnknownActionsAndOversizedPayloads() {
        val invalid = listOf(
            """{"id":"bad","title":"Bad","steps":[{"actionKey":"shell","title":"Run shell"}]}""",
            "x".repeat(64_001)
        )
        invalid.forEach { raw ->
            try {
                MacroProtocolCatalog.fromJson(raw)
                fail("Invalid macro JSON must be rejected")
            } catch (_: Exception) { }
        }
    }
}
