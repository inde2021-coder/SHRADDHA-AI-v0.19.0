package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class UniversalServiceCommandProtocolTest {
    @Test fun routesExactForegroundPackagesToTheirOwnServices() {
        assertEquals(UniversalService.WHATSAPP, UniversalServiceRoutes.forPackage("com.whatsapp")?.service)
        assertEquals(UniversalService.WHATSAPP, UniversalServiceRoutes.forPackage("com.whatsapp.w4b")?.service)
        assertEquals(UniversalService.INSTAGRAM, UniversalServiceRoutes.forPackage("com.instagram.android")?.service)
        assertEquals(UniversalService.EMAIL, UniversalServiceRoutes.forPackage("com.google.android.gm")?.service)
        assertEquals(UniversalService.EMAIL, UniversalServiceRoutes.forPackage("com.microsoft.office.outlook")?.service)
        assertEquals(UniversalService.BROWSER, UniversalServiceRoutes.forPackage("com.android.chrome")?.service)
        assertNull(UniversalServiceRoutes.forPackage("com.fake.whatsapp"))
    }

    @Test fun socialMutationsCannotBeRoutedToMessagingEmailOrBrowser() {
        val social = OperatorStep(OperatorActionType.CLICK_TEXT, target = "Like")
        assertNull(UniversalServiceRoutes.forActionTarget("com.whatsapp", social))
        assertNull(UniversalServiceRoutes.forActionTarget("com.google.android.gm", social))
        assertNull(UniversalServiceRoutes.forActionTarget("com.android.chrome", social))
        assertEquals(UniversalService.INSTAGRAM,
            UniversalServiceRoutes.forActionTarget("com.instagram.android", social)?.service)
    }

    @Test fun sendCannotBeRoutedToInstagramOrBrowser() {
        val send = OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send")
        assertEquals(UniversalService.INSTAGRAM,
            UniversalServiceRoutes.forActionTarget("com.instagram.android", send)?.service)
        assertNull(UniversalServiceRoutes.forActionTarget("com.android.chrome", send))
        assertEquals(UniversalService.WHATSAPP,
            UniversalServiceRoutes.forActionTarget("com.whatsapp", send)?.service)
        assertEquals(UniversalService.EMAIL,
            UniversalServiceRoutes.forActionTarget("com.google.android.gm", send)?.service)
    }

    @Test fun adapterRechecksForegroundPackageImmediatelyBeforeDelegation() {
        var current = "com.whatsapp"
        var calls = 0
        val adapter = UniversalServiceAdapterFactory.whatsapp({ current }) { _, _ -> calls++; true }
        val step = OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send")
        assertTrue(adapter.execute(step, true))
        current = "com.instagram.android"
        assertFalse(adapter.execute(step, true))
        assertEquals(1, calls)
    }

    @Test fun adaptersFailClosedWhenForegroundCannotBeObservedOrActionUnsupported() {
        var calls = 0
        val adapter = UniversalServiceAdapterFactory.instagram({ null }) { _, _ -> calls++; true }
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Like"), true))
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.HOME), true))
        assertEquals(0, calls)
    }

    @Test fun sharedProtocolRejectsInvalidAndOversizedRequests() {
        val valid = UniversalCommandProtocol.Request(
            commandId = "cmd-1", idempotencyKey = "idem-1", target = "com.whatsapp",
            action = UniversalCommandProtocol.Action.SEND, payload = "Hello"
        )
        assertTrue(valid.isValid())
        assertFalse(valid.copy(commandId = "").isValid())
        assertFalse(valid.copy(protocolVersion = 99).isValid())
        assertFalse(valid.copy(payload = "x".repeat(4001)).isValid())
    }

    @Test fun sharedProtocolUsesStrictCrossPlatformCommandIdValidation() {
        val valid = UniversalCommandProtocol.Request(
            commandId = "cmd_123", idempotencyKey = "idem-123",
            target = "com.whatsapp", action = UniversalCommandProtocol.Action.SEND
        )
        assertTrue(valid.isValid())
        assertFalse(valid.copy(commandId = "bad id").isValid())
        assertFalse(valid.copy(idempotencyKey = "../replay").isValid())
        assertFalse(valid.copy(commandId = "x".repeat(129)).isValid())
    }

    @Test fun verifiedEvidenceMustHaveBoundedFreshMetadata() {
        val response = UniversalCommandProtocol.Response(
            commandId = "cmd-1", outcome = UniversalCommandProtocol.Outcome.VERIFIED,
            reason = "verified", evidence = listOf(UniversalCommandProtocol.Evidence(
                source = "fresh_accessibility_snapshot", observedAtEpochMs = 1000L,
                packageOrOrigin = "com.whatsapp", postcondition = "outgoing message visible",
                matched = true
            ))
        )
        assertTrue(response.mayReportSuccess(nowEpochMs = 1000L))
        assertFalse(response.copy(evidence = listOf(
            response.evidence.single().copy(observedAtEpochMs = 0)
        )).mayReportSuccess(nowEpochMs = 1000L))
        assertFalse(response.mayReportSuccess(nowEpochMs = 121001L))
        assertFalse(response.mayReportSuccess(nowEpochMs = 999L))
        assertFalse(response.copy(evidence = listOf(
            response.evidence.single().copy(source = "s".repeat(81))
        )).mayReportSuccess())
        assertFalse(response.copy(reason = "r".repeat(257)).mayReportSuccess())
        assertFalse(response.copy(reason = " ").mayReportSuccess(nowEpochMs = 1000L))
    }

    @Test fun acceptedOrUncertainExternalActionsNeverBecomeVerifiedWithoutEvidence() {
        val accepted = UniversalCommandProtocol.Response(
            commandId = "cmd-1", outcome = UniversalCommandProtocol.Outcome.ACCEPTED, reason = "queued"
        )
        val unverified = accepted.copy(outcome = UniversalCommandProtocol.Outcome.EXECUTED_UNVERIFIED)
        assertFalse(accepted.mayReportSuccess())
        assertFalse(unverified.mayReportSuccess())
        val verified = accepted.copy(
            outcome = UniversalCommandProtocol.Outcome.VERIFIED,
            evidence = listOf(UniversalCommandProtocol.Evidence(
                source = "fresh_accessibility_snapshot", observedAtEpochMs = 1000L,
                packageOrOrigin = "com.whatsapp", postcondition = "outgoing message visible", matched = true
            ))
        )
        assertTrue(verified.mayReportSuccess(nowEpochMs = 1000L))
        assertFalse(verified.copy(evidence = emptyList()).mayReportSuccess(nowEpochMs = 1000L))
        assertFalse(verified.copy(evidence = listOf(verified.evidence.single().copy(matched = false))).mayReportSuccess(nowEpochMs = 1000L))
    }

    @Test fun idempotencyBlocksRetriesAfterUncertainExternalSideEffects() {
        assertEquals(UniversalCommandProtocol.ReplayDecision.FIRST_ATTEMPT,
            UniversalCommandProtocol.replayDecision(null))
        assertEquals(UniversalCommandProtocol.ReplayDecision.RETURN_PRIOR_RESULT,
            UniversalCommandProtocol.replayDecision(UniversalCommandProtocol.Outcome.VERIFIED))
        assertEquals(UniversalCommandProtocol.ReplayDecision.BLOCK_UNCERTAIN_RETRY,
            UniversalCommandProtocol.replayDecision(UniversalCommandProtocol.Outcome.EXECUTED_UNVERIFIED))
        assertEquals(UniversalCommandProtocol.ReplayDecision.BLOCK_UNCERTAIN_RETRY,
            UniversalCommandProtocol.replayDecision(UniversalCommandProtocol.Outcome.UNKNOWN))
    }
}
