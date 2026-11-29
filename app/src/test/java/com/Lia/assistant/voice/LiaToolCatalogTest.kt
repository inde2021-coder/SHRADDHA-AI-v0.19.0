package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiaToolCatalogTest {
    @Test fun declaresUniversalCommandForUntrainedMultiStepVoiceTasks() {
        val declarations = LiaToolCatalog.declarations("Shraddha AI")
        val universal = (0 until declarations.length())
            .map { declarations.getJSONObject(it) }
            .singleOrNull { it.optString("name") == "run_universal_command" }

        assertNotNull(universal)
        assertEquals(
            "command",
            universal!!.getJSONObject("parameters").getJSONArray("required").getString(0)
        )
        assertTrue(universal.getString("description").contains("without App Training"))
        assertTrue(universal.getString("description").contains("re-resolves every target"))
    }

    @Test fun legacySingleActionToolsDirectMultiStepTasksToUniversalPlanner() {
        val declarations = LiaToolCatalog.declarations("Shraddha AI")
        val byName = (0 until declarations.length())
            .map { declarations.getJSONObject(it) }
            .associateBy { it.optString("name") }

        listOf("tap_text", "type_text", "scroll_screen", "go_back", "go_home").forEach { name ->
            assertNotNull("Missing tool declaration: $name", byName[name])
            assertTrue(
                "$name must route multi-step tasks to Universal Planner",
                byName.getValue(name).getString("description").contains("run_universal_command")
            )
        }
    }
}
