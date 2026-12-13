package com.Lia.assistant.data

/**
 * Public acquisition and learning leads for Balaghat–Seoni Powari.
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
            description = "Project Vaani lists Pawari among MP speech varieties and publishes open datasets/models. Inspect district-level metadata and the dataset licence, then confirm whether recordings actually represent Powari of Balaghat–Seoni rather than another Pawari variety before any training use.",
            url = "https://vaani.iisc.ac.in/",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "ciil-national-tape-archive",
            title = "CIIL Bhasha Sanchika — National Tape Archive",
            locality = "Archive has place/speaker metadata; Powari/Balaghat/Seoni match not yet identified",
            description = "CIIL describes archived word lists, sentence lists, grammar, pronunciation, stories and songs. Search for Powari/Pawari and Balaghat/Seoni records and request access/rights details before using any material.",
            url = "https://sanchika.ciil.org/communities/d198c837-ee73-434c-88d4-6f950071af49",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        ),
        Resource(
            id = "powari-shodh-patrika",
            title = "Pawari Shodh Patrika — dictionary and oral literature lead",
            locality = "Site mentions Wainganga (Balaghat–Seoni) and other regions; exact variety must be confirmed",
            description = "The site advertises a 1,000+ word dictionary, riddles and folk songs and states CC BY-NC 4.0 for research articles. Verify the specific resource's licence, commercial-use restrictions and locality with its publisher before importing.",
            url = "https://pawari-shodh-patrika.vercel.app/",
            accessState = AccessState.REVIEW_LOCALITY_AND_LICENCE
        )
    )

    fun get(id: String): Resource? = resources.firstOrNull { it.id == id }
}
