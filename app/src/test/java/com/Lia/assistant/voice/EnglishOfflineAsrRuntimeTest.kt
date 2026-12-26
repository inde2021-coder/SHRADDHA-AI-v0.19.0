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
}
