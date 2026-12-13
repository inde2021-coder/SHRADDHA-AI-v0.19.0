package com.Lia.assistant.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Rule

class IndicConformerRecoveryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun restoresVerifiedBackupWhenDestinationIsMissing() {
        val destination = File(temporaryFolder.root, "model.int8.onnx")
        val backup = File(temporaryFolder.root, "model.int8.onnx.bak")
        backup.writeText("previous-verified-model")

        recoverModelBackup(destination, backup, sha256File(backup))

        assertTrue(destination.isFile)
        assertEquals("previous-verified-model", destination.readText())
        assertFalse(backup.exists())
    }

    @Test fun restoresPreviousModelWhenDestinationDoesNotMatchPinnedDigest() {
        val destination = File(temporaryFolder.root, "model.int8.onnx")
        val backup = File(temporaryFolder.root, "model.int8.onnx.bak")
        destination.writeText("incomplete-new-model")
        backup.writeText("previous-verified-model")

        recoverModelBackup(destination, backup, "a".repeat(64))

        assertEquals("previous-verified-model", destination.readText())
        assertFalse(backup.exists())
    }

    @Test fun keepsInstalledDestinationAndRemovesStaleBackup() {
        val destination = File(temporaryFolder.root, "model.int8.onnx")
        val backup = File(temporaryFolder.root, "model.int8.onnx.bak")
        destination.writeText("installed-model")
        backup.writeText("stale-backup")

        recoverModelBackup(destination, backup, sha256File(destination))

        assertEquals("installed-model", destination.readText())
        assertFalse(backup.exists())
    }
}
