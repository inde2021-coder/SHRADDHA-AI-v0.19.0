package \`in\`.shraddha.ai.operator.files

/** Shared bounds for user-selected multi-file operations. */
internal object FileSelectionPolicy {
    const val MAX_SELECTED_FILES = 10

    fun isAllowedCount(count: Int): Boolean = count in 1..MAX_SELECTED_FILES
    fun isSingleFileActionAllowed(count: Int): Boolean = count == 1
    fun shareAction(count: Int): String? = when {
        !isAllowedCount(count) -> null
        count == 1 -> "android.intent.action.SEND"
        else -> "android.intent.action.SEND_MULTIPLE"
    }
}
