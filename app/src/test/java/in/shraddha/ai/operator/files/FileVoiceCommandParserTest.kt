package `in`.shraddha.ai.operator.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileVoiceCommandParserTest {
    @Test
    fun parsesEnglishAndHindiFileSearch() {
        assertEquals(
            FileVoiceCommandParser.SearchRequest("invoice.pdf", "Download"),
            FileVoiceCommandParser.parse("find invoice.pdf in Downloads")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("Rahul.jpg", "Pictures"),
            FileVoiceCommandParser.parse("तस्वीरें में Rahul.jpg खोजो")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("report.docx", "Documents"),
            FileVoiceCommandParser.parse("फ़ाइल खोजो report.docx दस्तावेज़ में")
        )
    }

    @Test
    fun parsesSearchWithoutFolderHint() {
        assertEquals(
            FileVoiceCommandParser.SearchRequest("invoice.pdf"),
            FileVoiceCommandParser.parse("खोजो invoice.pdf")
        )
    }

    @Test
    fun rejectsPathsAndMalformedCommands() {
        assertNull(FileVoiceCommandParser.parse(""))
        assertNull(FileVoiceCommandParser.parse("delete invoice.pdf"))
        assertNull(FileVoiceCommandParser.parse("find ../private.txt"))
        assertNull(FileVoiceCommandParser.parse("find C:\\secret.txt"))
        assertNull(FileVoiceCommandParser.parse("find invoice.pdf in ../private"))
        assertNull(FileVoiceCommandParser.parse("find invoice.pdf\\n"))
    }
}
