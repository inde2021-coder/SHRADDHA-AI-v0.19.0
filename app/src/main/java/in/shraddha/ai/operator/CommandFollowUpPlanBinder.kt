package `in`.shraddha.ai.operator

import org.json.JSONTokener

/** Binds only a previously and explicitly selected app/file reference to a follow-up plan. */
object CommandFollowUpPlanBinder {
    data class Result(val validationCommand: String, val plannerJson: String, val error: String? = null)

    fun bind(
        command: String,
        plannerJson: String,
        resolveReference: (String, CommandReferenceType) -> CommandReferenceResolution =
            CommandFollowUpContextRuntime::resolve
    ): Result {
        if (command.isBlank() || command.length > 3000 || plannerJson.length !in 1..20_000) {
            return Result(command, plannerJson, "Follow-up command या plan की सीमा अमान्य है।")
        }
        val references = listOf(
            CommandReferenceType.FILE to resolveReference(command, CommandReferenceType.FILE),
            CommandReferenceType.APP to resolveReference(command, CommandReferenceType.APP),
            CommandReferenceType.CONTACT to resolveReference(command, CommandReferenceType.CONTACT)
        )
        val resolved = mutableListOf<ExplicitCommandReference>()
        for ((type, resolution) in references) {
            when (resolution) {
                is CommandReferenceResolution.Resolved -> {
                    val phraseRequested = when (type) {
                        CommandReferenceType.FILE -> FILE_FOLLOW_UP.containsMatchIn(command)
                        CommandReferenceType.APP -> APP_FOLLOW_UP.containsMatchIn(command)
                        CommandReferenceType.CONTACT -> CONTACT_FOLLOW_UP.containsMatchIn(command)
                        else -> false
                    }
                    if (phraseRequested) resolved += resolution.reference
                }
                CommandReferenceResolution.NoReferenceRequested -> Unit
                CommandReferenceResolution.MissingOrExpired -> {
                    val phraseRequested = when (type) {
                        CommandReferenceType.FILE -> FILE_FOLLOW_UP.containsMatchIn(command)
                        CommandReferenceType.APP -> APP_FOLLOW_UP.containsMatchIn(command)
                        CommandReferenceType.CONTACT -> CONTACT_FOLLOW_UP.containsMatchIn(command)
                        else -> false
                    }
                    if (phraseRequested) {
                        val message = when (type) {
                            CommandReferenceType.FILE -> "पिछली चुनी हुई file का reference उपलब्ध या valid नहीं है। File फिर से चुनें।"
                            CommandReferenceType.APP -> "पिछली verified app का reference उपलब्ध या valid नहीं है। App का नाम बताएं।"
                            CommandReferenceType.CONTACT -> "पिछला verified contact उपलब्ध या valid नहीं है। Recipient का नाम फिर से बताएं।"
                            else -> "Follow-up reference उपलब्ध नहीं है।"
                        }
                        return Result(command, plannerJson, message)
                    }
                }
                CommandReferenceResolution.TypeMismatch ->
                    return Result(command, plannerJson, "Follow-up reference का type मेल नहीं खाता।")
            }
        }
        if (resolved.isEmpty()) return Result(command, plannerJson)
        val tokener = JSONTokener(plannerJson)
        val root = runCatching { tokener.nextValue() as? org.json.JSONObject }.getOrNull()
            ?: return Result(command, plannerJson, "Follow-up plan का JSON अमान्य है।")
        if (runCatching { tokener.nextClean() != '\u0000' }.getOrDefault(true)) {
            return Result(command, plannerJson, "Follow-up plan में JSON के बाद अतिरिक्त सामग्री मिली।")
        }
        val steps = root.optJSONArray("steps")
            ?: return Result(command, plannerJson, "Follow-up plan में steps नहीं मिले।")
        for (reference in resolved) {
            val actionName = when (reference.type) {
                CommandReferenceType.FILE -> "SELECT_FILE"
                CommandReferenceType.APP -> "OPEN_APP"
                CommandReferenceType.CONTACT -> "CLICK_TEXT"
                else -> return Result(command, plannerJson, "इस follow-up reference type का समर्थन नहीं है।")
            }
            val matches = (0 until steps.length()).mapNotNull { index ->
                steps.optJSONObject(index)?.takeIf {
                    it.optString("action").equals(actionName, ignoreCase = true)
                }
            }
            if (reference.type == CommandReferenceType.CONTACT) {
                val sendSteps = matches.filter { SEND_TARGET.containsMatchIn(it.optString("target")) }
                val recipientSteps = matches.filterNot {
                    SEND_TARGET.containsMatchIn(it.optString("target")) ||
                        isContactNavigationTarget(it.optString("target"))
                }
                if (sendSteps.size != 1 || recipientSteps.size != 1) return Result(
                    command, plannerJson,
                    "Same-contact follow-up के लिए एक unique recipient-selection step और एक Send step आवश्यक है।"
                )
                val recipientStep = recipientSteps.single()
                val previousTarget = recipientStep.optString("target")
                recipientStep.put("target", reference.displayLabel)
                val expectedAfterSelection = recipientStep.optString("expectedVisibleText")
                if (previousTarget.isNotBlank() && expectedAfterSelection.contains(previousTarget, ignoreCase = true)) {
                    recipientStep.put(
                        "expectedVisibleText",
                        expectedAfterSelection.replace(previousTarget, reference.displayLabel, ignoreCase = true)
                    )
                }
            } else {
                if (matches.size != 1) return Result(
                    command, plannerJson,
                    "Follow-up में एक unique $actionName step आवश्यक है।"
                )
                val step = matches.single()
                step.put("target", reference.displayLabel)
                if (reference.type == CommandReferenceType.FILE) step.put("expectedVisibleText", reference.displayLabel)
            }
        }
        val validationCommand = buildString {
            append(command)
            resolved.forEach { reference ->
                append(" ").append(reference.displayLabel)
                if (reference.type == CommandReferenceType.CONTACT) {
                    // Only allow-listed navigation labels from the validated plan
                    // are added so the downstream planner can verify each UI step.
                    val navigationLabels = (0 until steps.length()).mapNotNull { index ->
                        steps.optJSONObject(index)?.optString("target")
                            ?.takeIf(::isContactNavigationTarget)
                    }.distinct()
                    navigationLabels.forEach { append(" ").append(it) }

                    // The recipient-selection step may describe its verified result as
                    // "Chat with <contact>" rather than using the contact name alone.
                    // Bind only that exact postcondition when it contains this selected
                    // contact; never import arbitrary AI-generated expected text.
                    val selectedRecipientPostcondition = (0 until steps.length()).mapNotNull { index ->
                        steps.optJSONObject(index)?.takeIf { step ->
                            !SEND_TARGET.containsMatchIn(step.optString("target")) &&
                                !isContactNavigationTarget(step.optString("target")) &&
                                step.optString("target").equals(reference.displayLabel, ignoreCase = true)
                        }?.optString("expectedVisibleText")
                    }.singleOrNull()?.takeIf {
                        isContactSelectionPostcondition(it, reference.displayLabel)
                    }
                    if (!selectedRecipientPostcondition.isNullOrBlank()) {
                        append(" ").append(selectedRecipientPostcondition)
                    }
                }
            }
        }
        return Result(validationCommand, root.toString())
    }

