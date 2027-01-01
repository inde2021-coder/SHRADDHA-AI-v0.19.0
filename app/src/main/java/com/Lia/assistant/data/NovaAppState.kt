package com.Lia.assistant.data

import `in`.shraddha.ai.brain.ChatHistoryStore
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class ConversationItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String,
    val preview: String,
    val timestamp: Long = System.currentTimeMillis()
)

class NovaAppState(context: Context) {
    private val appContext = context.applicationContext
    private val ioScope = CoroutineScope(Dispatchers.IO)

    var themeMode by mutableStateOf(
        NovaPreferences.getString(context, NovaPreferences.Keys.THEME_MODE, "DARK")
    )
        private set

    var homeDesign by mutableStateOf(
        NovaPreferences.getString(context, NovaPreferences.Keys.HOME_DESIGN, "SHRADDHA_SIGNATURE")
            .let { if (it == "LIA_GLASS") "SHRADDHA_SIGNATURE" else it }
            .takeIf { it in setOf("SHRADDHA_SIGNATURE", "ROYAL_3D", "COSMIC_ORB", "AI_ROBOT", "EXECUTIVE") } ?: "SHRADDHA_SIGNATURE"
    )
        private set

    var reducedMotion by mutableStateOf(
        NovaPreferences.getBoolean(context, NovaPreferences.Keys.REDUCED_MOTION, false)
    )
        private set

    var orbStyle by mutableStateOf(
        NovaPreferences.getString(context, NovaPreferences.Keys.ORB_STYLE, "SATURN")
    )
        private set

    var personality by mutableStateOf(
        Personality.fromString(
            NovaPreferences.getString(
                context,
                NovaPreferences.Keys.PERSONALITY,
                Personality.NORMAL.name
            )
        )
    )
        private set

    var assistantName by mutableStateOf(
        NovaPreferences.getString(
            context,
            NovaPreferences.Keys.ASSISTANT_NAME,
            AssistantBrand.NAME
        )
    )
        private set

    var assistantAvatarUri by mutableStateOf(
        NovaPreferences.getString(context, NovaPreferences.Keys.ASSISTANT_AVATAR_URI, "")
            .takeIf { it.isNotBlank() }
    )
        private set

    fun applyAssistantAvatar(context: Context, uri: android.net.Uri?): Boolean {
        val previous = assistantAvatarUri
        val next = uri?.toString().orEmpty()
        // Commit the new reference before deleting the old private copy. SharedPreferences.apply()
        // is asynchronous and could lose the URI update if the process dies immediately.
        val saved = context.applicationContext
            .getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(NovaPreferences.Keys.ASSISTANT_AVATAR_URI, next)
            .commit()
        if (!saved) return false
        assistantAvatarUri = next.takeIf { it.isNotBlank() }
        if (previous != next) AssistantAvatarStore.deleteOwnedCopy(context, previous)
        return true
    }

    var userName by mutableStateOf(
        NovaPreferences.getString(
            context,
            NovaPreferences.Keys.USER_NAME,
            "Friend"
        )
    )
        private set

