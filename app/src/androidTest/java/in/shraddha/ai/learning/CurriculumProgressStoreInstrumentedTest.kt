package `in`.shraddha.ai.learning

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurriculumProgressStoreInstrumentedTest {
    private data class TestStorage(val preferenceName: String, val keyAlias: String)

    private fun withIsolatedStore(block: (Context, TestStorage) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val storage = TestStorage(
            "shraddha_test_curriculum_progress_$suffix",
            "shraddha_test_curriculum_progress_aes_$suffix"
        )
        try {
            block(context, storage)
        } finally {
            context.getSharedPreferences(storage.preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(storage.keyAlias)
                }
            }
        }
    }

    private fun store(context: Context, storage: TestStorage) =
        CurriculumProgressStore(context, storage.preferenceName, storage.keyAlias)

    @Test fun activeStudyTimeIsCountedAndAbandonedSessionIsRecovered() = withIsolatedStore { context, storage ->
        val progress = store(context, storage)
        progress.startSession()
        Thread.sleep(1_100L)
        assertTrue("Active study time must appear in the live snapshot.", progress.snapshot().usedTodayMinutes >= 1)
        progress.endSession()
        val afterPause = progress.snapshot().usedTodayMinutes
        assertTrue(afterPause >= 1)

        progress.startSession()
        Thread.sleep(1_100L)
        progress.startSession()
        assertTrue("Starting a new session must first recover the previous one.",
            progress.snapshot().usedTodayMinutes >= afterPause + 1)
        progress.endSession()
    }

    @Test fun recoveredCommitDoesNotDoubleCountWhenProcessDiesBeforeMarkerClear() = withIsolatedStore { context, storage ->
        val progress = store(context, storage)
        progress.endSession()
        val before = progress.snapshot().usedTodayMinutes
        progress.startSession()
        Thread.sleep(1_100L)

        progress.endSessionAt(System.currentTimeMillis(), clearSessionMarker = false)
        val duringRecoveryWindow = progress.snapshot().usedTodayMinutes
        val restarted = store(context, storage)
        restarted.endSession()
        val afterRecovery = restarted.snapshot().usedTodayMinutes

        assertTrue("The committed session must appear once before marker cleanup.", duringRecoveryWindow >= before + 1)
        assertTrue("The committed session must not be counted twice before marker cleanup.", duringRecoveryWindow <= before + 1)
        assertTrue("The recovered session must remain counted.", afterRecovery >= before + 1)
        assertTrue("Restart recovery must not count the same session twice.", afterRecovery <= before + 1)
    }

    @Test fun guardianPinRateLimitsRepeatedFailuresAndUnlocksAfterCooldown() = withIsolatedStore { context, storage ->
        val progress = store(context, storage)
        progress.setGuardianPin("5831".toCharArray())
        val start = System.currentTimeMillis()
        repeat(5) {
            assertFalse(progress.verifyGuardianPinAt("0000".toCharArray(), start + it))
        }
        assertFalse("Correct PIN must be blocked during cooldown",
            progress.verifyGuardianPinAt("5831".toCharArray(), start + 10_000L))
        assertTrue("Correct PIN is accepted after cooldown",
            progress.verifyGuardianPinAt("5831".toCharArray(), start + 61_000L))
    }

    @Test fun guardianPinAndProgressPersistLocallyWithEncryptedState() = withIsolatedStore { context, storage ->
        val progress = store(context, storage)
        progress.setGuardianPin("5831".toCharArray())
        assertTrue(progress.hasGuardianPin())
        assertTrue(progress.verifyGuardianPin("5831".toCharArray()))
        assertFalse(progress.verifyGuardianPin("1111".toCharArray()))

        progress.setGuardianMode(true)
        progress.setDailyLimit(45)
        progress.markVerseComplete("18.78")
        progress.markPackComplete("curriculum_baby_care_0_2_v1")
        val snapshot = progress.snapshot()
        assertTrue(snapshot.guardianMode)
        assertTrue(snapshot.completedVerses.contains("18.78"))
        assertTrue(snapshot.completedPacks.contains("curriculum_baby_care_0_2_v1"))
        assertTrue(snapshot.dailyLimitMinutes == 45)

        progress.setGuardianMode(false)
    }

    @Test fun tamperedEncryptedProgressFailsClosedInsteadOfResettingProgress() = withIsolatedStore { context, storage ->
        val progress = store(context, storage)
        val prefs = context.getSharedPreferences(storage.preferenceName, Context.MODE_PRIVATE)
        progress.setDailyLimit(60)
        assertTrue(prefs.contains("encrypted_state"))

        val corrupt = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        assertTrue(prefs.edit().putString("encrypted_state", corrupt).commit())
        var rejected = false
        try {
            progress.snapshot()
        } catch (_: Exception) {
            rejected = true
        }
        assertTrue("Tampered progress must not be treated as a fresh empty profile.", rejected)
        assertEquals("Corrupted data remains available for diagnosis; it is not silently overwritten.",
            corrupt, prefs.getString("encrypted_state", null))
    }

    @Test fun curriculumBackupRejectsGuardianAndUnknownFields() = withIsolatedStore { context, storage ->
        val progress = store(context, storage)
        val valid = """{"completedVerses":["1.1"],"completedPacks":["curriculum_baby_care_0_2_v1"]}"""
        assertTrue(progress.validateProgressBackup(valid).isSuccess)

        val forbiddenGuardianState = """{"completedVerses":[],"completedPacks":[],"guardianMode":true,"dailyLimitMinutes":5}"""
        assertFalse(progress.validateProgressBackup(forbiddenGuardianState).isSuccess)
        assertFalse(progress.validateProgressBackup("""{"completedVerses":{},"completedPacks":[]}""").isSuccess)
        assertFalse(progress.validateProgressBackup("""{"completedVerses":[],"completedPacks":[],"futureField":true}""").isSuccess)
    }

    @Test fun verseProgressRejectsReferencesOutsideActualChapterCounts() = withIsolatedStore { context, storage ->
        val progress = store(context, storage)
        listOf("1.48", "18.79", "0.1", "2.0", "abc", "1.1.1").forEach { reference ->
            var rejected = false
            try {
                progress.markVerseComplete(reference)
            } catch (_: IllegalArgumentException) {
                rejected = true
            }
            assertTrue("Invalid verse reference must be rejected: $reference", rejected)
        }
    }

    @Test fun guardianApprovalGrantsOnlyATimeLimitedLearningExtension() = withIsolatedStore { context, storage ->
        val progress = store(context, storage)
        progress.setGuardianPin("5831".toCharArray())
        progress.setGuardianMode(true)
        val now = System.currentTimeMillis()
        progress.grantGuardianOverrideAt(now, 15)
        assertTrue(progress.hasGuardianOverrideAt(now + 1L))
        assertTrue(progress.hasGuardianOverrideAt(now + 14 * 60_000L))
        assertFalse(progress.hasGuardianOverrideAt(now + 15 * 60_000L))
        progress.setGuardianMode(false)
    }
}
