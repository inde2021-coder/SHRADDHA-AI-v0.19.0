package `in`.shraddha.ai.operator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperatorEnginePauseTest {
    @Test fun pauseAndResumeToggleTheCooperativeGate() {
        val engine = OperatorEngine(emit = { })

        engine.pause()
        assertTrue(engine.isPaused())

        engine.resume()
        assertFalse(engine.isPaused())
    }

    @Test fun cancelReleasesAPausedEngineAndCannotBeUndoneByResume() {
        val states = mutableListOf<OperatorTaskState>()
        val engine = OperatorEngine(emit = { states += it.state })

        engine.pause()
        assertTrue(engine.isPaused())

        engine.cancel()
        assertFalse(engine.isPaused())
        assertTrue(engine.isCancelled())
        engine.resume()

        assertFalse(engine.isPaused())
        assertTrue(engine.isCancelled())
        assertEquals(OperatorTaskState.CANCELLED, states.last())
    }
}
