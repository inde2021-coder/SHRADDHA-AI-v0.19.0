package `in`.shraddha.ai.brain

import android.content.Context

/**
 * Opt-in, device-local conversation recap. Content is encrypted by SecureMemoryVault
 * using an Android Keystore AES-GCM key. No cloud sync or external sharing.
 */
object PersistentChatMemory {
    private const val PREFS = "nova_prefs"
    private const val ENABLED_KEY = "remember_conversations"
    private const val MAX_TURNS = 12
    private const val MAX_TURN_CHARS = 1_000
    private val sensitiveContent = Regex(
        "(?i)\\b(password|passcode|otp|one[- ]time code|pin|cvv|cvc|card number|account number|upi pin)\\b|पासवर्ड|पासकोड|ओटीपी|ओ टी पी|वन टाइम पासवर्ड|सुरक्षा कोड|यूपीआई पिन|पिन|सीवीवी"
    )
    private val longNumber = Regex("(?<!\\d)\\d{4,16}(?!\\d)")

    private val lock = Any()

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(ENABLED_KEY, false)

    fun setEnabled(context: Context, enabled: Boolean) = synchronized(lock) {
        val app = context.applicationContext
        if (!enabled) {
            check(SecureMemoryVault(app).clear()) { "Could not clear encrypted conversation memory." }
        }
        check(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(ENABLED_KEY, enabled).commit()) { "Could not save encrypted conversation memory preference." }
    }

    fun recap(context: Context): String? {
        if (!isEnabled(context)) return null
        return SecureMemoryVault(context.applicationContext).load()
            .getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * Adds the encrypted long-term recap only when the user has opted in.
     * When memory is off or no recap exists, the current in-session context is
     * returned unchanged and is never persisted by this method.
     */
    fun promptRecap(context: Context, sessionRecap: String): String =
        recap(context)?.takeIf { it.isNotBlank() } ?: sessionRecap

    fun record(context: Context, role: String, text: String): Result<Unit> = runCatching {
        require(role == "User" || role == "Assistant") { "Unsupported memory role" }
        val safeText = text.trim().take(MAX_TURN_CHARS)
        if (safeText.isEmpty() || sensitiveContent.containsMatchIn(safeText) ||
            longNumber.containsMatchIn(safeText) || !isEnabled(context)) return@runCatching
        synchronized(lock) {
            if (!isEnabled(context)) return@synchronized
            val vault = SecureMemoryVault(context.applicationContext)
            val existing = vault.load().getOrElse { "" }
            vault.save(mergeRecap(existing, role, safeText)).getOrThrow()
        }
    }

    internal fun mergeRecap(existing: String, role: String, text: String): String {
        val turns = existing.lineSequence().filter { it.isNotBlank() }.toMutableList()
        turns.add("$role: ${text.trim().take(MAX_TURN_CHARS)}")
        return turns.takeLast(MAX_TURNS).joinToString("\\n").takeLast(12_000)
    }

    fun restore(context: Context, recap: String): Result<Unit> = runCatching {
        synchronized(lock) {
            require(isEnabled(context)) { "Turn on Encrypted Conversation Memory before restoring a recap." }
            val safe = recap.trim()
            require(safe.isNotEmpty() && safe.length <= 12_000) { "Restored recap must contain 1–12,000 characters." }
            SecureMemoryVault(context.applicationContext).save(safe).getOrThrow()
        }
    }

    fun clear(context: Context): Boolean =
        SecureMemoryVault(context.applicationContext).clear()
}
