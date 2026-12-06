package `in`.shraddha.ai.operator.files

/** Shared bounds for user-selected multi-file operations. */
internal object FileSelectionPolicy {
    const val MAX_SELECTED_FILES = 10

    fun isAllowedCount(count: Int): Boolean = count in 1..MAX_SELECTED_FILES
    fun isSingleFileActionAllowed(count: Int): Boolean = count == 1
    fun hasUniqueSafeNames(names: List<String>): Boolean {
        if (!isAllowedCount(names.size)) return false
        if (names.any { name ->
                name.isBlank() || name == "." || name == ".." ||
                    name.contains("/") || name.indexOf(92) >= 0 || name.any(Char::isISOControl)
            }) return false
        return names.map { it.lowercase(java.util.Locale.ROOT) }.distinct().size == names.size
    }
    fun shareAction(count: Int): String? = when {
        !isAllowedCount(count) -> null
        count == 1 -> "android.intent.action.SEND"
        else -> "android.intent.action.SEND_MULTIPLE"
    }
}
