package com.Lia.assistant.voice

import android.content.Context
import org.json.JSONObject

/** Offline, explicit Gita requests only; never invent a Hindi translation. */
object GitaVoiceLesson {
    private val subject = Regex("""(?i)(भगवद?्गीता|भगवत\s*गीता|भगवान\s*गीता|गीता|gita|geeta|bhagavad)""")
    private val request = Regex("(?i)(सुन|बोल|बत|पढ़|पाठ|अर्थ|श्लोक|अध्याय|verse|chapter|read|recite|speak|tell|explain)")
    private val number = Regex("\\d+")
    private val hindiNumbers = mapOf("पहला" to 1,"पहले" to 1,"एक" to 1,"दूसरा" to 2,"दो" to 2,"तीसरा" to 3,"तीन" to 3,"चौथा" to 4,"चार" to 4,"पांच" to 5,"पाँच" to 5,"छह" to 6,"सात" to 7,"आठ" to 8,"नौ" to 9,"दस" to 10)
    fun matches(text: String) = subject.containsMatchIn(text) && request.containsMatchIn(text)
    fun render(context: Context, text: String): String? {
        if (!matches(text)) return null
        val nums = number.findAll(text).map { it.value.toIntOrNull() ?: 0 }.toList()
        val spokenNums = Regex("[\\s,।]+").split(text).mapNotNull { hindiNumbers[it] }
        val all = if (nums.isNotEmpty()) nums else spokenNums
        val chapter = all.getOrNull(0) ?: 1
        val verse = all.getOrNull(1) ?: 1
        if (chapter !in 1..18 || verse < 1) return "कृपया गीता का अध्याय 1 से 18 और सही श्लोक संख्या बताइए।"
        val data = runCatching {
            val file = "training/gita/chapter-%02d-700-v1.json".format(chapter)
            JSONObject(context.assets.open(file).bufferedReader().use { it.readText() })
        }.getOrNull() ?: return "गीता का स्थानीय पाठ उपलब्ध नहीं है।"
        val verses = data.getJSONArray("verses")
        val entry = (0 until verses.length()).map { verses.getJSONObject(it) }.firstOrNull { it.optInt("verse") == verse }
            ?: return "अध्याय $chapter में श्लोक $verse उपलब्ध नहीं है।"
        val original = entry.getString("sanskrit")
        val meaning = if (chapter == 2 && verse == 47)
            "आपका अधिकार कर्म करने में है, फल पर नहीं। फल को ही कर्म का कारण मत बनाइए और अकर्मण्यता में भी आसक्ति मत रखिए।"
        else null
        return buildString {
            append("श्रीमद्भगवद्गीता, अध्याय $chapter, श्लोक $verse। संस्कृत पाठ:\n")
            append(original)
            if (meaning != null) append("\nहिंदी भावार्थ: $meaning")
            else append("\nहिंदी भावार्थ इस श्लोक के लिए सत्यापित नहीं है।")
        }
    }
}
