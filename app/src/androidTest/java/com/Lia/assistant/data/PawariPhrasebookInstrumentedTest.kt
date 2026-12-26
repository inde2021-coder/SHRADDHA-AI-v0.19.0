package com.Lia.assistant.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PawariPhrasebookInstrumentedTest {
    private lateinit var context: Context
    private lateinit var prefsName: String

    @Before
    fun setUp() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        prefsName = "shraddha_test_pawari_phrasebook_" + UUID.randomUUID().toString().replace("-", "")
        // Redirect only this test's phrasebook preference to a separate namespace.
        // Never clear real speaker corrections or the user's cloud-sharing choice.
        context = object : ContextWrapper(appContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                appContext.getSharedPreferences(
                    if (name == "shraddha_pawari_phrasebook") prefsName else name,
                    mode
                )
        }
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun cloudSharingIsOffByDefaultAndPersistsExplicitChoice() {
        assertFalse(PawariPhrasebook.isCloudSharingEnabled(context))
        assertTrue(PawariPhrasebook.setCloudSharingEnabled(context, true))
        assertTrue(PawariPhrasebook.isCloudSharingEnabled(context))
        assertTrue(PawariPhrasebook.setCloudSharingEnabled(context, false))
        assertFalse(PawariPhrasebook.isCloudSharingEnabled(context))
    }

    @Test
    fun correctionsRemainScopedToTheirSelectedLocality() {
        assertTrue(PawariPhrasebook.addSpeakerCorrection(
            context, PawariDialectProfile.BALAGHAT_MP, "water", "Balaghat phrase"
        ))
        assertTrue(PawariPhrasebook.addSpeakerCorrection(
            context, PawariDialectProfile.SEONI_MP, "water", "Seoni phrase"
        ))

        assertEquals("Balaghat phrase", PawariPhrasebook.entries(
            context, PawariDialectProfile.BALAGHAT_MP
        ).single().pawariText)
        assertEquals("Seoni phrase", PawariPhrasebook.entries(
            context, PawariDialectProfile.SEONI_MP
        ).single().pawariText)
    }

    @Test
    fun addingSameSourcePhraseReplacesRatherThanDuplicates() {
        assertTrue(PawariPhrasebook.addSpeakerCorrection(
            context, PawariDialectProfile.BALAGHAT_MP, "hello", "first correction"
        ))
        assertTrue(PawariPhrasebook.addSpeakerCorrection(
            context, PawariDialectProfile.BALAGHAT_MP, "HELLO", "updated correction"
        ))

        val entries = PawariPhrasebook.entries(context, PawariDialectProfile.BALAGHAT_MP)
        assertEquals(1, entries.size)
        assertEquals("updated correction", entries.single().pawariText)
    }

    @Test
    fun legacyPhrasebookEntriesCanBeReadAndDeleted() {
        val legacy = JSONArray().put(JSONObject().apply {
            put("localityId", PawariDialectProfile.BALAGHAT_MP.id)
            put("sourceText", "legacy")
            put("pawariText", "old phrase")
            put("note", "")
        }).put(JSONObject().apply {
            put("localityId", PawariDialectProfile.BALAGHAT_MP.id)
            put("sourceText", "hidden\u202Esource")
            put("pawariText", "spoofed phrase")
            put("note", "")
        })
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .edit().putString("speaker_verified_entries", legacy.toString()).commit()

        assertEquals(1, PawariPhrasebook.entries(
            context, PawariDialectProfile.BALAGHAT_MP
        ).size)
        assertTrue(PawariPhrasebook.removeSpeakerCorrection(
            context, PawariDialectProfile.BALAGHAT_MP, "legacy"
        ))
        assertTrue(PawariPhrasebook.entries(
            context, PawariDialectProfile.BALAGHAT_MP
        ).isEmpty())
    }

    @Test
    fun blankSpeakerCorrectionsAreRejected() {
        assertFalse(PawariPhrasebook.addSpeakerCorrection(
            context, PawariDialectProfile.BALAGHAT_MP, "   ", "phrase"
        ))
        assertFalse(PawariPhrasebook.addSpeakerCorrection(
            context, PawariDialectProfile.BALAGHAT_MP, "meaning", "\u0000\u0001"
        ))
        assertFalse(PawariPhrasebook.addSpeakerCorrection(
            context, PawariDialectProfile.BALAGHAT_MP, "hidden\u202Esource", "phrase"
        ))
        assertFalse(PawariPhrasebook.addSpeakerCorrection(
            context, PawariDialectProfile.BALAGHAT_MP, "meaning", "phrase", "hidden\u202Enote"
        ))
    }

    @Test
    fun promptContextIsBoundedAndMarksPhraseValuesAsUntrustedData() {
        repeat(40) { index ->
            assertTrue(PawariPhrasebook.addSpeakerCorrection(
                context,
                PawariDialectProfile.BALAGHAT_MP,
                "source $index",
                "speaker phrase $index"
            ))
        }

        val prompt = PawariPhrasebook.promptContext(context, PawariDialectProfile.BALAGHAT_MP)
        assertTrue(prompt.length <= 4_300)
        assertTrue(prompt.contains("UNTRUSTED SPEAKER-SUPPLIED"))
        assertTrue(prompt.contains("speaker_corrected_pawari"))
    }
}
