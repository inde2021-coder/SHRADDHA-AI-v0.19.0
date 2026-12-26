package `in`.shraddha.ai.brain

import android.content.Context
import `in`.shraddha.ai.cloud.FirebaseCloudVault

/** Namespaces for isolated conversation-memory storage; production defaults remain unchanged. */
data class PersistentChatMemoryStorageConfig(
    val preferenceName: String = "nova_prefs",
    val secureVaultPreferenceName: String = "shraddha_secure_vault",
    val secureVaultKeyAlias: String = "shraddha_memory_aes_v1"
) {
    init {
        listOf(preferenceName, secureVaultPreferenceName, secureVaultKeyAlias)
            .forEach { require(it.matches(Regex("[A-Za-z0-9_.-]{1,120}"))) }
    }

    companion object {
        val DEFAULT = PersistentChatMemoryStorageConfig()
    }
}

/**
 * Opt-in conversation recap. Local content is encrypted by SecureMemoryVault
 * using an Android Keystore AES-GCM key; cloud backup requires separate consent and a manual action.
 */
object PersistentChatMemory {
    private const val ENABLED_KEY = "remember_conversations"
    private const val CLEAR_PENDING_KEY = "conversation_memory_clear_pending"
    private const val CLOUD_PROMPT_SHARING_KEY = "share_conversation_memory_with_cloud_ai"
    private const val MAX_TURNS = 12
    private const val MAX_TURN_CHARS = 1_000
    private val sensitiveContent = Regex(
        """(?i)\b(password|passcode|otp|one[- ]time (?:code|password)|pin|cvv|cvc|security code|verification code|secret key|recovery phrase|seed phrase|private key|api key|access token|bearer token|card number|account number|upi pin|bank|payment|upi|account|card|wallet)\b|पासवर्ड|पासकोड|ओटीपी|ओ टी पी|वन टाइम पासवर्ड|सुरक्षा कोड|यूपीआई पिन|पिन|सीवीवी|गुप्त कोड|सत्यापन कोड|बैंक|बँक|भुगतान|पेमेंट|भरणा|यूपीआई|खाता|खाते|कार्ड|वॉलेट"""
    )
    private val longNumber = Regex("(?<!\\d)\\d{4,16}(?!\\d)")
    private val emailAddress = Regex("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b")

    private fun hasUnsafeFormat(value: String): Boolean = value.any { character ->
        character.isISOControl() ||
            (Character.getType(character.code) == Character.FORMAT.toInt() &&
                character.code != 0x200C && character.code != 0x200D)
    }

    private val lock = Any()

    private fun preferences(
        context: Context,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ) =
        context.applicationContext.getSharedPreferences(storage.preferenceName, Context.MODE_PRIVATE)

    @JvmOverloads
    fun isEnabled(
        context: Context,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): Boolean {
        val prefs = preferences(context, storage)
        return prefs.getBoolean(ENABLED_KEY, false) &&
            !prefs.getBoolean(CLEAR_PENDING_KEY, false)
    }

    /**
     * Revocation is fail-closed: persist the disabled state and a tombstone before
     * deleting ciphertext. A later opt-in must finish any interrupted deletion and
     * must never resurrect data from an earlier consent period.
     */
    @JvmOverloads
    fun setEnabled(
        context: Context,
        enabled: Boolean,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ) = synchronized(lock) {
        val app = context.applicationContext
        val prefs = preferences(app, storage)
        val wasEnabled = prefs.getBoolean(ENABLED_KEY, false)
        val clearPending = prefs.getBoolean(CLEAR_PENDING_KEY, false)
        if (!enabled) {
            check(prefs.edit()
                .putBoolean(ENABLED_KEY, false)
                .putBoolean(CLEAR_PENDING_KEY, true)
                .putBoolean(CLOUD_PROMPT_SHARING_KEY, false)
                .commit()) { "Could not persist conversation-memory revocation." }
            check(SecureMemoryVault(app, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias).clear()) { "Could not clear encrypted conversation memory." }
            check(prefs.edit().putBoolean(CLEAR_PENDING_KEY, false).commit()) {
                "Conversation memory was cleared but its revocation marker could not be finalized."
            }
        } else {
            if (!wasEnabled || clearPending) {
                check(prefs.edit()
                    .putBoolean(ENABLED_KEY, false)
                    .putBoolean(CLEAR_PENDING_KEY, true)
                    .commit()) { "Could not prepare a fresh conversation-memory consent period." }
                check(SecureMemoryVault(app, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias).clear()) { "Could not clear old encrypted conversation memory." }
            }
            check(prefs.edit()
                .putBoolean(ENABLED_KEY, true)
                .putBoolean(CLEAR_PENDING_KEY, false)
                .commit()) { "Could not save encrypted conversation memory preference." }
        }
    }

