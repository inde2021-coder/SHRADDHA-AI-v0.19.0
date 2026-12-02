package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class UnifiedCommandIntentRouterTest {
    @Test fun classifiesHindiAkkpsSubmitWithoutExecutingIt() {
        val result = UnifiedCommandIntentRouter.classify("AKKPS में किसान का रिकॉर्ड submit करो")
        assertEquals(UnifiedCommandDomain.AKKPS, result.domain)
        assertEquals(UnifiedCommandAction.SUBMIT, result.action)
        assertFalse(result.needsClarification)
        assertTrue(result.requiresHighImpactApproval)
        assertEquals("AKKPS में किसान का रिकॉर्ड submit करो", result.originalCommand)
    }

    @Test fun classifiesEnglishPcFileDownload() {
        val result = UnifiedCommandIntentRouter.classify("Download the file on my Windows PC")
        assertEquals(UnifiedCommandDomain.PC, result.domain)
        assertEquals(UnifiedCommandAction.DOWNLOAD, result.action)
        assertFalse(result.needsClarification)
    }

    @Test fun marksMissingDomainOrActionForClarification() {
        val noDomain = UnifiedCommandIntentRouter.classify("send this now")
        assertEquals(UnifiedCommandDomain.UNKNOWN, noDomain.domain)
        assertEquals(UnifiedCommandAction.SEND, noDomain.action)
        assertTrue(noDomain.needsClarification)

        val noAction = UnifiedCommandIntentRouter.classify("open WhatsApp")
        assertEquals(UnifiedCommandDomain.WHATSAPP, noAction.domain)
        assertEquals(UnifiedCommandAction.OPEN, noAction.action)
        assertFalse(noAction.needsClarification)
    }

    @Test fun routesGmailAndOutlookAsEmailServices() {
        assertEquals(
            UnifiedCommandDomain.EMAIL,
            UnifiedCommandIntentRouter.classify("Gmail से Alex को report भेजो").domain
        )
        assertEquals(
            UnifiedCommandDomain.EMAIL,
            UnifiedCommandIntentRouter.classify("Outlook email send करो").domain
        )
        assertTrue(
            UnifiedCommandIntentRouter.hasConflictingDestinations("WhatsApp और Gmail दोनों पर भेजो")
        )
    }

    @Test fun explicitAppDomainWinsOverGenericPhoneChannel() {
        val result = UnifiedCommandIntentRouter.classify("call on WhatsApp")
        assertEquals(UnifiedCommandDomain.WHATSAPP, result.domain)
        assertEquals(UnifiedCommandAction.CALL, result.action)
        assertFalse(result.needsClarification)
    }

    @Test fun HindiActionTermsRequireUnicodeTokenBoundaries() {
        val embeddedVerb = UnifiedCommandIntentRouter.classify("अभेजें")
        assertEquals(UnifiedCommandAction.UNKNOWN, embeddedVerb.action)
        assertTrue(embeddedVerb.needsClarification)
        val combiningMarkPrefix = UnifiedCommandIntentRouter.classify("ाभेजें")
        assertEquals(UnifiedCommandAction.UNKNOWN, combiningMarkPrefix.action)

        val standaloneVerb = UnifiedCommandIntentRouter.classify("AKKPS में रिकॉर्ड भेजें")
        assertEquals(UnifiedCommandAction.SEND, standaloneVerb.action)
        assertEquals(UnifiedCommandDomain.AKKPS, standaloneVerb.domain)
    }

    @Test fun highImpactActionsAreFlaggedButNeverAutoApproved() {
        val delete = UnifiedCommandIntentRouter.classify("delete this farmer record in AKKPS")
        assertTrue(delete.requiresHighImpactApproval)
        assertTrue(delete.needsClarification.not())

        val pay = UnifiedCommandIntentRouter.classify("pay this invoice from phone")
        assertTrue(pay.requiresHighImpactApproval)

        val send = UnifiedCommandIntentRouter.classify("send WhatsApp message")
        assertTrue(send.requiresHighImpactApproval)

        val call = UnifiedCommandIntentRouter.classify("call on WhatsApp")
        assertTrue(call.requiresHighImpactApproval)

        val share = UnifiedCommandIntentRouter.classify("share this file on PC")
        assertTrue(share.requiresHighImpactApproval)

        val like = UnifiedCommandIntentRouter.classify("like this Instagram post")
        assertTrue(like.requiresHighImpactApproval)
        val comment = UnifiedCommandIntentRouter.classify("comment on this Instagram post")
        assertTrue(comment.requiresHighImpactApproval)
        val follow = UnifiedCommandIntentRouter.classify("follow this Instagram account")
        assertTrue(follow.requiresHighImpactApproval)
    }

    @Test fun emptyAndOversizedCommandsRemainUnknown() {
        assertTrue(UnifiedCommandIntentRouter.classify(" ").needsClarification)
        assertEquals(
            UnifiedCommandAction.UNKNOWN,
            UnifiedCommandIntentRouter.classify("x".repeat(4001)).action
        )
    }

    @Test fun conflictingNamedDestinationsAreDetectedBeforePlanning() {
        assertTrue(UnifiedCommandIntentRouter.hasConflictingDestinations("WhatsApp पर भेजो और Email भी भेजो"))
        assertTrue(UnifiedCommandIntentRouter.hasConflictingDestinations("Send this to Instagram and Telegram"))
        assertFalse(UnifiedCommandIntentRouter.hasConflictingDestinations("Send email from my Windows PC"))
        assertFalse(UnifiedCommandIntentRouter.hasConflictingDestinations("WhatsApp पर संदेश भेजो"))
        assertFalse(UnifiedCommandIntentRouter.hasConflictingDestinations("open WhatsApp"))
    }

    @Test fun postposedHindiAndPunctuatedNegationNeverClassifyAsPositiveAction() {
        val hindiLike = UnifiedCommandIntentRouter.classify("Instagram post ko like mat karo")
        assertEquals(UnifiedCommandAction.UNKNOWN, hindiLike.action)
        assertTrue(hindiLike.needsClarification)

        val hindiFollow = UnifiedCommandIntentRouter.classify("इस account को follow नहीं करना")
        assertEquals(UnifiedCommandAction.UNKNOWN, hindiFollow.action)
        assertTrue(hindiFollow.needsClarification)

        val hinglishComment = UnifiedCommandIntentRouter.classify("Instagram par comment nahi karo")
        assertEquals(UnifiedCommandAction.UNKNOWN, hinglishComment.action)
        assertTrue(hinglishComment.needsClarification)

        val punctuatedEnglish = UnifiedCommandIntentRouter.classify("don't, like this post")
        assertEquals(UnifiedCommandAction.UNKNOWN, punctuatedEnglish.action)
        assertTrue(punctuatedEnglish.needsClarification)

        val positive = UnifiedCommandIntentRouter.classify("Instagram post ko like karo")
        assertEquals(UnifiedCommandAction.LIKE, positive.action)
        assertFalse(positive.needsClarification)
    }

}