    var aiProvider by mutableStateOf(
        NovaPreferences.getString(context, NovaPreferences.Keys.AI_PROVIDER, "GEMINI")
            .uppercase(Locale.ROOT).takeIf { it in setOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY") } ?: "GEMINI"
    )
        private set

    fun applyAiProvider(context: Context, provider: String) {
        val normalized = provider.uppercase(Locale.ROOT)
        require(normalized in setOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY"))
        aiProvider = normalized
        NovaPreferences.putString(context, NovaPreferences.Keys.AI_PROVIDER, normalized)
    }

    var language by mutableStateOf(
        LanguagePreference.fromString(
            NovaPreferences.getString(
                context,
                NovaPreferences.Keys.LANGUAGE,
                LanguagePreference.HINDI.name
            )
        ).let { savedLanguage ->
            savedLanguage.takeIf {
                it == LanguagePreference.HINDI || it == LanguagePreference.ENGLISH
            } ?: LanguagePreference.HINDI
        }
    )
        private set

    var voiceName by mutableStateOf(
        NovaPreferences.getString(
            context,
            NovaPreferences.Keys.VOICE_NAME,
            "Aoede"
        )
    )
        private set

    var speechSpeed by mutableFloatStateOf(
        NovaPreferences.getFloat(
            context,
            NovaPreferences.Keys.SPEECH_SPEED,
            1.0f
        )
    )
        private set

    var voiceVolume by mutableFloatStateOf(
        NovaPreferences.getFloat(
            context,
            NovaPreferences.Keys.VOICE_VOLUME,
            1.0f
        )
    )
        private set

    val conversations = mutableStateListOf<ConversationItem>()
    var selectedConversationId by mutableStateOf<String?>(null)
        private set
    private val deletedConversationIds = mutableSetOf<String>()
    private var conversationHistoryClearedBeforeLoad = false

    init {
        ioScope.launch {
            ChatHistoryStore(appContext).loadAll().onSuccess { saved ->
                withContext(Dispatchers.Main) {
                    // A conversation may be created/deleted while encrypted history is loading.
                    // Merge without resurrecting records explicitly removed in this process.
                    val currentIds = conversations.map { it.id }.toSet()
                    val restored = if (conversationHistoryClearedBeforeLoad) emptyList() else saved
                        .filterNot { it.id in currentIds || it.id in deletedConversationIds }
                        .map { ConversationItem(id = it.id, title = it.title, preview = it.preview, timestamp = it.updatedAt) }
                    val merged = (conversations.toList() + restored)
                        .sortedByDescending { it.timestamp }
                        .take(50)
                    conversations.clear()
                    conversations.addAll(merged)
                }
            }
        }
    }

    fun openConversation(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{8,80}")))
        selectedConversationId = id
    }

    fun startNewConversation() {
        selectedConversationId = null
    }

    fun deleteConversation(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{8,80}")))
        deletedConversationIds.add(id)
        conversations.removeAll { it.id == id }
        if (selectedConversationId == id) selectedConversationId = null
        ioScope.launch { ChatHistoryStore(appContext).delete(id) }
    }

    fun upsertConversation(item: ConversationItem) {
        conversations.removeAll { it.id == item.id }
        conversations.add(0, item)
        while (conversations.size > 50) conversations.removeAt(conversations.lastIndex)
    }

    fun applyThemeMode(context: Context, mode: String) {
        themeMode = mode
        NovaPreferences.putString(context, NovaPreferences.Keys.THEME_MODE, mode)
    }

    fun applyHomeDesign(context: Context, design: String) {
        val supported = setOf("SHRADDHA_SIGNATURE", "ROYAL_3D", "COSMIC_ORB", "AI_ROBOT", "EXECUTIVE")
        require(design in supported)
        homeDesign = design
        NovaPreferences.putString(context, NovaPreferences.Keys.HOME_DESIGN, design)
    }

    fun applyReducedMotion(context: Context, enabled: Boolean) {
        reducedMotion = enabled
        NovaPreferences.putBoolean(context, NovaPreferences.Keys.REDUCED_MOTION, enabled)
    }

    fun applyOrbStyle(context: Context, style: String) {
        orbStyle = style
        NovaPreferences.putString(context, NovaPreferences.Keys.ORB_STYLE, style)
    }

    fun applyPersonality(context: Context, p: Personality) {
        personality = p
        NovaPreferences.putString(context, NovaPreferences.Keys.PERSONALITY, p.name)
        ioScope.launch {
            PersonalityRepository.setPersonality(context, p)
        }
    }

    fun applyAssistantName(context: Context, name: String) {
        val trimmed = name.filterNot { it.isISOControl() }.trim().take(40).ifEmpty { AssistantBrand.NAME }
        assistantName = trimmed
        NovaPreferences.putString(context, NovaPreferences.Keys.ASSISTANT_NAME, trimmed)
        ioScope.launch {
            PersonalityRepository.setAssistantName(context, trimmed)
        }
    }

    fun applyUserName(context: Context, name: String) {
        val trimmed = name.trim().ifEmpty { "Friend" }
        userName = trimmed
        NovaPreferences.putString(context, NovaPreferences.Keys.USER_NAME, trimmed)
    }

    fun applyLanguage(context: Context, lang: LanguagePreference): Boolean {
        // Locale is applied immediately by Activity.recreate()/attachBaseContext().
        // Persist synchronously first so the recreated Activity cannot read the old
        // language while an asynchronous SharedPreferences write is still pending.
        val saved = context.applicationContext
            .getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(NovaPreferences.Keys.LANGUAGE, lang.name)
            .commit()
        if (!saved) return false
        language = lang
        ioScope.launch {
            PersonalityRepository.setLanguage(context.applicationContext, lang)
        }
        return true
    }

    fun applyVoiceName(context: Context, voice: String) {
        val trimmed = voice.trim().ifEmpty { "Aoede" }
        voiceName = trimmed
        NovaPreferences.putString(context, NovaPreferences.Keys.VOICE_NAME, trimmed)
        ioScope.launch {
            PersonalityRepository.setVoiceName(context, trimmed)
        }
    }

    fun applySpeechSpeed(context: Context, speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        speechSpeed = clamped
        NovaPreferences.putFloat(context, NovaPreferences.Keys.SPEECH_SPEED, clamped)
    }

    fun applyVoiceVolume(context: Context, volume: Float) {
        val clamped = volume.coerceIn(0.1f, 1.0f)
        voiceVolume = clamped
        NovaPreferences.putFloat(context, NovaPreferences.Keys.VOICE_VOLUME, clamped)
    }

    fun addConversation(item: ConversationItem) = upsertConversation(item)

    fun clearConversations() {
        conversationHistoryClearedBeforeLoad = true
        deletedConversationIds.addAll(conversations.map { it.id })
        conversations.clear()
        selectedConversationId = null
        ioScope.launch { ChatHistoryStore(appContext).deleteAll() }
    }
}
