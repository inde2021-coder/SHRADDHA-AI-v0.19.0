package com.Lia.assistant.voice.mithi
import java.io.File
import org.json.JSONObject
/** Flash-only conditioning is intentionally excluded from Tiny. */
internal class FlashConditioning(@Suppress("UNUSED_PARAMETER") source:File) {
    fun depth(@Suppress("UNUSED_PARAMETER") directory:File,@Suppress("UNUSED_PARAMETER") config:JSONObject):Pair<JSONObject,MithiDepth> =
        error("Flash conditioning is not part of Mithi Tiny.")
    fun style(@Suppress("UNUSED_PARAMETER") speaker:String,@Suppress("UNUSED_PARAMETER") phonemeLength:Int):FloatArray =
        error("Flash conditioning is not part of Mithi Tiny.")
}