package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthenticationScreenPolicyTest {
    @Test fun detectsPasswordLoginScreenWithoutReadingFieldContents() {
        assertTrue(AuthenticationScreenPolicy.requiresManualSignIn(
            visibleNonEditableText = listOf("Welcome back", "Sign in to continue"),
            hasPasswordField = true,
            editableFieldLabels = listOf("email address", "password")
        ))
    }

    @Test fun detectsOtpVerificationScreen() {
        assertTrue(AuthenticationScreenPolicy.requiresManualSignIn(
            visibleNonEditableText = listOf("Verify your identity", "Enter verification code"),
            hasPasswordField = false,
            editableFieldLabels = listOf("One-time code")
        ))
    }

    @Test fun doesNotPauseOrdinaryScreensWithGenericPasswordMention() {
        assertFalse(AuthenticationScreenPolicy.requiresManualSignIn(
            visibleNonEditableText = listOf("Password settings", "Change your password later"),
            hasPasswordField = false,
            editableFieldLabels = listOf("Search")
        ))
    }

    @Test fun doesNotTreatOrdinaryFormAsAuthenticationWithoutSignInPrompt() {
        assertFalse(AuthenticationScreenPolicy.requiresManualSignIn(
            visibleNonEditableText = listOf("Add customer", "Contact details"),
            hasPasswordField = false,
            editableFieldLabels = listOf("Email", "Phone number")
        ))
    }
}
