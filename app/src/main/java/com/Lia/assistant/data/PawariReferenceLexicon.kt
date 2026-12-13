package com.Lia.assistant.data

/**
 * Historical reference candidates published by LanguageKnow from CLDF LSI v1.1
 * (Grierson-derived). These are NOT verified modern Balaghat/Seoni forms.
 * Keep them visible for study and speaker review; never inject them into the
 * production phrasebook or claim that they are contemporary dialect answers.
 */
object PawariReferenceLexicon {
    data class Entry(val form: String, val meaningHindi: String)

    const val SOURCE_URL = "https://languageknow.com/functions/dictionaryCrawlable?lang=powari"
    const val SOURCE_CREDIT = "LanguageKnow; underlying source: CLDF LSI v1.1, Grierson-derived historical data"

    val entries = listOf(
        Entry("ādmī", "आदमी"),
        Entry("aggē", "आगे / पहले"),
        Entry("asī", "हम"),
        Entry("b’āī", "भाई"),
        Entry("b’aiṇ", "बहन"),
        Entry("b’alā manukk’", "अच्छा आदमी"),
        Entry("b’alē manukk’", "अच्छे आदमी"),
        Entry("b’alī tī̃vī̃", "अच्छी औरत"),
        Entry("b’alī tīvīā̃", "अच्छी औरतें"),
        Entry("bar’ā", "नर बकरा"),
        Entry("bar’ē", "बकरे"),
        Entry("bar’ī", "बकरी"),
        Entry("bauhṭī", "पत्नी"),
        Entry("bīh", "बीस"),
        Entry("burā muṇḍā", "बुरा लड़का"),
        Entry("burī kuṛī", "बुरी लड़की"),
        Entry("d’ī", "बेटी"),
        Entry("d’īā̃", "बेटियाँ"),
        Entry("dō piu", "दो पिता"),
        Entry("dūr", "दूर"),
        Entry("g’ōṛā", "नर घोड़ा"),
        Entry("g’ōṛē", "घोड़े"),
        Entry("g’ōṛī", "घोड़ी"),
        Entry("g’ōṛīā̃", "घोड़ियाँ"),
        Entry("gaū", "गाय"),
        Entry("gaūā̃", "गायें"),
        Entry("hā̃", "हाँ"),
        Entry("haraṇ", "नर हिरण"),
        Entry("harṇī", "मादा हिरण"),
        Entry("hēṭ’ā̃", "नीचे"),
        Entry("hōr", "और"),
        Entry("kāhnū̃", "क्यों"),
        Entry("kehṛā", "कौन"),
        Entry("kī", "क्या"),
        Entry("kuttā", "नर कुत्ता"),
        Entry("kuttē", "कुत्ते"),
        Entry("kuttī", "मादा कुत्ता"),
        Entry("kuttīā̃", "कुत्तियाँ"),
        Entry("mā̃", "माँ"),
        Entry("maĩ", "मैं"),
        Entry("mērā", "मेरा"),
        Entry("nā̃h", "नहीं"),
        Entry("nēṛē", "पास / नज़दीक"),
        Entry("pañjāh", "पचास"),
        Entry("par", "लेकिन"),
        Entry("pichch’ē", "पीछे"),
        Entry("pinnū̃", "पिता को"),
        Entry("piu", "पिता"),
        Entry("piu-t’ō̃", "पिता से"),
        Entry("piudā", "पिता का"),
        Entry("piwā̃-t’ō̃", "पिताओं से"),
        Entry("piwā̃dā", "पिताओं का"),
        Entry("piwā̃nū̃", "पिताओं को"),
        Entry("putt", "बेटा"),
        Entry("sāḍā", "हमारा"),
        Entry("sā̃hḍā", "साँड़"),
        Entry("sā̃hḍe", "साँड़ (बहुवचन)"),
        Entry("tī̃vī̃", "औरत"),
        Entry("uchchā", "ऊँचा"),
        Entry("uttē", "ऊपर")
    )
}
