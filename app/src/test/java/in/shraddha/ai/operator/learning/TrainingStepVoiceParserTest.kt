package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrainingStepVoiceParserTest {
    @Test
    fun parsesEnglishClickAndTypeWithoutCapturingLiveValues() {
        assertEquals(
            TrainingStepDraft("CLICK", "Search", targetRole = "button"),
            TrainingStepVoiceParser.parse("click Search")
        )
        assertEquals(
            TrainingStepDraft("TYPE", "Full Name", "customer_name", "field"),
            TrainingStepVoiceParser.parse("type customer_name in Full Name")
        )
        assertEquals(
            TrainingStepDraft("CLICK", "Save", targetRole = "button"),
            TrainingStepVoiceParser.parse("tap the Save button")
        )
        assertEquals(
            TrainingStepDraft("CLICK", "Search", targetRole = "button"),
            TrainingStepVoiceParser.parse("click on Search")
        )
        assertEquals(
            TrainingStepDraft("TYPE", "Full Name", "customer_name", "field"),
            TrainingStepVoiceParser.parse("type customer_name into the Full Name field")
        )
        assertEquals(
            TrainingStepDraft("TYPE", "Work email", "customer_email", "field"),
            TrainingStepVoiceParser.parse("fill the Work email field with customer_email")
        )
    }

    @Test
    fun parsesLongPressCommandsAsReviewableSteps() {
        assertEquals(
            TrainingStepDraft("LONG_CLICK", "More options", targetRole = "button"),
            TrainingStepVoiceParser.parse("long press on More options")
        )
        assertEquals(
            TrainingStepDraft("LONG_CLICK", "फ़ाइल", targetRole = "button"),
            TrainingStepVoiceParser.parse("देर तक दबाओ फ़ाइल")
        )
    }

    @Test
    fun parsesHindiClickAndTypeCommands() {
        assertEquals(
            TrainingStepDraft("CLICK", "खोजें", targetRole = "button"),
            TrainingStepVoiceParser.parse("क्लिक खोजें")
        )
        assertEquals(
            TrainingStepDraft("TYPE", "पूरा नाम", "customer_name", "field"),
            TrainingStepVoiceParser.parse("टाइप customer_name फील्ड पूरा नाम में")
        )
        assertEquals(
            TrainingStepDraft("CLICK", "सेव", targetRole = "button"),
            TrainingStepVoiceParser.parse("सेव बटन दबाओ")
        )
        assertEquals(
            TrainingStepDraft("TYPE", "पूरा नाम", "customer_name", "field"),
            TrainingStepVoiceParser.parse("फील्ड पूरा नाम में customer_name भरो")
        )
    }

    @Test
    fun parsesVisiblePostconditionsForCompleteVoiceStepDrafts() {
        assertEquals(
            TrainingStepDraft("CLICK", "Search", targetRole = "button", expectedText = "Results"),
            TrainingStepVoiceParser.parse("click Search until Results")
        )
        assertEquals(
            TrainingStepDraft("LONG_CLICK", "More options", targetRole = "button", expectedText = "Context menu"),
            TrainingStepVoiceParser.parse("long press on More options until Context menu")
        )
        assertEquals(
            TrainingStepDraft("SWIPE", targetRole = "label", swipeDirection = "LEFT", expectedText = "Messages"),
            TrainingStepVoiceParser.parse("swipe left until Messages")
        )
        assertEquals(
            TrainingStepDraft("TYPE", "Name", "customer_name", "field", expectedText = "Welcome"),
            TrainingStepVoiceParser.parse("type customer_name into Name field until Welcome")
        )
        assertEquals(
            TrainingStepDraft("SWIPE", targetRole = "label", swipeDirection = "UP", expectedText = "सेटिंग"),
            TrainingStepVoiceParser.parse("ऊपर स्वाइप जब तक सेटिंग")
        )
        assertNull(TrainingStepVoiceParser.parse("click Search until verification code"))
    }

    @Test
    fun parsesSequentialEnglishVoicePlanAsSeparateReviewableDrafts() {
        val drafts = TrainingStepVoiceParser.parseSequence(
            "click Search until Results then type customer_name into Name until Customer profile"
        )
        assertEquals(2, drafts?.size)
        assertEquals(TrainingStepDraft("CLICK", "Search", targetRole = "button", expectedText = "Results"), drafts?.get(0))
        assertEquals(TrainingStepDraft("TYPE", "Name", "customer_name", "field", expectedText = "Customer profile"), drafts?.get(1))
    }

    @Test
    fun parsesHindiSequenceAndDoesNotExecuteOrAcceptInvalidClause() {
        val drafts = TrainingStepVoiceParser.parseSequence(
            "सेव बटन दबाओ जब तक ग्राहक सूची; फिर नीचे स्क्रॉल जब तक पुराने रिकॉर्ड"
        )
        assertEquals(2, drafts?.size)
        assertEquals("CLICK", drafts?.get(0)?.action)
        assertEquals("SCROLL", drafts?.get(1)?.action)
        assertEquals(null, TrainingStepVoiceParser.parseSequence("click Search then delete everything"))
    }

    @Test
    fun rejectsOversizedOrTooManyVoiceSteps() {
        assertNull(TrainingStepVoiceParser.parseSequence("x".repeat(4_001)))
        val thirtyThreeSteps = (1..33).joinToString(" then ") { "click Button$it until Result$it" }
        assertNull(TrainingStepVoiceParser.parseSequence(thirtyThreeSteps))
        val thirtyTwoSteps = (1..32).joinToString(" then ") { "click Button$it until Result$it" }
        assertEquals(32, TrainingStepVoiceParser.parseSequence(thirtyTwoSteps)?.size)
    }

    @Test
    fun parsesAllFourSwipeDirections() {
        assertEquals(TrainingStepDraft("SWIPE", targetRole = "label", swipeDirection = "UP"), TrainingStepVoiceParser.parse("swipe up"))
        assertEquals(TrainingStepDraft("SWIPE", targetRole = "label", swipeDirection = "DOWN"), TrainingStepVoiceParser.parse("नीचे स्वाइप"))
        assertEquals(TrainingStepDraft("SWIPE", targetRole = "label", swipeDirection = "LEFT"), TrainingStepVoiceParser.parse("swipe left"))
        assertEquals(TrainingStepDraft("SWIPE", targetRole = "label", swipeDirection = "RIGHT"), TrainingStepVoiceParser.parse("दाएँ स्वाइप"))
    }

    @Test
    fun parsesFileBackAndScrollSteps() {
        assertEquals(
            TrainingStepDraft("SELECT_FILE", inputKey = "invoice_pdf", targetRole = "upload"),
            TrainingStepVoiceParser.parse("select file invoice_pdf")
        )
        assertEquals(TrainingStepDraft("BACK", targetRole = "menu"), TrainingStepVoiceParser.parse("वापस"))
        assertEquals(TrainingStepDraft("SCROLL", targetRole = "label"), TrainingStepVoiceParser.parse("scroll down"))
        assertEquals(TrainingStepDraft("SCROLL", targetRole = "label", scrollDirection = "UP"), TrainingStepVoiceParser.parse("ऊपर स्क्रॉल"))
        assertEquals(TrainingStepDraft("SCROLL", targetRole = "label", scrollDirection = "UP"), TrainingStepVoiceParser.parse("scroll up"))
    }

    @Test
    fun rejectsAmbiguousOrUnsafeVoiceText() {
        assertNull(TrainingStepVoiceParser.parse(""))
        assertNull(TrainingStepVoiceParser.parse("type password in Password"))
        assertNull(TrainingStepVoiceParser.parse("type John in Name"))
        assertNull(TrainingStepVoiceParser.parse("type customer_password in Password"))
        assertNull(TrainingStepVoiceParser.parse("click " + "x".repeat(120)))
        assertNull(TrainingStepVoiceParser.parse("delete everything"))
        assertNull(TrainingStepVoiceParser.parse("click Name\nButton"))
        assertNull(TrainingStepVoiceParser.parse("फील्ड पासवर्ड में secret_value भरो"))
    }
}
