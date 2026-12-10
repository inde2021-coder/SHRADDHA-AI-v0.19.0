package `in`.shraddha.ai.future

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WellbeingSettingsProposalHandoffTest {
    private fun proposal(
        source: String = "paired_A123456",
        createdAt: Long = System.currentTimeMillis()
    ) = WellbeingSettingsProposalHandoff.Proposal(
        sourceDeviceId = source,
        proposalId = "proposal_${System.nanoTime()}",
        primaryNumber = "+919876543210",
        alternateNumber = "",
        thresholdHours = 48,
        quietStartMinutes = 22 * 60,
        quietEndMinutes = 7 * 60,
        createdAt = createdAt
    )

    @Test
    fun acceptsFreshValidatedProposalAndClearsIt() {
        WellbeingSettingsProposalHandoff.clear()
        assertTrue(WellbeingSettingsProposalHandoff.offer(proposal()))
        assertTrue(WellbeingSettingsProposalHandoff.pendingProposal.value != null)
        WellbeingSettingsProposalHandoff.clear()
        assertNull(WellbeingSettingsProposalHandoff.pendingProposal.value)
    }

    @Test
    fun rejectsInvalidSourceAndExpiredProposal() {
        WellbeingSettingsProposalHandoff.clear()
        assertFalse(WellbeingSettingsProposalHandoff.offer(proposal(source = "bad")))
        assertFalse(
            WellbeingSettingsProposalHandoff.offer(
                proposal(createdAt = System.currentTimeMillis() - 120_001L)
            )
        )
        assertNull(WellbeingSettingsProposalHandoff.pendingProposal.value)
    }

    @Test
    fun rejectsReplayedProposalId() {
        WellbeingSettingsProposalHandoff.clear()
        val first = proposal().copy(proposalId = "proposal_replay_12345")
        assertTrue(WellbeingSettingsProposalHandoff.offer(first))
        WellbeingSettingsProposalHandoff.clear()
        assertFalse(WellbeingSettingsProposalHandoff.offer(first))
        assertNull(WellbeingSettingsProposalHandoff.pendingProposal.value)
    }

    @Test
    fun rejectsInvalidPhoneAndOutOfRangeThreshold() {
        WellbeingSettingsProposalHandoff.clear()
        val invalidPhone = proposal().copy(primaryNumber = "not a phone")
        assertFalse(WellbeingSettingsProposalHandoff.offer(invalidPhone))
        val invalidThreshold = proposal().copy(thresholdHours = 23)
        assertFalse(WellbeingSettingsProposalHandoff.offer(invalidThreshold))
        assertNull(WellbeingSettingsProposalHandoff.pendingProposal.value)
    }
}
