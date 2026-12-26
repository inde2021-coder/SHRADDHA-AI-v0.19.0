package `in`.shraddha.ai.operator

import java.util.ArrayDeque
import java.util.Locale
import android.os.SystemClock

/** Process-local burst limiter for externally visible UI side effects. */
internal object ExternalActionRateLimitPolicy {
    data class Decision(val allowed: Boolean, val retryAfterMillis: Long = 0L)

    private const val WINDOW_MS = 60_000L
    private const val MAX_ACTIONS_PER_WINDOW = 5
    private const val DEFAULT_CLOCK = Long.MIN_VALUE
    private val dispatchTimes = mutableMapOf<String, ArrayDeque<Long>>()

    private val externalActionTokens = setOf(
        "send", "like", "share", "forward", "follow", "unfollow", "comment",
        "publish", "post", "submit", "delete", "remove", "pay", "purchase", "buy",
        "भेजें", "भेजो", "सेंड", "लाइक", "शेयर", "फॉरवर्ड", "फॉलो", "कमेंट",
        "प्रकाशित", "पोस्ट", "सबमिट", "हटाएं", "हटाओ", "मिटाओ", "भुगतान",
        "खरीदें", "पाठवा", "सामायिक"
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
        nowMillis: Long = DEFAULT_CLOCK
    ): Decision {
        if (action !in setOf(OperatorActionType.CLICK_TEXT, OperatorActionType.LONG_CLICK)) return Decision(true)
        val normalizedTarget = target.trim().lowercase(Locale.ROOT)
        val targetTokens = normalizedTarget.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        val actionTokens = targetTokens.dropWhile {
            it in setOf("tap", "click", "press", "select", "choose", "button", "the", "a", "an", "क्लिक", "दबाएं", "चुनें")
        }
        val isExternalAction = normalizedTarget in externalTargets ||
            actionTokens.firstOrNull()?.let { it in externalActionTokens } == true
        if (!isExternalAction) return Decision(true)
        val normalizedPackage = packageName.trim().lowercase(Locale.ROOT)
        val timestamp = if (nowMillis == DEFAULT_CLOCK) SystemClock.elapsedRealtime() else nowMillis
        if (normalizedPackage.length !in 3..255 || timestamp <= 0L) return Decision(false, WINDOW_MS)

        val times = dispatchTimes.getOrPut(normalizedPackage) { ArrayDeque() }
        // Defensive against a test clock reset; production uses monotonic elapsedRealtime.
        while (times.isNotEmpty() && (timestamp < times.first() || timestamp - times.first() >= WINDOW_MS)) {
            times.removeFirst()
        }
        if (times.size >= MAX_ACTIONS_PER_WINDOW) {
            val retryAfter = (WINDOW_MS - (timestamp - times.first())).coerceAtLeast(1L)
            return Decision(false, retryAfter)
        }
        times.addLast(timestamp)
        return Decision(true)
    }

    @Synchronized
    internal fun clearForTests() {
        dispatchTimes.clear()
    }
}
