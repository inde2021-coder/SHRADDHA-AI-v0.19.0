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
            FileVoiceCommandParser.parse("खोजो Rahul.jpg in Pictures")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("report.docx", "Documents"),
            FileVoiceCommandParser.parse("फ़ाइल खोजो report.docx दस्तावेज़ में")
        )
    }

    @Test
    fun parsesVoiceFileActionsAndHindiCommands() {
        assertEquals(
            FileVoiceCommandParser.SearchRequest("invoice.pdf", "Download", "OPEN"),
            FileVoiceCommandParser.parse("open invoice.pdf in Downloads")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("invoice.pdf", "Documents", "DELETE"),
            FileVoiceCommandParser.parse("delete invoice.pdf in Documents")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("Rahul.jpg", "Pictures", "SHARE"),
            FileVoiceCommandParser.parse("शेयर करो Rahul.jpg in Pictures")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("invoice.pdf", action = "RENAME", newName = "invoice-old.pdf"),
            FileVoiceCommandParser.parse("rename invoice.pdf to invoice-old.pdf")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("invoice.pdf", action = "COPY"),
            FileVoiceCommandParser.parse("copy invoice.pdf")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("Invoices", action = "CREATE_FOLDER"),
            FileVoiceCommandParser.parse("create folder Invoices")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("रसीदें", action = "CREATE_FOLDER"),
            FileVoiceCommandParser.parse("फ़ोल्डर बनाओ रसीदें")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("invoice.pdf", action = "MOVE"),
            FileVoiceCommandParser.parse("मूव करो invoice.pdf")
        )
    }

    @Test
    fun parsesFolderNavigationCommandsInEnglishAndHindi() {
        assertEquals(
            FileVoiceCommandParser.SearchRequest("Reports", action = "OPEN_FOLDER"),
            FileVoiceCommandParser.parse("open folder Reports")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("Invoices", action = "OPEN_FOLDER"),
            FileVoiceCommandParser.parse("फ़ोल्डर खोलो Invoices")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("Invoices", action = "OPEN_FOLDER"),
            FileVoiceCommandParser.parse("फोल्डर खोलो Invoices")
        )
    }

    @Test
    fun parsesParentFolderNavigationCommands() {
        assertEquals(
            FileVoiceCommandParser.SearchRequest("", action = "PARENT_FOLDER"),
            FileVoiceCommandParser.parse("go to parent folder")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("", action = "PARENT_FOLDER"),
            FileVoiceCommandParser.parse("पिछले फ़ोल्डर में जाओ")
        )
    }

    @Test
    fun parsesCurrentFolderListingCommands() {
        assertEquals(
            FileVoiceCommandParser.SearchRequest("", action = "LIST_FOLDER"),
            FileVoiceCommandParser.parse("list folder")
        )
        assertEquals(
            FileVoiceCommandParser.SearchRequest("", action = "LIST_FOLDER"),
            FileVoiceCommandParser.parse("फ़ोल्डर की फ़ाइलें दिखाओ")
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
        assertNull(FileVoiceCommandParser.parse("delete ../invoice.pdf"))
        assertNull(FileVoiceCommandParser.parse("rename ../invoice.pdf to safe.pdf"))
        assertNull(FileVoiceCommandParser.parse("rename invoice.pdf to ../safe.pdf"))
        assertNull(FileVoiceCommandParser.parse("delete C:\\secret.txt"))
        assertNull(FileVoiceCommandParser.parse("find ../private.txt"))
        assertNull(FileVoiceCommandParser.parse("find C:\\secret.txt"))
        assertNull(FileVoiceCommandParser.parse("find invoice.pdf in ../private"))
        assertNull(FileVoiceCommandParser.parse("find invoice.pdf\\n"))
    }
}
