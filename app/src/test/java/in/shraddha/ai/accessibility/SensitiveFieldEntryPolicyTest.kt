package `in`.shraddha.ai.accessibility

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveFieldEntryPolicyTest {
    @Test fun acceptsInstalledPackageShapeAndBoundedLabel() {
        assertTrue(SensitiveFieldEntryPolicy.isValidPackageName("com.example.bank"))
        assertTrue(SensitiveFieldEntryPolicy.isValidTargetLabel("One-time code"))
        assertTrue(SensitiveFieldEntryPolicy.isValidSecretLength(6))
    }

    @Test fun rejectsMalformedPackageAndUnboundedOrControlLabels() {
        assertFalse(SensitiveFieldEntryPolicy.isValidPackageName("com"))
        assertFalse(SensitiveFieldEntryPolicy.isValidPackageName("../com.example.app"))
        assertFalse(SensitiveFieldEntryPolicy.isValidPackageName("com.1example.app"))
        assertFalse(SensitiveFieldEntryPolicy.isValidPackageName("_hidden.example.app"))
        assertFalse(SensitiveFieldEntryPolicy.isValidPackageName("com.${"a".repeat(64)}.app"))
        assertFalse(SensitiveFieldEntryPolicy.isValidPackageName("a".repeat(256)))
        assertFalse(SensitiveFieldEntryPolicy.isValidTargetLabel(" "))
        assertFalse(SensitiveFieldEntryPolicy.isValidTargetLabel("OTP\nfield"))
        assertFalse(SensitiveFieldEntryPolicy.isValidSecretLength(0))
        assertFalse(SensitiveFieldEntryPolicy.isValidSecretLength(513))
    }

    @Test fun oneTimeSecretsRejectControlAndBidiCharacters() {
        assertTrue(SensitiveFieldEntryPolicy.isValidSecret("P@ssw0rd!23".toCharArray()))
        assertFalse(SensitiveFieldEntryPolicy.isValidSecret("secret\nvalue".toCharArray()))
        assertFalse(SensitiveFieldEntryPolicy.isValidSecret("secret\u202Evalue".toCharArray()))
        assertFalse(SensitiveFieldEntryPolicy.isValidSecret(CharArray(513) { 'x' }))
    }

    @Test fun handoffOnlyRunsForExactForegroundPackageBeforeExpiry() {
        assertTrue(SensitiveFieldEntryPolicy.shouldAttempt(
            "com.example.bank", "com.example.bank", "com.example.bank", 2_000L, 1_999L
        ))
        assertFalse(SensitiveFieldEntryPolicy.shouldAttempt(
            "com.example.other", "com.example.bank", "com.example.bank", 2_000L, 1_999L
        ))
        assertFalse(SensitiveFieldEntryPolicy.shouldAttempt(
            "com.example.bank", "com.example.other", "com.example.bank", 2_000L, 1_999L
        ))
        assertFalse(SensitiveFieldEntryPolicy.shouldAttempt(
            "com.example.bank", "com.example.bank", "com.example.bank", 2_000L, 2_000L
        ))
    }
    @Test
    fun targetLabelsRejectUnicodeFormatControls() {
        assertFalse(SensitiveFieldEntryPolicy.isValidTargetLabel("Password\u202E"))
        assertFalse(SensitiveFieldEntryPolicy.isValidTargetLabel("Bank\u2066account"))
        assertTrue(SensitiveFieldEntryPolicy.isValidTargetLabel("Password field"))
    }

}
