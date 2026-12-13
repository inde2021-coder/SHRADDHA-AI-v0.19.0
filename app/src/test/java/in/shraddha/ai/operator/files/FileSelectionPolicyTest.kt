package `in`.shraddha.ai.operator.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSelectionPolicyTest {
    @Test fun allowsOneThroughTenSelectedFiles() {
        assertTrue(FileSelectionPolicy.isAllowedCount(1))
        assertTrue(FileSelectionPolicy.isAllowedCount(10))
        assertFalse(FileSelectionPolicy.isAllowedCount(0))
        assertFalse(FileSelectionPolicy.isAllowedCount(11))
    }

    @Test fun onlyOneFileMayUseSingleFileOperations() {
        assertTrue(FileSelectionPolicy.isSingleFileActionAllowed(1))
        assertFalse(FileSelectionPolicy.isSingleFileActionAllowed(2))
    }

    @Test fun batchCopyRejectsDuplicateOrUnsafeNames() {
        assertTrue(FileSelectionPolicy.hasUniqueSafeNames(listOf("invoice.pdf", "photo.jpg")))
        assertFalse(FileSelectionPolicy.hasUniqueSafeNames(listOf("invoice.pdf", "INVOICE.PDF")))
        assertFalse(FileSelectionPolicy.hasUniqueSafeNames(listOf("../secret.txt")))
        assertFalse(FileSelectionPolicy.hasUniqueSafeNames(listOf("safe.txt", "bad" + 0.toChar() + "name")))
        assertFalse(FileSelectionPolicy.hasUniqueSafeNames(emptyList()))
        assertFalse(FileSelectionPolicy.hasUniqueSafeNames((1..11).map { "file$it.txt" }))
    }

    @Test fun selectsCorrectAndroidShareIntent() {
        assertEquals("android.intent.action.SEND", FileSelectionPolicy.shareAction(1))
        assertEquals("android.intent.action.SEND_MULTIPLE", FileSelectionPolicy.shareAction(2))
        assertNull(FileSelectionPolicy.shareAction(0))
        assertNull(FileSelectionPolicy.shareAction(11))
    }
}
