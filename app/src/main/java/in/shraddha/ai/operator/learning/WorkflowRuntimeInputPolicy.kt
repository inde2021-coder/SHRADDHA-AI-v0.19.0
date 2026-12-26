package `in`.shraddha.ai.operator.learning

/** Resolves per-run variables without ever treating a variable name as its literal value. */
object WorkflowRuntimeInputPolicy {
    data class Result(val value: String? = null, val error: String = "") {
        val valid: Boolean get() = value != null && error.isBlank()
    }

    fun resolve(step: LearnedStep, values: Map<String, String>): Result {
        val requiresInput = step.action.equals("TYPE", true) || step.action.equals("SELECT_FILE", true)
        if (!requiresInput) return Result(value = values[step.inputTemplate] ?: step.inputTemplate)
        val key = step.inputTemplate.trim()
        if (key.isBlank()) return Result(error = "इस workflow step में runtime variable key नहीं है।")
        val value = values[key] ?: return Result(
            error = "चरण के लिए '$key' का वास्तविक input नहीं मिला। केवल इसी task के लिए value या file चुनें।"
        )
        if (value.isBlank() || value.length > 1_000 || value.any { it.isISOControl() }) {
            return Result(error = "Runtime input खाली, बहुत लंबा या control characters वाला है।")
        }
        return Result(value = value)
    }
}
