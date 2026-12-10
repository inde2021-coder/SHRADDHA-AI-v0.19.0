package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class UniversalCommandAdapterRegistryTest {
    private class FakeAdapter(
        override val id: String,
        override val supportedActions: Set<OperatorActionType>,
        private val result: Boolean,
        override val platform: UniversalCommandPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
    ) : UniversalCommandAdapter {
        var calls = 0
        override fun execute(step: OperatorStep, confirmed: Boolean): Boolean {
            calls++
            return result
        }
    }

    @Test fun dispatchesOnlyToOneAdapterThatAdvertisesTheAction() {
        val registry = UniversalCommandAdapterRegistry()
        val adapter = FakeAdapter("android_test", setOf(OperatorActionType.CLICK_TEXT), true)
        registry.register(adapter)
        assertTrue(registry.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Open"), false))
        assertEquals(1, adapter.calls)
        assertNull(registry.resolve(OperatorActionType.TYPE_TEXT))
    }

    @Test fun rejectsDuplicateAdapterIdsAndAmbiguousActionRoutes() {
        val registry = UniversalCommandAdapterRegistry()
        registry.register(FakeAdapter("android_one", setOf(OperatorActionType.BACK), true))
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(FakeAdapter("android_one", setOf(OperatorActionType.HOME), true))
        }
        registry.register(FakeAdapter("android_two", setOf(OperatorActionType.BACK), true))
        assertFalse(registry.execute(OperatorStep(OperatorActionType.BACK), false))
        assertEquals(UniversalCommandDispatchStatus.AMBIGUOUS,
            registry.executeDetailed(OperatorStep(OperatorActionType.BACK), false).status)
    }

    @Test fun unsupportedActionsReturnReasonAndConcreteAlternativeWithoutDispatch() {
        val registry = UniversalCommandAdapterRegistry()
        registry.register(FakeAdapter("android_test", setOf(OperatorActionType.OPEN_APP), true))
        val report = registry.discover(OperatorActionType.TYPE_TEXT)
        assertFalse(report.supported)
        assertTrue(report.reason.contains("No registered adapter"))
        assertTrue(report.alternative.contains("Accessibility"))
        val result = registry.executeDetailed(
            OperatorStep(OperatorActionType.TYPE_TEXT, target = "Message", value = "Hi"), false)
        assertEquals(UniversalCommandDispatchStatus.UNSUPPORTED, result.status)
        assertTrue(result.reason.contains("Windows/browser adapter"))
    }

    @Test fun platformMismatchExplainsAvailablePlatform() {
        val registry = UniversalCommandAdapterRegistry()
        registry.register(FakeAdapter("android_test", setOf(OperatorActionType.CLICK_TEXT), true))
        val report = registry.discover(OperatorActionType.CLICK_TEXT, UniversalCommandPlatform.WINDOWS_COMPANION)
        assertFalse(report.supported)
        assertTrue(report.reason.contains("not on the requested platform"))
        assertTrue(report.alternative.contains("ANDROID_ACCESSIBILITY"))
    }

    @Test fun explicitPlatformSelectionResolvesAndroidAndWindowsOpenAppWithoutAmbiguity() {
        val registry = UniversalCommandAdapterRegistry()
        val android = FakeAdapter("android_open", setOf(OperatorActionType.OPEN_APP), true)
        val windows = FakeAdapter(
            "windows_open", setOf(OperatorActionType.OPEN_APP), true,
            UniversalCommandPlatform.WINDOWS_COMPANION
        )
        registry.register(android)
        registry.register(windows)

        val windowsStep = OperatorStep(
            OperatorActionType.OPEN_APP, target = "Notepad",
            preferredPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
        )
        assertTrue(registry.execute(windowsStep, false))
        assertEquals(0, android.calls)
        assertEquals(1, windows.calls)

        val androidStep = windowsStep.copy(
            preferredPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
        )
        assertTrue(registry.execute(androidStep, false))
        assertEquals(1, android.calls)
        assertEquals(1, windows.calls)
    }

    @Test fun windowsAdapterRoutesBackOnlyWithARequiredPostcondition() {
        val observed = mutableListOf<OperatorStep>()
        val adapter = WindowsCompanionCommandAdapter { step, confirmed ->
            observed += step
            confirmed
        }
        val step = OperatorStep(
            action = OperatorActionType.BACK,
            expectedVisibleText = "Previous page",
            preferredPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
        )
        assertTrue(adapter.execute(step, true))
        assertEquals(OperatorActionType.BACK, observed.single().action)
        assertFalse(adapter.execute(step.copy(expectedVisibleText = ""), true))
        assertEquals(1, observed.size)
    }

    @Test fun windowsAdapterRoutesBackOnlyWithARequiredPostcondition() {
        val observed = mutableListOf<OperatorStep>()
        val adapter = WindowsCompanionCommandAdapter { step, confirmed ->
            observed += step
            confirmed
        }
        val step = OperatorStep(
            action = OperatorActionType.BACK,
            expectedVisibleText = "Previous page",
            preferredPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
        )
        assertTrue(adapter.execute(step, true))
        assertEquals(OperatorActionType.BACK, observed.single().action)
        assertFalse(adapter.execute(step.copy(expectedVisibleText = ""), true))
        assertEquals(1, observed.size)
    }

    @Test fun windowsAdapterRoutesHomeOnlyWithDesktopPostcondition() {
        val observed = mutableListOf<OperatorActionType>()
        val adapter = WindowsCompanionCommandAdapter { step, confirmed ->
            observed += step.action
            confirmed
        }
        assertTrue(adapter.execute(
            OperatorStep(OperatorActionType.HOME, expectedVisibleText = "Recycle Bin"), true
        ))
        assertEquals(listOf(OperatorActionType.HOME), observed)
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.HOME), true))
        assertEquals(1, observed.size)
    }

    @Test fun windowsAdapterRoutesFourSwipeDirectionsOnlyWithPostconditions() {
        val observed = mutableListOf<OperatorActionType>()
        val adapter = WindowsCompanionCommandAdapter { step, confirmed ->
            observed += step.action
            confirmed
        }
        val directions = listOf(
            OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
            OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT
        )
        directions.forEach { action ->
            assertTrue(adapter.execute(
                OperatorStep(action, expectedVisibleText = "New content"), true
            ))
        }
        assertEquals(directions, observed)
        assertFalse(adapter.execute(
            OperatorStep(OperatorActionType.SWIPE_LEFT), true
        ))
        assertEquals(4, observed.size)
    }

    @Test fun adapterFailureIsNotReportedAsSuccessOrSafeToRetry() {
        val registry = UniversalCommandAdapterRegistry()
        registry.register(FakeAdapter("android_test", setOf(OperatorActionType.CLICK_TEXT), false))
        val result = registry.executeDetailed(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send"), true)
        assertEquals(UniversalCommandDispatchStatus.ADAPTER_FAILED, result.status)
        assertFalse(result.succeeded)
        assertTrue(result.reason.contains("Do not report success"))
    }

    @Test fun androidAdapterExecutesThroughTheRegisteredCallback() {
        var observed = ""
        val registry = UniversalCommandAdapterRegistry()
        registry.register(AndroidAccessibilityCommandAdapter { step, confirmed ->
            observed = "${step.action}:${step.target}:$confirmed"
            true
        })
        assertTrue(registry.execute(OperatorStep(OperatorActionType.SELECT_FILE, target = "report.pdf"), true))
        assertEquals("SELECT_FILE:report.pdf:true", observed)
        assertEquals(1, registry.capabilities().size)
        assertTrue(OperatorActionType.SCROLL_BACKWARD in registry.capabilities().single().actions)
        assertTrue(registry.discover(OperatorActionType.SELECT_FILE).supported)
    }
}
