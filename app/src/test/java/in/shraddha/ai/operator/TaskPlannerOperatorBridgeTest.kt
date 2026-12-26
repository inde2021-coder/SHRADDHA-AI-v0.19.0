package `in`.shraddha.ai.operator

import `in`.shraddha.ai.future.Risk
import `in`.shraddha.ai.future.WorkflowStatus
import org.junit.Assert.*
import org.junit.Test

class TaskPlannerOperatorBridgeTest {
    private class FakeAppRuntime {
        var foregroundPackage: String = "com.android.launcher"
        private var sequence = 0L
        fun capture(): ScreenSnapshot {
            sequence += 1
            return ScreenSnapshot(
                id = "runtime-$sequence",
                packageName = foregroundPackage,
                activityName = "FakeActivity",
                capturedAt = sequence,
                elements = emptyList()
            )
        }
        fun resolve(label: String): String? =
            label.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,40}")) }
                ?.let { "test.${it.lowercase(java.util.Locale.ROOT)}" }
        fun await(packageName: String, timeoutMillis: Long): Boolean {
            if (timeoutMillis !in 1L..10_000L) return false
            foregroundPackage = packageName
            return true
        }
    }
    @Test fun plannerDispatchesOnlyAfterStartAndVerifiesInDependencyOrder() {
        val executed = mutableListOf<String>()
        val runtime = FakeAppRuntime()
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { step, _ -> executed += step.target; true },
            captureFreshSnapshot = runtime::capture,
            resolveAppPackage = runtime::resolve,
            awaitForegroundPackage = runtime::await
        )
        bridge.createPlan("bridge-1", "Open and inspect", listOf(
            PlannedOperatorAction("open", "Open settings", OperatorStep(OperatorActionType.OPEN_APP, target = "Settings")),
            PlannedOperatorAction("inspect", "Inspect screen", OperatorStep(OperatorActionType.BACK), dependsOn = setOf("open"))
        ))
        assertTrue(executed.isEmpty())
        val completed = bridge.start()
        assertEquals(listOf("Settings", ""), executed)
        assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
        assertEquals(2, completed.audit.count { it.event == "ACTION_VERIFIED" })
    }

    @Test fun explicitWindowsAppLaunchUsesRemoteVerificationWithoutAndroidForegroundResolver() {
        val executed = mutableListOf<String>()
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { step, _ ->
                executed += step.preferredPlatform.toString() + ":" + step.target
                true
            }
            // Deliberately omit Android screen capture/package resolvers. A Windows action
            // must be verified by the registered Windows adapter, not the phone screen.
        )
        bridge.createPlan("windows-open-app", "Open Notepad on Windows PC", listOf(
            PlannedOperatorAction(
                "open-notepad", "Open Notepad on Windows",
                OperatorStep(
                    OperatorActionType.OPEN_APP,
                    target = "Notepad",
                    preferredPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
                )
            )
        ))
        val completed = bridge.start()
        assertEquals(listOf("WINDOWS_COMPANION:Notepad"), executed)
        assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
    }

    @Test fun sensitiveActionWaitsForApprovalAndDeclineNeverExecutes() {
        val executed = mutableListOf<String>()
        val bridge = TaskPlannerOperatorBridge(executeVerified = { step, _ -> executed += step.target; true })
        bridge.createPlan("bridge-2", "Sensitive action", listOf(
            PlannedOperatorAction("send", "Send message", OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send", expectedVisibleText = "Hello Rahul", explicitlyAuthorizedByUser = true, requiredContextText = "Rahul", expectedMessageText = "Hello Rahul"),
                risk = Risk.SENSITIVE, requiresApproval = true)
        ))
        val waiting = bridge.start()
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, waiting.workflow.status)
        assertTrue(executed.isEmpty())
        val declined = bridge.approveCurrentStep(false)
        assertEquals(WorkflowStatus.PAUSED, declined.workflow.status)
        assertTrue(executed.isEmpty())
    }

    @Test fun approvalRunsOnlyCurrentSensitiveStepAndExecutionFailureStopsPlan() {
        val executed = mutableListOf<String>()
        val bridge = TaskPlannerOperatorBridge(executeVerified = { step, confirmed ->
            executed += "${step.target}:$confirmed"
            false
        })
        bridge.createPlan("bridge-3", "Fail safely", listOf(
            PlannedOperatorAction("send", "Send", OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send", expectedVisibleText = "Hello Rahul", explicitlyAuthorizedByUser = true, requiredContextText = "Rahul", expectedMessageText = "Hello Rahul"),
                risk = Risk.SENSITIVE, requiresApproval = true)
        ))
        bridge.start()
        val failed = bridge.approveCurrentStep(true)
        assertEquals(listOf("Send:true"), executed)
        assertEquals(WorkflowStatus.FAILED, failed.workflow.status)
        assertTrue(failed.audit.any { it.event == "ACTION_FAILED" })
    }

    @Test(expected = IllegalArgumentException::class)
    fun gestureWithoutVisiblePostconditionIsRejectedBeforeTaskRegistration() {
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ ->
            fail("Gesture without a postcondition must never execute")
            false
        })
        bridge.createPlan("gesture-without-proof", "Unsafe swipe", listOf(
            PlannedOperatorAction(
                "swipe", "Swipe without proof",
                OperatorStep(OperatorActionType.SWIPE_LEFT)
            )
        ))
    }

    @Test fun bridgeAcceptsConfirmedLongPressAndFourWaySwipeActions() {
        val executed = mutableListOf<OperatorActionType>()
        val bridge = TaskPlannerOperatorBridge(executeVerified = { step, _ ->
            executed += step.action
            true
        })
        bridge.createPlan("bridge-gesture-actions", "Open context and swipe", listOf(
            PlannedOperatorAction(
                "long-press", "Open context menu",
                OperatorStep(OperatorActionType.LONG_CLICK, target = "More options", expectedVisibleText = "Context menu"),
                risk = Risk.SENSITIVE, requiresApproval = true
            ),
            PlannedOperatorAction(
                "swipe-left", "Swipe to next page",
                OperatorStep(OperatorActionType.SWIPE_LEFT, expectedVisibleText = "Next page"),
                dependsOn = setOf("long-press"), risk = Risk.READ_ONLY
            )
        ))
        val waiting = bridge.start()
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, waiting.workflow.status)
        val afterLongPress = bridge.approveCurrentStep(true)
        assertEquals(listOf(OperatorActionType.LONG_CLICK, OperatorActionType.SWIPE_LEFT), executed)
        assertEquals(WorkflowStatus.COMPLETED, afterLongPress.workflow.status)
    }

    @Test fun explicitSingleRecipientSendDoesNotAskForDuplicateApproval() {
        val executed = mutableListOf<String>()
        val bridge = TaskPlannerOperatorBridge(executeVerified = { step, confirmed ->
            executed += "${step.target}:$confirmed"
            true
        })
        bridge.createPlan("bridge-one-to-one-send", "Send safely", listOf(
            PlannedOperatorAction(
                "send", "Send message",
                OperatorStep(
                    OperatorActionType.CLICK_TEXT,
                    target = "Send",
                    expectedVisibleText = "Hello Rahul",
                    explicitlyAuthorizedByUser = true,
                    requiredContextText = "Rahul",
                    expectedMessageText = "Hello Rahul"
                ),
                risk = Risk.READ_ONLY,
                requiresApproval = false
            )
        ))
        val completed = bridge.start()
        assertEquals(listOf("Send:false"), executed)
        assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
    }

    @Test(expected = IllegalArgumentException::class)
    fun sendWithoutExactTypedMessagePostconditionIsRejected() {
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid send must never execute"); false })
        bridge.createPlan("send-without-message", "Unsafe send", listOf(
            PlannedOperatorAction(
                "send", "Send",
                OperatorStep(
                    OperatorActionType.CLICK_TEXT,
                    target = "Send",
                    explicitlyAuthorizedByUser = true,
                    requiredContextText = "Rahul"
                )
            )
        ))
    }

    @Test fun broadcastSendStillRequiresApproval() {
        val executed = mutableListOf<String>()
        val bridge = TaskPlannerOperatorBridge(executeVerified = { step, confirmed ->
            executed += "${step.target}:$confirmed"
            true
        })
        bridge.createPlan("bridge-broadcast-send", "Broadcast safely", listOf(
            PlannedOperatorAction(
                "send-all", "Send to all",
                OperatorStep(
                    OperatorActionType.CLICK_TEXT,
                    target = "Send to all",
                    expectedVisibleText = "Hello Rahul",
                    explicitlyAuthorizedByUser = true,
                    requiredContextText = "Rahul",
                    expectedMessageText = "Hello Rahul"
                ),
                risk = Risk.READ_ONLY,
                requiresApproval = false
            )
        ))
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, bridge.start().workflow.status)
        assertTrue(executed.isEmpty())
    }


    @Test fun fileSelectionAndReverseScrollAreValidatedAsSupportedOperatorSteps() {
        val executed = mutableListOf<OperatorActionType>()
        val bridge = TaskPlannerOperatorBridge(executeVerified = { step, _ ->
            executed += step.action
            true
        })
        bridge.createPlan("bridge-file-scroll", "Attach report and navigate", listOf(
            PlannedOperatorAction(
                "file", "Select report file",
                OperatorStep(OperatorActionType.SELECT_FILE, target = "report.pdf", expectedVisibleText = "report.pdf")
            ),
            PlannedOperatorAction(
                "scroll-back", "Scroll to previous content",
                OperatorStep(OperatorActionType.SCROLL_BACKWARD),
                dependsOn = setOf("file")
            )
        ))
        val completed = bridge.start()
        assertEquals(listOf(OperatorActionType.SELECT_FILE, OperatorActionType.SCROLL_BACKWARD), executed)
        assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
    }


    @Test(expected = IllegalArgumentException::class)
    fun secretEntryIsRejectedBySafetyPolicyBeforeExecution() {
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Blocked action must never execute"); false })
        bridge.createPlan("bridge-block-secret", "Never type OTP", listOf(
            PlannedOperatorAction(
                "otp", "Enter OTP",
                OperatorStep(OperatorActionType.TYPE_TEXT, target = "OTP", value = "user-supplied-code")
            )
        ))
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateActionIdsAreRejectedBeforePlanning() {
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> true })
        bridge.createPlan("bridge-4", "Bad plan", listOf(
            PlannedOperatorAction("same", "First", OperatorStep(OperatorActionType.BACK)),
            PlannedOperatorAction("same", "Second", OperatorStep(OperatorActionType.HOME))
        ))
    }
    @Test fun actionIsNeverDispatchedWhenWriteAheadJournalCannotCommit() {
        var executions = 0
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { _, _ -> executions++; true },
            beforeExecute = { _, _ -> false }
        )
        bridge.createPlan("journal-gate", "Journal gate", listOf(
            PlannedOperatorAction("back", "Go back", OperatorStep(OperatorActionType.BACK))
        ))
        val failed = bridge.start()
        assertEquals(0, executions)
        assertEquals(WorkflowStatus.FAILED, failed.workflow.status)
        assertTrue(failed.workflow.message.contains("journal", ignoreCase = true))
    }

    @Test fun workflowStopsWhenVerifiedResultCannotBePersisted() {
        var executions = 0
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { _, _ -> executions++; true },
            beforeExecute = { _, _ -> true },
            afterExecute = { _, _, verified -> verified && false }
        )
        bridge.createPlan("journal-commit", "Journal commit", listOf(
            PlannedOperatorAction("back", "Go back", OperatorStep(OperatorActionType.BACK))
        ))
        val failed = bridge.start()
        assertEquals(1, executions)
        assertEquals(WorkflowStatus.FAILED, failed.workflow.status)
        assertTrue(failed.workflow.message.contains("journal", ignoreCase = true))
    }

    @Test(expected = IllegalArgumentException::class)
    fun missingDependencyIsRejectedBeforePlanCreation() {
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid plan must never execute"); false })
        bridge.createPlan("missing-dependency", "Invalid dependency", listOf(
            PlannedOperatorAction("child", "Child action", OperatorStep(OperatorActionType.BACK), dependsOn = setOf("does-not-exist"))
        ))
    }

    @Test(expected = IllegalArgumentException::class)
    fun selfDependencyIsRejectedBeforePlanCreation() {
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid plan must never execute"); false })
        bridge.createPlan("self-dependency", "Self dependency", listOf(
            PlannedOperatorAction("loop", "Loop action", OperatorStep(OperatorActionType.BACK), dependsOn = setOf("loop"))
        ))
    }

    @Test(expected = IllegalArgumentException::class)
    fun cyclicDependenciesAreRejectedBeforePlanCreation() {
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid plan must never execute"); false })
        bridge.createPlan("cyclic-plan", "Cyclic dependency", listOf(
            PlannedOperatorAction("first", "First action", OperatorStep(OperatorActionType.BACK), dependsOn = setOf("second")),
            PlannedOperatorAction("second", "Second action", OperatorStep(OperatorActionType.HOME), dependsOn = setOf("first"))
        ))
    }

    @Test fun validMultiDependencyGraphStillExecutesInDependencyOrder() {
        val executed = mutableListOf<String>()
        val runtime = FakeAppRuntime()
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { step, _ -> executed += step.target; true },
            captureFreshSnapshot = runtime::capture,
            resolveAppPackage = runtime::resolve,
            awaitForegroundPackage = runtime::await
        )
        bridge.createPlan("multi-dependency", "Valid graph", listOf(
            PlannedOperatorAction("a", "A", OperatorStep(OperatorActionType.OPEN_APP, target = "A")),
            PlannedOperatorAction("b", "B", OperatorStep(OperatorActionType.OPEN_APP, target = "B")),
            PlannedOperatorAction("c", "C", OperatorStep(OperatorActionType.BACK), dependsOn = setOf("a", "b"))
        ))
        val result = bridge.start()
        assertEquals(listOf("A", "B", ""), executed)
        assertEquals(WorkflowStatus.COMPLETED, result.workflow.status)
    }


    @Test fun rejectedReplacementPlanDoesNotEraseCurrentWorkflowAdapters() {
        val executed = mutableListOf<String>()
        val runtime = FakeAppRuntime()
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { step, _ -> executed += step.target; true },
            captureFreshSnapshot = runtime::capture,
            resolveAppPackage = runtime::resolve,
            awaitForegroundPackage = runtime::await
        )
        bridge.createPlan("atomic-1", "Existing valid plan", listOf(
            PlannedOperatorAction("back", "Go back", OperatorStep(OperatorActionType.OPEN_APP, target = "original"))
        ))
        try {
            bridge.createPlan("atomic-2", "Rejected secret plan", listOf(
                PlannedOperatorAction("secret", "Enter OTP",
                    OperatorStep(OperatorActionType.TYPE_TEXT, target = "OTP", value = "123456"))
            ))
            fail("Unsafe replacement plan should be rejected")
        } catch (_: IllegalArgumentException) { }

        val completed = bridge.start()
        assertEquals(listOf("original"), executed)
        assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
    }

    @Test fun hubPersistsVerifyingStateBeforeExecutorCanCauseSideEffect() {
        lateinit var bridge: TaskPlannerOperatorBridge
        var stateAtDispatch: WorkflowStatus? = null
        bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ ->
            stateAtDispatch = bridge.current()?.workflow?.status
            true
        })
        bridge.createPlan("dispatch-state", "Record dispatch first", listOf(
            PlannedOperatorAction("back", "Go back", OperatorStep(OperatorActionType.BACK))
        ))
        val result = bridge.start()
        assertEquals(WorkflowStatus.VERIFYING, stateAtDispatch)
        assertEquals(WorkflowStatus.COMPLETED, result.workflow.status)
        assertTrue(result.audit.any { it.event == "ACTION_DISPATCHED" })
    }

    @Test fun stepLevelConfirmationCannotBeDowngradedByPlannerRisk() {
            val executed = mutableListOf<String>()
            val bridge = TaskPlannerOperatorBridge(executeVerified = { step, confirmed ->
                executed += "${step.target}:$confirmed"
                true
            })
            bridge.createPlan("step-confirmation", "Confirm step", listOf(
                PlannedOperatorAction(
                    "click", "Click protected control",
                    OperatorStep(OperatorActionType.CLICK_TEXT, target = "Continue", requiresConfirmation = true),
                    risk = Risk.READ_ONLY,
                    requiresApproval = false
                )
            ))
            val waiting = bridge.start()
            assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, waiting.workflow.status)
            assertTrue(executed.isEmpty())
            val completed = bridge.approveCurrentStep(true)
            assertEquals(listOf("Continue:true"), executed)
            assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
        }

        @Test(expected = IllegalArgumentException::class)
        fun clickWithoutExplicitTargetIsRejected() {
            val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid action must not execute"); false })
            bridge.createPlan("missing-target", "Missing target", listOf(
                PlannedOperatorAction("click", "Click", OperatorStep(OperatorActionType.CLICK_TEXT))
            ))
        }

        @Test(expected = IllegalArgumentException::class)
        fun typeWithoutValueIsRejected() {
            val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid action must not execute"); false })
            bridge.createPlan("missing-value", "Missing value", listOf(
                PlannedOperatorAction("type", "Type", OperatorStep(OperatorActionType.TYPE_TEXT, target = "Name"))
            ))
        }

        @Test(expected = IllegalArgumentException::class)
        fun oversizedOperatorInputIsRejected() {
            val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid action must not execute"); false })
            bridge.createPlan("oversized-input", "Oversized input", listOf(
                PlannedOperatorAction("type", "Type", OperatorStep(
                    OperatorActionType.TYPE_TEXT, target = "Name", value = "x".repeat(1_001)
                ))
            ))
        }

        @Test(expected = IllegalArgumentException::class)
        fun missingDependencyIsRejectedBeforeHubRegistration() {
            val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid plan must not execute"); false })
            bridge.createPlan("missing-dependency", "Missing dependency", listOf(
                PlannedOperatorAction("step-a", "Step A", OperatorStep(OperatorActionType.BACK),
                    dependsOn = setOf("does-not-exist"))
            ))
        }

        @Test(expected = IllegalArgumentException::class)
        fun selfDependencyIsRejectedBeforeHubRegistration() {
            val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid plan must not execute"); false })
            bridge.createPlan("self-dependency", "Self dependency", listOf(
                PlannedOperatorAction("step-a", "Step A", OperatorStep(OperatorActionType.BACK),
                    dependsOn = setOf("step-a"))
            ))
        }

        @Test(expected = IllegalArgumentException::class)
        fun dependencyCycleIsRejectedBeforeHubRegistration() {
            val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> fail("Invalid plan must not execute"); false })
            bridge.createPlan("cycle", "Dependency cycle", listOf(
                PlannedOperatorAction("step-a", "Step A", OperatorStep(OperatorActionType.BACK),
                    dependsOn = setOf("step-b")),
                PlannedOperatorAction("step-b", "Step B", OperatorStep(OperatorActionType.HOME),
                    dependsOn = setOf("step-a"))
            ))
        }
    @Test fun alreadyForegroundOpenAppUsesFreshSnapshotWithoutRelaunch() {
        val runtime = FakeAppRuntime().apply { foregroundPackage = "test.settings" }
        var launches = 0
        val auditEvents = mutableListOf<Pair<String, String>>()
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { _, _ -> launches++; true },
            audit = { event, outcome, _ -> auditEvents += event to outcome },
            captureFreshSnapshot = runtime::capture,
            resolveAppPackage = runtime::resolve,
            awaitForegroundPackage = runtime::await
        )
        bridge.createPlan("already-open", "Use current app", listOf(
            PlannedOperatorAction("open", "Open Settings", OperatorStep(OperatorActionType.OPEN_APP, target = "Settings"))
        ))
        val result = bridge.start()
        assertEquals(0, launches)
        assertEquals(WorkflowStatus.COMPLETED, result.workflow.status)
        assertTrue(auditEvents.any { it == ("operator_dispatch" to "already_foreground_no_relaunch") })
    }

    @Test fun multiAppWorkflowFailsClosedWithoutRuntimePackageAdapters() {
        var executions = 0
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> executions++; true })
        bridge.createPlan("multi-app-no-adapters", "Two app transition", listOf(
            PlannedOperatorAction("open-a", "Open Calendar", OperatorStep(OperatorActionType.OPEN_APP, target = "Calendar")),
            PlannedOperatorAction("open-b", "Open Maps", OperatorStep(OperatorActionType.OPEN_APP, target = "Maps"))
        ))
        val failed = bridge.start()
        assertEquals(0, executions)
        assertEquals(WorkflowStatus.FAILED, failed.workflow.status)
        assertTrue(failed.workflow.message.contains("fresh screen", ignoreCase = true))
    }

    @Test fun multiAppWorkflowRechecksFreshForegroundPackageAfterEveryLaunch() {
        var foreground = "com.android.launcher"
        var snapshotNumber = 0L
        val executed = mutableListOf<String>()
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { step, _ -> executed += step.target.ifBlank { step.action.name }; true },
            captureFreshSnapshot = {
                snapshotNumber += 1
                ScreenSnapshot(
                    id = "fresh-$snapshotNumber",
                    packageName = foreground,
                    activityName = "ObservedActivity",
                    capturedAt = snapshotNumber,
                    elements = emptyList()
                )
            },
            resolveAppPackage = { label ->
                when (label) {
                    "Calendar" -> "com.google.android.calendar"
                    "Maps" -> "com.google.android.apps.maps"
                    else -> null
                }
            },
            awaitForegroundPackage = { requested, timeoutMillis ->
                assertEquals(10_000L, timeoutMillis)
                foreground = requested
                true
            }
        )
        bridge.createPlan("multi-app-runtime-guard", "Calendar then Maps", listOf(
            PlannedOperatorAction("calendar", "Open Calendar", OperatorStep(OperatorActionType.OPEN_APP, target = "Calendar")),
            PlannedOperatorAction("maps", "Open Maps", OperatorStep(OperatorActionType.OPEN_APP, target = "Maps")),
            PlannedOperatorAction("back", "Go back in Maps", OperatorStep(OperatorActionType.BACK))
        ))
        val completed = bridge.start()
        assertEquals(listOf("Calendar", "Maps", "BACK"), executed)
        assertEquals("com.google.android.apps.maps", foreground)
        assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
    }

    @Test fun evenSingleAppLaunchFailsClosedWithoutForegroundAdapters() {
        var executions = 0
        val bridge = TaskPlannerOperatorBridge(executeVerified = { _, _ -> executions++; true })
        bridge.createPlan("single-app-no-adapters", "Open Calendar", listOf(
            PlannedOperatorAction("open", "Open Calendar", OperatorStep(OperatorActionType.OPEN_APP, target = "Calendar"))
        ))
        val failed = bridge.start()
        assertEquals(0, executions)
        assertEquals(WorkflowStatus.FAILED, failed.workflow.status)
    }

    @Test fun alreadyForegroundRequestedAppIsVerifiedWithoutDuplicateLaunch() {
        val runtime = FakeAppRuntime().apply { foregroundPackage = "test.calendar" }
        val executed = mutableListOf<String>()
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { step, _ -> executed += step.target.ifBlank { step.action.name }; true },
            captureFreshSnapshot = runtime::capture,
            resolveAppPackage = runtime::resolve,
            awaitForegroundPackage = runtime::await
        )
        bridge.createPlan("already-foreground", "Calendar then Maps", listOf(
            PlannedOperatorAction("calendar", "Open Calendar", OperatorStep(OperatorActionType.OPEN_APP, target = "Calendar")),
            PlannedOperatorAction("maps", "Open Maps", OperatorStep(OperatorActionType.OPEN_APP, target = "Maps"))
        ))
        val completed = bridge.start()
        assertEquals(listOf("Maps"), executed)
        assertEquals("test.maps", runtime.foregroundPackage)
        assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
        assertTrue(completed.audit.any { it.event == "ACTION_VERIFIED" })
    }


    @Test fun validDependenciesListedOutOfOrderAreTopologicallySequencedBeforeUiEdges() {
        val executed = mutableListOf<String>()
        val bridge = TaskPlannerOperatorBridge(executeVerified = { step, _ ->
            executed += step.target
            true
        })
        val created = bridge.createPlan("out-of-order-dag", "Respect dependencies", listOf(
            PlannedOperatorAction(
                "c", "Third action", OperatorStep(OperatorActionType.CLICK_TEXT, target = "C"),
                dependsOn = setOf("a", "b")
            ),
            PlannedOperatorAction("a", "First action", OperatorStep(OperatorActionType.CLICK_TEXT, target = "A")),
            PlannedOperatorAction("b", "Second action", OperatorStep(OperatorActionType.CLICK_TEXT, target = "B"))
        ))

        assertEquals(listOf("a", "b", "c"), created.workflow.steps.map { it.id })
        val completed = bridge.start()
        assertEquals(listOf("A", "B", "C"), executed)
        assertEquals(WorkflowStatus.COMPLETED, completed.workflow.status)
    }

    @Test fun cancellationDuringDispatchedActionVerifiesCurrentEffectThenStopsNextStep() {
        lateinit var bridge: TaskPlannerOperatorBridge
        val executed = mutableListOf<String>()
        val durableResults = mutableListOf<Boolean>()
        bridge = TaskPlannerOperatorBridge(
            executeVerified = { step, _ ->
                executed += step.action.name
                // Simulate a user pressing Cancel while the platform action is in flight.
                assertEquals(WorkflowStatus.VERIFYING, bridge.current()?.workflow?.status)
                if (executed.size == 1) {
                    bridge.cancel()
                    bridge.cancel() // Duplicate UI/OS cancellation delivery must be harmless.
                }
                true
            },
            afterExecute = { _, _, verified -> durableResults += verified; verified }
        )
        bridge.createPlan("cancel-in-flight", "Cancel safely after current action", listOf(
            PlannedOperatorAction("first", "First action", OperatorStep(OperatorActionType.BACK)),
            PlannedOperatorAction("second", "Second action", OperatorStep(OperatorActionType.HOME))
        ))

        val result = bridge.start()
        assertEquals(listOf(OperatorActionType.BACK.name), executed)
        assertEquals(listOf(true), durableResults)
        assertEquals(WorkflowStatus.CANCELLED, result.workflow.status)
        assertEquals(1, result.workflow.currentStep)

        // Reusing the bridge for a fresh plan must not inherit the previous cancel flag.
        bridge.createPlan("cancel-reuse", "Fresh plan after cancellation", listOf(
            PlannedOperatorAction("fresh", "Fresh action", OperatorStep(OperatorActionType.BACK))
        ))
        val fresh = bridge.start()
        assertEquals(WorkflowStatus.COMPLETED, fresh.workflow.status)
        assertEquals(2, executed.size)
    }

}
