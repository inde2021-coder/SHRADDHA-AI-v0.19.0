package `in`.shraddha.ai.social

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.File
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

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
    fun privacyEmergencyStopCancelsActiveResumableUploadRequest() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            if (chain.call().isCanceled) throw IOException("cancelled by privacy emergency stop")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(308)
                .message("Resume Incomplete")
                .body(ByteArray(0).toResponseBody())
                .build()
        }.build()
        val publisher = YouTubeVideoPublisher(client)
        val video = File.createTempFile("shraddha-upload-stop", ".mp4")
        video.writeBytes(byteArrayOf(1))
        val result = AtomicReference<Result<YouTubeVideoPublisher.UploadStatus>?>(null)
        val worker = Thread {
            result.set(
                publisher.queryUploadStatus(
                    "https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&upload_id=AbCdEfGh12345678",
                    video,
                    "x".repeat(32)
                )
            )
        }
        try {
            worker.start()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            YouTubeVideoPublisher.emergencyStop()
            release.countDown()
            worker.join(5_000)
            assertFalse(worker.isAlive)
            assertTrue(result.get()?.isFailure == true)
        } finally {
            release.countDown()
            worker.join(5_000)
            video.delete()
        }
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
