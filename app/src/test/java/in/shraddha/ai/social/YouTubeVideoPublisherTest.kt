package in.shraddha.ai.social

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
}
