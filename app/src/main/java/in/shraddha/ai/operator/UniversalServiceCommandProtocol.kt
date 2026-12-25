package `in`.shraddha.ai.operator

import java.util.Locale

/**
 * Android foreground-app adapter boundary for the universal command protocol.
 *
 * The executor must perform fresh accessibility observation, dispatch, and
 * postcondition verification (OperatorEngine does this). This class only selects
 * the exact service adapter and never treats a tap/IPC acknowledgement as success.
 */
enum class UniversalService {
    WHATSAPP, INSTAGRAM, FACEBOOK, EMAIL, BROWSER, WINDOWS
}

data class UniversalServiceRoute(
    val service: UniversalService,
    val packageNames: Set<String>,
    val actions: Set<OperatorActionType>
)

object UniversalServiceRoutes {
    private val commonUi = setOf(
        OperatorActionType.CLICK_TEXT,
        OperatorActionType.TYPE_TEXT,
        OperatorActionType.BACK,
        OperatorActionType.SCROLL_FORWARD,
        OperatorActionType.SCROLL_BACKWARD,
        OperatorActionType.OPEN_APP,
        OperatorActionType.SELECT_FILE
    )

    val all: List<UniversalServiceRoute> = listOf(
        UniversalServiceRoute(UniversalService.WHATSAPP,
            setOf("com.whatsapp", "com.whatsapp.w4b"), commonUi),
        UniversalServiceRoute(UniversalService.INSTAGRAM,
            setOf("com.instagram.android"), commonUi),
        UniversalServiceRoute(UniversalService.FACEBOOK,
            setOf("com.facebook.katana"), commonUi),
        UniversalServiceRoute(UniversalService.EMAIL,
            setOf(
                "com.google.android.gm",
                "com.microsoft.office.outlook",
                "com.samsung.android.email.provider",
                "com.android.email"
            ), commonUi),
        UniversalServiceRoute(UniversalService.BROWSER,
            setOf("com.android.chrome", "com.microsoft.emmx", "org.mozilla.firefox"), commonUi)
    )

    fun forPackage(packageName: String): UniversalServiceRoute? =
        all.singleOrNull { packageName.lowercase(Locale.ROOT) in it.packageNames }

    fun forActionTarget(packageName: String, step: OperatorStep): UniversalServiceRoute? {
        val route = forPackage(packageName) ?: return null
        if (step.action !in route.actions) return null
        val target = step.target.trim().lowercase(Locale.ROOT)
        // Social mutations are limited to Instagram and Facebook. Message delivery is limited to
        // supported messaging/mail providers; other apps cannot impersonate them.
        if (isSocialMutation(target) && route.service !in setOf(UniversalService.INSTAGRAM, UniversalService.FACEBOOK)) return null
        if (isSendTarget(target) && route.service !in setOf(UniversalService.WHATSAPP, UniversalService.INSTAGRAM, UniversalService.EMAIL)) return null
        return route
    }

    private fun containsAnyToken(target: String, tokens: Set<String>): Boolean =
        tokens.any { token -> Regex("(^|[^\\p{L}\\p{N}])" + Regex.escape(token) + "([^\\p{L}\\p{N}]|$)")
            .containsMatchIn(target) }

    private fun isSocialMutation(target: String): Boolean =
        containsAnyToken(target, setOf(
            "like", "liked", "liking", "follow", "following", "unfollow",
            "comment", "reply", "share", "post", "posted", "publish", "published",
            "लाइक", "पसंद", "फॉलो", "अनुसरण", "कमेंट", "टिप्पणी", "जवाब",
            "शेयर", "साझा", "पोस्ट", "प्रकाशित"
        ))

    private fun isSendTarget(target: String): Boolean =
        containsAnyToken(target, setOf("send", "sent", "submit", "भेज", "भेजें", "भेजो", "सेंड"))

    fun isExternalMutationTarget(target: String): Boolean {
        val normalized = target.trim().lowercase(Locale.ROOT)
        return isSocialMutation(normalized) || isSendTarget(normalized)
    }
}

