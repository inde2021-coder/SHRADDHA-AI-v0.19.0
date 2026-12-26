package `in`.shraddha.ai.operator

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test

class UniversalVisibleTaskPlannerTest {
    private val snapshot = ScreenSnapshot(
        packageName = "com.android.chrome",
        activityName = "ChromeActivity",
        capturedAt = 1L,
        elements = listOf(
            ScreenElement("search", "Search or type URL", "", "EditText", Rect(0,0,100,40), false, true, false, false, hintText = "Search or type URL"),
            ScreenElement("go", "Search", "", "Button", Rect(0,50,100,90), true, false, false, false)
        )
    )
    @Test fun acceptsOnlyVisibleUniqueTargetsAndLiteralUserValues() {
        val json = """{"steps":[{"action":"TYPE_TEXT","target":"Search or type URL","value":"weather in Bhopal"},{"action":"CLICK_TEXT","target":"Search","expectedVisibleText":"Search results"}]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(json, "type weather in Bhopal and press Search", snapshot)
        assertNull(result.error)
        assertEquals(2, result.steps.size)
    }
    @Test fun rejectsInventedValuesAndUnknownTargets() {
        val invented = """{"steps":[{"action":"TYPE_TEXT","target":"Search or type URL","value":"my bank password"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(invented, "open Chrome", snapshot).error)
        val missing = """{"steps":[{"action":"CLICK_TEXT","target":"Pay now"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(missing, "press Pay now", snapshot).error)
    }
    @Test fun rejectsAmbiguousAndPasswordFields() {
        val ambiguous = snapshot.copy(elements = snapshot.elements + snapshot.elements.first().copy(id = "search2"))
        val json = """{"steps":[{"action":"TYPE_TEXT","target":"Search or type URL","value":"hello"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(json, "type hello", ambiguous).error)
        val password = snapshot.copy(elements = snapshot.elements.map { if (it.id == "search") it.copy(password = true) else it })
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(json, "type hello", password).error)
    }
    @Test fun blocksHighImpactButtonsEvenWhenTheyAreVisible() {
        val withDelete = snapshot.copy(elements = snapshot.elements + ScreenElement(
            "delete", "Delete", "", "Button", Rect(0,100,100,140), true, false, false, false
        ))
        val json = """{"steps":[{"action":"CLICK_TEXT","target":"Delete"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(json, "delete this item", withDelete).error)
    }
    @Test fun acceptsExplicitLongPressOnOneVisibleLongClickableTarget() {
        val screen = snapshot.copy(elements = snapshot.elements + ScreenElement(
            "more", "More options", "", "Button", Rect(0,100,100,140),
            true, false, false, false, longClickable = true
        ))
        val plan = """{"steps":[{"action":"LONG_CLICK","target":"More options","expectedVisibleText":"Context menu"}]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "long press on More options", screen
        )
        assertNull(result.error)
        assertEquals(OperatorActionType.LONG_CLICK, result.steps.single().action)
    }

    @Test fun acceptsAllFourExplicitSwipeDirections() {
        val examples = listOf(
            Triple("SWIPE_UP", "swipe up", "Top section"),
            Triple("SWIPE_DOWN", "swipe down", "Bottom section"),
            Triple("SWIPE_LEFT", "swipe left", "Next page"),
            Triple("SWIPE_RIGHT", "swipe right", "Previous page")
        )
        examples.forEach { (action, command, expected) ->
            val plan = """{"steps":[{"action":"$action","expectedVisibleText":"$expected"}]}"""
            val result = UniversalVisibleTaskPlanner.parseAndValidate(plan, command, snapshot)
            assertNull("$action: ${result.error}", result.error)
            assertEquals(1, result.steps.size)
        }
    }

    @Test fun rejectsOversizedPlansAndUnsupportedActions() {
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate("x".repeat(20001), "do this", snapshot).error)
        val bad = """{"steps":[{"action":"DELETE","target":"file"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(bad, "delete file", snapshot).error)
    }
    @Test fun windowsPlansUseOnlyVerifiedAppLaunchClickAndExactFieldEntry() {
        val windowsScreen = ScreenSnapshot(
            packageName = "windows.desktop",
            activityName = "WindowsCompanion",
            capturedAt = 2L,
            // The phone has no desktop accessibility tree; exact target resolution
            // is intentionally deferred to the paired Windows UIA verifier.
            elements = emptyList()
        )
        val open = """{"steps":[{"action":"OPEN_APP","target":"Notepad"}]}"""
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            open, "Open Notepad on my Windows PC", windowsScreen
        )
        assertNull(accepted.error)
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, accepted.steps.single().preferredPlatform)

        val click = """{"steps":[{"action":"CLICK_TEXT","target":"Save","expectedVisibleText":"Saved"}]}"""
        val clicked = UniversalVisibleTaskPlanner.parseAndValidate(
            click, "Click Save on my Windows PC", windowsScreen
        )
        assertNull(clicked.error)
        assertEquals(OperatorActionType.CLICK_TEXT, clicked.steps.single().action)
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, clicked.steps.single().preferredPlatform)

        val type = """{"steps":[{"action":"TYPE_TEXT","target":"Search","value":"weather"}]}"""
        val typed = UniversalVisibleTaskPlanner.parseAndValidate(
            type, "Type weather in Search on my Windows PC", windowsScreen
        )
        assertNull(typed.error)
        assertEquals(OperatorActionType.TYPE_TEXT, typed.steps.single().action)
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, typed.steps.single().preferredPlatform)
    }

    @Test fun windowsBackNavigationRequiresAnExplicitCommandAndFreshPcPostcondition() {
        val windowsScreen = ScreenSnapshot(
            packageName = "windows.desktop",
            activityName = "WindowsCompanion",
            capturedAt = 2L,
            elements = emptyList()
        )
        val plan = """{"steps":[{"action":"BACK","expectedVisibleText":"Previous page"}]}"""
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Go back on my Windows PC", windowsScreen
        )
        assertNull(accepted.error)
        assertEquals(OperatorActionType.BACK, accepted.steps.single().action)
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, accepted.steps.single().preferredPlatform)
        assertTrue(accepted.steps.single().requiresRuntimeTargetResolution)

        val missingProof = """{"steps":[{"action":"BACK"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            missingProof, "Go back on my Windows PC", windowsScreen
        ).error)
    }


    @Test fun windowsHomeRequiresAnExplicitCommandAndDesktopPostcondition() {
        val windowsScreen = ScreenSnapshot(
            packageName = "windows.desktop",
            activityName = "WindowsCompanion",
            capturedAt = 2L,
            elements = emptyList()
        )
        val plan = """{"steps":[{"action":"HOME","expectedVisibleText":"Recycle Bin"}]}"""
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Show desktop on my Windows PC", windowsScreen
        )
        assertNull(accepted.error)
        assertEquals(OperatorActionType.HOME, accepted.steps.single().action)
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, accepted.steps.single().preferredPlatform)

        val missingProof = """{"steps":[{"action":"HOME"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            missingProof, "Show desktop on my Windows PC", windowsScreen
        ).error)
    }

    @Test fun windowsLikeIsRejectedWithoutExactPcPostContextVerification() {
        val windowsScreen = ScreenSnapshot(
            packageName = "windows.desktop",
            activityName = "WindowsCompanion",
            capturedAt = 2L,
            elements = emptyList()
        )
        val plan = """{"steps":[{"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Liked","requiredContextText":"first Reel by Rahul"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Like the first Reel by Rahul on my Windows PC", windowsScreen
        ).error)
    }

    @Test fun windowsSwipeIsRejectedUntilARealUiAutomationVerifierExists() {
        val windowsScreen = ScreenSnapshot(
            packageName = "windows.desktop",
            activityName = "WindowsCompanion",
            capturedAt = 2L,
            elements = emptyList()
        )
        val plan = """{"steps":[{"action":"SWIPE_LEFT","expectedVisibleText":"Next page"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Swipe left on my Windows PC", windowsScreen
        ).error)
    }

    @Test fun windowsPlannerRejectsTerminalAndRunDialogCommandTyping() {
        val windowsScreen = ScreenSnapshot(
            packageName = "windows.desktop",
            activityName = "WindowsCompanion",
            capturedAt = 2L,
            elements = emptyList()
        )
        listOf("Terminal", "PowerShell", "Command Prompt", "cmd", "Open", "Run").forEach { target ->
            val plan = """{"steps":[{"action":"TYPE_TEXT","target":"$target","value":"Get-Process"}]}"""
            assertNotNull("$target must not accept command text",
                UniversalVisibleTaskPlanner.parseAndValidate(
                    plan, "Type Get-Process in $target on my Windows PC", windowsScreen
                ).error)
        }
    }

    @Test fun windowsTextEntryRespectsTheCompanionPayloadLimit() {
        val windowsScreen = ScreenSnapshot(
            packageName = "windows.desktop",
            activityName = "WindowsCompanion",
            capturedAt = 2L,
            elements = emptyList()
        )
        val tooLong = "x".repeat(501)
        val plan = """{"steps":[{"action":"TYPE_TEXT","target":"Search","value":"$tooLong"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Type $tooLong in Search on my Windows PC", windowsScreen
        ).error)
    }

    @Test fun windowsPostconditionsAreCheckedOnPcNotTheUnrelatedPhoneSnapshot() {
        // The Android phone screen is not the Windows desktop's before-state.
        // A coincidentally visible "Saved" label on the phone must not block a
        // PC click whose independent before/after proof is collected by Windows UIA.
        val phoneWithSameLabel = snapshot.copy(elements = snapshot.elements + ScreenElement(
            "phone-saved", "Saved", "", "TextView", Rect(0,100,100,140),
            false, false, false, false
        ))
        val plan = """{"steps":[{"action":"CLICK_TEXT","target":"Save","expectedVisibleText":"Saved"}]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Click Save on my Windows PC", phoneWithSameLabel
        )
        assertNull(result.error)
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, result.steps.single().preferredPlatform)
    }

    @Test fun windowsScrollUsesPcUiAutomationNotThePhoneAccessibilityTree() {
        val phoneScreen = snapshot.copy(
            elements = snapshot.elements.map { it.copy(scrollable = false) }
        )
        val plan = """{"steps":[{"action":"SCROLL_FORWARD","expectedVisibleText":"Next results"}]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Scroll down on my Windows PC", phoneScreen
        )
        assertNull(result.error)
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, result.steps.single().preferredPlatform)
        assertTrue(result.steps.single().requiresRuntimeTargetResolution)
    }

    @Test fun explicitPcLanguageSelectsWindowsWhileOtherCommandsStayOnAndroid() {
        assertEquals(
            UniversalCommandPlatform.WINDOWS_COMPANION,
            UniversalVisibleTaskPlanner.preferredPlatformForCommand("Open Notepad on my Windows PC")
        )
        assertEquals(
            UniversalCommandPlatform.WINDOWS_COMPANION,
            UniversalVisibleTaskPlanner.preferredPlatformForCommand("कंप्यूटर पर Chrome खोलो")
        )
        assertEquals(
            UniversalCommandPlatform.ANDROID_ACCESSIBILITY,
            UniversalVisibleTaskPlanner.preferredPlatformForCommand("WhatsApp पर संदेश भेजो")
        )
    }

    @Test fun acceptsThirtyTwoSequentialUniversalOperatorStepsAndRejectsThirtyThree() {
        val scrollableSnapshot = snapshot.copy(elements = snapshot.elements + ScreenElement(
            "feed", "Feed", "", "RecyclerView", Rect(0,100,300,500),
            false, false, true, false
        ))
        fun plan(count: Int): String {
            val steps = (1..count).joinToString(",") { index ->
                """{"action":"SCROLL_FORWARD","expectedVisibleText":"page-marker-$index"}"""
            }
            return """{"steps":[$steps]}"""
        }
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            plan(32), "scroll down", scrollableSnapshot
        )
        assertNull(accepted.error)
        assertEquals(32, accepted.steps.size)
        val rejected = UniversalVisibleTaskPlanner.parseAndValidate(
            plan(33), "scroll down", scrollableSnapshot
        )
        assertNotNull(rejected.error)
    }

    @Test fun permitsExplicitSingleRecipientSendOnlyWithExactTypedMessage() {
        // The composer and Send control appear only after the recipient is selected.
        val messagingScreen = snapshot.copy(packageName = "com.whatsapp", elements = snapshot.elements + ScreenElement(
            "rahul", "Rahul", "", "TextView", Rect(0,100,100,140), true, false, false, false
        ))
        val json = """{"steps":[
            {"action":"CLICK_TEXT","target":"Rahul","expectedVisibleText":"Message"},
            {"action":"TYPE_TEXT","target":"Message","value":"I will reach in 10 minutes"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"I will reach in 10 minutes"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            json, "WhatsApp पर Rahul को I will reach in 10 minutes भेजो", messagingScreen
        )
        assertNull(result.error)
        assertTrue(result.steps.last().explicitlyAuthorizedByUser)
        assertEquals("Rahul", result.steps.last().requiredContextText)
    }

    @Test fun doesNotMatchAContactNameInsideALongerDifferentName() {
        val messagingScreen = snapshot.copy(packageName = "com.whatsapp", elements = snapshot.elements + ScreenElement(
            "rahul", "Rahul", "", "TextView", Rect(0,100,100,140), true, false, false, false
        ))
        val plan = """{"steps":[
            {"action":"CLICK_TEXT","target":"Rahul","expectedVisibleText":"Message"},
            {"action":"TYPE_TEXT","target":"Message","value":"Hello"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"Hello"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "WhatsApp पर Rahulendra को Hello भेजो", messagingScreen
        )
        assertNotNull(result.error)
    }

    @Test fun rejectsMultipleRecipientsInTheCommandEvenWhenThePlanSelectsOnlyOne() {
        val messagingScreen = snapshot.copy(packageName = "com.whatsapp", elements = snapshot.elements + ScreenElement(
            "rahul", "Rahul", "", "TextView", Rect(0,100,100,140), true, false, false, false
        ))
        val plan = """{"steps":[
            {"action":"CLICK_TEXT","target":"Rahul","expectedVisibleText":"Message"},
            {"action":"TYPE_TEXT","target":"Message","value":"I will reach in 10 minutes"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"I will reach in 10 minutes"}
        ]}"""
        listOf(
            "WhatsApp पर Rahul और Sita को I will reach in 10 minutes भेजो",
            "WhatsApp पर Rahul and Sita को I will reach in 10 minutes भेजो",
            "WhatsApp पर Rahul / Sita को I will reach in 10 minutes भेजो",
            "WhatsApp पर Sita को Rahul and Sita के group में I will reach in 10 minutes भेजो"
        ).forEach { command ->
            assertNotNull(command, UniversalVisibleTaskPlanner.parseAndValidate(plan, command, messagingScreen).error)
        }
    }

    @Test fun messageBodyConjunctionDoesNotLookLikeMultipleRecipients() {
        val messagingScreen = snapshot.copy(packageName = "com.whatsapp", elements = snapshot.elements + ScreenElement(
            "rahul", "Rahul", "", "TextView", Rect(0,100,100,140), true, false, false, false
        ))
        val plan = """{"steps":[
            {"action":"CLICK_TEXT","target":"Rahul","expectedVisibleText":"Message"},
            {"action":"TYPE_TEXT","target":"Message","value":"Hello and welcome"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"Hello and welcome"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "WhatsApp पर Rahul को Hello and welcome भेजो and then open Instagram", messagingScreen
        )
        assertNull(result.error)
        assertTrue(result.steps.last().explicitlyAuthorizedByUser)
    }

    @Test fun emailSendRequiresTheExactNamedRecipientAndBody() {
        val emailScreen = snapshot.copy(elements = snapshot.elements + ScreenElement(
            "recipient", "alex@example.com", "", "TextView", Rect(0,100,100,140), true, false, false, false
        ))
        val plan = """{"steps":[
            {"action":"CLICK_TEXT","target":"alex@example.com","expectedVisibleText":"New message"},
            {"action":"TYPE_TEXT","target":"Message body","value":"The report is ready"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"The report is ready"}
        ]}"""
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Send email to alex@example.com: The report is ready", emailScreen
        )
        assertNull(accepted.error)
        assertTrue(accepted.steps.last().explicitlyAuthorizedByUser)
        assertEquals("alex@example.com", accepted.steps.last().requiredContextText)

        val missingBody = UniversalVisibleTaskPlanner.parseAndValidate(
            plan.replace("The report is ready", "The report is ready"),
            "Send email to alex@example.com", emailScreen
        )
        assertNotNull(missingBody.error)
    }

    @Test fun InstagramFollowNeedsExplicitIntentAndFollowingPostcondition() {
        val socialScreen = snapshot.copy(packageName = "com.instagram.android", elements = snapshot.elements + ScreenElement(
            "follow", "Follow", "", "Button", Rect(0,100,100,140), true, false, false, false
        ))
        val plan = """{"steps":[{"action":"CLICK_TEXT","target":"Follow","expectedVisibleText":"Following"}]}"""
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Instagram पर this account को follow करो", socialScreen
        )
        assertNull(accepted.error)
        assertFalse(accepted.steps.single().explicitlyAuthorizedByUser)
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                plan, "Instagram पर this account देखो", socialScreen
            ).error
        )
    }

    @Test fun alternateSendLabelsStillRequireRecipientContext() {
        val screen = snapshot.copy(packageName = "com.whatsapp", elements = snapshot.elements + ScreenElement(
            "rahul", "Rahul", "", "TextView", Rect(0,100,100,140), true, false, false, false
        ))
        val plan = """{"steps":[
            {"action":"CLICK_TEXT","target":"Rahul","expectedVisibleText":"Message"},
            {"action":"TYPE_TEXT","target":"Message","value":"Hello Rahul"},
            {"action":"CLICK_TEXT","target":"Send message now","expectedVisibleText":"Hello Rahul"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(plan, "WhatsApp पर Rahul को Hello Rahul भेजो", screen)
        assertNull(result.error)
        assertEquals("Rahul", result.steps.last().requiredContextText)
    }

    @Test fun recipientMustBeSelectedBeforeTheExactMessageIsTyped() {
        val plan = """{"steps":[
            {"action":"TYPE_TEXT","target":"Message","value":"Hello Rahul"},
            {"action":"CLICK_TEXT","target":"Rahul","expectedVisibleText":"Message"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"Hello Rahul"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "WhatsApp पर Rahul को Hello Rahul भेजो", snapshot.copy(packageName = "com.whatsapp")
        )
        assertNotNull(result.error)
    }
    @Test fun rejectsSendWithoutExplicitRecipientOrExactMessage() {
        val messagingScreen = snapshot.copy(packageName = "com.whatsapp", elements = snapshot.elements + listOf(
            ScreenElement("message", "", "Message", "EditText", Rect(0,150,100,190), false, true, false, false, hintText = "Message"),
            ScreenElement("send", "Send", "", "Button", Rect(0,200,100,240), true, false, false, false)
        ))
        val json = """{"steps":[
            {"action":"TYPE_TEXT","target":"Message","value":"Hello"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"Hello"}
        ]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(json, "send Hello", messagingScreen).error)
    }

    @Test fun namedWhatsAppAndGmailActionsRequireTheirOwnForegroundApps() {
        val sendPlan = """{"steps":[
            {"action":"CLICK_TEXT","target":"Alex","expectedVisibleText":"Message"},
            {"action":"TYPE_TEXT","target":"Message","value":"Hello Alex"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"Hello Alex"}
        ]}"""
        val wrongApp = snapshot.copy(
            packageName = "com.instagram.android",
            elements = snapshot.elements + ScreenElement(
                "alex", "Alex", "", "TextView", Rect(0,100,100,140), true, false, false, false
            )
        )
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                sendPlan, "WhatsApp पर Alex को Hello Alex भेजो", wrongApp
            ).error
        )
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                sendPlan, "Gmail से Alex को Hello Alex भेजो", wrongApp
            ).error
        )
        val openWhatsAppFirst = """{"steps":[
            {"action":"OPEN_APP","target":"WhatsApp"},
            {"action":"CLICK_TEXT","target":"Alex","expectedVisibleText":"Message"},
            {"action":"TYPE_TEXT","target":"Message","value":"Hello Alex"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"Hello Alex"}
        ]}"""
        assertNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                openWhatsAppFirst, "WhatsApp पर Alex को Hello Alex भेजो", wrongApp
            ).error
        )
    }

