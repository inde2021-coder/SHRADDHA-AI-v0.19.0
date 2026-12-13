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

    @Test fun requiresExplicitConfirmationForLongPressContextActions() {
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess("LONG_CLICK", "More options", "").risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess("long press", "फ़ाइल", "").risk)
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

    @Test fun dictatedMessageBodyWordsDoNotCreateUnrelatedDestructiveConfirmation() {
        assertEquals(OperatorSafetyPolicy.Risk.LOW,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send", "", "Please delete the old draft and send the final copy",
                explicitlyAuthorizedByUser = true, requiredContextText = "Rahul"
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Delete", "", "Please delete the old draft",
                explicitlyAuthorizedByUser = true, requiredContextText = "Rahul"
            ).risk)
    }

    @Test fun clearlyAuthorizedOneToOneSendButtonVariantsDoNotAskForRedundantApproval() {
        listOf("Send message now", "Send now", "अभी भेजें").forEach { label ->
            assertEquals(label, OperatorSafetyPolicy.Risk.LOW,
                OperatorSafetyPolicy.assess(
                    "CLICK_TEXT", label, "", "Hello Rahul",
                    explicitlyAuthorizedByUser = true, requiredContextText = "Rahul"
                ).risk)
        }
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Send message now to all", "", "Hello",
                explicitlyAuthorizedByUser = true, requiredContextText = "Rahul"
            ).risk)
    }

    @Test fun explicitlyRequestedLikeOnOneUniquePostDoesNotNeedRedundantApproval() {
        assertEquals(OperatorSafetyPolicy.Risk.LOW,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Like", "", "Unlike",
                explicitlyAuthorizedByUser = true, requiredContextText = "Reel by Rahul: sunset"
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Like", "", "Unlike",
                explicitlyAuthorizedByUser = true, requiredContextText = ""
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Like", "", "Unlike",
                explicitlyAuthorizedByUser = true, requiredContextText = "Everyone's feed"
            ).risk)
        assertEquals(OperatorSafetyPolicy.Risk.CONFIRM,
            OperatorSafetyPolicy.assess(
                "CLICK_TEXT", "Like", "", "Like",
                explicitlyAuthorizedByUser = true, requiredContextText = "Reel by Rahul: sunset"
            ).risk)
    }

    @Test fun requiresApprovalForPublicShareFollowAndCommentActions() {
        listOf("share", "follow", "comment").forEach { action ->
            assertEquals(action, OperatorSafetyPolicy.Risk.CONFIRM,
                OperatorSafetyPolicy.assess("CLICK_TEXT", action, "", "Completed").risk)
        }
    }


    @Test fun blocksUniversalSecretLabelsAddedByCommandJournal() {
        listOf("API key", "Access token", "Bearer token", "Refresh token", "Client secret", "Private key", "Seed phrase", "MFA", "Bank account", "Payment account", "Card number", "Wallet", "खाता संख्या", "यूपीआई", "बैंक", "वॉलेट", "गुप्त कोड").forEach { label ->
            assertEquals(label, OperatorSafetyPolicy.Risk.BLOCK,
                OperatorSafetyPolicy.assess("TYPE", label, "example-value").risk)
        }
    }

    @Test fun blocksAdditionalFinancialAndIdentitySecrets() {
        listOf("Routing number", "Sort code", "IBAN", "SWIFT code", "IFSC", "Aadhaar", "PAN number", "Passport number", "Security answer", "Recovery key", "आधार", "पैन नंबर", "पासपोर्ट").forEach { label ->
            assertEquals(label, OperatorSafetyPolicy.Risk.BLOCK,
                OperatorSafetyPolicy.assess("TYPE", label, "sample-value").risk)
        }
    }

    @Test fun blocksBidiAndFormatControlObfuscationOfSecretLabels() {
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "Pass\u202Eword", "sample").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "A\u2066PI key", "sample").risk)
    }

    @Test fun blocksGenericCodeFieldLabelsEvenWithoutAValue() {
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK, OperatorSafetyPolicy.assess("TYPE", "Code", "").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK, OperatorSafetyPolicy.assess("TYPE", "Verification Code", "").risk)
    }
    @Test fun rejectsMultipleRecipientsAcrossEnglishHindiAndMarathi() {
        listOf("Rahul and Sita", "Rahul, Sita", "Rahul / Sita", "Rahul & Sita",
            "राम और सीता", "राम आणि सीता", "सर्वांना", "सर्वांना टीम").forEach { recipient ->
            assertEquals(recipient, OperatorSafetyPolicy.Risk.CONFIRM,
                OperatorSafetyPolicy.assess("CLICK_TEXT", "Send", "", "Hello",
                    explicitlyAuthorizedByUser = true, requiredContextText = recipient).risk)
        }
    }
    @Test fun keepsLikeAndMarathiShareActionsBehindConfirmation() {
        listOf("like", "लाइक", "पाठवा", "पुष्टी करा", "भरणा", "खरेदी", "सामायिक करा").forEach { action ->
            assertEquals(action, OperatorSafetyPolicy.Risk.CONFIRM,
                OperatorSafetyPolicy.assess("CLICK_TEXT", action, "", "Done").risk)
        }
    }

    @Test fun rejectsOversizedInputsAndHiddenFormatControlsBeforeNormalization() {
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "Title", "safe\u202Ehidden").risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "Title", "x".repeat(2_001)).risk)
        assertEquals(OperatorSafetyPolicy.Risk.BLOCK,
            OperatorSafetyPolicy.assess("TYPE", "Title\u2066", "safe").risk)
    }

}
