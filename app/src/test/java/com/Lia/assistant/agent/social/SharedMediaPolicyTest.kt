package com.Lia.assistant.agent.social

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedMediaPolicyTest {
    @Test fun acceptsImageAndVideoMimeTypes() {
        assertTrue(SharedMediaPolicy.supports("image/jpeg"))
        assertTrue(SharedMediaPolicy.supports("video/mp4"))
        assertTrue(SharedMediaPolicy.supports("image/png; charset=binary"))
    }

    @Test fun rejectsNonMediaAndMissingMimeTypes() {
        assertFalse(SharedMediaPolicy.supports("text/plain"))
        assertFalse(SharedMediaPolicy.supports("application/pdf"))
        assertFalse(SharedMediaPolicy.supports("image/svg+xml"))
        assertFalse(SharedMediaPolicy.supports("video/x-msvideo"))
        assertFalse(SharedMediaPolicy.supports(null))
    }

    @Test fun enforcesNonEmptyFiftyMegabyteLimit() {
        assertFalse(SharedMediaPolicy.isAllowedSize(0))
        assertTrue(SharedMediaPolicy.isAllowedSize(1))
        assertTrue(SharedMediaPolicy.isAllowedSize(SharedMediaPolicy.MAX_FILE_BYTES))
        assertFalse(SharedMediaPolicy.isAllowedSize(SharedMediaPolicy.MAX_FILE_BYTES + 1))
    }

    @Test fun mapsKnownMimeTypesToSafeExtensions() {
        assertTrue(SharedMediaPolicy.extensionFor("image/jpeg") == ".jpg")
        assertTrue(SharedMediaPolicy.extensionFor("video/mp4") == ".mp4")
    }
    @Test fun validatesActualMediaContainerSignatures() {
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        assertTrue(SharedMediaPolicy.hasExpectedSignature("image/jpeg", bytes(0xff, 0xd8, 0xff), 3))
        assertTrue(SharedMediaPolicy.hasExpectedSignature("image/png", bytes(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a), 8))
        assertTrue(SharedMediaPolicy.hasExpectedSignature("image/webp", "RIFF0000WEBP".toByteArray(), 12))
        assertTrue(SharedMediaPolicy.hasExpectedSignature("image/gif", "GIF89a".toByteArray(), 6))
        assertTrue(SharedMediaPolicy.hasExpectedSignature("video/mp4", "0000ftypisom".toByteArray(), 12))
        assertTrue(SharedMediaPolicy.hasExpectedSignature("video/webm", bytes(0x1a, 0x45, 0xdf, 0xa3), 4))
        assertFalse(SharedMediaPolicy.hasExpectedSignature("image/png", "not an image".toByteArray(), 12))
        assertFalse(SharedMediaPolicy.hasExpectedSignature("video/mp4", "plain text!".toByteArray(), 11))
        assertFalse(SharedMediaPolicy.hasExpectedSignature("image/jpeg", bytes(0xff, 0xd8), 2))
    }

    @Test fun enforcesTotalBatchStorageLimit() {
        assertTrue(SharedMediaPolicy.isAllowedBatchSize(1))
        assertTrue(SharedMediaPolicy.isAllowedBatchSize(SharedMediaPolicy.MAX_BATCH_BYTES))
        assertFalse(SharedMediaPolicy.isAllowedBatchSize(0))
        assertFalse(SharedMediaPolicy.isAllowedBatchSize(SharedMediaPolicy.MAX_BATCH_BYTES + 1))
    }
}
