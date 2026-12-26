package `in`.shraddha.ai.operator.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileMoveRecoveryPolicyTest {
    @Test fun copyFailureRollsBackPartialDestinationFiles() {
        assertTrue(FileMoveRecoveryPolicy.shouldRollbackDestinationCopies(
            isMove = false, sourceDeletionStarted = false
        ))
    }

    @Test fun moveFailureBeforeSourceDeletionRollsBackPartialDestinationFiles() {
        assertTrue(FileMoveRecoveryPolicy.shouldRollbackDestinationCopies(
            isMove = true, sourceDeletionStarted = false
        ))
    }

    @Test fun moveFailureAfterSourceDeletionStartsPreservesDestinationCopies() {
        assertFalse(FileMoveRecoveryPolicy.shouldRollbackDestinationCopies(
            isMove = true, sourceDeletionStarted = true
        ))
    }
}
