package `in`.shraddha.ai.biometric

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import java.security.KeyStore
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricConsentVaultInstrumentedTest {
    @Test fun legacyProfilesWithoutVersionedConsentCannotBeMatchedOrExtended() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val testPreferenceName = "shraddha_test_biometric_feature_store_$suffix"
        val testKeyAlias = "shraddha_test_biometric_feature_aes_$suffix"
        val store = `in`.shraddha.ai.brain.EncryptedFeatureStore(
            context,
            preferenceName = testPreferenceName,
            keyAlias = testKeyAlias
        )
        val vault = BiometricConsentVault(store)
        val legacyId = "legacy_01"
        val probe = FloatArray(128).also { it[0] = 1f }
        try {
            assertTrue(store.putAll(mapOf(
                "biometric_person_index_v1" to JSONArray().put(legacyId).toString(),
                "biometric_person_$legacyId" to JSONObject()
                    .put("id", legacyId)
                    .put("name", "Legacy profile")
                    .put("consent", true)
                    .put("face", JSONArray())
                    .put("speaker", JSONArray())
                    .toString()
            )).isSuccess)

            assertEquals(0, vault.templateCounts(legacyId).getOrThrow().face)
            assertNull(vault.match("face", probe, 0.5f))
            assertTrue(vault.enroll(legacyId, "Legacy profile", "face", probe, true).isFailure)
        } finally {
            probe.fill(0f)
            vault.clear()
            context.getSharedPreferences(testPreferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(testKeyAlias)
                }
            }
        }
    }

    @Test fun rejectedEnrollmentDoesNotInvalidateAnExistingCalibrationThreshold() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val preferenceName = "shraddha_test_biometric_threshold_$suffix"
        val keyAlias = "shraddha_test_biometric_threshold_aes_$suffix"
        val store = `in`.shraddha.ai.brain.EncryptedFeatureStore(context, preferenceName, keyAlias)
        val vault = BiometricConsentVault(store)
        val embedding = FloatArray(128).also { it[0] = 1f }
        try {
            assertTrue(vault.saveThreshold("face", 0.82f).isSuccess)
            assertTrue(vault.enroll("person_005", "Hidden\\u202Ename", "face", embedding, true).isFailure)
            assertEquals(0.82f, vault.loadThreshold("face").getOrThrow()!!, 0.0001f)
        } finally {
            embedding.fill(0f)
            vault.clear()
            context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(keyAlias)
                }
            }
        }
    }

    @Test fun templatesFromBeforeRenewedConsentAreNotMatchedOrCounted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferenceName = "shraddha_test_biometric_epoch_store"
        val keyAlias = "shraddha_test_biometric_epoch_aes"
        val store = `in`.shraddha.ai.brain.EncryptedFeatureStore(context, preferenceName, keyAlias)
        val vault = BiometricConsentVault(store)
        val embedding = FloatArray(128).also { it[0] = 1f }
        try {
            assertTrue(vault.enroll("person_004", "Epoch test", "face", embedding, true).isSuccess)
            val profileKey = "biometric_person_person_004"
            val profile = JSONObject(store.get(profileKey).getOrThrow())
            profile.put("consentAt", System.currentTimeMillis() + 10_000L)
            assertTrue(store.put(profileKey, profile.toString()).isSuccess)

            assertEquals(0, vault.templateCounts("person_004").getOrThrow().face)
            assertNull(vault.match("face", embedding, 0.5f, "person_004"))
        } finally {
            embedding.fill(0f)
            vault.clear()
            context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(keyAlias)
                }
            }
        }
    }

    @Test fun consentCalibrationSelectedProfileAndWithdrawalWorkEndToEnd() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val testPreferenceName = "shraddha_test_biometric_feature_store_$suffix"
        val testKeyAlias = "shraddha_test_biometric_feature_aes_$suffix"
        val store = `in`.shraddha.ai.brain.EncryptedFeatureStore(
            context,
            preferenceName = testPreferenceName,
            keyAlias = testKeyAlias
        )
        val vault = BiometricConsentVault(store)
        vault.clear()
        try {
            val a1 = FloatArray(128).also { it[0] = 1f }
            val a2 = FloatArray(128).also { it[0] = .99f; it[1] = .10f }
            val b1 = FloatArray(128).also { it[1] = 1f }
            val b2 = FloatArray(128).also { it[1] = .99f; it[2] = .10f }
            val speakerA1 = FloatArray(192).also { it[0] = 1f }
            val speakerA2 = FloatArray(192).also { it[0] = .99f; it[1] = .10f }
            val speakerB1 = FloatArray(192).also { it[1] = 1f }
            val speakerB2 = FloatArray(192).also { it[1] = .99f; it[2] = .10f }

            assertTrue(vault.enroll("person_001", "Person A", "face", a1, false).isFailure)
            assertTrue(vault.enroll("person_003", "Hidden\u202Ename", "face", a1, true).isFailure)
            assertTrue(vault.enroll("person_003", "Hidden\u0000name", "face", a1, true).isFailure)
            assertTrue(vault.enroll("person_001", "Person A", "face", a1, true).isSuccess)
            assertTrue(vault.enroll("person_001", "Person A", "face", a2, true).isSuccess)
            assertTrue(vault.enroll("person_002", "Person B", "face", b1, true).isSuccess)
            assertTrue(vault.enroll("person_002", "Person B", "face", b2, true).isSuccess)
            assertTrue(vault.enroll("person_001", "Person A", "speaker", speakerA1, true).isSuccess)
            assertTrue(vault.enroll("person_001", "Person A", "speaker", speakerA2, true).isSuccess)
            assertTrue(vault.enroll("person_002", "Person B", "speaker", speakerB1, true).isSuccess)
            assertTrue(vault.enroll("person_002", "Person B", "speaker", speakerB2, true).isSuccess)

            val calibration = vault.calibrateThreshold("face").getOrThrow()
            assertTrue(calibration.threshold in -1f..1f)
            assertTrue(calibration.genuinePairs > 0)
            assertTrue(calibration.impostorPairs > 0)
            vault.saveThreshold("face", calibration.threshold).getOrThrow()

            val ownMatch = vault.match("face", a1, calibration.threshold, "person_001")
            assertNotNull("Selected consented person should match their own template", ownMatch)
            val otherMatch = vault.match("face", a1, calibration.threshold, "person_002")
            assertNull("A selected different person must not be reported as a match", otherMatch)
            val identified = vault.match("face", a1, calibration.threshold, null)
            assertNotNull("One-to-many identification should search every consented profile", identified)
            assertEquals("person_001", identified?.personId)

            val speakerCalibration = vault.calibrateThreshold("speaker").getOrThrow()
            val identifiedSpeaker = vault.match("speaker", speakerA1, speakerCalibration.threshold, null)
            assertNotNull("One-to-many speaker identification should search every consented profile", identifiedSpeaker)
            assertEquals("person_001", identifiedSpeaker?.personId)

            assertEquals(2, vault.templateCounts("person_001").getOrThrow().face)
            assertEquals(2, vault.templateCounts("person_001").getOrThrow().speaker)
            // Any new sample invalidates the prior threshold before the data changes.
            assertTrue(vault.enroll("person_001", "Person A", "face", a1, true).isSuccess)
            assertNull(vault.loadThreshold("face").getOrThrow())

            store.put("person_directory", "[{\"id\":\"person_001\"},{\"id\":\"person_002\"}]").getOrThrow()
            vault.withdraw("person_001", "[{\"id\":\"person_002\"}]").getOrThrow()
            assertEquals("[{\"id\":\"person_002\"}]", store.get("person_directory").getOrThrow())
            assertEquals(0, vault.templateCounts("person_001").getOrThrow().face)
            assertEquals(2, vault.templateCounts("person_002").getOrThrow().face)
            assertEquals(2, vault.templateCounts("person_002").getOrThrow().speaker)
        } finally {
            vault.clear()
            store.remove("person_directory")
            context.getSharedPreferences(testPreferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(testKeyAlias)
                }
            }
        }
    }
}
