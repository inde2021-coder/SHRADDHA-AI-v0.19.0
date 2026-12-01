package `in`.shraddha.ai.operator.security

import org.junit.Assert.assertEquals
import org.junit.Test

class OperatorSafetyPolicyTest {
    @Test fun blocksPasswordAndOtpTargets() {
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "Password field", "not-a-real-secret").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "सत्यापन ओटीपी", "123456").risk)
    }

    @Test fun blocksPaymentSecurityFields() {
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "UPI PIN", "1234").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "CVV", "123").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "बँक खाते", "123456").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "पेमेंट PIN", "1234").risk)
    }

    @Test fun requiresConfirmationForExternalSideEffects() {
        listOf("send", "pay", "transfer", "purchase", "publish", "पेमेंट", "पैसे पाठवा", "खरेदी").forEach { action ->
            assertEquals(action, OperatorSafetyPolicy.Risk.CONFIRM,
                OperatorSafetyPolicy.assess(action, "primary action", "").risk)
        }
    }

    @Test fun blocksSecuritySettingChanges() {
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("open", "Accessibility settings", "").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("install apk", "unknown sources", "").risk)
    }

    @Test fun allowsOrdinaryNavigation() {
        assertEquals(OperatorSafetyPolicy.Risk.LOW,
            OperatorSafetyPolicy.assess("scroll", "message list", "").risk)
    }

    @Test fun blocksUnicodeCompatibilityAndZeroWidthObfuscation() {
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "Ｐａｓｓｗｏｒｄ", "sample").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "O\u200BT\u200BP", "123456").risk)
    }

    @Test fun blocksSeparatedHindiAndEnglishSecretLabels() {
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "O T P", "123456").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "ओ टी पी", "123456").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "P I N", "1234").risk)
    }

    @Test fun doesNotTreatOrdinaryWordsContainingSecretFragmentsAsSecrets() {
        assertEquals(OperatorSafetyPolicy.Risk.LOW,
            OperatorSafetyPolicy.assess("open", "Shipping history", "").risk)
    }


    @Test fun blocksAlternateOneTimeCodeLabelsAndSensitivePostconditions() {
        assertEquals("generic Code label", OperatorSafetyPolicy.Risk.BLOCK, OperatorSafetyPolicy.assess("TYPE", "Code", "123456", "Enter one time code").risk)
        assertEquals("one-time password postcondition", OperatorSafetyPolicy.Risk.BLOCK, OperatorSafetyPolicy.assess("CLICK", "Continue", "", "Enter one-time password").risk)
        assertEquals("verification code postcondition", OperatorSafetyPolicy.Risk.BLOCK, OperatorSafetyPolicy.assess("CLICK", "Continue", "", "Verification code").risk)
        assertEquals("UPI account number postcondition", OperatorSafetyPolicy.Risk.BLOCK, OperatorSafetyPolicy.assess("TYPE", "Field", "", "UPI account number").risk)
    }

    @Test fun oneToOneSendSkipsExtraPromptOnlyWithExplicitIntentAndRecipientContext() {
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess("CLICK_TEXT", "Send", "", "Hello").risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send", "", "Hello", explicitlyAuthorizedByUser = true
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.LOW,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send", "", "Hello",
                explicitlyAuthorizedByUser = true, requiredContextText = "Rahul"
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send to all", "", "Hello",
                explicitlyAuthorizedByUser = true, requiredContextText = "Rahul"
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send", "", "Hello",
                explicitlyAuthorizedByUser = true, requiredContextText = ""
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "OPEN_APP", "Send", "", "Hello",
                explicitlyAuthorizedByUser = true, requiredContextText = "Rahul"
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send", "", "Hello",
                explicitlyAuthorizedByUser = true, requiredContextText = "Everyone"
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send", "", "Hello",
                explicitlyAuthorizedByUser = true, requiredContextText = "Alice and Bob"
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send", "", "Hello",
                explicitlyAuthorizedByUser = true, requiredContextText = "राधा और मोहन"
            ).risk)
    }

    @Test fun requiresApprovalForPublicShareFollowAndCommentActions() {
        listOf("share", "follow", "comment").forEach { action ->
            assertEquals(action, OperatorSafetyPolicy.Risk.CONFIRM,
                OperatorSafetyPolicy.assess("CLICK_TEXT", action, "", "Completed").risk)
        }
    }

}
