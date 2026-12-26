package `in`.shraddha.ai.operator.files

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Bounded streaming copy and independent read-back verification for SAF providers. */
internal object SafFileCopyVerifier {
    const val DEFAULT_MAX_BYTES = 100L * 1024L * 1024L

    data class Fingerprint(val bytes: Long, val sha256: String)

    fun copy(
        source: InputStream,
        destination: OutputStream,
        maxBytes: Long = DEFAULT_MAX_BYTES
    ): Fingerprint {
        require(maxBytes in 1..DEFAULT_MAX_BYTES) { "Invalid copy size limit." }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        try {
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("File copy cancelled.")
                val count = source.read(buffer)
                if (Thread.currentThread().isInterrupted) throw InterruptedException("File copy cancelled.")
                if (count < 0) break
                require(count <= maxBytes - total) { "File exceeds the allowed copy size limit." }
                total += count
                destination.write(buffer, 0, count)
                digest.update(buffer, 0, count)
            }
            destination.flush()
            return Fingerprint(total, digest.digest().toHex())
        } finally {
            buffer.fill(0)
        }
    }

    fun fingerprint(input: InputStream, maxBytes: Long = DEFAULT_MAX_BYTES): Fingerprint {
        require(maxBytes in 1..DEFAULT_MAX_BYTES) { "Invalid copy size limit." }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        try {
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("File verification cancelled.")
                val count = input.read(buffer)
                if (Thread.currentThread().isInterrupted) throw InterruptedException("File verification cancelled.")
                if (count < 0) break
                require(count <= maxBytes - total) { "File exceeds the allowed verification size limit." }
                total += count
                digest.update(buffer, 0, count)
            }
            return Fingerprint(total, digest.digest().toHex())
        } finally {
            buffer.fill(0)
        }
    }

    fun matches(expected: Fingerprint, observed: Fingerprint): Boolean =
        expected.bytes == observed.bytes &&
            MessageDigest.isEqual(
                expected.sha256.hexToBytes(),
                observed.sha256.hexToBytes()
            )

    private fun ByteArray.toHex(): String =
        joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private fun String.hexToBytes(): ByteArray {
        require(length == 64 && this.matches(Regex("[a-f0-9]{64}")) ) { "Invalid SHA-256 fingerprint." }
        return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
