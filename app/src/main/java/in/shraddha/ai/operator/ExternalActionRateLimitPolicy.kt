package `in`.shraddha.ai.operator

import java.util.ArrayDeque
import java.util.Locale

/** Process-local burst limiter for externally visible UI side effects. */
internal object ExternalActionRateLimitPolicy {
    data class Decision(val allowed: Boolean, val retryAfterMillis: Long = 0L)

    private const val WINDOW_MS = 60_000L
    private const val MAX_ACTIONS_PER_WINDOW = 5
    private val dispatchTimes = mutableMapOf<String, ArrayDeque<Long>>()

    private val externalActionTokens = setOf(
        "send", "like", "share", "forward", "follow", "unfollow", "comment",
        "publish", "post", "submit", "delete", "remove", "pay", "purchase", "buy",
        "भेजें", "भेजो", "सेंड", "लाइक", "शेयर", "फॉरवर्ड", "फॉलो", "कमेंट",
        "प्रकाशित", "पोस्ट", "सबमिट", "हटाएं", "हटाओ", "मिटाओ", "भुगतान",
        "खरीदें", "पाठवा", "सामायिक", "करा"
    )

    private val externalTargets = setOf(
        "send", "send message", "send now", "send button", "like", "like button",
        "share", "share button", "forward", "forward button", "follow", "follow button",
        "unfollow", "comment", "comment button", "publish", "publish button", "post",
        "submit", "submit button", "delete", "delete button", "remove", "pay", "pay now",
        "purchase", "buy",
        "भेजें", "भेजो", "सेंड", "लाइक", "शेयर", "फॉरवर्ड", "फॉलो",
        "कमेंट", "प्रकाशित करें", "पोस्ट करें", "सबमिट", "हटाएं",
        "हटाओ", "मिटाओ", "भुगतान", "खरीदें", "पाठवा", "सामायिक करा",
        "फॉलो करा", "कमेंट करा", "प्रकाशित करा"
    )

    @Synchronized
    fun tryAcquire(
        packageName: String,
        action: OperatorActionType,
        target: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Decision {
        if (action != OperatorActionType.CLICK_TEXT) return Decision(true)
        val normalizedTarget = target.trim().lowercase(Locale.ROOT)
        val targetTokens = normalizedTarget.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        if (normalizedTarget !in externalTargets && targetTokens.none { it in externalActionTokens }) return Decision(true)
        val normalizedPackage = packageName.trim().lowercase(Locale.ROOT)
        if (normalizedPackage.length !in 3..255 || nowMillis <= 0L) return Decision(false, WINDOW_MS)

        val times = dispatchTimes.getOrPut(normalizedPackage) { ArrayDeque() }
        while (times.isNotEmpty() && nowMillis - times.first() >= WINDOW_MS) times.removeFirst()
        if (times.size >= MAX_ACTIONS_PER_WINDOW) {
            val retryAfter = (WINDOW_MS - (nowMillis - times.first())).coerceAtLeast(1L)
            return Decision(false, retryAfter)
        }
        times.addLast(nowMillis)
        return Decision(true)
    }

    @Synchronized
    internal fun clearForTests() {
        dispatchTimes.clear()
    }
}
