package `in`.shraddha.ai.operator

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class OperatorEnginePauseResumeTest {
    @Test fun pausedExecutionWaitsUntilResumeBeforeStartingTheNextStep() {
        val engine = OperatorEngine(emit = {})
        engine.pause()
        val finished = CountDownLatch(1)
        val allowed = AtomicBoolean(false)
        val worker = Thread {
            allowed.set(engine.awaitResumeOrCancel())
            finished.countDown()
        }
        worker.start()

        assertFalse("A paused workflow must not pass its execution gate", finished.await(100, TimeUnit.MILLISECONDS))
        engine.resume()
        assertTrue("Resume must release the waiting workflow", finished.await(2, TimeUnit.SECONDS))
        assertTrue(allowed.get())
        worker.join(2_000)
        assertFalse(worker.isAlive)
    }

    @Test fun cancelWhilePausedReleasesTheGateWithoutAuthorizingExecution() {
        val engine = OperatorEngine(emit = {})
        engine.pause()
        val finished = CountDownLatch(1)
        val allowed = AtomicBoolean(true)
        val worker = Thread {
            allowed.set(engine.awaitResumeOrCancel())
            finished.countDown()
        }
        worker.start()

        assertFalse(finished.await(100, TimeUnit.MILLISECONDS))
        engine.cancel()
        assertTrue("Cancel must wake the paused workflow", finished.await(2, TimeUnit.SECONDS))
        assertFalse(allowed.get())
        worker.join(2_000)
        assertFalse(worker.isAlive)
    }
}