/** A concrete per-service adapter delegates only after validating the live foreground package. */
class ForegroundServiceCommandAdapter(
    override val id: String,
    private val route: UniversalServiceRoute,
    private val foregroundPackage: () -> String?,
    private val executeVerified: (OperatorStep, Boolean) -> Boolean
) : UniversalCommandAdapter {
    override val platform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
    override val supportedActions: Set<OperatorActionType> = route.actions

    override fun execute(step: OperatorStep, confirmed: Boolean): Boolean {
        if (step.action !in supportedActions) return false
        val packageName = foregroundPackage()?.takeIf { it.isNotBlank() } ?: return false
        if (UniversalServiceRoutes.forActionTarget(packageName, step) != route) return false
        // Delegate contract is explicit: callback must include fresh state verification.
        return runCatching { executeVerified(step, confirmed) }.getOrDefault(false)
    }
}

object UniversalServiceAdapterFactory {
    fun whatsapp(foregroundPackage: () -> String?, executeVerified: (OperatorStep, Boolean) -> Boolean) =
        ForegroundServiceCommandAdapter("android_whatsapp", UniversalServiceRoutes.all.single { it.service == UniversalService.WHATSAPP }, foregroundPackage, executeVerified)

    fun instagram(foregroundPackage: () -> String?, executeVerified: (OperatorStep, Boolean) -> Boolean) =
        ForegroundServiceCommandAdapter("android_instagram", UniversalServiceRoutes.all.single { it.service == UniversalService.INSTAGRAM }, foregroundPackage, executeVerified)

    fun facebook(foregroundPackage: () -> String?, executeVerified: (OperatorStep, Boolean) -> Boolean) =
        ForegroundServiceCommandAdapter("android_facebook", UniversalServiceRoutes.all.single { it.service == UniversalService.FACEBOOK }, foregroundPackage, executeVerified)

    fun email(foregroundPackage: () -> String?, executeVerified: (OperatorStep, Boolean) -> Boolean) =
        ForegroundServiceCommandAdapter("android_email", UniversalServiceRoutes.all.single { it.service == UniversalService.EMAIL }, foregroundPackage, executeVerified)

    fun browser(foregroundPackage: () -> String?, executeVerified: (OperatorStep, Boolean) -> Boolean) =
        ForegroundServiceCommandAdapter("android_browser", UniversalServiceRoutes.all.single { it.service == UniversalService.BROWSER }, foregroundPackage, executeVerified)
}

/**
 * Versioned transport contract shared by Android, browser and Windows companion.
 * A transport acknowledgement is never a verified action result.
 */
object UniversalCommandProtocol {
    const val VERSION = 1
    const val MAX_COMMAND_ID_LENGTH = 128
    const val MAX_EVIDENCE_ITEMS = 64

    enum class Action {
        OPEN, CLICK, TYPE, SCROLL, BACK, HOME, SWIPE, KEY_PRESS, READ, CREATE,
        DESKTOP_ACTION, SEND, LIKE, FOLLOW, COMMENT, SHARE, SELECT_FILE, CANCEL
    }
    enum class Outcome { ACCEPTED, EXECUTED_UNVERIFIED, VERIFIED, REJECTED, UNKNOWN }

    data class Request(
        val protocolVersion: Int = VERSION,
        val commandId: String,
        val idempotencyKey: String,
        val target: String,
        val action: Action,
        val payload: String = "",
        val requiresUserConfirmation: Boolean = false
    ) {
        fun isValid(): Boolean =
            protocolVersion == VERSION &&
                commandId.matches(Regex("^[A-Za-z0-9_-]{1,128}$")) &&
                idempotencyKey.matches(Regex("^[A-Za-z0-9_-]{1,128}$")) &&
                target.isNotBlank() && target.length <= 256 && payload.length <= 4000

        /** Exact camelCase v1 wire representation used by Windows and browser endpoints. */
        fun toWire(): Map<String, Any?> = mapOf(
            "protocolVersion" to protocolVersion,
            "commandId" to commandId,
            "idempotencyKey" to idempotencyKey,
            "target" to target,
            "action" to action.name,
            "payload" to payload,
            "requiresUserConfirmation" to requiresUserConfirmation
        )

        companion object {
            fun fromWire(value: Map<String, Any?>): Request? {
                if (value.keys.any { it !in setOf("protocolVersion", "commandId", "idempotencyKey", "target", "action", "payload", "requiresUserConfirmation") }) return null
                val action = (value["action"] as? String)?.let { runCatching { Action.valueOf(it) }.getOrNull() } ?: return null
                val request = Request(
                    protocolVersion = value["protocolVersion"] as? Int ?: return null,
                    commandId = value["commandId"] as? String ?: return null,
                    idempotencyKey = value["idempotencyKey"] as? String ?: return null,
                    target = value["target"] as? String ?: return null,
                    action = action,
                    payload = if ("payload" in value) value["payload"] as? String ?: return null else "",
                    requiresUserConfirmation = if ("requiresUserConfirmation" in value)
                        value["requiresUserConfirmation"] as? Boolean ?: return null else false
                )
                return request.takeIf { it.isValid() }
            }
        }
    }

