package `in`.shraddha.ai.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeVideoPublisherTest {
    @Test fun acceptsOnlyGoogleHttpsResumableUploadUrls() {
        assertTrue(YouTubeVideoPublisher.isTrustedUploadUrl("https://www.googleapis.com/upload/youtube/v3/videos?upload_id=abc"))
        assertFalse(YouTubeVideoPublisher.isTrustedUploadUrl("http://www.googleapis.com/upload"))
        assertFalse(YouTubeVideoPublisher.isTrustedUploadUrl("https://evil.example/upload"))
        assertFalse(YouTubeVideoPublisher.isTrustedUploadUrl("https://www.googleapis.com.evil.example/upload"))
        assertFalse(YouTubeVideoPublisher.isTrustedUploadUrl("https://user@www.googleapis.com/upload"))
    }

    @Test fun metadataIncludesPrivacyAndUserSuppliedVideoDetails() {
        val json = YouTubeVideoPublisher.metadataJson(
            YouTubeVideoPublisher.Metadata(
                title = "Shraddha demo",
                description = "A test video",
                privacyStatus = "unlisted",
                categoryId = "22",
                tags = listOf("Shraddha", "demo")
            )
        )
        assertEquals("Shraddha demo", json.getJSONObject("snippet").getString("title"))
        assertEquals("unlisted", json.getJSONObject("status").getString("privacyStatus"))
        assertEquals("Shraddha", json.getJSONObject("snippet").getJSONArray("tags").getString(0))
    }
    @Test fun resumableStatusAcceptsOnlyServerAcknowledgedOffsetsWithinOriginalFile() {
        assertEquals(0L, YouTubeVideoPublisher.acceptedOffsetForNoRange())
        assertEquals(8_388_608L, YouTubeVideoPublisher.acceptedOffset("bytes=0-8388607", 20_000_000L))
        assertEquals(16_777_216L, YouTubeVideoPublisher.acceptedOffset("bytes=0-16777215", 20_000_000L))
        assertFalse(runCatching { YouTubeVideoPublisher.acceptedOffset("bytes=1-10", 20_000_000L) }.isSuccess)
        assertFalse(runCatching { YouTubeVideoPublisher.acceptedOffset("bytes=0-20000000", 20_000_000L) }.isSuccess)
        assertFalse(runCatching { YouTubeVideoPublisher.acceptedOffset("bytes=0-999", 0L) }.isSuccess)
    }

    @Test fun resumableUploadRequiresAndBoundsServerAcknowledgedRange() {
        assertEquals(8_388_608L, YouTubeVideoPublisher.nextOffsetFromRange("bytes=0-8388607", 0L, 8 * 1024 * 1024))
        assertEquals(4_194_304L, YouTubeVideoPublisher.nextOffsetFromRange("bytes=0-4194303", 0L, 8 * 1024 * 1024))
        assertFalse(runCatching { YouTubeVideoPublisher.nextOffsetFromRange("bytes=0-8388608", 0L, 8 * 1024 * 1024) }.isSuccess)
        assertFalse(runCatching { YouTubeVideoPublisher.nextOffsetFromRange("bytes=1-100", 0L, 8 * 1024 * 1024) }.isSuccess)
        assertFalse(runCatching { YouTubeVideoPublisher.nextOffsetFromRange("bytes=0-10", 8_388_608L, 8 * 1024 * 1024) }.isSuccess)
    }

}
