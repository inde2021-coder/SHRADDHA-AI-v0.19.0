package `in`.shraddha.ai.operator

/**
 * First-stage language-independent intent extraction shared by voice, chat and
 * paired-device entry points. This class classifies a request only; it never
 * executes an action, invents field values, or treats classification as consent.
 */
enum class UnifiedCommandDomain {
    AKKPS, PHONE, PC, FILES, BROWSER, WHATSAPP, EMAIL, SOCIAL, REMINDER, UNKNOWN
}

enum class UnifiedCommandAction {
    OPEN, SEARCH, READ, CREATE, UPDATE, SAVE, SUBMIT, SEND, SHARE, LIKE,
    COMMENT, FOLLOW, DOWNLOAD, UPLOAD, CALL, REMIND, DELETE, PAY, PUBLISH, UNKNOWN
}

data class UnifiedCommandIntent(
    val domain: UnifiedCommandDomain,
    val action: UnifiedCommandAction,
    val confidence: Float,
    val needsClarification: Boolean,
    val requiresHighImpactApproval: Boolean,
    val originalCommand: String
)

/**
 * Deterministic Hindi/English/Hinglish classifier. Unknown or incomplete
 * commands remain UNKNOWN and must be clarified before any adapter is called.
 */
object UnifiedCommandIntentRouter {
    private val domainTerms = linkedMapOf(
        UnifiedCommandDomain.AKKPS to listOf("akkps", "farmer", "किसान", "खेत", "plot", "awd"),
        UnifiedCommandDomain.WHATSAPP to listOf("whatsapp", "व्हाट्सएप", "व्हाट्सऐप"),
        UnifiedCommandDomain.EMAIL to listOf("email", "e-mail", "mail", "gmail", "outlook", "जीमेल", "आउटलुक", "ईमेल"),
        UnifiedCommandDomain.PHONE to listOf("phone", "फोन", "call", "कॉल", "sms", "सms", "संदेश"),
        UnifiedCommandDomain.PC to listOf("pc", "computer", "laptop", "windows", "कंप्यूटर", "लैपटॉप"),
        UnifiedCommandDomain.FILES to listOf("file", "folder", "document", "फ़ाइल", "फाइल", "फोल्डर", "दस्तावेज"),
        UnifiedCommandDomain.BROWSER to listOf("website", "browser", "webpage", "वेबसाइट", "ब्राउज़र", "वेबपेज"),
        UnifiedCommandDomain.SOCIAL to listOf("instagram", "facebook", "youtube", "telegram", "social", "इंस्टाग्राम", "फेसबुक"),
        UnifiedCommandDomain.REMINDER to listOf("reminder", "remind", "याद दिलाना", "रिमाइंडर", "अलार्म")
    )

    private val actionTerms = linkedMapOf(
        UnifiedCommandAction.DELETE to listOf("delete", "remove", "erase", "डिलीट", "हटाओ", "मिटाओ"),
        UnifiedCommandAction.PAY to listOf("pay", "payment", "भुगतान", "पेमेंट", "पैसे भेज"),
        UnifiedCommandAction.PUBLISH to listOf("publish", "post publicly", "प्रकाशित", "पब्लिश"),
        UnifiedCommandAction.SUBMIT to listOf("submit", "जमा करो", "जमा करें", "सबमिट"),
        UnifiedCommandAction.SEND to listOf("send", "भेजो", "भेजना", "भेजें", "मैसेज भेज"),
        UnifiedCommandAction.CALL to listOf("call", "dial", "कॉल करो", "फोन लगाओ"),
        UnifiedCommandAction.DOWNLOAD to listOf("download", "export", "डाउनलोड", "निकालो"),
        UnifiedCommandAction.UPLOAD to listOf("upload", "attach", "अपलोड", "लगाओ"),
        UnifiedCommandAction.SEARCH to listOf("search", "find", "lookup", "खोजो", "ढूंढो", "सर्च"),
        UnifiedCommandAction.READ to listOf("read", "inspect", "देखो", "पढ़ो", "जांचो"),
        UnifiedCommandAction.CREATE to listOf("create", "add", "new", "बनाओ", "जोड़ो", "नया"),
        UnifiedCommandAction.UPDATE to listOf("update", "edit", "change", "बदलो", "अपडेट", "सुधारो"),
        UnifiedCommandAction.SAVE to listOf("save", "store", "सेव", "सहेजो"),
        UnifiedCommandAction.SHARE to listOf("share", "forward", "शेयर", "साझा"),
        UnifiedCommandAction.LIKE to listOf("like", "लाइक"),
        UnifiedCommandAction.COMMENT to listOf("comment", "reply", "कमेंट", "जवाब"),
        UnifiedCommandAction.FOLLOW to listOf("follow", "subscribe", "फॉलो", "सब्सक्राइब"),
        UnifiedCommandAction.REMIND to listOf("remind", "reminder", "याद दिलाना", "रिमाइंडर"),
        UnifiedCommandAction.OPEN to listOf("open", "launch", "खोलो", "खोलना", "चालू करो")
    )

    /** Detect conflicting named destinations before any planner or adapter can act. */
    fun hasConflictingDestinations(command: String): Boolean {
        val normalized = command.trim().lowercase().replace(Regex("\\s+"), " ")
        if (normalized.isEmpty() || normalized.length > 4000) return false
        // Distinguish named services even when they share a broad domain (e.g.
        // Instagram and Telegram are both social apps but are different destinations).
        val namedServices = listOf(
            listOf("whatsapp", "व्हाट्सएप", "व्हाट्सऐप"),
            listOf("email", "e-mail", "mail", "gmail", "outlook", "जीमेल", "आउटलुक", "ईमेल"),
            listOf("instagram", "इंस्टाग्राम"),
            listOf("facebook", "फेसबुक"),
            listOf("youtube"),
            listOf("telegram"),
            listOf("akkps")
        )
        val matches = namedServices.count { aliases ->
            aliases.any { alias -> termPosition(normalized, alias) >= 0 }
        }
        return matches > 1
    }