    data class Evidence(
        val source: String,
        val observedAtEpochMs: Long,
        val packageOrOrigin: String,
        val postcondition: String,
        val matched: Boolean
    ) {
        fun toWire(): Map<String, Any?> = mapOf(
            "source" to source,
            "observedAtEpochMs" to observedAtEpochMs,
            "packageOrOrigin" to packageOrOrigin,
            "postcondition" to postcondition,
            "matched" to matched
        )
    }

    data class Response(
        val protocolVersion: Int = VERSION,
        val commandId: String,
        val outcome: Outcome,
        val reason: String,
        val evidence: List<Evidence> = emptyList()
    ) {
        fun mayReportSuccess(): Boolean =
            protocolVersion == VERSION &&
                commandId.matches(Regex("^[A-Za-z0-9_-]{1,128}$")) &&
                outcome == Outcome.VERIFIED && reason.length <= 256 &&
                evidence.isNotEmpty() && evidence.size <= MAX_EVIDENCE_ITEMS &&
                evidence.all {
                    it.matched && it.source.isNotBlank() && it.source.length <= 80 &&
                        it.observedAtEpochMs > 0 &&
                        it.packageOrOrigin.isNotBlank() && it.packageOrOrigin.length <= 512 &&
                        it.postcondition.isNotBlank() && it.postcondition.length <= 256
                }

        fun toWire(): Map<String, Any?> = mapOf(
            "protocolVersion" to protocolVersion,
            "commandId" to commandId,
            "outcome" to outcome.name,
            "reason" to reason.take(256),
            "evidence" to evidence.take(MAX_EVIDENCE_ITEMS).map { it.toWire() }
        )

        companion object {
            fun fromWire(value: Map<String, Any?>): Response? {
                if (value.keys.any { it !in setOf("protocolVersion", "commandId", "outcome", "reason", "evidence") }) return null
                val outcome = (value["outcome"] as? String)?.let { runCatching { Outcome.valueOf(it) }.getOrNull() } ?: return null
                val rawEvidence = if ("evidence" in value) {
                    value["evidence"] as? List<*> ?: return null
                } else emptyList<Any?>()
                if (rawEvidence.size > MAX_EVIDENCE_ITEMS) return null
                val evidence = rawEvidence.map { raw ->
                    val item = raw as? Map<*, *> ?: return null
                    // Evidence is part of the trust boundary: reject unknown nested fields too.
                    if (item.keys.any { it !in setOf(
                            "source", "observedAtEpochMs", "packageOrOrigin", "postcondition", "matched"
                        ) }) return null
                    Evidence(
                        source = item["source"] as? String ?: return null,
                        observedAtEpochMs = item["observedAtEpochMs"] as? Long
                            ?: (item["observedAtEpochMs"] as? Int)?.toLong() ?: return null,
                        packageOrOrigin = item["packageOrOrigin"] as? String ?: return null,
                        postcondition = item["postcondition"] as? String ?: return null,
                        matched = item["matched"] as? Boolean ?: return null
                    )
                }
                val response = Response(
                    protocolVersion = value["protocolVersion"] as? Int ?: return null,
                    commandId = value["commandId"] as? String ?: return null,
                    outcome = outcome,
                    reason = value["reason"] as? String ?: return null,
                    evidence = evidence
                )
                if (response.protocolVersion != VERSION ||
                    !response.commandId.matches(Regex("^[A-Za-z0-9_-]{1,128}$")) ||
                    response.reason.length > 256) return null
                return response
            }
        }
    }

