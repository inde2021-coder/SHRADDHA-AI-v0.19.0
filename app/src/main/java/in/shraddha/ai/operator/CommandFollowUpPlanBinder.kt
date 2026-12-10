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
                is CommandReferenceResolution.Resolved -> resolved += resolution.reference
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
        val root = runCatching { JSONTokener(plannerJson).nextValue() as? org.json.JSONObject }.getOrNull()
            ?: return Result(command, plannerJson, "Follow-up plan का JSON अमान्य है।")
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
            if (matches.size != 1) return Result(
                command, plannerJson,
                "Follow-up में ${reference.type.name.lowercase()} के लिए ठीक एक $actionName step आवश्यक है।"
            )
            val step = matches.single()
            if (reference.type == CommandReferenceType.CONTACT) {
                val target = step.optString("target")
                if (!SEND_TARGET.containsMatchIn(target)) return Result(
                    command, plannerJson, "पिछला contact केवल स्पष्ट one-to-one Send action के लिए इस्तेमाल हो सकता है।"
                )
            } else {
                step.put("target", reference.displayLabel)
                if (reference.type == CommandReferenceType.FILE) step.put("expectedVisibleText", reference.displayLabel)
            }
        }
        val validationCommand = buildString {
            append(command)
            resolved.forEach { append(" ").append(it.displayLabel) }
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
    private val SEND_TARGET = Regex("""(?iu)(?:send|भेजें|भेजो|सेंड)""")
}
