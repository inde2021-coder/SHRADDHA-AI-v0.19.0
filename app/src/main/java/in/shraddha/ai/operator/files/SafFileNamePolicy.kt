package `in`.shraddha.ai.operator.files

/** Filename validation shared by SAF create and rename actions. */
internal object SafFileNamePolicy {
    fun isValid(name: String): Boolean =
        name.isNotBlank() &&
            name == name.trim() &&
            name.length <= 120 &&
            name !in setOf(".", "..") &&
            name.none { it.isISOControl() || it == '/' || it == '\\' }
}
