package com.Lia.assistant.manual

import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

class HindiManualAssetTest {
    @Test fun bundledManualIsReadableAndContainsHindiInstructions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bytes = context.assets.open("shraddha_hindi_manual.txt").use { it.readBytes() }
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(bytes.isNotEmpty())
        assertTrue(text.contains("Shraddha AI"))
        assertTrue(text.contains("उपयोगकर्ता मार्गदर्शिका"))
        assertTrue(text.contains("AKKPS"))
    }

    @Test fun createDocumentUsesPlainTextAndRequestedFilename() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = ActivityResultContracts.CreateDocument("text/plain")
            .createIntent(context, "Shraddha_AI_Hindi_Manual.txt")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals("Shraddha_AI_Hindi_Manual.txt", intent.getStringExtra(Intent.EXTRA_TITLE))
        // AndroidX CreateDocument supplies action, MIME type and filename; no category is required.
    }
}
