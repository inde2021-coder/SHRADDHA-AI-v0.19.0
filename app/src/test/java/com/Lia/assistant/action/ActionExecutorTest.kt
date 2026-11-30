package com.Lia.assistant.action

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActionExecutorTest {
    @Test
    fun pairedPcAppNamesAreBoundedAndPathFree() {
        assertEquals("Notepad", ActionExecutor.safePairedPcAppName("  Notepad  "))
        assertNull(ActionExecutor.safePairedPcAppName(""))
        assertNull(ActionExecutor.safePairedPcAppName("x".repeat(81)))
        assertNull(ActionExecutor.safePairedPcAppName("C:/Windows"))
        assertNull(ActionExecutor.safePairedPcAppName("..\\secret"))
        assertNull(ActionExecutor.safePairedPcAppName("Notepad\u0000"))
        assertNull(ActionExecutor.safePairedPcAppName("Notepad/Calc"))
        assertNull(ActionExecutor.safePairedPcAppName("Notepad:Calc"))
        assertNull(ActionExecutor.safePairedPcAppName(".."))
    }
}
