package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnglishOfflineAsrRuntimeTest {
    @Test fun acceptsOnlyTheTwoRequiredModelPayloads() {
        assertEquals("model.int8.onnx", EnglishOfflineAsrRuntime.safeEntryName("parakeet/model.int8.onnx"))
        assertEquals("tokens.txt", EnglishOfflineAsrRuntime.safeEntryName("parakeet/tokens.txt"))
    }

    @Test fun rejectsTraversalAndUnexpectedArchiveEntries() {
        assertNull(EnglishOfflineAsrRuntime.safeEntryName("../model.int8.onnx"))
        assertNull(EnglishOfflineAsrRuntime.safeEntryName("parakeet/../../tokens.txt"))
        assertNull(EnglishOfflineAsrRuntime.safeEntryName("/model.int8.onnx"))
        assertNull(EnglishOfflineAsrRuntime.safeEntryName("test_wavs/sample.wav"))
        assertNull(EnglishOfflineAsrRuntime.safeEntryName("model.onnx"))
    }
    @Test fun acceptsOnlyCompleteSha256ManifestForBothPayloads() {
        val modelHash = "a".repeat(64)
        val tokensHash = "b".repeat(64)
        assertEquals(
            mapOf("model.int8.onnx" to modelHash, "tokens.txt" to tokensHash),
            EnglishOfflineAsrRuntime.parseVerifiedManifest(
                listOf("model.int8.onnx=$modelHash", "tokens.txt=$tokensHash")
            )
        )
    }

    @Test fun rejectsIncompleteDuplicateOrMalformedIntegrityManifest() {
        val hash = "a".repeat(64)
        assertNull(EnglishOfflineAsrRuntime.parseVerifiedManifest(listOf("model.int8.onnx=$hash")))
        assertNull(EnglishOfflineAsrRuntime.parseVerifiedManifest(listOf(
            "model.int8.onnx=$hash", "model.int8.onnx=$hash"
        )))
        assertNull(EnglishOfflineAsrRuntime.parseVerifiedManifest(listOf(
            "model.int8.onnx=not-a-sha", "tokens.txt=$hash"
        )))
    }

}
