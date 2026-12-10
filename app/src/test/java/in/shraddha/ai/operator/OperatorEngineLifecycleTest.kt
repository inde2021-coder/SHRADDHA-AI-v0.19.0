package `in`.shraddha.ai.operator

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class OperatorEngineLifecycleTest {
    @Test fun pausedTaskDoesNotPassExecutionGateUntilResumed() {
        val engine = OperatorEngine(emit = {})
        engine.pause()
        assertTrue(engine.isPaused())

        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val allowed = AtomicBoolean(false)
        val worker = Thread {
            started.countDown()
            allowed.set(engine.awaitResumeOrCancel())
            finished.countDown()
        }
        worker.start()

        assertTrue(started.await(1, TimeUnit.SECONDS))
        assertFalse("paused task must remain blocked", finished.await(100, TimeUnit.MILLISECONDS))
        engine.resume()
        assertTrue("resume must release the execution gate", finished.await(1, TimeUnit.SECONDS))
        worker.join(1_000)

        assertTrue(allowed.get())
        assertFalse(engine.isPaused())
        assertFalse(engine.isCancelled())
    }

    @Test fun cancelWhilePausedWakesTaskAndPreventsNextStep() {
        val engine = OperatorEngine(emit = {})
        engine.pause()

        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val allowed = AtomicBoolean(true)
        val worker = Thread {
            started.countDown()
            allowed.set(engine.awaitResumeOrCancel())
            finished.countDown()
        }
        worker.start()

        assertTrue(started.await(1, TimeUnit.SECONDS))
        assertFalse("paused task must remain blocked before cancel", finished.await(100, TimeUnit.MILLISECONDS))
        engine.cancel()
        assertTrue("cancel must wake the paused task", finished.await(1, TimeUnit.SECONDS))
        worker.join(1_000)

        assertFalse(allowed.get())
        assertTrue(engine.isCancelled())
        assertFalse(engine.isPaused())
    }

    @Test fun cancellingBeforePauseCannotBeReversedByResume() {
        val engine = OperatorEngine(emit = {})
        engine.cancel()
        engine.pause()
        engine.resume()

        assertTrue(engine.isCancelled())
        assertFalse(engine.awaitResumeOrCancel())
    }
}
