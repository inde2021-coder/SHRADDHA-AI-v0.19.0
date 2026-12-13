package com.Lia.assistant.data

/**
 * Product profiles for Pawari/Powari language handling.
 *
 * These are operational locality hints, not claims that a district has one
 * uniform dialect. Never use a profile as evidence of verified ASR/TTS data.
 */
enum class PawariDialectProfile(
    val id: String,
    val displayName: String,
    val stateName: String,
    val promptGuidance: String
) {
    BALAGHAT_MP(
        id = "pawari-balaghat-mp",
        displayName = "Balaghat, Madhya Pradesh",
        stateName = "Madhya Pradesh",
        promptGuidance = "The user selected the Balaghat, Madhya Pradesh Pawari locality. Treat this as a locality hint only, not a complete dialect specification. Prefer expressions supplied by the user and ask for correction when unsure."
    ),
    SEONI_MP(
        id = "pawari-seoni-mp",
        displayName = "Seoni, Madhya Pradesh",
        stateName = "Madhya Pradesh",
        promptGuidance = "The user selected the Seoni, Madhya Pradesh Pawari locality. Treat this as a locality hint only, not a complete dialect specification. Prefer expressions supplied by the user and ask for correction when unsure."
    ),
    GONDIA_MH(
        id = "powari-gondia-mh",
        displayName = "Gondia, Maharashtra",
        stateName = "Maharashtra",
        promptGuidance = "The user selected the Gondia, Maharashtra Powari locality. Do not assume its vocabulary or pronunciation is identical to Balaghat or Seoni. Prefer expressions supplied by the user and ask for correction when unsure."
    ),
    BHANDARA_MH(
        id = "powari-bhandara-mh",
        displayName = "Bhandara, Maharashtra",
        stateName = "Maharashtra",
        promptGuidance = "The user selected the Bhandara, Maharashtra Powari locality. Do not assume its vocabulary or pronunciation is identical to Balaghat or Seoni. Prefer expressions supplied by the user and ask for correction when unsure."
    );

    companion object {
        fun fromId(value: String?): PawariDialectProfile? =
            entries.firstOrNull { it.id.equals(value?.trim(), ignoreCase = true) }
    }
}
