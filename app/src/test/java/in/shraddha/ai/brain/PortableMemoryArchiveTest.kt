package `in`.shraddha.ai.brain

import org.junit.Assert.*
import org.junit.Test

class PortableMemoryArchiveTest {
    @Test fun encryptsAndRestoresPortableRecords() {
        val records = listOf(
            UnifiedMemoryRepository.MemoryRecord("timeline", "स्थानीय याद"),
            UnifiedMemoryRepository.MemoryRecord("skills", "workflow notes")
        )
        val passphrase = "correct horse battery".toCharArray()
        val archive = PortableMemoryArchive.encrypt(records, passphrase)
        assertFalse(archive.toString(Charsets.ISO_8859_1).contains("स्थानीय याद"))
        assertEquals(records.sortedBy { it.key }, PortableMemoryArchive.decrypt(archive, passphrase))
        passphrase.fill('\u0000')
    }

    @Test fun rejectsWrongPassphraseAndTamperedArchive() {
        val archive = PortableMemoryArchive.encrypt(
            listOf(UnifiedMemoryRepository.MemoryRecord("note", "private note")),
            "a sufficiently long passphrase".toCharArray()
        )
        try {
            PortableMemoryArchive.decrypt(archive, "a different long passphrase".toCharArray())
            fail("Wrong passphrase must fail authentication")
        } catch (_: IllegalArgumentException) { }

        val tampered = archive.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        try {
            PortableMemoryArchive.decrypt(tampered, "a sufficiently long passphrase".toCharArray())
            fail("Tampered archive must fail authentication")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun rejectsDuplicateKeysAndShortPassphrases() {
        val duplicate = listOf(
            UnifiedMemoryRepository.MemoryRecord("same", "one"),
            UnifiedMemoryRepository.MemoryRecord("same", "two")
        )
        try {
            PortableMemoryArchive.encrypt(duplicate, "a sufficiently long passphrase".toCharArray())
            fail("Duplicate keys must be rejected")
        } catch (_: IllegalArgumentException) { }

        try {
            PortableMemoryArchive.encrypt(emptyList(), "short".toCharArray())
            fail("Short passphrase must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun rejectsUnsupportedAndTruncatedArchives() {
        try {
            PortableMemoryArchive.decrypt(byteArrayOf(1, 2, 3), "a sufficiently long passphrase".toCharArray())
            fail("Truncated archive must be rejected")
        } catch (_: IllegalArgumentException) { }
    }
}
