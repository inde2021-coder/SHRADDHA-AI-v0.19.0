package com.Lia.assistant.voice.mithi
import java.io.File
/** Edge-only encoder is not used by Mithi Tiny. */
internal class MithiEdgePieces(@Suppress("UNUSED_PARAMETER") directory:File) {
    fun encode(@Suppress("UNUSED_PARAMETER") words:List<String>):Pair<LongArray,IntArray> =
        error("Edge encoder is not part of Mithi Tiny.")
}