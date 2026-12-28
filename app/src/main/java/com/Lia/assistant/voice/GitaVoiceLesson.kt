package com.Lia.assistant.voice

import android.content.Context
import org.json.JSONObject

/** Offline, explicit Gita requests only; never invent a Hindi translation. */
object GitaVoiceLesson {
    private val subject = Regex("""(?i)(भगवद?्गीता|भगवत\s*गीता|भगवान\s*गीता|गीता|gita|geeta|bhagavad)""")
    private val request = Regex("(?i)(सुन|बोल|बत|पढ़|पाठ|अर्थ|श्लोक|अध्याय|verse|chapter|read|recite|speak|tell|explain)")
    private val number = Regex("""[0-9०-९]+""")
    private val chapterLabel = Regex("""(?i)(अध्याय|chapter)\\s*([0-9०-९]+)""")
    private val verseLabel = Regex("""(?i)(श्लोक|verse)\\s*([0-9०-९]+)""")
    private val words = listOf("शून्य","एक","दो","तीन","चार","पाँच","छह","सात","आठ","नौ","दस","ग्यारह","बारह","तेरह","चौदह","पंद्रह","सोलह","सत्रह","अठारह","उन्नीस","बीस","इक्कीस","बाईस","तेईस","चौबीस","पच्चीस","छब्बीस","सत्ताईस","अट्ठाईस","उनतीस","तीस","इकतीस","बत्तीस","तैंतीस","चौंतीस","पैंतीस","छत्तीस","सैंतीस","अड़तीस","उनतालीस","चालीस","इकतालीस","बयालीस","तैंतालीस","चवालीस","पैंतालीस","छियालीस","सैंतालीस","अड़तालीस","उनचास","पचास")
    private val hindiNumbers = words.withIndex().associate { it.value to it.index } + mapOf("पहला" to 1,"पहले" to 1,"दूसरा" to 2,"तीसरा" to 3,"चौथा" to 4,"चार" to 4,"पांच" to 5,"सातवां" to 7)
    fun matches(text: String) = subject.containsMatchIn(text) && request.containsMatchIn(text)
    private fun intValue(raw: String): Int? {
        val normalized = raw.map { if (it in '०'..'९') ('0'.code + (it - '०')).toChar() else it }.joinToString("")
        return normalized.toIntOrNull()
    }
    fun render(context: Context, text: String): String? {
        if (!matches(text)) return null
        val nums = number.findAll(text).mapNotNull { intValue(it.value) }.toList()
        val spokenNums = Regex("[\\s,।]+").split(text).mapNotNull { hindiNumbers[it] }
        val all = if (nums.isNotEmpty()) nums else spokenNums
        val labeledChapter = chapterLabel.find(text)?.groupValues?.get(2)?.let(::intValue)
        val labeledVerse = verseLabel.find(text)?.groupValues?.get(2)?.let(::intValue)
        val chapter = labeledChapter ?: if (verseLabel.containsMatchIn(text) && labeledVerse != null && all.size == 1) 1 else all.getOrNull(0) ?: 1
        val verse = labeledVerse ?: all.getOrNull(1) ?: 1
        if (chapter !in 1..18 || verse < 1) return "कृपया गीता का अध्याय 1 से 18 और सही श्लोक संख्या बताइए।"
        val data = runCatching {
            val file = "training/gita/chapter-%02d-700-v1.json".format(chapter)
            JSONObject(context.assets.open(file).bufferedReader().use { it.readText() })
        }.getOrNull() ?: return "गीता का स्थानीय पाठ उपलब्ध नहीं है।"
        val verses = data.getJSONArray("verses")
        val entries = (0 until verses.length()).map { verses.getJSONObject(it) }
        val index = entries.indexOfFirst { it.optInt("verse") == verse }
        if (index < 0) return "अध्याय $chapter में श्लोक $verse उपलब्ध नहीं है।"
        val chapterMode = (chapterLabel.containsMatchIn(text) || text.contains("अध्याय", true) || text.contains("chapter", true)) &&
            !verseLabel.containsMatchIn(text) && all.size <= 1
        val selected = if (chapterMode) entries.drop(index).take(3) else listOf(entries[index])
        val output = StringBuilder("श्रीमद्भगवद्गीता, अध्याय $chapter।\\n")
        for (entry in selected) {
            val n = entry.getInt("verse")
            val original = entry.getString("sanskrit")
            val meaning = if (chapter == 2 && n == 47)
                "आपका अधिकार कर्म करने में है, फल पर नहीं। फल को ही कर्म का कारण मत बनाइए और अकर्मण्यता में भी आसक्ति मत रखिए।"
            else null
            output.append("श्लोक $n, संस्कृत पाठ:\\n$original\\n")
            if (meaning != null) output.append("हिंदी भावार्थ: $meaning\\n")
            else output.append("हिंदी भावार्थ इस श्लोक के लिए सत्यापित नहीं है।\\n")
        }
        if (chapterMode && index + selected.size < entries.size) {
            output.append("अगले पाठ के लिए बोलें: गीता अध्याय $chapter श्लोक ${selected.last().getInt("verse") + 1} सुनाओ।")
        }
        return output.toString().trim()

    }
}
