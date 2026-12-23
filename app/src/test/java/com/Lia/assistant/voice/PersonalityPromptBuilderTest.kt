package com.Lia.assistant.voice

import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.Personality
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalityPromptBuilderTest {

    @Test
    fun testAllPersonalityAndLanguageCombinationsBuild() {
        for (personality in Personality.entries) {
            for (language in LanguagePreference.entries) {
                val prompt = PersonalityPromptBuilder.build(
                    personality = personality,
                    language = language,
                    detectedLanguage = "ENGLISH",
                    recap = null,
                    assistantName = "Lia"
                )
                assertNotNull(prompt)
                assertTrue("Prompt must contain assistant name", prompt.contains("Lia"))
                assertTrue("Prompt must contain personality instruction", prompt.contains(personality.systemInstruction))
                assertFalse("Prompt without recap must not contain continuing conversation notice", prompt.contains("This is a continuing conversation"))
            }
        }
    }

    @Test
    fun testRecapOnlyIncludedWhenPresent() {
        val noRecap = PersonalityPromptBuilder.build(
            personality = Personality.NORMAL,
            language = LanguagePreference.AUTO,
            detectedLanguage = null,
            recap = null,
            assistantName = "Lia"
        )
        assertFalse(noRecap.contains("Recap of recent turns"))

        val withRecap = PersonalityPromptBuilder.build(
            personality = Personality.NORMAL,
            language = LanguagePreference.AUTO,
            detectedLanguage = "HINGLISH",
            recap = "User: kya haal hai\nYou: badhiya!",
            assistantName = "Lia"
        )
        assertTrue(withRecap.contains("This is a continuing conversation"))
        assertTrue(withRecap.contains("Recap of recent turns"))
        assertTrue(withRecap.contains("User: kya haal hai"))
    }

    @Test
    fun testConversationMemoryRollingWindow() {
        ConversationMemory.clear()
        for (i in 1..20) {
            ConversationMemory.recordTurn(MemoryRole.USER, "Message $i")
            ConversationMemory.recordTurn(MemoryRole.ASSISTANT, "Reply $i")
        }
        val recap = ConversationMemory.recap()
        assertNotNull(recap)
        assertFalse("Old turns should be pruned", recap!!.contains("Message 1\n"))
        assertTrue("Recent turns must be present", recap.contains("Message 20"))
        ConversationMemory.clear()
    }
    @Test
    fun pawariPromptsAttemptLocalTextAndVoiceWithoutClaimingVerifiedModels() {
        val prompt = PersonalityPromptBuilder.build(
            personality = Personality.NORMAL,
            language = LanguagePreference.PAWARI,
            detectedLanguage = null,
            recap = null,
            assistantName = "Shraddha AI"
        )
        assertTrue(prompt.contains("LANGUAGE MODE: Powari (पोवारी) of the 36-kul Parmar/Powar/Panwar community is selected as a distinct community language"))
        assertTrue(prompt.contains("Do not silently replace Powari with standard Hindi, Marathi, or Hinglish"))
        assertTrue(prompt.contains("Keep all four locality partitions separate"))
        assertTrue(prompt.contains("Do not claim Powari speech recognition, translation, or voice synthesis is certified"))

        val textPrompt = ChatPromptBuilder.build(
            personality = Personality.NORMAL,
            language = LanguagePreference.PAWARI,
            assistantName = "Shraddha AI"
        )
        assertTrue(textPrompt.contains("LANGUAGE MODE: Powari (पोवारी) of the 36-kul Parmar/Powar/Panwar community is selected as a distinct community language"))
        assertTrue(textPrompt.contains("Do not silently replace Powari with standard Hindi, Marathi, or Hinglish"))
        assertTrue(textPrompt.contains("Do not claim Powari speech recognition, translation, or voice synthesis is certified"))
    }

    @Test
    fun typedAutoChatPromptIncludesTheCurrentMessageLanguageEvidence() {
        val prompt = ChatPromptBuilder.build(
            personality = Personality.NORMAL,
            language = LanguagePreference.AUTO,
            assistantName = "Shraddha AI",
            currentUserMessage = "mala pani pahije"
        )
        assertTrue(prompt.contains("Best-effort language analysis: primary=MARATHI"))
        assertTrue(prompt.contains("possible languages=MARATHI"))
    }

    @Test
    fun chatPromptSeparatesTranslationFromTransliterationAndPreservesLocalTerms() {
        val prompt = ChatPromptBuilder.build(
            personality = Personality.NORMAL,
            language = LanguagePreference.AUTO,
            assistantName = "Shraddha AI",
            currentUserMessage = "mala pani pahije"
        )
        assertTrue(prompt.contains("distinguish script conversion/transliteration as distinct from translation"))
        assertTrue(prompt.contains("literal translation, natural translation"))
        assertTrue(prompt.contains("Preserve code-switching and mark uncertain or region-specific forms"))
        assertTrue(prompt.contains("Dictionary policy: For word-meaning requests"))
        assertTrue(prompt.contains("Never invent entries or label unreviewed regional forms as standard"))
    }

    @Test
    fun autoModeExplicitlyMirrorsMultilingualCodeSwitching() {
        val prompt = ChatPromptBuilder.build(
            personality = Personality.NORMAL,
            language = LanguagePreference.AUTO,
            assistantName = "Shraddha AI",
            currentUserMessage = "नमस्ते hello, kaise ho?"
        )
        assertTrue(prompt.contains("only among the languages configured in this app"))
        assertTrue(prompt.contains("genuinely contains two or more configured languages"))
        assertTrue(prompt.contains("Never introduce a language that the user did not use"))
        assertTrue(prompt.contains("do not default to Hindi or English from script alone"))
        assertTrue(prompt.contains("Best-effort language analysis: primary=HINGLISH"))
        assertTrue(prompt.contains("possible languages=HINGLISH, ENGLISH"))
        assertTrue(prompt.contains("code-switched=true"))
    }

    @Test
    fun voiceAutoModeMirrorsMixedLanguageTurns() {
        val prompt = PersonalityPromptBuilder.build(
            Personality.NORMAL, LanguagePreference.AUTO,
            LanguageDetector.analyze("नमस्ते hello").promptHint(), null, "Shraddha AI"
        )
        assertTrue(prompt.contains("First decide whether this user turn genuinely contains more than one configured language"))
        assertTrue(prompt.contains("mirror only the languages the user used"))
        assertTrue(prompt.contains("Never introduce a language absent from the user's turn"))
        assertTrue(prompt.contains("Do not default unresolved Devanagari to Hindi or unresolved Latin text to English"))
    }

    @Test
    fun explicitHinglishModeMirrorsTheUsersActualMixWithoutForcingEnglish() {
        val prompt = ChatPromptBuilder.build(
            personality = Personality.NORMAL,
            language = LanguagePreference.HINGLISH,
            assistantName = "Shraddha AI"
        )
        assertTrue(prompt.contains("mirroring the user’s actual Hindi-English mixture and script choices"))
        assertTrue(prompt.contains("Do not force extra English when the user writes only Romanized Hindi"))
    }

    @Test
    fun marathiAndSanskritHaveExplicitLanguagePolicies() {
        val marathi = PersonalityPromptBuilder.build(
            Personality.NORMAL, LanguagePreference.MARATHI, null, null, "Shraddha AI"
        )
        val sanskrit = PersonalityPromptBuilder.build(
            Personality.NORMAL, LanguagePreference.SANSKRIT, null, null, "Shraddha AI"
        )
        assertTrue(marathi.contains("Respond in Marathi"))
        assertTrue(sanskrit.contains("Respond in Sanskrit"))
    }


    @Test
    fun sweetheartKeepsWarmRomanticToneAcrossTextAndVoice() {
        val sweetheart = Personality.GF_MODE
        assertTrue(sweetheart.systemInstruction.contains("genuinely warm, affectionate"))
        assertTrue(sweetheart.systemInstruction.contains("non-graphic sensual roleplay"))
        assertTrue(sweetheart.systemInstruction.contains("without guilt, pressure, possessiveness"))

        val textPrompt = ChatPromptBuilder.build(
            personality = sweetheart,
            language = LanguagePreference.HINDI,
            assistantName = "Shraddha"
        )
        val voicePrompt = PersonalityPromptBuilder.build(
            personality = sweetheart,
            language = LanguagePreference.HINDI,
            detectedLanguage = "HINDI",
            recap = null,
            assistantName = "Shraddha"
        )
        assertTrue(textPrompt.contains("non-graphic sensual roleplay"))
        assertTrue(voicePrompt.contains("non-graphic sensual roleplay"))
        assertTrue(textPrompt.contains("do not describe explicit sexual acts"))
        assertTrue(voicePrompt.contains("do not describe explicit sexual acts"))
    }

    @Test
    fun hiddenAdultModeIsOffByDefaultAndSessionScopedWhenEnabled() {
        val off = PersonalityPromptBuilder.build(
            Personality.NORMAL, LanguagePreference.HINDI, null, null, "Shraddha"
        )
        val on = PersonalityPromptBuilder.build(
            Personality.NORMAL, LanguagePreference.HINDI, null, null, "Shraddha",
            adultModeEnabled = true
        )
        assertTrue(off.contains("HIDDEN ADULT MODE: OFF"))
        assertTrue(on.contains("explicitly enabled this mode"))
        assertTrue(on.contains("confirmed they are 18 or older"))
        assertTrue(on.contains("Do not unnecessarily sanitize mature adult topics"))
        assertTrue(on.contains("never involve minors"))
        assertTrue(on.contains("resets when voice stops"))
    }

    @Test
    fun textChatAdultModeIsOffUnlessVoiceSessionExplicitlyEnablesIt() {
        val off = ChatPromptBuilder.build(
            Personality.NORMAL, LanguagePreference.HINDI, "Shraddha"
        )
        val on = ChatPromptBuilder.build(
            Personality.NORMAL, LanguagePreference.HINDI, "Shraddha",
            adultModeEnabled = true
        )
        assertTrue(off.contains("HIDDEN ADULT MODE: OFF"))
        assertTrue(on.contains("enabled this mode by voice command"))
        assertTrue(on.contains("confirmed they are 18 or older"))
        assertTrue(on.contains("same voice session remains active"))
        assertTrue(on.contains("Do not unnecessarily sanitize mature adult topics"))
        assertTrue(on.contains("never involve minors"))
    }

}