    private val FILE_FOLLOW_UP = Regex(
        """(?<![\p{L}\p{N}])(?:same file|उसी फाइल|उसी फ़ाइल|वही फाइल|वही फ़ाइल)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val APP_FOLLOW_UP = Regex(
        """(?<![\p{L}\p{N}])(?:same app|same application|उसी ऐप|वही ऐप)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val CONTACT_FOLLOW_UP = Regex(
        """(?<![\p{L}\p{N}])(?:same person|same contact|उसे|उसको|उसी को)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private fun isContactSelectionPostcondition(value: String, contact: String): Boolean {
        val normalized = value.lowercase(java.util.Locale.ROOT)
            .replace(Regex("\\s+"), " ").trim()
        val name = contact.lowercase(java.util.Locale.ROOT)
            .replace(Regex("\\s+"), " ").trim()
        if (name.isBlank()) return false
        return normalized in setOf(
            "chat with $name",
            "conversation with $name",
            "message $name",
            "$name chat",
            "$name के साथ चैट",
            "$name से चैट"
        )
    }

    private fun isContactNavigationTarget(target: String): Boolean {
        val normalized = target.lowercase(java.util.Locale.ROOT)
            .replace(Regex("\\s+"), " ").trim()
        val exact = setOf(
            "chats", "chat", "search", "search contacts", "search people",
            "messages", "message", "contacts", "contact", "new chat",
            "start chat", "compose", "inbox", "back", "close", "cancel",
            "खोज", "चैट", "संदेश", "संपर्क", "नई चैट", "नया चैट", "संदेश लिखें"
        )
        return normalized in exact ||
            normalized.startsWith("search ") ||
            normalized.startsWith("खोज ")
    }

    private val SEND_TARGET = Regex("""(?iu)(?<![\p{L}\p{N}])(?:send|भेजें|भेजो|सेंड)(?![\p{L}\p{N}])""")
}
