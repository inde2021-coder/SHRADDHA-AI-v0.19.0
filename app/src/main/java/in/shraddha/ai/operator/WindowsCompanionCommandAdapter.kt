package `in`.shraddha.ai.operator

import org.json.JSONObject

/** Builds only the exact PC action schemas that the Windows receiver independently verifies. */
internal object WindowsCompanionActionPayload {
    fun requiresPcConfirmation(step: OperatorStep): Boolean {
        val isSendControl = Regex(
            "(?i)^(send|send message|send now|भेजें|भेजो|सेंड)$"
        ).matches(step.target.trim())
        val recipient = step.requiredContextText.trim()
        val message = step.expectedMessageText
        val oneToOne = recipient.isNotBlank() && recipient.length <= 160 &&
            !Regex("(?i)\\b(all|everyone|group|broadcast|team|and|or)\\b|सभी|सबको|ग्रुप|समूह|और|आणि|[,/&;+]")
                .containsMatchIn(recipient)
        val exactMessage = message.isNotBlank() && message.length <= 2_000 &&
            step.expectedVisibleText == message
        return !(isSendControl && step.explicitlyAuthorizedByUser && oneToOne && exactMessage)
    }

    fun fromStep(step: OperatorStep): JSONObject? {
        val target = step.target.trim()
        return when (step.action) {
            OperatorActionType.OPEN_APP -> JSONObject()
                .put("kind", "open_app")
                .put("appName", target)
            OperatorActionType.CLICK_TEXT -> {
                if (target.isBlank() || target.length > 120 ||
                    step.expectedVisibleText.isBlank() || step.expectedVisibleText.length > 120) return null
                val highImpactTarget = Regex(
                    "(?i)\\b(send|post|publish|share|forward|follow|unfollow|comment|like|delete|remove|submit|pay|transfer|purchase|buy)\\b|भेज|प्रकाशित|शेयर|फॉलो|कमेंट|लाइक|हटाएं|सबमिट|भुगतान"
                ).containsMatchIn(target)
                if (highImpactTarget && step.requiredContextText.isBlank()) return null
                JSONObject()
                    .put("kind", "click_text")
                    .put("text", target)
                    .put("expectedVisibleText", step.expectedVisibleText)
                    .put("requiredContextText", step.requiredContextText)
                    .put("expectedMessageText", step.expectedMessageText)
                    .put("explicitlyAuthorizedByUser", step.explicitlyAuthorizedByUser)
            }
            OperatorActionType.TYPE_TEXT -> {
                if (target.isBlank() || target.length > 120 ||
                    step.value.isBlank() || step.value.length > 2_000) return null
                JSONObject().put("kind", "type").put("target", target).put("text", step.value)
            }
            OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD -> {
                if (step.expectedVisibleText.isBlank() || step.expectedVisibleText.length > 120) return null
                JSONObject().put("kind", "scroll")
                    .put("amount", if (step.action == OperatorActionType.SCROLL_BACKWARD) 3 else -3)
                    .put("expectedVisibleText", step.expectedVisibleText)
            }
            OperatorActionType.BACK, OperatorActionType.HOME -> {
                if (step.expectedVisibleText.isBlank() || step.expectedVisibleText.length > 120) return null
                JSONObject().put("kind", if (step.action == OperatorActionType.BACK) "back" else "home")
                    .put("expectedVisibleText", step.expectedVisibleText)
            }
            else -> null
        }
    }
}

/**
 * Windows actions are advertised only when the paired companion can independently
 * verify a fresh UI Automation postcondition for the exact action and target.
 */
class WindowsCompanionCommandAdapter(
    private val executeVerified: (OperatorStep, Boolean) -> Boolean
) : UniversalCommandAdapter {
    constructor(executeVerified: (OperatorStep) -> Boolean) : this({ step, _ ->
        executeVerified(step)
    })

    constructor() : this({ step, _ ->
        val eligible = `in`.shraddha.ai.link.DeviceLinkManager.pairedDevices().filter {
            it.online && it.platform.contains("windows", ignoreCase = true) &&
                `in`.shraddha.ai.link.DeviceLinkManager.isE2ETrusted(it.id)
        }
        if (eligible.size != 1) false else {
            val action = WindowsCompanionActionPayload.fromStep(step)
            if (action == null) false else {
                val result = `in`.shraddha.ai.link.DeviceLinkManager.sendActionAndAwaitResult(
                    eligible.single().id, action, timeoutMs = 45_000L,
                    // Windows still requires its own local approval for every remote action.
                    requiresUserConfirmation = WindowsCompanionActionPayload.requiresPcConfirmation(step)
                )
                result?.ok == true && result.outcome == "VERIFIED"
            }
        }
    })

    override val id: String = "windows_companion"
    override val platform: UniversalCommandPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
    override val supportedActions: Set<OperatorActionType> = setOf(
        OperatorActionType.OPEN_APP,
        OperatorActionType.CLICK_TEXT,
        OperatorActionType.TYPE_TEXT,
        OperatorActionType.BACK,
        OperatorActionType.HOME,
        OperatorActionType.SCROLL_FORWARD,
        OperatorActionType.SCROLL_BACKWARD
    )

    private val verifiedAppTargets = setOf(
        "notepad", "calculator", "paint", "task manager",
        "edge", "chrome", "powershell", "terminal", "settings"
    )

    override fun execute(step: OperatorStep, confirmed: Boolean): Boolean {
        if (step.action !in supportedActions) return false
        if (step.action == OperatorActionType.OPEN_APP &&
            step.target.trim().lowercase(java.util.Locale.ROOT) !in verifiedAppTargets) return false
        if (WindowsCompanionActionPayload.fromStep(step) == null) return false
        return runCatching { executeVerified(step, confirmed) }.getOrDefault(false)
    }
}
