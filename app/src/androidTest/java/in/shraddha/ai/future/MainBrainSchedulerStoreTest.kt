package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainBrainSchedulerStoreTest {
    @Test
    fun encryptedSnapshotSurvivesStoreRecreationAndFailsClosedForRunningWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val id = "instrumentation_${System.nanoTime()}"
        val source = listOf(
            SharedTaskScheduler.Snapshot(
                task = SharedTaskScheduler.Task(id, "Pending durable task", payload = "typed-payload"),
                state = SharedTaskScheduler.State.PENDING,
                submittedOrder = 1L,
                executionAttempts = 2
            ),
            SharedTaskScheduler.Snapshot(
                task = SharedTaskScheduler.Task("${id}_running", "Interrupted task"),
                state = SharedTaskScheduler.State.RUNNING,
                submittedOrder = 2L,
                executionAttempts = 1
            )
        )
        val firstStore = MainBrainSchedulerStore(context)
        firstStore.save(source)
        val restored = MainBrainSchedulerStore(context).load()

        assertEquals(2, restored.size)
        assertEquals(SharedTaskScheduler.State.PENDING, restored[0].state)
        assertEquals("typed-payload", restored[0].task.payload)
        assertEquals(2, restored[0].executionAttempts)
        assertEquals(SharedTaskScheduler.State.FAILED, restored[1].state)
        assertEquals(1, restored[1].executionAttempts)
        assertTrue(restored[1].error.orEmpty().contains("not replayed"))
    }
}