    /** Replaying a completed or uncertain external mutation is forbidden. */
    enum class ReplayDecision { FIRST_ATTEMPT, RETURN_PRIOR_RESULT, BLOCK_UNCERTAIN_RETRY }
    fun replayDecision(previous: Outcome?): ReplayDecision = when (previous) {
        null -> ReplayDecision.FIRST_ATTEMPT
        Outcome.VERIFIED, Outcome.REJECTED -> ReplayDecision.RETURN_PRIOR_RESULT
        Outcome.ACCEPTED, Outcome.EXECUTED_UNVERIFIED, Outcome.UNKNOWN ->
            ReplayDecision.BLOCK_UNCERTAIN_RETRY
    }
}


/**
 * Maps legacy desktop action names to the shared v1 protocol without changing their meaning.
 * Payloads retain the exact allow-listed action kind; unsupported kinds fail closed.
 */
object UniversalCommandActionMapping {
    fun matchesLegacyKind(kind: String, action: UniversalCommandProtocol.Action): Boolean =
        fromLegacyKind(kind) == action

    fun fromLegacyKind(kind: String): UniversalCommandProtocol.Action? = when (kind) {
        "open_app", "browser_workspace", "browser_open", "open_file", "file_open",
        "folder_open" -> UniversalCommandProtocol.Action.OPEN
        "click_text", "tap", "double_click", "right_click", "ocr_click",
        "ocr_double_click", "ocr_right_click" -> UniversalCommandProtocol.Action.CLICK
        "type", "browser_fill" -> UniversalCommandProtocol.Action.TYPE
        "scroll" -> UniversalCommandProtocol.Action.SCROLL
        "back" -> UniversalCommandProtocol.Action.BACK
        "home" -> UniversalCommandProtocol.Action.HOME
        "swipe", "ocr_drag" -> UniversalCommandProtocol.Action.SWIPE
        "key_press" -> UniversalCommandProtocol.Action.KEY_PRESS
        "browser_read", "browser_extract", "ocr", "screenshot", "file_list",
        "file_read", "file_search", "workspace_list", "workspace_read",
        "find_file", "list_folder" -> UniversalCommandProtocol.Action.READ
        "workspace_create", "file_write", "folder_create" -> UniversalCommandProtocol.Action.CREATE
        "select_file" -> UniversalCommandProtocol.Action.SELECT_FILE
        "copy_file", "move_file", "file_manage", "media_control", "system_control",
        "hardware_status", "set_volume", "set_brightness", "power", "offline_chat",
        "code_assistant", "clipboard_transform", "browser_choice" ->
            UniversalCommandProtocol.Action.DESKTOP_ACTION
        else -> null
    }
}

/** Selects one exact service adapter at runtime; no duplicate registry routes. */
class UniversalServiceAdapterSet(
    foregroundPackage: () -> String?,
    executeVerified: (OperatorStep, Boolean) -> Boolean,
    private val executeGenericAndroid: (OperatorStep, Boolean) -> Boolean
) {
    private val packageReader = foregroundPackage
    private val serviceAdapters = listOf(
        UniversalServiceAdapterFactory.whatsapp(packageReader, executeVerified),
        UniversalServiceAdapterFactory.instagram(packageReader, executeVerified),
        UniversalServiceAdapterFactory.facebook(packageReader, executeVerified),
        UniversalServiceAdapterFactory.email(packageReader, executeVerified),
        UniversalServiceAdapterFactory.browser(packageReader, executeVerified)
    )

    fun execute(step: OperatorStep, confirmed: Boolean): Boolean {
        val packageName = packageReader()?.takeIf { it.isNotBlank() } ?: return false
        val route = UniversalServiceRoutes.forPackage(packageName)
        if (route == null) {
            // Social and send mutations must never fall through to a generic app adapter.
            if (UniversalServiceRoutes.isExternalMutationTarget(step.target)) return false
            return runCatching { executeGenericAndroid(step, confirmed) }.getOrDefault(false)
        }
        val expectedId = when (route.service) {
            UniversalService.WHATSAPP -> "android_whatsapp"
            UniversalService.INSTAGRAM -> "android_instagram"
            UniversalService.FACEBOOK -> "android_facebook"
            UniversalService.EMAIL -> "android_email"
            UniversalService.BROWSER -> "android_browser"
            UniversalService.WINDOWS -> return false
        }
        val adapter = serviceAdapters.singleOrNull {
            it.id == expectedId && step.action in it.supportedActions
        }?.takeIf { UniversalServiceRoutes.forActionTarget(packageName, step) == route }
            ?: return false
        return adapter.execute(step, confirmed)
    }
}
