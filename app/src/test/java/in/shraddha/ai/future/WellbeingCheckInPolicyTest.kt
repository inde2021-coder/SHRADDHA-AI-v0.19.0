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

    @Test fun onlyExplicitlySelectedCallerDeviceMayPrompt() {
        assertTrue(WellbeingCheckInPolicy.isAuthorizedCallerDevice("phone_A123456", "phone_A123456"))
        assertFalse(WellbeingCheckInPolicy.isAuthorizedCallerDevice("", "phone_A123456"))
        assertFalse(WellbeingCheckInPolicy.isAuthorizedCallerDevice("phone_A123456", "phone_B123456"))
        assertFalse(WellbeingCheckInPolicy.isAuthorizedCallerDevice("bad", "bad"))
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

    @Test fun selfCallPreventionUsesOnlyExactNormalizedDigits() {
        assertTrue(WellbeingCheckInPolicy.isSamePhoneNumber("+91 98765-43210", "+919876543210"))
        assertFalse(WellbeingCheckInPolicy.isSamePhoneNumber("+919876543210", "+919876543211"))
        assertFalse(WellbeingCheckInPolicy.isSamePhoneNumber("123", "123"))
    }

    @Test fun destinationsPreservePriorityRequireConfirmationAndExcludeSelfCalls() {
        assertEquals(
            listOf("+919876543211"),
            WellbeingCheckInPolicy.eligibleDestinations(
                primary = "+919876543210",
                primaryConfirmed = true,
                alternate = "+919876543211",
                alternateConfirmed = true,
                callerSimNumber = "+91 98765-43210"
            )
        )
        assertTrue(
            WellbeingCheckInPolicy.eligibleDestinations(
                primary = "+919876543210",
                primaryConfirmed = false,
                alternate = "",
                alternateConfirmed = false,
                callerSimNumber = ""
            ).isEmpty()
        )
    }
}
