package `in`.shraddha.ai.brain

import android.content.Context

/**
 * Opt-in, device-local conversation recap. Content is encrypted by SecureMemoryVault
 * using an Android Keystore AES-GCM key. No cloud sync or external sharing.
 */
object PersistentChatMemory {
    private const val PREFS = "nova_prefs"
    private const val ENABLED_KEY = "remember_conversations"
    private const val CLEAR_PENDING_KEY = "conversation_memory_clear_pending"
    private const val MAX_TURNS = 12
    private const val MAX_TURN_CHARS = 1_000
    private val sensitiveContent = Regex(
        "(?i)\\b(password|passcode|otp|one[- ]time code|pin|cvv|cvc|card number|account number|upi pin)\\b|पासवर्ड|पासकोड|ओटीपी|ओ टी पी|वन टाइम पासवर्ड|सुरक्षा कोड|यूपीआई पिन|पिन|सीवीवी"
    )
    private val longNumber = Regex("(?<!\\d)\\d{4,16}(?!\\d)")

    private val lock = Any()

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean {
        val prefs = preferences(context)
        return prefs.getBoolean(ENABLED_KEY, false) &&
            !prefs.getBoolean(CLEAR_PENDING_KEY, false)
    }

    /**
     * Revocation is fail-closed: persist the disabled state and a tombstone before
     * deleting ciphertext. A later opt-in must finish any interrupted deletion and
     * must never resurrect data from an earlier consent period.
     */
    fun setEnabled(context: Context, enabled: Boolean) = synchronized(lock) {
        val app = context.applicationContext
        val prefs = preferences(app)
        val wasEnabled = prefs.getBoolean(ENABLED_KEY, false)
        val clearPending = prefs.getBoolean(CLEAR_PENDING_KEY, false)
        if (!enabled) {
            check(prefs.edit()
                .putBoolean(ENABLED_KEY, false)
                .putBoolean(CLEAR_PENDING_KEY, true)
                .commit()) { "Could not persist conversation-memory revocation." }
            check(SecureMemoryVault(app).clear()) { "Could not clear encrypted conversation memory." }
            check(prefs.edit().putBoolean(CLEAR_PENDING_KEY, false).commit()) {
                "Conversation memory was cleared but its revocation marker could not be finalized."
            }
        } else {
            if (!wasEnabled || clearPending) {
                check(prefs.edit()
                    .putBoolean(ENABLED_KEY, false)
                    .putBoolean(CLEAR_PENDING_KEY, true)
                    .commit()) { "Could not prepare a fresh conversation-memory consent period." }
                check(SecureMemoryVault(app).clear()) { "Could not clear old encrypted conversation memory." }
            }
            check(prefs.edit()
                .putBoolean(ENABLED_KEY, true)
                .putBoolean(CLEAR_PENDING_KEY, false)
                .commit()) { "Could not save encrypted conversation memory preference." }
        }
    }

    fun recap(context: Context): String? {
        if (!isEnabled(context)) return null
        return SecureMemoryVault(context.applicationContext).load()
            .getOrNull()?.takeIf { it.isNotBlank() }
    }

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
            val existing = vault.load().getOrThrow()
            vault.save(mergeRecap(existing, role, safeText)).getOrThrow()
        }
    }

    internal fun mergeRecap(existing: String, role: String, text: String): String {
        val turns = existing.lineSequence().filter { it.isNotBlank() }.toMutableList()
        turns.add(role + ": " + text.trim().take(MAX_TURN_CHARS))
        return turns.takeLast(MAX_TURNS).joinToString("\n").takeLast(12_000)
    }

    fun restore(context: Context, recap: String): Result<Unit> = runCatching {
        synchronized(lock) {
            require(isEnabled(context)) { "Turn on Encrypted Conversation Memory before restoring a recap." }
            val safe = recap.trim()
            require(safe.isNotEmpty() && safe.length <= 12_000) { "Restored recap must contain 1–12,000 characters." }
            SecureMemoryVault(context.applicationContext).save(safe).getOrThrow()
        }
    }

    fun clear(context: Context): Boolean = synchronized(lock) {
        SecureMemoryVault(context.applicationContext).clear()
    }
}
