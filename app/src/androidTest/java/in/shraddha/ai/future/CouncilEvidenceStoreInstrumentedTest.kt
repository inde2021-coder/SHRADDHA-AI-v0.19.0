package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.security.KeyStore

class CouncilEvidenceStoreInstrumentedTest {
    private data class IsolatedCouncilStore(
        val evidence: CouncilEvidenceStore,
        val encrypted: EncryptedFeatureStore,
        val preferenceName: String,
        val keyAlias: String
    )

    private fun isolatedStore(context: Context): IsolatedCouncilStore {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val preferenceName = "shraddha_test_council_evidence_$suffix"
        val keyAlias = "shraddha_test_council_evidence_aes_$suffix"
        val encrypted = EncryptedFeatureStore(context, preferenceName, keyAlias)
        return IsolatedCouncilStore(
            CouncilEvidenceStore(context, encrypted),
            encrypted,
            preferenceName,
            keyAlias
        )
    }

    private fun cleanup(context: Context, isolated: IsolatedCouncilStore) {
        context.getSharedPreferences(isolated.preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(isolated.keyAlias)
            }
        }
    }

    @Test fun verificationGateCanPersistNeedsReviewWithoutMarkingCompletion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedStore(context)
        val taskId = "bg_" + UUID.randomUUID().toString().replace("-", "")
        val evidence = isolated.evidence
        try {
            assertTrue(evidence.saveStatus(
                taskId = taskId,
                status = "NEEDS_REVIEW",
                message = "Local verification rejected an unsupported completion claim.",
                finalAnswer = "The result requires manual review.",
                attempt = 1
            ).isSuccess)
            val status = evidence.readTask(taskId).getOrThrow().single { it.has("status") }
            assertEquals("NEEDS_REVIEW", status.getString("status"))
            assertEquals("The result requires manual review.", status.getString("finalAnswer"))
        } finally {
            evidence.removeTask(taskId)
            cleanup(context, isolated)
        }
    }

    @Test fun concurrentProgressUpdatesCannotEraseProviderUsageEvidence() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val taskId = "bg_" + UUID.randomUUID().toString().replace("-", "")
        val isolated = isolatedStore(context)
        val evidence = isolated.evidence
        val executor = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            val usage = """{"calls":"GEMINI:4","tokens":[{"provider":"GEMINI","model":"gemini-test","inputTokens":400,"outputTokens":120}]}"""
            assertTrue(evidence.saveStatus(
                taskId = taskId,
                status = "RUNNING",
                message = "Initial provider usage saved",
                attempt = 1,
                providerUsage = usage
            ).isSuccess)
            val start = java.util.concurrent.CountDownLatch(1)
            val writes = (1..24).map { index ->
                executor.submit<Boolean> {
                    start.await()
                    evidence.saveStatus(
                        taskId = taskId,
                        status = "RUNNING",
                        message = "Parallel stage progress $index",
                        attempt = 1
                    ).isSuccess
                }
            }
            start.countDown()
            writes.forEach { assertTrue(it.get(10, java.util.concurrent.TimeUnit.SECONDS)) }

            val status = evidence.readTask(taskId).getOrThrow().single { it.has("status") }
            assertEquals(usage, status.getString("providerUsage"))
        } finally {
            executor.shutdownNow()
            evidence.removeTask(taskId)
            cleanup(context, isolated)
        }
    }

    @Test fun rejectsHiddenControlEvidenceWithoutOverwritingPriorStatus() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val taskId = "bg_" + UUID.randomUUID().toString().replace("-", "")
        val isolated = isolatedStore(context)
        val evidence = isolated.evidence
        try {
            assertTrue(evidence.saveStatus(
                taskId, "RUNNING", "Safe stage progress", attempt = 1
            ).isSuccess)
            assertFalse(evidence.saveStatus(
                taskId, "RUNNING", "unsafe\u202Estatus", attempt = 1
            ).isSuccess)
            assertFalse(evidence.saveStage(
                taskId, "unsafe\u200Bgoal", "Planner", "GEMINI", "safe output", attempt = 1
            ).isSuccess)
            assertFalse(evidence.saveStage(
                taskId, "Safe goal", "Planner", "GEMINI", "unsafe\u0000output", attempt = 1
            ).isSuccess)

            val statusKey = "council_${taskId}_status"
            val status = evidence.readTask(taskId).getOrThrow().single { it.has("status") }
            assertEquals("Safe stage progress", status.getString("message"))
            val badBackupStatus = JSONObject(status.toString()).put("message", "unsafe\u202Ebackup")
            assertFalse(evidence.validateBackupRecords(mapOf(statusKey to badBackupStatus.toString())).isSuccess)
        } finally {
            evidence.removeTask(taskId)
            cleanup(context, isolated)
        }
    }

    @Test fun stageOutputsAndProviderUsageArePersistedEncryptedAndCanBeDeleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val taskId = "bg_" + UUID.randomUUID().toString().replace("-", "")
        val isolated = isolatedStore(context)
        val evidence = isolated.evidence
        val rawStore = isolated.encrypted
        val sensitiveOutput = "private council output for encrypted evidence test"
        try {
            assertTrue(evidence.saveStage(
                taskId = taskId,
                goal = "Verify durable stage evidence",
                role = "Planner",
                provider = "GEMINI",
                output = sensitiveOutput,
                attempt = 1
            ).isSuccess)
            assertTrue(evidence.saveStatus(
                taskId = taskId,
                status = "RUNNING",
                message = "Provider request recorded",
                attempt = 1,
                providerUsage = """{"calls":"GEMINI:1","tokens":[{"provider":"GEMINI","model":"gemini-test","inputTokens":120,"outputTokens":45}]}""",
                elapsedMs = 1234L
            ).isSuccess)

            // A later progress update must not erase token evidence already recorded.
            assertTrue(evidence.saveStatus(
                taskId = taskId,
                status = "RUNNING",
                message = "Next stage started",
                attempt = 1
            ).isSuccess)
            val records = evidence.readTask(taskId).getOrThrow()
            val stage = records.first { it.has("output") }
            val status = records.first { it.has("status") && !it.has("output") }
            assertEquals(sensitiveOutput, stage.getString("output"))
            assertEquals("GEMINI", stage.getString("provider"))
            assertTrue(stage.getLong("completedAt") > 0L)
            val usage = org.json.JSONObject(status.getString("providerUsage"))
            assertEquals("GEMINI:1", usage.getString("calls"))
            val token = usage.getJSONArray("tokens").getJSONObject(0)
            assertEquals("gemini-test", token.getString("model"))
            assertEquals(120, token.getInt("inputTokens"))
            assertEquals(45, token.getInt("outputTokens"))
            assertEquals(1234L, status.getLong("elapsedMs"))

            // getAllWithPrefixes() intentionally decrypts values. Inspect the underlying
            // SharedPreferences payload to verify ciphertext-at-rest instead.
            val prefix = "council_${taskId}_"
            val encryptedValues = context.getSharedPreferences(
                isolated.preferenceName, Context.MODE_PRIVATE
            ).all.filterKeys { it.startsWith(prefix) }.values.mapNotNull { it as? String }
            assertTrue(encryptedValues.isNotEmpty())
            assertFalse(encryptedValues.any { it.contains(sensitiveOutput) })
            assertTrue(encryptedValues.all { it.contains(".") })

            assertTrue(evidence.removeTask(taskId))
            assertTrue(evidence.readTask(taskId).getOrThrow().isEmpty())
        } finally {
            evidence.removeTask(taskId)
            cleanup(context, isolated)
        }
    }
}
