package com.Lia.assistant.agent.social

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialShareHandoffTest {
    @Test fun handoffExposesOnlyExistingPrivateInboxFilesAndConsumesOnce() {
        val directory = kotlin.io.path.createTempDirectory("shraddha-share-test").toFile()
        val inboxRoot = File(directory, "SharedInbox").apply { mkdirs() }
        val first = File.createTempFile("share_", ".jpg", inboxRoot).apply { writeBytes(byteArrayOf(1)) }
        val second = File.createTempFile("share_", ".mp4", inboxRoot).apply { writeBytes(byteArrayOf(2)) }
        val missing = File(inboxRoot, "missing-shraddha-share-${System.nanoTime()}.png")
        try {
            SocialShareHandoff.requestPublisher(listOf(first, missing, second), inboxRoot)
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
            directory.deleteRecursively()
            SocialShareHandoff.consumePublisherRequest()
            SocialShareHandoff.consumeFiles()
        }
    }
}
