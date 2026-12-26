package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class VoicePackIntegrityTest {
    @Test fun acceptsOnlyCanonicalSha256Fingerprints() {
        assertTrue(VoicePackIntegrity.isSha256("a".repeat(64)))
        assertTrue(VoicePackIntegrity.isSha256("0123456789abcdef".repeat(4)))
        assertFalse(VoicePackIntegrity.isSha256("a".repeat(63)))
        assertFalse(VoicePackIntegrity.isSha256("g".repeat(64)))
        assertFalse(VoicePackIntegrity.isSha256("A".repeat(64)))
    }

    @Test fun verifiesEveryPayloadFileIncludingNestedEspeakData() {
        val root = Files.createTempDirectory("voice-pack").toFile()
        try {
            val model = java.io.File(root, "model.onnx").apply { writeText("model-bytes") }
            val nested = java.io.File(root, "espeak-ng-data/phondata").apply {
                parentFile.mkdirs()
                writeText("phoneme-data")
            }
            val hashes = mapOf(
                "model.onnx" to VoicePackIntegrity.sha256(model),
                "espeak-ng-data/phondata" to VoicePackIntegrity.sha256(nested)
            )
            assertTrue(VoicePackIntegrity.verify(root, hashes).isSuccess)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsMissingExtraMalformedAndTamperedDigests() {
        val root = Files.createTempDirectory("voice-pack").toFile()
        try {
            val file = java.io.File(root, "model.onnx").apply { writeText("original") }
            val valid = VoicePackIntegrity.sha256(file)
            assertFalse(VoicePackIntegrity.verify(root, emptyMap()).isSuccess)
            assertFalse(VoicePackIntegrity.verify(root, mapOf("model.onnx" to "not-a-digest")).isSuccess)
            assertFalse(VoicePackIntegrity.verify(root, mapOf("model.onnx" to valid, "extra" to valid)).isSuccess)
            file.writeText("tampered")
            assertFalse(VoicePackIntegrity.verify(root, mapOf("model.onnx" to valid)).isSuccess)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsManifestPathsThatDoNotExactlyMatchPayload() {
        val root = Files.createTempDirectory("voice-pack").toFile()
        try {
            java.io.File(root, "tokens.txt").writeText("tokens")
            val digest = VoicePackIntegrity.sha256(java.io.File(root, "tokens.txt"))
            assertFalse(VoicePackIntegrity.verify(root, mapOf("../tokens.txt" to digest)).isSuccess)
        } finally {
            root.deleteRecursively()
        }
    }
}