    @Test fun namedSocialActionsCannotRunInAnotherForegroundApp() {
        val instagramScreen = snapshot.copy(
            packageName = "com.facebook.katana",
            elements = snapshot.elements + listOf(
                ScreenElement("like", "Like", "", "Button", Rect(0,100,100,140), true, false, false, false),
                ScreenElement("post_context", "Reel by @alice", "", "TextView", Rect(0,150,240,190), false, false, false, false)
            )
        )
        val directLike = """{"steps":[{"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel by @alice"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                directLike, "Instagram पर इस post को like करो", instagramScreen
            ).error
        )
        val opensInstagramFirst = """{"steps":[
            {"action":"OPEN_APP","target":"Instagram"},
            {"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel by @alice"}
        ]}"""
        assertNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                opensInstagramFirst, "Instagram खोलो और इस post को like करो", instagramScreen
            ).error
        )
    }

    @Test fun allowsTargetsOnlyAfterAVisibleScreenTransitionAndRechecksAtExecution() {
        val json = """{"steps":[
            {"action":"OPEN_APP","target":"WhatsApp"},
            {"action":"CLICK_TEXT","target":"Chats","expectedVisibleText":"Search"},
            {"action":"TYPE_TEXT","target":"Search","value":"Rahul"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            json, "WhatsApp खोलो और Rahul को खोजो", snapshot
        )
        assertNull(result.error)
        assertTrue(result.steps[1].requiresRuntimeTargetResolution)
        assertTrue(result.steps[2].requiresRuntimeTargetResolution)
    }


    @Test fun acceptsExactUserNamedFileSelectionAndReverseScroll() {
        val json = """{"steps":[
            {"action":"SELECT_FILE","target":"invoice.pdf","expectedVisibleText":"invoice.pdf"},
            {"action":"SCROLL_BACKWARD","expectedVisibleText":"Older messages"}
        ]}"""
        val scrollableSnapshot = snapshot.copy(elements = snapshot.elements + ScreenElement(
            "feed", "Feed", "", "RecyclerView", Rect(0,100,300,500), false, false, true, false
        ))
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            json, "attach invoice.pdf and scroll back", scrollableSnapshot
        )
        assertNull(result.error)
        assertEquals(OperatorActionType.SELECT_FILE, result.steps[0].action)
        assertTrue(result.steps[1].action == OperatorActionType.SCROLL_BACKWARD)
    }


    @Test fun rejectsScrollWhenNoScrollableSurfaceWasObserved() {
        val json = """{"steps":[{"action":"SCROLL_BACKWARD"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(json, "scroll back", snapshot).error
        )
    }

    @Test fun rejectsInventedOrUnmentionedFileSelection() {
        val json = """{"steps":[{"action":"SELECT_FILE","target":"secret.pdf"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(json, "attach invoice.pdf", snapshot).error
        )
        val empty = """{"steps":[{"action":"SELECT_FILE","target":""}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(empty, "attach a file", snapshot).error
        )
    }


    @Test fun rejectsTrailingContentAfterAValidPlan() {
        val valid = """{"steps":[{"action":"CLICK_TEXT","target":"Search","expectedVisibleText":"Search results"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                valid + " unexpected", "press Search", snapshot
            ).error
        )
    }

    @Test fun acceptsWhitespaceAfterAValidPlan() {
        val valid = """{"steps":[{"action":"CLICK_TEXT","target":"Search","expectedVisibleText":"Search results"}]}"""
        assertNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                valid + "   \n\t", "press Search", snapshot
            ).error
        )
    }

    @Test fun explicitShareReachesApprovalGateButUnrequestedShareIsRejected() {
        val withShare = snapshot.copy(packageName = "com.instagram.android", elements = snapshot.elements + ScreenElement(
            "share", "Share", "", "Button", Rect(0,100,100,140), true, false, false, false
        ))
        val valid = """{"steps":[{"action":"CLICK_TEXT","target":"Share","expectedVisibleText":"Shared"}]}"""
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            valid, "share this post with Rahul", withShare
        )
        assertNull(accepted.error)
        assertFalse(accepted.steps.single().explicitlyAuthorizedByUser)

        val invalid = UniversalVisibleTaskPlanner.parseAndValidate(
            valid, "open this post", withShare
        )
        assertNotNull(invalid.error)
    }


    @Test fun likeRequiresExplicitIntentAndVerifiedLikedState() {
        val withLike = snapshot.copy(packageName = "com.instagram.android", elements = snapshot.elements + ScreenElement(
            "like", "Like", "", "Button", Rect(0,100,100,140), true, false, false, false
        ))
        val withContext = withLike.copy(elements = withLike.elements + ScreenElement(
            "reel_context", "Reel by Rahul: sunset", "", "TextView", Rect(0, 10, 300, 60),
            false, false, false, false
        ))
        val valid = """{"steps":[{"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel by Rahul: sunset"}]}"""
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(valid, "like the first reel", withContext)
        assertNull(accepted.error)
        assertTrue(accepted.steps.single().explicitlyAuthorizedByUser)
        assertEquals("Reel by Rahul: sunset", accepted.steps.single().requiredContextText)
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(valid, "open the first reel", withLike).error
        )
        val noPostcondition = """{"steps":[{"action":"CLICK_TEXT","target":"Like"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(noPostcondition, "like the first reel", withLike).error
        )
    }



    @Test fun explicitCommentCanSubmitOnlyTheTypedUserComment() {
        val socialScreen = snapshot.copy(packageName = "com.instagram.android", elements = snapshot.elements +
            ScreenElement("comment", "Comment", "", "Button", Rect(0,100,100,140), true, false, false, false) +
            ScreenElement("photo_context", "Photo by Rahul: sunset", "", "TextView",
                Rect(0, 10, 300, 60), false, false, false, false)
        )
        val plan = """{"steps":[
            {"action":"CLICK_TEXT","target":"Comment","expectedVisibleText":"Write a comment"},
            {"action":"TYPE_TEXT","target":"Comment field","value":"Great work"},
            {"action":"CLICK_TEXT","target":"Post","expectedVisibleText":"Comment posted","requiredContextText":"Photo by Rahul: sunset"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Instagram पर इस photo पर Great work comment करो", socialScreen
        )
        assertNull(result.error)
        assertEquals(3, result.steps.size)
        assertEquals("Comment posted", result.steps.last().expectedVisibleText)
        assertEquals("Photo by Rahul: sunset", result.steps.last().requiredContextText)
        val missingContextPlan = plan.replace(",\"requiredContextText\":\"Photo by Rahul: sunset\"", "")
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            missingContextPlan, "Instagram पर इस photo पर Great work comment करो", socialScreen
        ).error)
    }

