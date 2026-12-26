package `in`.shraddha.ai.operator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandExecutionJournalStartupTest {
    @Test fun successfulPersistenceDoesNotReleaseAdaptersWhileAnActionIsUnresolved() {
        assertFalse(
            CommandExecutionJournalStartup
                .isSafeToStart(recoveryPersisted = true, hasUnresolvedSideEffects = true)
        )
    }

    @Test fun adaptersStartOnlyAfterSuccessfulRecoveryAndNoUnresolvedActions() {
        assertTrue(
            `in`.shraddha.ai.operator.CommandExecutionJournalStartup
                .isSafeToStart(recoveryPersisted = true, hasUnresolvedSideEffects = false)
        )
        assertFalse(
            `in`.shraddha.ai.operator.CommandExecutionJournalStartup
                .isSafeToStart(recoveryPersisted = false, hasUnresolvedSideEffects = false)
        )
    }
}
