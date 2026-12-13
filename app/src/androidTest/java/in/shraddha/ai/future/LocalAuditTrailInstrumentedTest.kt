package `in`.shraddha.ai.future

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test

class LocalAuditTrailInstrumentedTest {
    @Test fun auditIsEncryptedAtRestAndLegacyPlaintextIsPurged() = withIsolatedAuditState { context, trail, legacy, feature ->
        legacy.edit().putString("events", "[{\"detail\":\"legacy secret\"}]").commit()
        assertTrue(trail.append("operator_action", "verified", "action=CLICK_TEXT; target=Save").isSuccess)
        assertEquals(null, legacy.getString("events", null))
        val raw = feature.getString("security_audit_v2", null)
        assertNotNull(raw)
        assertFalse(raw!!.contains("operator_action"))
        assertFalse(raw.contains("target=Save"))
        val exported = trail.exportText().getOrThrow()
        assertTrue(exported.contains("operator_action"))
        assertTrue(exported.contains("verified"))
    }

    @Test fun auditExportRemovesLineBreaksFromFieldsSoBackupRowsStayValid() = withIsolatedAuditState { _, trail, _, _ ->
        assertTrue(trail.append("event\nforged", "completed\nstatus", "detail\nforged row").isSuccess)
        val exported = trail.exportText().getOrThrow()
        assertEquals(1, exported.lines().size)
        assertTrue(exported.contains("eventforged"))
        assertTrue(exported.contains("completedstatus"))
        assertTrue(exported.contains("detailforged row"))
        assertTrue(trail.restoreExportText(exported).isSuccess)
    }

    @Test fun auditBackupRoundTripsRecordsWithEmptyDetails() = withIsolatedAuditState { _, trail, _, _ ->
        assertTrue(trail.append("permission_check", "granted").isSuccess)
        val exported = trail.exportText().getOrThrow()
        assertTrue(trail.restoreExportText(exported).isSuccess)
        assertTrue(trail.exportText().getOrThrow().contains("permission_check"))
    }

    @Test fun auditValidationEnforcesUtf8ByteLimitBelowCharacterLimit() = withIsolatedAuditState { _, trail, _, _ ->
        val multibyte = "😀".repeat(20_001)
        assertTrue(multibyte.length < 80_000)
        assertTrue("UTF-8 byte overflow must be rejected", trail.validateExportText(multibyte).isFailure)
    }

    @Test fun auditRestoreRejectsExtraDelimitersWithoutReplacingExistingHistory() = withIsolatedAuditState { _, trail, _, _ ->
        assertTrue(trail.append("keep_me", "completed", "preserve").isSuccess)
        val malformed = "${System.currentTimeMillis()} | event | outcome | detail | injected"
        assertTrue(trail.restoreExportText(malformed).isFailure)
        assertTrue(trail.exportText().getOrThrow().contains("keep_me"))
    }

    @Test fun rollbackSnapshotPreservesUnicodeAuditHistoryLargerThanPortableExportLimit() = withIsolatedAuditState { _, trail, _, _ ->
        repeat(120) { index ->
            assertTrue(trail.append("history_$index", "completed", "क".repeat(240)).isSuccess)
        }
        val snapshot = trail.snapshotForRollback().getOrThrow()
        val snapshotBytes = snapshot.toByteArray(Charsets.UTF_8)
        try {
            assertTrue(snapshot.length < 100_000)
            assertTrue("Rollback snapshot should exceed the portable text-export byte cap", snapshotBytes.size > 80_000)
        } finally {
            snapshotBytes.fill(0)
        }

        assertTrue(trail.append("temporary_after_snapshot", "completed").isSuccess)
        assertTrue(trail.restoreSnapshotForRollback(snapshot).isSuccess)
        val restored = trail.snapshotForRollback().getOrThrow()
        assertEquals(snapshot, restored)
        assertTrue(restored.contains("history_0"))
        assertFalse(restored.contains("temporary_after_snapshot"))
    }

    @Test fun auditClearRemovesEncryptedAndLegacyRecords() = withIsolatedAuditState { _, trail, legacy, feature ->
        legacy.edit().putString("events", "legacy").commit()
        assertTrue(trail.append("task", "started").isSuccess)
        assertTrue(trail.clear())
        assertEquals(null, feature.getString("security_audit_v2", null))
        assertEquals(null, legacy.getString("events", null))
    }

    @Test fun backupAuditRestoreReplacesHistoryAndKeepsItEncrypted() = withIsolatedAuditState { _, trail, _, feature ->
        assertTrue(trail.append("before_backup", "completed", "old record").isSuccess)
        val exported = trail.exportText().getOrThrow()
        assertTrue(trail.append("after_backup", "completed", "new record").isSuccess)
        assertTrue(trail.restoreExportText(exported).isSuccess)
        val restored = trail.exportText().getOrThrow()
        assertTrue(restored.contains("before_backup"))
        assertFalse(restored.contains("after_backup"))
        val encrypted = feature.getString("security_audit_v2", null)
        assertNotNull(encrypted)
        assertFalse(encrypted!!.contains("before_backup"))
    }

    @Test fun malformedBackupAuditDoesNotOverwriteExistingHistory() = withIsolatedAuditState { _, trail, _, _ ->
        assertTrue(trail.append("keep_me", "completed", "preserve").isSuccess)
        assertTrue(trail.restoreExportText("not a valid audit row").isFailure)
        assertTrue(trail.exportText().getOrThrow().contains("keep_me"))
    }

    private fun withIsolatedAuditState(
        block: (Context, LocalAuditTrail, SharedPreferences, SharedPreferences) -> Unit
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy = context.getSharedPreferences("shraddha_audit_trail", Context.MODE_PRIVATE)
        val feature = context.getSharedPreferences("shraddha_feature_store", Context.MODE_PRIVATE)
        val oldLegacy = legacy.all.toMap()
        val oldFeature = feature.all.toMap()
        try {
            block(context, LocalAuditTrail(context), legacy, feature)
        } finally {
            restorePreferences(legacy, oldLegacy)
            restorePreferences(feature, oldFeature)
        }
    }

    private fun restorePreferences(preferences: SharedPreferences, values: Map<String, *>) {
        val editor = preferences.edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        check(editor.commit())
    }
}
