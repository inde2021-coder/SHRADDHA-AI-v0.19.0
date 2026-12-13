package `in`.shraddha.ai.operator.learning

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-use start/stop gate for a learned workflow runner.
 *
 * A stop can arrive after the runner is attached to its owner but before run() is entered.
 * The gate preserves that stop instead of allowing run startup to reset it.
 */
internal class WorkflowRunGate {
    private val started = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)

    fun requestStop() {
        stopRequested.set(true)
    }

    fun begin(): Boolean {
        if (!started.compareAndSet(false, true)) return false
        return !stopRequested.get()
    }

    fun isStopRequested(): Boolean = stopRequested.get()
}
