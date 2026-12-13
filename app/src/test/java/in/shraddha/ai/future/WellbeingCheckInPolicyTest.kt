package `in`.shraddha.ai.future

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WellbeingCheckInPolicyTest {
    @Test fun optInMustBeEnabled() {
        assertEquals(
            WellbeingCheckInPolicy.Decision.DISABLED,
            WellbeingCheckInPolicy.evaluate(false, 1L, 10_000_000L)
        )
    }

    @Test fun waitsForFortyEightHoursOfInactivity() {
        val last = 1_000_000L
        assertEquals(
            WellbeingCheckInPolicy.Decision.NOT_DUE,
            WellbeingCheckInPolicy.evaluate(true, last, last + 47L * 60L * 60L * 1000L)
        )
        assertEquals(
            WellbeingCheckInPolicy.Decision.READY,
            WellbeingCheckInPolicy.evaluate(true, last, last + 48L * 60L * 60L * 1000L)
        )
    }

    @Test fun quietHoursAndDailyLimitSuppressPrompt() {
        val last = 1_000_000L
        val now = last + 49L * 60L * 60L * 1000L
        assertEquals(WellbeingCheckInPolicy.Decision.QUIET_HOURS,
            WellbeingCheckInPolicy.evaluate(true, last, now, quietHours = true))
        assertEquals(WellbeingCheckInPolicy.Decision.DAILY_LIMIT,
            WellbeingCheckInPolicy.evaluate(true, last, now, promptsToday = 1))
    }

    @Test fun clockRollbackFailsClosed() {
        assertEquals(WellbeingCheckInPolicy.Decision.CLOCK_INVALID,
            WellbeingCheckInPolicy.evaluate(true, 10_000L, 9_000L))
    }

    @Test fun latestActivityAggregatesLocalAndAllPairedPhones() {
        val local = 1_000L
        val peerActivity = listOf(2_000L, 1_500L, 900L)
        assertEquals(2_000L, WellbeingCheckInPolicy.latestActivityAt(local, peerActivity))
        assertEquals(local, WellbeingCheckInPolicy.latestActivityAt(local, emptyList()))
    }

    @Test fun pairedDeviceIdentifiersMustBeBoundedAndUnambiguous() {
        assertTrue(WellbeingCheckInPolicy.isValidDeviceId("phone_A123456"))
        assertFalse(WellbeingCheckInPolicy.isValidDeviceId(""))
        assertFalse(WellbeingCheckInPolicy.isValidDeviceId("short"))
        assertFalse(WellbeingCheckInPolicy.isValidDeviceId("device id with spaces"))
    }

    @Test fun onlyExplicitlySelectedCallerDeviceMayPrompt() {
        assertTrue(WellbeingCheckInPolicy.isAuthorizedCallerDevice("phone_A123456", "phone_A123456"))
        assertFalse(WellbeingCheckInPolicy.isAuthorizedCallerDevice("", "phone_A123456"))
        assertFalse(WellbeingCheckInPolicy.isAuthorizedCallerDevice("phone_A123456", "phone_B123456"))
        assertFalse(WellbeingCheckInPolicy.isAuthorizedCallerDevice("bad", "bad"))
    }

    @Test fun quietTimeInputMustBeValidTwentyFourHourTime() {
        assertEquals(1350, WellbeingCheckInPolicy.parseQuietTime("22:30"))
        assertEquals(420, WellbeingCheckInPolicy.parseQuietTime("07:00"))
        assertEquals(null, WellbeingCheckInPolicy.parseQuietTime("25:00"))
        assertEquals(null, WellbeingCheckInPolicy.parseQuietTime("7:00"))
    }

    @Test fun validatesPrimaryAndAlternateNumbersWithoutGuessing() {
        assertTrue(WellbeingCheckInPolicy.validPhoneNumber("+919876543210"))
        assertFalse(WellbeingCheckInPolicy.validPhoneNumber("123"))
        assertFalse(WellbeingCheckInPolicy.validPhoneNumber("call Ravi"))
        assertFalse(WellbeingCheckInPolicy.validPhoneNumber("abc1234567"))
        assertFalse(WellbeingCheckInPolicy.validPhoneNumber("++919876543210"))
        assertTrue(WellbeingCheckInPolicy.validPhoneNumber("+91 98765-43210"))
    }

    @Test fun quietHoursSupportMidnightWrap() {
        assertTrue(WellbeingCheckInPolicy.quietHoursContains(23 * 60, 22 * 60, 7 * 60))
        assertTrue(WellbeingCheckInPolicy.quietHoursContains(6 * 60, 22 * 60, 7 * 60))
        assertFalse(WellbeingCheckInPolicy.quietHoursContains(12 * 60, 22 * 60, 7 * 60))
    }
}
