package `in`.shraddha.ai.future

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidHealthSupervisorInstrumentedTest {
    @Test fun startupHealthSnapshotContainsRequiredComponents() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val checks = AndroidHealthSupervisor.run(context, commandJournalRecovered = true)
        val names = checks.map { it.name }.toSet()
        assertTrue(names.containsAll(setOf(
            "command_journal_recovery",
            "private_storage",
            "accessibility_service",
            "encrypted_feature_store",
            "main_brain_scheduler",
            "work_manager"
        )))
        assertEquals(checks, AndroidHealthSupervisor.snapshot())
    }
}
