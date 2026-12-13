package com.Lia.assistant.voice

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiJsonPolicyTest {
    @Test
    fun ephemeralTokensMustBeBoundedPrintableAscii() {
        assertTrue(GeminiJsonPolicy.isSafeEphemeralToken("a".repeat(128)))
        assertFalse(GeminiJsonPolicy.isSafeEphemeralToken(""))
        assertFalse(GeminiJsonPolicy.isSafeEphemeralToken("token\nwith-newline"))
        assertFalse(GeminiJsonPolicy.isSafeEphemeralToken("token\u202Ehidden"))
        assertFalse(GeminiJsonPolicy.isSafeEphemeralToken("x".repeat(4097)))
    }

    @Test
    fun boundsNestedModelArgumentsWithoutRecursiveSerialization() {
        var nested: Any = "leaf"
        repeat(17) { nested = JSONArray().put(nested) }
        assertFalse(GeminiJsonPolicy.isBoundedJson(nested))
        assertTrue(GeminiJsonPolicy.isBoundedJson(JSONObject().put("command", "open settings")))
        assertFalse(GeminiJsonPolicy.isBoundedJson(JSONObject().put("command", "x".repeat(100)), 32))
    }

    @Test
    fun rejectsBidiAndControlCharactersButKeepsNormalMultilineAndEmojiText() {
        assertFalse(GeminiJsonPolicy.isBoundedJson(JSONObject().put("text", "bad\u202Etext")))
        assertFalse(GeminiJsonPolicy.isBoundedJson(JSONObject().put("text", "bad\u0000text")))
        assertFalse(GeminiJsonPolicy.isBoundedJson(JSONObject().put("bad\u200Ekey", "value")))
        assertTrue(GeminiJsonPolicy.isBoundedJson(JSONObject().put("text", "line one\nline two 👩‍💻")))
    }

    @Test
    fun validatesFunctionCallIdentitiesAndJsonNesting() {
        assertTrue(GeminiJsonPolicy.isSafeToolIdentity("call_123-456", "run_universal_command"))
        assertFalse(GeminiJsonPolicy.isSafeToolIdentity("call\n123", "run_universal_command"))
        assertFalse(GeminiJsonPolicy.isSafeToolIdentity("call_123", "run_universal_command\u202E"))
        assertTrue(GeminiJsonPolicy.hasSafeNesting("{\"a\":[1,2,{\"b\":true}]}"))
        assertFalse(GeminiJsonPolicy.hasSafeNesting("{".repeat(40) + "}".repeat(40)))
        assertFalse(GeminiJsonPolicy.hasSafeNesting("{\"a\":\"unterminated}"))
    }
}
