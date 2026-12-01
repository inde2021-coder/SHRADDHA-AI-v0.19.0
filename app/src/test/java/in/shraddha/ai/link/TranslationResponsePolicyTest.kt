package `in`.shraddha.ai.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationResponsePolicyTest {
    private val expected = TranslationResponsePolicy.Expected("peer-device-123", 1_000_000L, "hi", "mr")
    private fun valid(expectedValue: TranslationResponsePolicy.Expected? = expected, peer: String = "peer-device-123",
        requestId: String = "translation_req_123", source: String = "hi", target: String = "mr",
        now: Long = 1_010_000L, ok: Boolean = true, translation: String = "नमस्कार", error: String = "") =
        TranslationResponsePolicy.isValid(requestId, peer, now, expectedValue, source, target, ok, translation, error)

    @Test fun acceptsMatchingSuccessfulResponse() { assertTrue(valid()) }
    @Test fun acceptsMatchingBoundedFailureResponse() { assertTrue(valid(ok = false, translation = "", error = "Model is not installed")) }
    @Test fun rejectsDifferentPeerOrLanguages() { assertFalse(valid(peer = "another-peer")); assertFalse(valid(source = "en")); assertFalse(valid(target = "en")) }
    @Test fun rejectsMissingExpiredFutureOrMalformedRequest() {
        assertFalse(valid(expectedValue = null))
        assertFalse(valid(now = expected.createdAt + TranslationResponsePolicy.MAX_PENDING_AGE_MS + 1))
        assertFalse(valid(now = expected.createdAt - 1))
        assertFalse(valid(requestId = "bad"))
    }
    @Test fun rejectsEmptyOrOversizedResultsAndErrors() {
        assertFalse(valid(translation = " "))
        assertFalse(valid(translation = "x".repeat(20_001)))
        assertFalse(valid(ok = false, error = ""))
        assertFalse(valid(ok = false, error = "x".repeat(501)))
    }
}
