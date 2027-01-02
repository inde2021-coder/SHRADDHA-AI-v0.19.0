package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceStatusLocalizerTest {
    @Test fun localizesCommonVoiceSessionStatesForHindiUi() {
        assertEquals("सुन रही हूँ...", VoiceStatusLocalizer.localize("Listening...", false))
        assertEquals("Online AI बंद है", VoiceStatusLocalizer.localize("Online AI disabled", false))
        assertEquals("माइक्रोफ़ोन की अनुमति आवश्यक है", VoiceStatusLocalizer.localize("Microphone permission required", false))
    }

    @Test fun localizesDynamicAssistantAndRetryStates() {
        assertEquals("Shraddha बोल रही है...", VoiceStatusLocalizer.localize("Shraddha is speaking...", false))
        assertEquals("दोबारा कनेक्ट हो रहा है (प्रयास 3)...", VoiceStatusLocalizer.localize("Reconnecting (attempt 3)...", false))
    }

    @Test fun prefixesUnknownTechnicalErrorsWithHindiContext() {
        assertEquals(
            "वॉइस त्रुटि: HTTP 502: custom gateway diagnostic",
            VoiceStatusLocalizer.localizeError("HTTP 502: custom gateway diagnostic", false)
        )
        assertEquals(
            "HTTP 502: custom gateway diagnostic",
            VoiceStatusLocalizer.localizeError("HTTP 502: custom gateway diagnostic", true)
        )
    }

    @Test fun preservesEnglishUiAndAlreadyLocalizedOrUnknownDiagnostics() {
        assertEquals("Listening...", VoiceStatusLocalizer.localize("Listening...", true))
        assertEquals("सुन रही हूँ...", VoiceStatusLocalizer.localize("सुन रही हूँ...", false))
        assertEquals("HTTP 502: custom gateway diagnostic", VoiceStatusLocalizer.localize("HTTP 502: custom gateway diagnostic", false))
        assertEquals(null, VoiceStatusLocalizer.localize(null, false))
    }
}
