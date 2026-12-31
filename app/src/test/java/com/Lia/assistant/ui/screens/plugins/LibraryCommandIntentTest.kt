package com.Lia.assistant.ui.screens.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryCommandIntentTest {
    @Test fun questionsStayInChat() {
        assertNull(LibraryCommandIntent.requestedName("What is a library?"))
        assertNull(LibraryCommandIntent.requestedName("Explain how to download a library"))
        assertNull(LibraryCommandIntent.requestedName("लाइब्रेरी क्या होती है?"))
        assertNull(LibraryCommandIntent.requestedName("मुझे बताओ लाइब्रेरी डाउनलोड कैसे करें"))
        assertNull(LibraryCommandIntent.requestedName("Can you explain library download?"))
    }
    @Test fun explicitCommandsRequireName() {
        assertEquals("opencv", LibraryCommandIntent.requestedName("Download OpenCV library"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("डाउनलोड OpenCV लाइब्रेरी करो"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("Download OpenCV library karo"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("Please download OpenCV library"))
        assertEquals("", LibraryCommandIntent.requestedName("Download library"))
    }
}
