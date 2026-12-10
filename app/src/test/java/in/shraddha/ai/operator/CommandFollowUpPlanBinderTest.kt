package `in`.shraddha.ai.operator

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
