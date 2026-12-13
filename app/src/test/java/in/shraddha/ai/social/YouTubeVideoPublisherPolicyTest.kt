package `in`.shraddha.ai.social

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.File
import org.junit.Test

class YouTubeVideoPublisherPolicyTest {
    @Test
    fun acceptsOnlyExactGoogleResumableUploadSessionUrls() {
        assertTrue(
            YouTubeVideoPublisher.isTrustedUploadUrl(
                "https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh_12345678"
            )
        )
    }

    @Test
    fun rejectsOtherGoogleEndpointsAndAmbiguousSessionQueries() {
        listOf(
            "https://www.googleapis.com/oauth2/v1/token?uploadType=resumable&upload_id=AbCdEfGh12345678",
            "https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh12345678&access_token=secret",
            "https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh12345678&upload_id=OtherId12345678",
            "https://attacker.example/upload/youtube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh12345678",
            "http://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh12345678",
            "https://www.googleapis.com:8443/upload/youtube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh12345678",
            "https://www.googleapis.com:/upload/youtube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh12345678",
            "https://www.googleapis.com/upload%2Fyoutube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh12345678"
        ).forEach { assertFalse(YouTubeVideoPublisher.isTrustedUploadUrl(it)) }
    }
    @Test
    fun acceptsOnlyMatchingVideoContainerSignatures() {
        val file = File.createTempFile("shraddha-video-policy-", ".tmp")
        try {
            file.writeBytes("0000ftypisom".toByteArray())
            assertTrue(YouTubeVideoPublisher.hasExpectedVideoSignature(file, "video/mp4"))
            assertFalse(YouTubeVideoPublisher.hasExpectedVideoSignature(file, "video/webm"))
            file.writeBytes("0000ftypqt  ".toByteArray())
            assertTrue(YouTubeVideoPublisher.hasExpectedVideoSignature(file, "video/quicktime"))
            file.writeBytes(byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()))
            assertTrue(YouTubeVideoPublisher.hasExpectedVideoSignature(file, "video/webm"))
            assertFalse(YouTubeVideoPublisher.hasExpectedVideoSignature(file, "video/mp4"))
        } finally {
            file.delete()
        }
    }

}
