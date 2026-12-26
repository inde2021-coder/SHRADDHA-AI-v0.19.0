package `in`.shraddha.ai.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class YouTubeUploadRecoveryTest {
    @Test fun fingerprintsAreStableAndDetectChangedVideoBytes() {
        val file = Files.createTempFile("shraddha-video", ".mp4").toFile()
        try {
            file.writeBytes("original video bytes".toByteArray())
            val hash = YouTubeUploadRecovery.fingerprint(file)
            assertEquals(64, hash.length)
            assertEquals(hash, YouTubeUploadRecovery.fingerprint(file))
            val record = YouTubePendingUpload(
                uploadUrl = "https://www.googleapis.com/upload/youtube/v3/videos?upload_id=test",
                fileName = file.name,
                mimeType = "video/mp4",
                totalBytes = file.length(),
                sha256 = hash,
                title = "Test video",
                description = "",
                privacyStatus = "private",
                tags = emptyList()
            )
            assertTrue(YouTubeUploadRecovery.verifyFile(file, record).isSuccess)
            file.writeBytes("original video bytEs".toByteArray())
            assertTrue(YouTubeUploadRecovery.verifyFile(file, record).isFailure)
        } finally {
            file.delete()
        }
    }
}
