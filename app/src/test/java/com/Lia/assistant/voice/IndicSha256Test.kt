package com.Lia.assistant.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IndicSha256Test {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun computesKnownSha256Digest() {
        val file = File(temporaryFolder.root, "known.txt").apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256File(file))
    }

    @Test fun acceptsOnlyWellFormedSha256Pins() {
        assertTrue(isSha256Digest("a".repeat(64)))
        assertTrue(isSha256Digest("ABCDEF0123456789".repeat(4)))
        assertFalse(isSha256Digest(null))
        assertFalse(isSha256Digest("abc"))
        assertFalse(isSha256Digest("g".repeat(64)))
    }
}
