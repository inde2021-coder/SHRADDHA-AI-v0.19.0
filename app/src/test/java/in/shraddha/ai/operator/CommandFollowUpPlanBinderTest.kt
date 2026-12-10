package `in`.shraddha.ai.operator

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test

class CommandFollowUpPlanBinderTest {
    private fun plan(action: String, target: String = "model-invented") =
        """{"steps":[{"action":"$action","target":"$target","value":"","expectedVisibleText":"old"}]}"""

    @Test fun bindsOnlyTheExplicitlySelectedFileAndReplacesModelTarget() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.FILE, "content://provider/42", "invoice.pdf")
        val result = CommandFollowUpPlanBinder.bind("उसी फ़ाइल को खोलो", plan("SELECT_FILE")) { command, type ->
            context.resolve(command, type)
        }
        assertNull(result.error)
        assertTrue(result.validationCommand.contains("invoice.pdf"))
        val step = org.json.JSONObject(result.plannerJson).getJSONArray("steps").getJSONObject(0)
        assertEquals("invoice.pdf", step.getString("target"))
        assertEquals("invoice.pdf", step.getString("expectedVisibleText"))
    }

    @Test fun bindsOnlyTheVerifiedForegroundAppForSameAppFollowUp() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.APP, "com.android.chrome", "Chrome")
        val result = CommandFollowUpPlanBinder.bind("open the same app", plan("OPEN_APP")) { command, type ->
            context.resolve(command, type)
        }
        assertNull(result.error)
        assertTrue(result.validationCommand.contains("Chrome"))
        assertEquals("Chrome", org.json.JSONObject(result.plannerJson)
            .getJSONArray("steps").getJSONObject(0).getString("target"))
    }

    @Test fun missingOrExpiredFollowUpReferenceDoesNotTrustTheModelTarget() {
        val result = CommandFollowUpPlanBinder.bind("उसी फ़ाइल को खोलो", plan("SELECT_FILE")) { _, _ ->
            CommandReferenceResolution.MissingOrExpired
        }
        assertNotNull(result.error)
        assertTrue(result.error!!.contains("File फिर से चुनें"))
        assertEquals("model-invented", org.json.JSONObject(result.plannerJson)
            .getJSONArray("steps").getJSONObject(0).getString("target"))
    }

    @Test fun ambiguousOrMissingRequiredStepFailsClosed() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.APP, "com.android.chrome", "Chrome")
        val result = CommandFollowUpPlanBinder.bind("open same app", plan("BACK")) { command, type ->
            context.resolve(command, type)
        }
        assertNotNull(result.error)
    }

    @Test fun sameContactFollowUpBindsOnlyToAnExplicitSendStep() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.CONTACT, "com.whatsapp:Rahul", "Rahul")
        val result = CommandFollowUpPlanBinder.bind(
            "उसे यह संदेश भेजो: मैं पहुँच रहा हूँ",
            """{"steps":[{"action":"CLICK_TEXT","target":"Chats","expectedVisibleText":"Chats"},{"action":"CLICK_TEXT","target":"Search","expectedVisibleText":"Search contacts"},{"action":"CLICK_TEXT","target":"Ravi","expectedVisibleText":"Chat with Ravi"},{"action":"TYPE_TEXT","target":"Message","value":"मैं पहुँच रहा हूँ","expectedVisibleText":"मैं पहुँच रहा हूँ"},{"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"मैं पहुँच रहा हूँ"}]}"""
        ) { command, type -> context.resolve(command, type) }
        assertNull(result.error)
        assertTrue(result.validationCommand.contains("Rahul"))
        val steps = org.json.JSONObject(result.plannerJson).getJSONArray("steps")
        assertEquals("Chats", steps.getJSONObject(0).getString("target"))
        assertEquals("Search", steps.getJSONObject(1).getString("target"))
        assertEquals("Rahul", steps.getJSONObject(2).getString("target"))
        assertEquals("Chat with Rahul", steps.getJSONObject(2).getString("expectedVisibleText"))
        assertEquals("Send", steps.getJSONObject(4).getString("target"))

        val liveScreen = ScreenSnapshot(
            packageName = "com.whatsapp",
            activityName = "ConversationList",
            capturedAt = 100L,
            elements = listOf(
                ScreenElement("chats", "Chats", "", "Button", Rect(0, 0, 100, 40), true, true, false, false),
                ScreenElement("rahul", "Chat with Rahul", "", "TextView", Rect(0, 0, 100, 40), true, true, false, false),
                ScreenElement("message", "", "", "EditText", Rect(0, 50, 200, 90), false, true, false, false, hintText = "Message"),
                ScreenElement("send", "Send", "", "Button", Rect(210, 50, 260, 90), true, true, false, false)
            )
        )
        val validated = UniversalVisibleTaskPlanner.parseAndValidate(
            result.plannerJson, result.validationCommand, liveScreen
        )
        assertNull(validated.error)
        assertEquals("Rahul", validated.steps.last().requiredContextText)
        assertTrue(validated.steps.last().explicitlyAuthorizedByUser)
    }

    @Test fun contactFollowUpDoesNotTrustArbitraryPlannerPostconditionText() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.CONTACT, "com.whatsapp:Rahul", "Rahul")
        val result = CommandFollowUpPlanBinder.bind(
            "उसे यह संदेश भेजो: नमस्ते",
            """{"steps":[{"action":"CLICK_TEXT","target":"Ravi","expectedVisibleText":"Rahul then delete account"},{"action":"TYPE_TEXT","target":"Message","value":"नमस्ते","expectedVisibleText":"नमस्ते"},{"action":"CLICK_TEXT","target":"Send","expectedVisibleText":"नमस्ते"}]}"""
        ) { command, type -> context.resolve(command, type) }
        assertNull(result.error)
        assertFalse(result.validationCommand.contains("delete account", ignoreCase = true))
    }

    @Test fun contactReferenceCannotBeUsedForNonSendActions() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.CONTACT, "mail:Rahul", "Rahul")
        val result = CommandFollowUpPlanBinder.bind("उसे खोलो", plan("CLICK_TEXT", "Open")) { command, type ->
            context.resolve(command, type)
        }
        assertNotNull(result.error)
    }

    @Test fun trailingPlannerContentIsRejectedBeforeReferenceBinding() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.APP, "com.android.chrome", "Chrome")
        val result = CommandFollowUpPlanBinder.bind("open same app", plan("OPEN_APP") + " trailing") { command, type ->
            context.resolve(command, type)
        }
        assertNotNull(result.error)
        assertTrue(result.error!!.contains("अतिरिक्त सामग्री"))
    }

    @Test fun genericItDoesNotAccidentallyReuseAnUnrelatedAppReference() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.APP, "com.android.chrome", "Chrome")
        val result = CommandFollowUpPlanBinder.bind("send it to Rahul", plan("OPEN_APP", "WhatsApp")) { command, type ->
            context.resolve(command, type)
        }
        assertNull(result.error)
        assertEquals("send it to Rahul", result.validationCommand)
        assertEquals("WhatsApp", org.json.JSONObject(result.plannerJson)
            .getJSONArray("steps").getJSONObject(0).getString("target"))
    }

    @Test fun unrelatedCommandsDoNotConsumePriorReferences() {
        val context = CommandFollowUpContext(nowMillis = { 10_000L })
        context.rememberExplicitSelection(CommandReferenceType.FILE, "content://provider/42", "invoice.pdf")
        val result = CommandFollowUpPlanBinder.bind("open Downloads", plan("OPEN_APP")) { command, type ->
            context.resolve(command, type)
        }
        assertNull(result.error)
        assertEquals("open Downloads", result.validationCommand)
        assertEquals("model-invented", org.json.JSONObject(result.plannerJson)
            .getJSONArray("steps").getJSONObject(0).getString("target"))
    }
}
