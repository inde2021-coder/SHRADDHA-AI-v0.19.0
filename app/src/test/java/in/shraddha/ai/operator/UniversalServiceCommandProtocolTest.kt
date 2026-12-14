package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class UniversalServiceCommandProtocolTest {
    @Test fun routesExactForegroundPackagesToTheirOwnServices() {
        assertEquals(UniversalService.WHATSAPP, UniversalServiceRoutes.forPackage("com.whatsapp")?.service)
        assertEquals(UniversalService.WHATSAPP, UniversalServiceRoutes.forPackage("com.whatsapp.w4b")?.service)
        assertEquals(UniversalService.INSTAGRAM, UniversalServiceRoutes.forPackage("com.instagram.android")?.service)
        assertEquals(UniversalService.FACEBOOK, UniversalServiceRoutes.forPackage("com.facebook.katana")?.service)
        assertEquals(UniversalService.EMAIL, UniversalServiceRoutes.forPackage("com.google.android.gm")?.service)
        assertEquals(UniversalService.EMAIL, UniversalServiceRoutes.forPackage("com.microsoft.office.outlook")?.service)
        assertEquals(UniversalService.EMAIL, UniversalServiceRoutes.forPackage("com.samsung.android.email.provider")?.service)
        assertEquals(UniversalService.EMAIL, UniversalServiceRoutes.forPackage("com.android.email")?.service)
        assertEquals(UniversalService.BROWSER, UniversalServiceRoutes.forPackage("com.android.chrome")?.service)
        assertNull(UniversalServiceRoutes.forPackage("com.fake.whatsapp"))
    }

    @Test fun exactNamedFileSelectionRoutesThroughSupportedForegroundServices() {
        val file = OperatorStep(
            OperatorActionType.SELECT_FILE,
            target = "invoice.pdf",
            expectedVisibleText = "invoice.pdf"
        )
        assertEquals(UniversalService.WHATSAPP,
            UniversalServiceRoutes.forActionTarget("com.whatsapp", file)?.service)
        assertEquals(UniversalService.EMAIL,
            UniversalServiceRoutes.forActionTarget("com.google.android.gm", file)?.service)
        assertEquals(UniversalService.EMAIL,
            UniversalServiceRoutes.forActionTarget("com.microsoft.office.outlook", file)?.service)
        assertEquals(UniversalService.INSTAGRAM,
            UniversalServiceRoutes.forActionTarget("com.instagram.android", file)?.service)
        assertEquals(UniversalService.FACEBOOK,
            UniversalServiceRoutes.forActionTarget("com.facebook.katana", file)?.service)
        assertEquals(UniversalService.BROWSER,
            UniversalServiceRoutes.forActionTarget("com.android.chrome", file)?.service)
        assertNull(UniversalServiceRoutes.forActionTarget("com.fake.whatsapp", file))
    }

    @Test fun allSocialMutationsRouteOnlyToFacebookAndInstagram() {
        for (label in listOf("Like", "Follow", "Comment", "Share")) {
            val social = OperatorStep(OperatorActionType.CLICK_TEXT, target = label)
            assertNull(UniversalServiceRoutes.forActionTarget("com.whatsapp", social))
            assertNull(UniversalServiceRoutes.forActionTarget("com.google.android.gm", social))
            assertNull(UniversalServiceRoutes.forActionTarget("com.android.chrome", social))
            assertNull(UniversalServiceRoutes.forActionTarget("com.facebook.orca", social))
            assertEquals(UniversalService.FACEBOOK,
                UniversalServiceRoutes.forActionTarget("com.facebook.katana", social)?.service)
            assertEquals(UniversalService.INSTAGRAM,
                UniversalServiceRoutes.forActionTarget("com.instagram.android", social)?.service)
        }
    }

    @Test fun facebookSocialAdapterRechecksExactForegroundPackage() {
        var current = "com.facebook.katana"
        var calls = 0
        val adapter = UniversalServiceAdapterFactory.facebook({ current }) { step, confirmed ->
            calls++
            confirmed && step.target == "Follow"
        }
        val step = OperatorStep(OperatorActionType.CLICK_TEXT, target = "Follow")
        assertTrue(adapter.execute(step, true))
        current = "com.facebook.orca"
        assertFalse(adapter.execute(step, true))
        assertEquals(1, calls)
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
        assertEquals(UniversalService.EMAIL,
            UniversalServiceRoutes.forActionTarget("com.samsung.android.email.provider", send)?.service)
        assertEquals(UniversalService.EMAIL,
            UniversalServiceRoutes.forActionTarget("com.android.email", send)?.service)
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

    @Test fun adapterSetRoutesThroughExactForegroundProviderAndRejectsMismatchedSend() {
        var foreground = "com.whatsapp"
        var verifiedCalls = 0
        var genericCalls = 0
        val adapters = UniversalServiceAdapterSet(
            foregroundPackage = { foreground },
            executeVerified = { _, _ -> verifiedCalls++; true },
            executeGenericAndroid = { _, _ -> genericCalls++; true },
        )
        assertTrue(adapters.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send"), true))
        assertEquals(1, verifiedCalls)
        assertEquals(0, genericCalls)

        foreground = "com.android.chrome"
        assertFalse(adapters.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send"), true))
        assertEquals(1, verifiedCalls)
        assertEquals(0, genericCalls)
    }

    @Test fun unknownAppsMayUseGenericAndroidForNavigationButNeverExternalMutations() {
        var genericCalls = 0
        val adapters = UniversalServiceAdapterSet(
            foregroundPackage = { "com.example.unknown" },
            executeVerified = { _, _ -> fail("Unknown app must not use a provider adapter"); false },
            executeGenericAndroid = { _, _ -> genericCalls++; true },
        )
        assertTrue(adapters.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Open settings"), false))
        assertEquals(1, genericCalls)
        assertFalse(adapters.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send"), true))
        assertEquals(1, genericCalls)
    }

    @Test fun naturalLanguageMutationTargetsCannotBypassProviderRouting() {
        var foreground = "com.whatsapp"
        val adapters = UniversalServiceAdapterSet(
            foregroundPackage = { foreground },
            executeVerified = { _, _ -> true },
            executeGenericAndroid = { _, _ -> true },
        )
        assertFalse(adapters.execute(
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Like this post"), true
        ))
        foreground = "com.instagram.android"
        assertTrue(adapters.execute(
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Like this post"), true
        ))
        foreground = "com.android.chrome"
        assertFalse(adapters.execute(
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send this message"), true
        ))
    }

    @Test fun unknownAppsCannotFallThroughForNaturalLanguageSocialMutations() {
        var genericCalls = 0
        val adapters = UniversalServiceAdapterSet(
            foregroundPackage = { "com.example.unknown" },
            executeVerified = { _, _ -> fail("Unknown app must not use provider adapter"); false },
            executeGenericAndroid = { _, _ -> genericCalls++; true },
        )
        assertFalse(adapters.execute(
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Please share this post"), true
        ))
        assertFalse(adapters.execute(
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "इस पोस्ट को लाइक करें"), true
        ))
        assertEquals(0, genericCalls)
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
                source = "fresh_accessibility_snapshot", observedAtEpochMs = 100,
                packageOrOrigin = "com.whatsapp", postcondition = "outgoing message visible",
                matched = true
            ))
        )
        assertTrue(response.mayReportSuccess())
        assertFalse(response.copy(evidence = listOf(
            response.evidence.single().copy(observedAtEpochMs = 0)
        )).mayReportSuccess())
        assertFalse(response.copy(evidence = listOf(
            response.evidence.single().copy(source = "s".repeat(81))
        )).mayReportSuccess())
        assertFalse(response.copy(reason = "r".repeat(257)).mayReportSuccess())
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
                source = "fresh_accessibility_snapshot", observedAtEpochMs = 100,
                packageOrOrigin = "com.whatsapp", postcondition = "outgoing message visible", matched = true
            ))
        )
        assertTrue(verified.mayReportSuccess())
        assertFalse(verified.copy(evidence = emptyList()).mayReportSuccess())
        assertFalse(verified.copy(evidence = listOf(verified.evidence.single().copy(matched = false))).mayReportSuccess())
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
    @Test fun androidWireRequestRoundTripsWithSharedCamelCaseContract() {
        val request = UniversalCommandProtocol.Request(
            commandId = "shared_cmd_1", idempotencyKey = "shared_idem_1",
            target = "windows.desktop", action = UniversalCommandProtocol.Action.CLICK,
            payload = "{\"kind\":\"click_text\"}", requiresUserConfirmation = true
        )
        val wire = request.toWire()
        assertEquals(1, wire["protocolVersion"])
        assertEquals("shared_cmd_1", wire["commandId"])
        assertEquals("CLICK", wire["action"])
        assertEquals(request, UniversalCommandProtocol.Request.fromWire(wire))
    }

    @Test fun androidWireContractAcceptsDesktopActionSemanticsWithoutAliasing() {
        val actionNames = listOf("HOME", "SWIPE", "KEY_PRESS", "READ", "CREATE", "DESKTOP_ACTION")
        for (name in actionNames) {
            val wire = mapOf(
                "protocolVersion" to 1,
                "commandId" to "shared_cmd_3",
                "idempotencyKey" to "shared_cmd_3",
                "target" to "windows.desktop",
                "action" to name,
                "payload" to "{}",
                "requiresUserConfirmation" to true
            )
            val decoded = UniversalCommandProtocol.Request.fromWire(wire)
            assertNotNull("Action $name must be recognized by Android", decoded)
            assertEquals(name, decoded?.action?.name)
        }
    }

    @Test fun legacyDesktopActionsKeepTheirExactSharedProtocolSemantics() {
        val expected = mapOf(
            "open_app" to "OPEN", "click_text" to "CLICK", "tap" to "CLICK",
            "type" to "TYPE", "scroll" to "SCROLL", "back" to "BACK",
            "home" to "HOME", "swipe" to "SWIPE", "key_press" to "KEY_PRESS",
            "browser_read" to "READ", "browser_extract" to "READ",
            "workspace_create" to "CREATE", "file_manage" to "DESKTOP_ACTION",
            "folder_open" to "OPEN", "open_folder" to "OPEN"
        )
        expected.forEach { (legacy, protocol) ->
            assertEquals(legacy, protocol,
                UniversalCommandActionMapping.fromLegacyKind(legacy)?.name)
        }
        assertNull(UniversalCommandActionMapping.fromLegacyKind("unknown_action"))
        assertTrue(UniversalCommandActionMapping.matchesLegacyKind(
            "swipe", UniversalCommandProtocol.Action.SWIPE
        ))
        assertFalse(UniversalCommandActionMapping.matchesLegacyKind(
            "swipe", UniversalCommandProtocol.Action.CLICK
        ))
    }

    @Test fun androidWireResponseRejectsNonArrayEvidence() {
        val malformed = mapOf(
            "protocolVersion" to 1,
            "commandId" to "shared_cmd_4",
            "outcome" to "EXECUTED_UNVERIFIED",
            "reason" to "dispatch accepted",
            "evidence" to mapOf("source" to "windows_accessibility")
        )
        assertNull(UniversalCommandProtocol.Response.fromWire(malformed))
    }

    @Test fun androidWireResponseRoundTripsEvidenceAndRejectsUnknownFields() {
        val response = UniversalCommandProtocol.Response(
            commandId = "shared_cmd_2", outcome = UniversalCommandProtocol.Outcome.VERIFIED,
            reason = "postcondition_matched", evidence = listOf(
                UniversalCommandProtocol.Evidence(
                    "windows_ui_snapshot", 1764650000000L, "windows.desktop",
                    "target state changed", true
                )
            )
        )
        val wire = response.toWire()
        assertEquals("VERIFIED", wire["outcome"])
        val decoded = UniversalCommandProtocol.Response.fromWire(wire)
        assertEquals(response, decoded)
        assertTrue(decoded!!.mayReportSuccess())
        assertNull(UniversalCommandProtocol.Response.fromWire(wire + ("unexpected" to true)))
        val evidence = (wire["evidence"] as List<Map<String, Any?>>).single()
        assertNull(UniversalCommandProtocol.Response.fromWire(
            wire + ("evidence" to listOf(evidence + ("trusted" to true)))
        ))
    }

    @Test fun androidWireDecoderRejectsMalformedRequestAndUnverifiedResponseCannotClaimSuccess() {
        val request = UniversalCommandProtocol.Request(
            commandId = "shared_cmd_3", idempotencyKey = "shared_idem_3",
            target = "windows.desktop", action = UniversalCommandProtocol.Action.CLICK
        )
        assertNull(UniversalCommandProtocol.Request.fromWire(request.toWire() + ("extra" to "field")))
        assertNull(UniversalCommandProtocol.Request.fromWire(
            request.toWire() + ("requiresUserConfirmation" to "yes")
        ))
        assertNull(UniversalCommandProtocol.Request.fromWire(
            request.toWire() + ("payload" to 123)
        ))
        val accepted = UniversalCommandProtocol.Response(
            commandId = "shared_cmd_3", outcome = UniversalCommandProtocol.Outcome.ACCEPTED,
            reason = "transport_ack"
        )
        assertFalse(UniversalCommandProtocol.Response.fromWire(accepted.toWire())!!.mayReportSuccess())
    }

    @Test fun androidAcceptsTheSameWireSchemaForTheAccessibilityEndpoint() {
        val request = UniversalCommandProtocol.Request(
            commandId = "pc_to_android_1", idempotencyKey = "pc_to_android_1",
            target = "android.accessibility", action = UniversalCommandProtocol.Action.CLICK,
            payload = "{\"kind\":\"tap\",\"x\":0.5,\"y\":0.5}",
            requiresUserConfirmation = true
        )
        val decoded = UniversalCommandProtocol.Request.fromWire(request.toWire())
        assertEquals("android.accessibility", decoded?.target)
        assertEquals(request, decoded)
    }

}
