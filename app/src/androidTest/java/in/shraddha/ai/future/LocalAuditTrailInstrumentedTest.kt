package `in`.shraddha.ai.future

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.*
import org.junit.Test

class LocalAuditTrailInstrumentedTest {
    @Test fun auditIsEncryptedAtRestAndLegacyPlaintextIsPurged() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy = context.getSharedPreferences("shraddha_audit_trail", Context.MODE_PRIVATE)
        val feature = context.getSharedPreferences("shraddha_feature_store", Context.MODE_PRIVATE)
        val trail = LocalAuditTrail(context)
        try {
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
        } finally {
            trail.clear()
            legacy.edit().remove("events").commit()
        }
    }

    @Test fun auditExportRemovesLineBreaksFromFieldsSoBackupRowsStayValid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val trail = LocalAuditTrail(context)
        try {
            assertTrue(trail.append("event\\nforged", "completed\\nstatus", "detail\\nforged row").isSuccess)
            val exported = trail.exportText().getOrThrow()
            assertEquals(1, exported.lines().size)
            assertTrue(exported.contains("eventforged"))
            assertTrue(exported.contains("completedstatus"))
            assertTrue(exported.contains("detailforged row"))
            assertTrue(trail.restoreExportText(exported).isSuccess)
        } finally {
            trail.clear()
        }
    }

    @Test fun auditClearRemovesEncryptedAndLegacyRecords() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val trail = LocalAuditTrail(context)
        val feature = context.getSharedPreferences("shraddha_feature_store", Context.MODE_PRIVATE)
        try {
            assertTrue(trail.append("task", "started").isSuccess)
            assertTrue(trail.clear())
            assertEquals(null, feature.getString("security_audit_v2", null))
        } finally {
            trail.clear()
        }
    }

    @Test fun backupAuditRestoreReplacesHistoryAndKeepsItEncrypted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val trail = LocalAuditTrail(context)
        val feature = context.getSharedPreferences("shraddha_feature_store", Context.MODE_PRIVATE)
        try {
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
        } finally {
            trail.clear()
        }
    }

    @Test fun malformedBackupAuditDoesNotOverwriteExistingHistory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val trail = LocalAuditTrail(context)
        try {
            assertTrue(trail.append("keep_me", "completed", "preserve").isSuccess)
            assertTrue(trail.restoreExportText("not a valid audit row").isFailure)
            assertTrue(trail.exportText().getOrThrow().contains("keep_me"))
        } finally {
            trail.clear()
        }
    }
}