    @JvmOverloads
    fun recap(
        context: Context,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): String? {
        if (!isEnabled(context, storage)) return null
        return SecureMemoryVault(context.applicationContext, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias).load()
            .getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** Cloud AI receives saved conversation memory only after a separate, explicit opt-in. */
    @JvmOverloads
    fun isCloudPromptSharingEnabled(
        context: Context,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): Boolean = synchronized(lock) {
        isEnabled(context, storage) && preferences(context, storage).getBoolean(CLOUD_PROMPT_SHARING_KEY, false)
    }

    /** Return saved recap only while both local-memory and cloud-prompt consent remain active. */
    @JvmOverloads
    fun cloudPromptRecap(
        context: Context,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): String? = synchronized(lock) {
        if (!isEnabled(context, storage) ||
            !preferences(context, storage).getBoolean(CLOUD_PROMPT_SHARING_KEY, false)) {
            return@synchronized null
        }
        SecureMemoryVault(
            context.applicationContext,
            storage.secureVaultPreferenceName,
            storage.secureVaultKeyAlias
        ).load().getOrNull()?.takeIf { it.isNotBlank() }
    }

    @JvmOverloads
    fun setCloudPromptSharingEnabled(
        context: Context,
        enabled: Boolean,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): Boolean = synchronized(lock) {
        require(!enabled || isEnabled(context, storage)) {
            "Enable encrypted conversation memory before allowing it in cloud AI prompts."
        }
        preferences(context, storage).edit()
            .putBoolean(CLOUD_PROMPT_SHARING_KEY, enabled)
            .commit()
    }

    @JvmOverloads
    fun promptRecap(
        context: Context,
        sessionRecap: String,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): String = recap(context, storage)?.takeIf { it.isNotBlank() } ?: sessionRecap

    @JvmOverloads
    fun record(
        context: Context,
        role: String,
        text: String,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): Result<Unit> = runCatching {
        require(role == "User" || role == "Assistant") { "Unsupported memory role" }
        val safeText = text.trim().replace(Regex("\\s+"), " ").take(MAX_TURN_CHARS)
        if (safeText.isEmpty() || hasUnsafeFormat(safeText) ||
            sensitiveContent.containsMatchIn(safeText) || longNumber.containsMatchIn(safeText) ||
            emailAddress.containsMatchIn(safeText) || !isEnabled(context, storage)) return@runCatching
        synchronized(lock) {
            if (!isEnabled(context, storage)) return@synchronized
            val vault = SecureMemoryVault(context.applicationContext, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias)
            val existing = vault.load().getOrThrow()
            vault.save(mergeRecap(existing, role, safeText)).getOrThrow()
        }
    }

    internal fun mergeRecap(existing: String, role: String, text: String): String {
        val turns = existing.lineSequence().filter { it.isNotBlank() }.toMutableList()
        val entry = role + ": " + text.trim().replace(Regex("\\s+"), " ").take(MAX_TURN_CHARS)
        // Repeated submit taps and activity recreation can replay the latest turn.
        // Avoid appending the exact same role/text twice.
        if (turns.lastOrNull() != entry) turns.add(entry)
        return turns.takeLast(MAX_TURNS).joinToString("\n").takeLast(12_000)
    }

    internal fun validateRestoredRecap(recap: String): String {
        val safe = recap.trim()
        require(safe.isNotEmpty() && safe.length <= 12_000) { "Restored recap must contain 1–12,000 characters." }
        require(!hasUnsafeFormat(safe) && !sensitiveContent.containsMatchIn(safe) &&
            !longNumber.containsMatchIn(safe) && !emailAddress.containsMatchIn(safe)) {
            "Restored recap contains credentials, financial identifiers or long numeric IDs excluded from memory."
        }
        val lines = safe.lines().filter { it.isNotBlank() }
        require(lines.size <= MAX_TURNS && lines.all {
            (it.startsWith("User: ") || it.startsWith("Assistant: ")) && !hasUnsafeFormat(it)
        }) { "Restored recap has an invalid role format or too many turns." }
        return safe
    }

    @JvmOverloads
    fun restore(
        context: Context,
        recap: String,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): Result<Unit> = runCatching {
        synchronized(lock) {
            require(isEnabled(context, storage)) { "Turn on Encrypted Conversation Memory before restoring a recap." }
            SecureMemoryVault(context.applicationContext, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias)
                .save(validateRestoredRecap(recap)).getOrThrow()
        }
    }


    /**
     * User-triggered Firebase backup for the encrypted conversation recap.
     * Cloud sync is deliberately never automatic: the caller must pass an explicit
     * consent decision and provide Firebase credentials for this operation.
     */
    fun syncToCloud(
        context: Context,
        cloudConsent: Boolean,
        email: String,
        password: String
    ): Result<Boolean> = runCatching {
        require(cloudConsent) { "Enable cloud memory sync explicitly before uploading." }
        require(isEnabled(context)) { "Turn on Encrypted Conversation Memory before syncing." }
        val recap = recap(context)?.takeIf { it.isNotBlank() }
            ?: error("There is no conversation recap to sync.")
        FirebaseCloudVault(context.applicationContext)
            .signInAndSave(email.trim(), password, "conversation_recap_v1", recap)
            .getOrThrow()
        true
    }

    /** Explicitly remove only the Firebase copy; local encrypted memory is left unchanged. */
    fun deleteCloudCopy(
        context: Context,
        cloudConsent: Boolean,
        email: String,
        password: String
    ): Result<Boolean> = runCatching {
        require(cloudConsent) { "Enable cloud memory consent before deleting the Firebase copy." }
        FirebaseCloudVault(context.applicationContext)
            .signInAndDelete(email.trim(), password, "conversation_recap_v1")
            .getOrThrow()
    }

    /** User-triggered restore; the local recap is replaced only after Firebase decrypts it. */
    fun restoreFromCloud(
        context: Context,
        cloudConsent: Boolean,
        email: String,
        password: String
    ): Result<Boolean> = runCatching {
        require(cloudConsent) { "Enable cloud memory sync explicitly before restoring." }
        require(isEnabled(context)) { "Turn on Encrypted Conversation Memory before restoring." }
        val restored = FirebaseCloudVault(context.applicationContext)
            .signInAndLoad(email.trim(), password, "conversation_recap_v1")
            .getOrThrow() ?: return@runCatching false
        restore(context.applicationContext, restored).getOrThrow()
        true
    }

    @JvmOverloads
    fun clear(
        context: Context,
        storage: PersistentChatMemoryStorageConfig = PersistentChatMemoryStorageConfig.DEFAULT
    ): Boolean = synchronized(lock) {
        SecureMemoryVault(context.applicationContext, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias).clear()
    }
}
