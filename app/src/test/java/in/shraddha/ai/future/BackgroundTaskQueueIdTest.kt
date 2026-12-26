package `in`.shraddha.ai.future

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackgroundTaskQueueIdTest {
    @Test fun outputLanguageIsNormalizedAndRestrictedToSupportedOptions() {
        assertEquals("AUTO", BackgroundTaskQueue.normalizeOutputLanguage(" auto "))
        assertEquals("HI", BackgroundTaskQueue.normalizeOutputLanguage("hi"))
        assertEquals("EN", BackgroundTaskQueue.normalizeOutputLanguage("En"))
        assertEquals("MR", BackgroundTaskQueue.normalizeOutputLanguage("mr"))
        assertEquals("SA", BackgroundTaskQueue.normalizeOutputLanguage("sa"))
    }

    @Test fun unsupportedOutputLanguageIsRejectedBeforeQueueing() {
        val result = runCatching { BackgroundTaskQueue.normalizeOutputLanguage("PAWARI") }
        assertEquals(true, result.isFailure)
    }
    @Test fun schedulerTaskIdRoundTripsToStablePublicHandoffIdentity() {
        val original = UUID.fromString("a17d8e2b-3f4c-4a5b-9c6d-7e8f9012abcd")
        val schedulerId = BackgroundTaskQueue.schedulerTaskId(original)

        assertEquals("bg_a17d8e2b3f4c4a5b9c6d7e8f9012abcd", schedulerId)
        assertEquals(original, BackgroundTaskQueue.workIdFromSchedulerTaskId(schedulerId))
        assertEquals(original, BackgroundTaskQueue.workIdFromSchedulerTaskId(schedulerId))
    }

    @Test fun malformedOrForeignSchedulerIdsCannotBecomeWorkIds() {
        assertNull(BackgroundTaskQueue.workIdFromSchedulerTaskId("voice_0123456789abcdef0123456789abcdef"))
        assertNull(BackgroundTaskQueue.workIdFromSchedulerTaskId("bg_0123456789abcdef"))
        assertNull(BackgroundTaskQueue.workIdFromSchedulerTaskId("bg_zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"))
    }

    @Test fun differentTaskIdsProduceDifferentPublicHandoffIdentities() {
        val first = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val second = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")

        val firstWorkId = BackgroundTaskQueue.workIdFromSchedulerTaskId(
            BackgroundTaskQueue.schedulerTaskId(first)
        )
        val secondWorkId = BackgroundTaskQueue.workIdFromSchedulerTaskId(
            BackgroundTaskQueue.schedulerTaskId(second)
        )

        assertEquals(first, firstWorkId)
        assertEquals(second, secondWorkId)
        assertEquals(false, firstWorkId == secondWorkId)
    }
}