    @Test fun mentioningAFeedPostDoesNotAuthorizePostingOrNegatedCommentSubmission() {
        val screen = snapshot.copy(packageName = "com.instagram.android", elements = snapshot.elements + ScreenElement(
            "post", "Post", "", "Button", Rect(0,100,100,140), true, false, false, false
        ))
        val plan = """{"steps":[{"action":"CLICK_TEXT","target":"Post","expectedVisibleText":"Published"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(plan, "Instagram पर इस post को देखो", screen).error
        )

        val commentPlan = """{"steps":[
            {"action":"CLICK_TEXT","target":"Comment","expectedVisibleText":"Write a comment"},
            {"action":"TYPE_TEXT","target":"Comment field","value":"Great work"},
            {"action":"CLICK_TEXT","target":"Post","expectedVisibleText":"Comment posted"}
        ]}"""
        val commentScreen = screen.copy(packageName = "com.instagram.android", elements = screen.elements + ScreenElement(
            "comment", "Comment", "", "Button", Rect(0,150,100,190), true, false, false, false
        ))
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                commentPlan,
                "Instagram पर Great work comment करो लेकिन post मत करना",
                commentScreen
            ).error
        )
    }

    @Test fun typingForcesNextTargetToBeResolvedFromTheUpdatedLiveScreen() {
        val json = """{"steps":[
            {"action":"TYPE_TEXT","target":"Search or type URL","value":"Rahul"},
            {"action":"CLICK_TEXT","target":"Rahul Sharma","expectedVisibleText":"Rahul Sharma"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            json, "type Rahul and select Rahul Sharma", snapshot
        )
        assertNull(result.error)
        assertTrue("Autocomplete result must be resolved after typing, not from the stale screen.",
            result.steps[1].requiresRuntimeTargetResolution)
    }


    @Test fun rejectsClicksWithoutAnExplicitPostcondition() {
        val plan = """{"steps":[{"action":"CLICK_TEXT","target":"Search"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(plan, "press Search", snapshot).error
        )
    }

    @Test fun rejectsNavigationActionsThatWereNotRequested() {
        val home = """{"steps":[{"action":"HOME"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(home, "search for Rahul", snapshot).error
        )
        val back = """{"steps":[{"action":"BACK","expectedVisibleText":"Previous page"}]}"""
        assertNull(
            UniversalVisibleTaskPlanner.parseAndValidate(back, "go back", snapshot).error
        )
        val missingPostcondition = """{"steps":[{"action":"BACK"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(missingPostcondition, "go back", snapshot).error
        )
    }

    @Test fun rejectsVisibleButUnrequestedTargetsOutsideCommandScope() {
        val withAds = snapshot.copy(elements = snapshot.elements + ScreenElement(
            "ads", "Ads", "", "Button", Rect(0,100,100,140), true, false, false, false
        ))
        val plan = """{"steps":[
            {"action":"TYPE_TEXT","target":"Search or type URL","value":"weather"},
            {"action":"CLICK_TEXT","target":"Ads"}
        ]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(plan, "type weather and search", withAds).error
        )
    }

    @Test fun rejectsExplicitlyNegatedAppLaunchAndNavigation() {
        val open = """{"steps":[{"action":"OPEN_APP","target":"WhatsApp"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(open, "don't open WhatsApp", snapshot).error
        )
        val back = """{"steps":[{"action":"BACK","expectedVisibleText":"Previous page"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(back, "don't go back", snapshot).error
        )
        val home = """{"steps":[{"action":"HOME","expectedVisibleText":"Home screen"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(home, "do not go home", snapshot).error
        )
        val scrollable = snapshot.copy(elements = snapshot.elements + ScreenElement(
            "feed", "Feed", "", "RecyclerView", Rect(0,100,300,500), false, false, true, false
        ))
        val scroll = """{"steps":[{"action":"SCROLL_FORWARD","expectedVisibleText":"Older posts"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(scroll, "don't scroll down", scrollable).error
        )
    }

    @Test fun likesExactlyTheRequestedReelsAndBindsAUniqueContextForEachOne() {
        val feed = snapshot.copy(
            packageName = "com.instagram.android",
            elements = snapshot.elements + listOf(
                ScreenElement("like", "Like", "", "Button", Rect(0, 100, 100, 140), true, false, false, false),
                ScreenElement("reel_one", "Reel one by Rahul", "", "TextView", Rect(0, 10, 300, 60), false, false, false, false),
                ScreenElement("feed", "Feed", "", "RecyclerView", Rect(0, 150, 300, 600), false, false, true, false)
            )
        )
        val plan = """{"steps":[
            {"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel one by Rahul"},
            {"action":"SCROLL_FORWARD","expectedVisibleText":"Reel two by Sita"},
            {"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel two by Sita"},
            {"action":"SCROLL_FORWARD","expectedVisibleText":"Reel three by Aman"},
            {"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel three by Aman"}
        ]}"""
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "Like the first 3 Reels on Instagram", feed
        )
        assertNull(accepted.error)
        val likes = accepted.steps.filter { it.action == OperatorActionType.CLICK_TEXT }
        assertEquals(3, likes.size)
        assertTrue(likes.all { it.explicitlyAuthorizedByUser && it.requiredContextText.isNotBlank() })
        assertEquals(
            listOf("Reel one by Rahul", "Reel two by Sita", "Reel three by Aman"),
            likes.map { it.requiredContextText }
        )
    }

    @Test fun rejectsLikeBatchWithWrongCountMissingContextOrNoFeedAdvance() {
        val feed = snapshot.copy(
            packageName = "com.instagram.android",
            elements = snapshot.elements + listOf(
                ScreenElement("like", "Like", "", "Button", Rect(0, 100, 100, 140), true, false, false, false),
                ScreenElement("reel_one", "Reel one by Rahul", "", "TextView", Rect(0, 10, 300, 60), false, false, false, false),
                ScreenElement("feed", "Feed", "", "RecyclerView", Rect(0, 150, 300, 600), false, false, true, false)
            )
        )
        val underCount = """{"steps":[
            {"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel one by Rahul"}
        ]}"""
        assertTrue(UniversalVisibleTaskPlanner.parseAndValidate(
            underCount, "Like the first 3 Reels on Instagram", feed
        ).error.orEmpty().contains("plan में 1 Like actions"))
        val missingContext = """{"steps":[{"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike"}]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            missingContext, "Like the first Reel on Instagram", feed
        ).error)
        val noAdvance = """{"steps":[
            {"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel one by Rahul"},
            {"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel two by Sita"}
        ]}"""
        assertTrue(UniversalVisibleTaskPlanner.parseAndValidate(
            noAdvance, "Like the first 2 Reels on Instagram", feed
        ).error.orEmpty().contains("feed को आगे बढ़ाना"))
    }

    @Test fun rejectsNegatedSendAndLikeEvenWhenThePlanOtherwiseLooksValid() {
        val messagingScreen = snapshot.copy(packageName = "com.whatsapp", elements = snapshot.elements + ScreenElement(
            "rahul", "Rahul", "", "TextView", Rect(0,100,100,140), true, false, false, false
        ))
        val send = """{"steps":[
            {"action":"CLICK_TEXT","target":"Rahul","expectedVisibleText":"Message"},
            {"action":"TYPE_TEXT","target":"Message","value":"I will reach in 10 minutes"},
            {"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"I will reach in 10 minutes"}
        ]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                send, "WhatsApp पर Rahul को I will reach in 10 minutes भेजो, लेकिन मत भेजना", messagingScreen
            ).error
        )
        val withLike = snapshot.copy(packageName = "com.instagram.android", elements = snapshot.elements + ScreenElement(
            "like", "Like", "", "Button", Rect(0,100,100,140), true, false, false, false
        ))
        val like = """{"steps":[{"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(like, "don't like this post", withLike).error
        )
    }

    @Test fun defersScrollTargetResolutionUntilAfterNavigation() {
        val plan = """{"steps":[
            {"action":"OPEN_APP","target":"WhatsApp"},
            {"action":"SCROLL_FORWARD","expectedVisibleText":"Older messages"}
        ]}"""
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            plan, "open WhatsApp and scroll down", snapshot
        )
        assertNull(result.error)
        assertTrue(result.steps.last().requiresRuntimeTargetResolution)
    }

    @Test fun rejectsAmbiguousInitialScrollContainers() {
        val ambiguous = snapshot.copy(elements = snapshot.elements + listOf(
            ScreenElement("feed1", "", "", "RecyclerView", Rect(0,100,300,300), false, false, true, false),
            ScreenElement("feed2", "", "", "RecyclerView", Rect(0,310,300,500), false, false, true, false)
        ))
        val plan = """{"steps":[{"action":"SCROLL_FORWARD","expectedVisibleText":"Older messages"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(plan, "scroll down", ambiguous).error
        )
    }

    @Test fun multiAppTransitionsRequireExplicitPhraseAndUniqueNamedTargets() {
        val accepted = """{"steps":[
            {"action":"OPEN_APP","target":"Calendar"},
            {"action":"OPEN_APP","target":"Maps"}
        ]}"""
        assertNull(UniversalVisibleTaskPlanner.parseAndValidate(
            accepted, "open Calendar then open Maps", snapshot
        ).error)

        val missingTransition = UniversalVisibleTaskPlanner.parseAndValidate(
            accepted, "open Calendar and Maps", snapshot
        )
        assertNotNull(missingTransition.error)

        val duplicate = """{"steps":[
            {"action":"OPEN_APP","target":"Calendar"},
            {"action":"OPEN_APP","target":"Calendar"}
        ]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            duplicate, "open Calendar then open Calendar", snapshot
        ).error)
    }

    @Test fun multiAppTransitionCountIsBoundedBeforeDispatch() {
        val tooMany = """{"steps":[
            {"action":"OPEN_APP","target":"Calendar"},
            {"action":"OPEN_APP","target":"Maps"},
            {"action":"OPEN_APP","target":"Chrome"},
            {"action":"OPEN_APP","target":"Files"}
        ]}"""
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(
            tooMany, "open Calendar then open Maps then open Chrome then open Files", snapshot
        ).error)
    }


    @Test fun windowsPlanningDoesNotRequestAnAndroidAccessibilitySnapshot() {
        var androidCaptureRequested = false
        val snapshot = UniversalVisibleTaskPlanner.planningSnapshotForCommand(
            "Open Notepad on my Windows PC"
        ) {
            androidCaptureRequested = true
            null
        }
        assertFalse(androidCaptureRequested)
        assertNotNull(snapshot)
        assertEquals("windows.desktop", snapshot?.packageName)
        assertEquals("WindowsCompanion", snapshot?.activityName)
        assertTrue(snapshot?.elements.isNullOrEmpty())
    }

    @Test fun androidPlanningStillRequiresItsLiveAccessibilitySnapshot() {
        assertNull(UniversalVisibleTaskPlanner.planningSnapshotForCommand("Open Chrome") { null })
        val captured = UniversalVisibleTaskPlanner.planningSnapshotForCommand("Open Chrome") { snapshot }
        assertSame(snapshot, captured)
    }
}
