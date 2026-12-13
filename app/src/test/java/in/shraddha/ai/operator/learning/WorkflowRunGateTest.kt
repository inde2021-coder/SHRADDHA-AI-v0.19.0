package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowRunGateTest {
    @Test fun stopBeforeWorkerStartsPreventsRun() {
        val gate = WorkflowRunGate()
        gate.requestStop()
        assertFalse(gate.begin())
        assertTrue(gate.isStopRequested())
    }

    @Test fun runnerCanBeginOnlyOnce() {
        val gate = WorkflowRunGate()
        assertTrue(gate.begin())
        assertFalse(gate.begin())
    }

    @Test fun stopAfterBeginIsVisibleAtTheNextSafeBoundary() {
        val gate = WorkflowRunGate()
        assertTrue(gate.begin())
        gate.requestStop()
        assertTrue(gate.isStopRequested())
        assertFalse(gate.begin())
    }
}