    fun classify(command: String): UnifiedCommandIntent {
        val raw = command.trim()
        if (raw.isEmpty() || raw.length > 4000) return unknown(raw)
        val normalized = raw.lowercase().replace(Regex("\\s+"), " ")
        val domainMatches = domainTerms.entries.mapNotNull { (domain, terms) ->
            val position = terms.map { term -> termPosition(normalized, term) }
                .filter { it >= 0 }.minOrNull()
            position?.let { it to domain }
        }.sortedBy { it.first }
        val actionMatches = actionTerms.entries.mapNotNull { (action, terms) ->
            val position = terms.map { term -> termPosition(normalized, term) }
                .filter { it >= 0 }.minOrNull()
            position?.takeUnless { isNegated(normalized, it) }?.let { it to action }
        }.sortedBy { it.first }

        val explicitDomainMatches = domainMatches.filter { it.second != UnifiedCommandDomain.PHONE }
        // Two named destinations in one request are not a routing preference.
        // "Send by WhatsApp and email" must be clarified instead of silently
        // choosing whichever brand happened to be mentioned first.
        if (explicitDomainMatches.filter { it.second != UnifiedCommandDomain.PC }.map { it.second }.distinct().size > 1) {
            return unknown(raw).copy(
                needsClarification = true,
                originalCommand = raw
            )
        }
        val domain = when {
            // An explicit Windows/PC destination controls the domain even when the object
            // is a file; "file on Windows PC" must route to the PC adapter.
            explicitDomainMatches.any { it.second == UnifiedCommandDomain.PC } -> UnifiedCommandDomain.PC
            // Prefer a named app/service (WhatsApp, email, AKKPS, etc.) over the generic
            // phone channel when both appear, e.g. "call on WhatsApp".
            explicitDomainMatches.isNotEmpty() -> explicitDomainMatches.first().second
            else -> domainMatches.firstOrNull()?.second ?: UnifiedCommandDomain.UNKNOWN
        }
        // Multiple distinct verbs in one clause are ambiguous. The planner should split
        // explicit sequences; otherwise ask the user instead of choosing the first verb.
        val distinctActions = actionMatches.map { it.second }.distinct()
        val action = distinctActions.singleOrNull() ?: UnifiedCommandAction.UNKNOWN
        val missingPart = domain == UnifiedCommandDomain.UNKNOWN || action == UnifiedCommandAction.UNKNOWN
        val confidence = when {
            domain != UnifiedCommandDomain.UNKNOWN && action != UnifiedCommandAction.UNKNOWN -> 0.90f
            domain != UnifiedCommandDomain.UNKNOWN || action != UnifiedCommandAction.UNKNOWN -> 0.55f
            else -> 0.0f
        }
        val highImpact = action in setOf(
            UnifiedCommandAction.DELETE,
            UnifiedCommandAction.PAY,
            UnifiedCommandAction.PUBLISH,
            UnifiedCommandAction.SUBMIT,
            UnifiedCommandAction.SEND,
            UnifiedCommandAction.SHARE,
            UnifiedCommandAction.UPLOAD,
            UnifiedCommandAction.CALL,
            // Public social interactions are external side effects too.
            UnifiedCommandAction.LIKE,
            UnifiedCommandAction.COMMENT,
            UnifiedCommandAction.FOLLOW
        )
        return UnifiedCommandIntent(
            domain = domain,
            action = action,
            confidence = confidence,
            needsClarification = missingPart,
            requiresHighImpactApproval = highImpact,
            originalCommand = raw
        )
    }

    private fun isNegated(text: String, actionStart: Int): Boolean {
        val negative = setOf("not", "don't", "dont", "never", "no", "मत", "नहीं", "ना", "न")
        // Find Unicode letter/mark/number tokens directly. This avoids split-regex
        // escaping differences and keeps apostrophes inside English contractions.
        fun tokens(value: String): List<String> =
            Regex("[\\p{L}\\p{M}\\p{N}']+")
                .findAll(value.lowercase(java.util.Locale.ROOT))
                .map { it.value }
                .toList()

        // English/Hinglish commonly puts negation before the verb.
        val before = tokens(text.substring(0, actionStart)).takeLast(4)
        if (before.any { it in negative || it == "mat" || it == "nahi" || it == "nahin" }) return true

        // Hindi commonly places "मत/नहीं/ना" after the verb:
        // "पोस्ट को like मत करो", "follow नहीं करना".
        val after = tokens(text.substring(actionStart)).drop(1).take(4)
        if (after.any { it in negative || it == "mat" || it == "nahi" || it == "nahin" }) return true

        return false
    }

    private fun termPosition(text: String, term: String): Int {
        // Apply Unicode-aware token boundaries to Hindi as well as Latin terms.
        // A verb fragment inside a longer Hindi word must not trigger an action.
        val pattern = Regex("(?<![\\p{L}\\p{M}\\p{N}])" + Regex.escape(term) + "(?![\\p{L}\\p{M}\\p{N}])")
        return pattern.find(text)?.range?.first ?: -1
    }

    private fun unknown(raw: String) = UnifiedCommandIntent(
        domain = UnifiedCommandDomain.UNKNOWN,
        action = UnifiedCommandAction.UNKNOWN,
        confidence = 0.0f,
        needsClarification = true,
        requiresHighImpactApproval = false,
        originalCommand = raw
    )
}
