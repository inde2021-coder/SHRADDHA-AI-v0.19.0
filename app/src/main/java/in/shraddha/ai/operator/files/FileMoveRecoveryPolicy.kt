package `in`.shraddha.ai.operator.files

/** Prevents rollback from deleting the only surviving copy after a partial Move. */
internal object FileMoveRecoveryPolicy {
    fun shouldRollbackDestinationCopies(isMove: Boolean, sourceDeletionStarted: Boolean): Boolean =
        !isMove || !sourceDeletionStarted
}
