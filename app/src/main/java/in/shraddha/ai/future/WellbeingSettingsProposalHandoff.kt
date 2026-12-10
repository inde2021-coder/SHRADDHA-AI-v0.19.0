package `in`.shraddha.ai.future

import androidx.compose.runtime.mutableStateOf

/**
 * In-memory, one-shot proposal from a mutually verified paired device.
 * Receiving a proposal never changes local caller consent or enables calling.
 */
object WellbeingSettingsProposalHandoff {
    data class Proposal(
        val sourceDeviceId: String,
        val proposalId: String,
        val primaryNumber: String,
        val alternateNumber: String,
        val thresholdHours: Int,
        val quietStartMinutes: Int,
        val quietEndMinutes: Int,
        val createdAt: Long
    )

    val pendingProposal = mutableStateOf<Proposal?>(null)
    val openSettings = mutableStateOf(false)
    private val seenProposalIds = LinkedHashMap<String, Long>()

    @Synchronized
    fun offer(proposal: Proposal): Boolean {
        val age = System.currentTimeMillis() - proposal.createdAt
        if (!WellbeingCheckInPolicy.isValidDeviceId(proposal.sourceDeviceId) ||
            !proposal.proposalId.matches(Regex("[A-Za-z0-9_-]{12,64}")) ||
            age !in 0L..120_000L ||
            !WellbeingCheckInPolicy.validPhoneNumber(proposal.primaryNumber) ||
            (proposal.alternateNumber.isNotBlank() && !WellbeingCheckInPolicy.validPhoneNumber(proposal.alternateNumber)) ||
            proposal.thresholdHours !in 24..720 ||
            proposal.quietStartMinutes !in 0..1439 ||
            proposal.quietEndMinutes !in 0..1439) return false
        synchronized(seenProposalIds) {
            val now = System.currentTimeMillis()
            val iterator = seenProposalIds.entries.iterator()
            while (iterator.hasNext()) {
                if (now - iterator.next().value > 10 * 60_000L) iterator.remove()
            }
            if (proposal.proposalId in seenProposalIds) return false
            if (seenProposalIds.size >= 128) seenProposalIds.remove(seenProposalIds.keys.first())
            seenProposalIds[proposal.proposalId] = now
        }
        pendingProposal.value = proposal
        return true
    }

    fun clear() {
        pendingProposal.value = null
        openSettings.value = false
    }
}
