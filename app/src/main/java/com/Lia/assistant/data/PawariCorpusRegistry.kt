package com.Lia.assistant.data

/**
 * Public acquisition and learning leads for the 36-kul Parmar/Powar/Panwar community's Powari across Balaghat, Seoni, Gondia and Bhandara.
 *
 * These are source links, not bundled language data. A resource becomes
 * importable only after its locality, licence, speaker consent and provenance
 * have been checked and the authorised data has been obtained.
 */
object PawariCorpusRegistry {
    enum class AccessState {
        REQUEST_OR_PURCHASE_REQUIRED,
        CREATOR_PERMISSION_REQUIRED,
        REVIEW_LOCALITY_AND_LICENCE
    }

    data class Resource(
        val id: String,
        val title: String,
        val locality: String,
        val description: String,
        val url: String,
        val accessState: AccessState
    )

    val resources = listOf(
        Resource(
            id = "open-bible-stories-powari-audio",
            title = "Open Bible Stories — Powari audio (50 recordings)",
            locality = "Language code pwr; source page lists multiple alternate varieties; Balaghat/Seoni speaker match needs confirmation",
            description = "Door43 release v1 lists 50 Powari story recordings and provides source files. The text resource is CC BY-SA 4.0; preserve attribution and ShareAlike for adaptations. Treat recordings as listening/reference material only, not as a validated Balaghat–Seoni speech model or permission to clone speakers.",
            url = "https://git.door43.org/translationCore-Create-BCS/pwr_obs/releases/tag/v1",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "pawari-gyandeep-d-b-tembhare",
            title = "पवारी ज्ञानदीप — Dr. Gyaneshwar Bapuji Tembhare (प्रथम संस्करण 2011; Archive record 2021)",
            locality = "Vidarbha and Mahakaushal; book description highlights the Pawar community around the Wainganga and Wardha river region; exact village-level Powari variety is not specified",
            description = "Internet Archive full-text OCR shows three Powari language sections: linguistics/grammar, folk literature (songs, prose, idioms, sayings and riddles), and a dictionary. The user supplied a vocabulary excerpt from printed pages 195–198; the app now contains a curated, locality-unverified subset and a compact grammar summary with one short example. The book describes wider Vidarbha–Mahakaushal Powari; many examples do not identify a precise locality. The bibliography cites a 2011 article in Powar Jagruti titled पवारी बोली and Dr. S. B. Kulkarni's 1974 book पवारी बोली. Public OCR access is not a reuse licence; obtain written rights-holder permission before importing additional passages, songs, prose or training material.",
            url = "https://archive.org/details/pawari-gyandeep-d-b-tembhare-5-7-22",
            accessState = AccessState.CREATOR_PERMISSION_REQUIRED
        ),
        Resource(
            id = "powari-dharohar-rishi-bisen",
            title = "पोवारी धरोहर — Rishi Bisen (36 कुल पंवार समाज)",
            locality = "Author describes Powari of the 36-clan Powar/Panwar community in Balaghat, Seoni, Gondia, Bhandara and Nagpur / Wainganga region",
            description = "Google Play Books lists this 138-page Powari-language essay collection as Get for free. Its description explicitly identifies Powari as the language/dialect of the Powar (Panwar) 36-clan community and names Balaghat, Gondia, Seoni, Bhandara and Nagpur. Free reading access is not a licence to copy, redistribute or train a model. Use as the principal community-identity and language-reference source; request written permission before importing text.",
            url = "https://play.google.com/store/books/details/Rishi_Bisen_%E0%A4%AA_%E0%A4%B5_%E0%A4%B0_%E0%A4%A7%E0%A4%B0_%E0%A4%B9%E0%A4%B0_Powari_Dharohar?id=x57eEAAAQBAJ",
            accessState = AccessState.CREATOR_PERMISSION_REQUIRED
        ),
        Resource(
            id = "devghar-powari-stories",
            title = "Devghar — Powari Kahani Sangrah (24 stories)",
            locality = "Author identifies Balaghat, Madhya Pradesh / Wainganga Valley",
            description = "Google Play Books lists this 66-page Powari story ebook by Rishi Bisen as Get for free and describes 24 stories. Free reading access is not a reuse licence; use as a Balaghat source for human review only until the author grants text extraction, app redistribution and model-training rights.",
            url = "https://play.google.com/store/books/details/Rishi_Bisen_Devghar?id=Xlu-EAAAQBAJ",
            accessState = AccessState.CREATOR_PERMISSION_REQUIRED
        ),
        Resource(
            id = "languageknow-powari-60",
            title = "LanguageKnow Powari dictionary — 60 historical candidates",
            locality = "Generic pwr label; underlying entries are Grierson-derived CLDF historical forms, not confirmed modern Balaghat/Seoni speech",
            description = "LanguageKnow publicly lists 60 entries and says the data is available at no cost for language preservation and research with attribution. The entries are marked awaiting native-speaker review and sourced from CLDF LSI v1.1 / Grierson-derived material. App includes a separately labelled reference list; do not treat as approved contemporary vocabulary or model training data.",
            url = "https://languageknow.com/functions/dictionaryCrawlable?lang=powari",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "open-bible-stories-powari",
            title = "Open Bible Stories — Powari (48 published texts / 50 audio tracks)",
            locality = "Published as language code pwr; includes multiple alternate variety names, exact Balaghat–Seoni match not established",
            description = "Free CC BY-SA 4.0 reading resource; the current public page exposes 48 translated texts out of 50. Door43 release v1 separately lists 50 audio recordings. Reuse requires attribution and ShareAlike. The pwr page lists aliases including Bhoyari and Vyneganga Powari, so do not treat it as verified Balaghat/Seoni conversational corpus. Keep as a separately labelled reading resource until local speakers confirm variety and forms. Original work: unfoldingWord; https://openbibleStories.org.",
            url = "https://openbibleStories.org/l/pwr/",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "powari-hana-chhayabai-paradhi",
            title = "पोवारी हाना — सौ. छायाबाई सुरेंद्र पारधी",
            locality = "Powari literature; exact locality and individual proverb rights/reuse terms need confirmation",
            description = "Publicly discoverable book/ebook listing of a 2023 Powari proverb collection. Public viewing or free access does not grant redistribution or model-training rights. Use as a bibliographic/source lead only until written permission and exact locality metadata are obtained.",
            url = "https://www.slideshare.net/slideshow/powari-hanaebookpdf/260354306",
            accessState = AccessState.CREATOR_PERMISSION_REQUIRED
        ),
        Resource(
            id = "ldcil-mtpc-1501",
            title = "CIIL / LDC-IL Mother Tongue Parallel Text Corpus of India, Vol. I",
            locality = "Powari/Pawari listed; exact Balaghat–Seoni provenance to confirm",
            description = "A Pawari/Powari component is listed in the national mother-tongue corpus catalogue. Confirm the current component availability and exact Balaghat/Seoni provenance with LDC-IL. Commercial access is available through a separate registration, request, undertaking and payment workflow; non-commercial data cannot be repurposed for commercial product use. Confirm model-training and offline-app redistribution rights in writing before importing. Contact: oic-ldcil@gov.in.",
            url = "https://data.ldcil.org/the-mother-tongue-parallel-text-corpus-of-india-vol-I",
            accessState = AccessState.REQUEST_OR_PURCHASE_REQUIRED
        ),
        Resource(
            id = "seoni-pawari-dictionary",
            title = "Sarita R. F. Temre — Pawari Dictionary",
            locality = "Seoni, Madhya Pradesh",
            description = "Dictionary author describes word meanings, analysis, sentence examples and audio. Creator permission and an explicit licence are required before importing any entries or recordings.",
            url = "https://pawaridictionary.rfhindi.com/public/page/about-us",
            accessState = AccessState.CREATOR_PERMISSION_REQUIRED
        ),
        Resource(
            id = "balaghat-powari-books",
            title = "Rishi Bisen — Powari books and stories",
            locality = "Balaghat / Wainganga region",
            description = "Published Powari stories and essays can support community review and language documentation. Copyright permission is required before extracting or bundling text.",
            url = "https://books.google.com/books/about/Devghar.html?id=Xlu-EAAAQBAJ",
            accessState = AccessState.CREATOR_PERMISSION_REQUIRED
        ),
        Resource(
            id = "project-vaani-mp",
            title = "Project Vaani — Madhya Pradesh district speech data",
            locality = "Madhya Pradesh district data; Pawari listing needs Balaghat/Seoni speaker and dialect verification",
            description = "Project Vaani publishes district-oriented speech data and explains that each district can contain multiple language varieties. Inspect district, speaker and language metadata; a generic Pawari tag does not prove that a recording is Balaghat–Seoni Powari. Review the exact dataset licence and attribution obligations before use.",
            url = "https://vaani.iisc.ac.in/",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "ciil-national-tape-archive",
            title = "CIIL Bhasha Sanchika — National Tape Archive",
            locality = "Archive has place/speaker metadata; Powari/Balaghat/Seoni match not yet identified",
            description = "CIIL describes archived word lists, sentence lists, grammar, pronunciation, stories and songs. Search for Powari/Pawari and Balaghat/Seoni records and request access/rights details before using any material.",
            url = "https://sanchika.ciil.org/communities/b2d4c007-7f97-493e-a893-efa6a2db1f48",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "powari-shodh-patrika",
            title = "Pawari Shodh Patrika — dictionary and oral literature lead",
            locality = "Site mentions Wainganga (Balaghat–Seoni) and other regions; exact variety must be confirmed",
            description = "The site advertises a 1,000+ word dictionary, riddles and folk songs and states CC BY-NC 4.0 for research articles. Verify the specific resource's licence, commercial-use restrictions and locality with its publisher before importing.",
            url = "https://pawari-shodh-patrika.vercel.app/",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "balaghat-district-language-reference",
            title = "Balaghat District Survey Report — language reference",
            locality = "Balaghat district, Madhya Pradesh",
            description = "The district survey report names Pawari among languages spoken in Balaghat. This is corroborating geographic evidence only, not a modern Powari dictionary, grammar, speech corpus or licence to reuse linguistic material.",
            url = "https://cdn.s3waas.gov.in/s35d44ee6f2c3f71b73125876103c8f6c4/uploads/2022/05/2022051491.pdf",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "ciil-sppel-community-archive",
            title = "CIIL SPPEL — community language-data archive contribution route",
            locality = "Powari contribution not yet submitted or accepted",
            description = "CIIL/SPPEL invites researchers, field linguists and institutions to submit raw linguistic data for preservation in Bhasha Sanchika. Potential route for consented Balaghat and Seoni word lists, narratives and recordings; confirm submission format, review, access and reuse rights with CIIL.",
            url = "https://sppel.org/",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "adivaani-community-partnership",
            title = "AdiVaani — community-reviewed language documentation partnership",
            locality = "No live Powari dataset confirmed",
            description = "AdiVaani describes a community-reviewed dictionary and verified-speaker audio contribution workflow. Ask whether Balaghat–Seoni Powari can be nominated for documentation; this is a partnership lead, not an existing Powari corpus.",
            url = "https://adivaani.tribal.gov.in/",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        )
    )

    fun get(id: String): Resource? = resources.firstOrNull { it.id == id }
}
