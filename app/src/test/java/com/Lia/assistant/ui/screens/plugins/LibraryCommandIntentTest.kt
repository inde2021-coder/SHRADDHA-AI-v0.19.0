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
        assertNull(LibraryCommandIntent.requestedName("mujhe batao library download kaise kare"))
        assertNull(LibraryCommandIntent.requestedName("library download kaise karte hain"))
        assertNull(LibraryCommandIntent.requestedName("OpenCV library download kya hota hai"))
        assertNull(LibraryCommandIntent.requestedName("Can you download OpenCV library for me?"))
        assertNull(LibraryCommandIntent.requestedName("Can you explain library download?"))
        assertNull(LibraryCommandIntent.requestedName("How do I download OpenCV library"))
        assertNull(LibraryCommandIntent.requestedName("Download library kaise kare?"))
        assertNull(LibraryCommandIntent.requestedName("Install OpenCV library kya hota hai"))
        assertNull(LibraryCommandIntent.requestedName("Download OpenCV library, please explain"))
    }

    @Test fun explicitCommandsRequireName() {
        assertEquals("opencv", LibraryCommandIntent.requestedName("Download OpenCV library"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("डाउनलोड OpenCV लाइब्रेरी करो"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("Download OpenCV library karo"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("Please download OpenCV library"))
        assertEquals("", LibraryCommandIntent.requestedName("Download library"))
    }

    @Test fun nounFirstHindiAndHinglishCommandsAreRecognized() {
        assertEquals("opencv", LibraryCommandIntent.requestedName("OpenCV लाइब्रेरी डाउनलोड करो"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("लाइब्रेरी OpenCV डाउनलोड करो"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("OpenCV library download kar do"))
        assertEquals("opencv", LibraryCommandIntent.requestedName("OpenCV library install kijiye"))
    }
}
