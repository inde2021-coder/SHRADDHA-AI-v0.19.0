package com.Lia.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidStartupHealthSupervisorTest {
    @Test
    fun externalAdaptersStartOnlyWhenEveryStartupCheckIsHealthy() {
        val healthy = listOf(
            StartupHealthResult("app-private-storage", true, "ok"),
            StartupHealthResult("command-journal", true, "ok"),
            StartupHealthResult("crash-report-storage", true, "ok")
        )
        assertTrue(AndroidStartupHealthSupervisor.canStartExternalAdapters(healthy))
        assertFalse(AndroidStartupHealthSupervisor.canStartExternalAdapters(healthy + StartupHealthResult("device-link", false, "not ready")))
        assertFalse(AndroidStartupHealthSupervisor.canStartExternalAdapters(emptyList()))
    }

}
