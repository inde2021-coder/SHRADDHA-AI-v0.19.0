package `in`.shraddha.ai.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryPickerAckPolicyTest {
    @Test
    fun acceptsOnlyExactPendingRequestAndPeer() {
        val id = "a1b2c3d4e5f6478899aabbccddeeff00"
        assertTrue(RecoveryPickerAckPolicy.matches(id, "windows-peer", id, "windows-peer"))
        assertFalse(RecoveryPickerAckPolicy.matches(id, "windows-peer", id, "other-peer"))
        assertFalse(RecoveryPickerAckPolicy.matches(id, "windows-peer", "ffeeddccbbaa99887766554433221100", "windows-peer"))
    }

    @Test
    fun rejectsMalformedOrMissingCorrelationValues() {
        assertFalse(RecoveryPickerAckPolicy.matches("short", "windows-peer", "short", "windows-peer"))
        assertFalse(RecoveryPickerAckPolicy.matches("a1b2c3d4e5f6478899aabbccddeeff00", "", "a1b2c3d4e5f6478899aabbccddeeff00", ""))
    }
}
