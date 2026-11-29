package com.Lia.assistant.agent.social

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialShareHandoffTest {
    @Test fun handoffExposesOnlyExistingPrivateInboxFilesAndConsumesOnce() {
        val first = File.createTempFile("shraddha-share-", ".jpg")
        val second = File.createTempFile("shraddha-share-", ".mp4")
        val missing = File(first.parentFile, "missing-shraddha-share-${System.nanoTime()}.png")
        try {
            SocialShareHandoff.requestPublisher(listOf(first, missing, second))
            assertTrue(SocialShareHandoff.openPublisher)
            assertEquals(2, SocialShareHandoff.pendingPaths.size)
            SocialShareHandoff.consumePublisherRequest()
            assertFalse(SocialShareHandoff.openPublisher)
            val consumed = SocialShareHandoff.consumeFiles()
            assertEquals(listOf(first.absolutePath, second.absolutePath), consumed.map { it.absolutePath })
            assertTrue(SocialShareHandoff.pendingPaths.isEmpty())
            assertTrue(SocialShareHandoff.consumeFiles().isEmpty())
        } finally {
            first.delete()
            second.delete()
            SocialShareHandoff.consumePublisherRequest()
            SocialShareHandoff.consumeFiles()
        }
    }
}
