package com.Lia.assistant.voice

import java.io.File
import java.security.MessageDigest

/** Verifies every payload file against a manifest-supplied SHA-256 map. */
internal object VoicePackIntegrity {
    fun verify(root: File, declared: Map<String, String>): Result<Unit> = runCatching {
        require(root.isDirectory) { "Voice pack root is not a directory." }
        val actual = root.walkTopDown()
            .filter { it.isFile && it.relativeTo(root).invariantSeparatorsPath != "voice-pack.json" }
            .associateBy { it.relativeTo(root).invariantSeparatorsPath }
        require(actual.isNotEmpty() && actual.size <= MAX_FILES) {
            "Voice pack contains no payload or too many files."
        }
        require(declared.size == actual.size && declared.keys == actual.keys) {
            "Voice pack manifest file list does not match the imported payload."
        }
        actual.forEach { (relativePath, file) ->
            val expected = declared[relativePath].orEmpty().lowercase()
            require(expected.matches(SHA256_PATTERN)) {
                "Voice pack manifest has no valid SHA-256 for $relativePath."
            }
            require(sha256(file).equals(expected, true)) {
                "Voice pack SHA-256 verification failed for $relativePath."
            }
        }
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private const val MAX_FILES = 5_000
    private val SHA256_PATTERN = Regex("[a-f0-9]{64}")
}
