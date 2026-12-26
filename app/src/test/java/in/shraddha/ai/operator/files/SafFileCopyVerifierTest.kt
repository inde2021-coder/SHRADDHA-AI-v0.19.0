package `in`.shraddha.ai.operator.files

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafFileCopyVerifierTest {
    @Test fun copiesAndVerifiesExactBytesAndSha256() {
        val bytes = "Shraddha AI verified file copy".toByteArray()
        val destination = ByteArrayOutputStream()
        val copied = SafFileCopyVerifier.copy(ByteArrayInputStream(bytes), destination)
        val observed = SafFileCopyVerifier.fingerprint(ByteArrayInputStream(destination.toByteArray()))
        assertEquals(bytes.size.toLong(), copied.bytes)
        assertTrue(SafFileCopyVerifier.matches(copied, observed))
    }

    @Test fun rejectsChangedOrTruncatedDestination() {
        val expected = SafFileCopyVerifier.fingerprint(ByteArrayInputStream("original".toByteArray()))
        val changed = SafFileCopyVerifier.fingerprint(ByteArrayInputStream("modified".toByteArray()))
        val truncated = SafFileCopyVerifier.fingerprint(ByteArrayInputStream("orig".toByteArray()))
        assertFalse(SafFileCopyVerifier.matches(expected, changed))
        assertFalse(SafFileCopyVerifier.matches(expected, truncated))
    }

    @Test fun enforcesConfiguredCopyLimit() {
        val input = ByteArrayInputStream(ByteArray(32))
        val output = ByteArrayOutputStream()
        try {
            SafFileCopyVerifier.copy(input, output, maxBytes = 16)
            throw AssertionError("Expected the configured size limit to reject the copy.")
        } catch (_: IllegalArgumentException) {
            assertTrue(output.size() <= 16)
        }
    }

    @Test fun interruptedCopyStopsBeforeWritingMoreBytes() {
        val destination = ByteArrayOutputStream()
        Thread.currentThread().interrupt()
        try {
            SafFileCopyVerifier.copy(ByteArrayInputStream(ByteArray(64)), destination)
            throw AssertionError("Expected interrupted copy to stop.")
        } catch (_: InterruptedException) {
            assertEquals(0, destination.size())
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun interruptedFingerprintStopsImmediately() {
        Thread.currentThread().interrupt()
        try {
            SafFileCopyVerifier.fingerprint(ByteArrayInputStream(ByteArray(64)))
            throw AssertionError("Expected interrupted verification to stop.")
        } catch (_: InterruptedException) {
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun handlesEmptyFiles() {
        val destination = ByteArrayOutputStream()
        val copied = SafFileCopyVerifier.copy(ByteArrayInputStream(byteArrayOf()), destination)
        val observed = SafFileCopyVerifier.fingerprint(ByteArrayInputStream(destination.toByteArray()))
        assertEquals(0L, copied.bytes)
        assertTrue(SafFileCopyVerifier.matches(copied, observed))
    }
}
