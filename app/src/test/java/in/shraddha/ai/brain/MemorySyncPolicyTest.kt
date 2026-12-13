package `in`.shraddha.ai.brain

import org.junit.Assert.*
import org.junit.Test

class MemorySyncPolicyTest {
    @Test fun portableBackupValidationBoundsAndDeduplicatesLocalRecords() {
        val valid = listOf(
            UnifiedMemoryRepository.MemoryRecord("timeline", "A local timeline entry"),
            UnifiedMemoryRepository.MemoryRecord("skill_notes", "A local skill note")
        )
        MemorySyncPolicy.validateBackupRecords(valid)

        try {
            MemorySyncPolicy.validateBackupRecords(valid + valid.first())
            fail("Duplicate memory keys must be rejected")
        } catch (_: IllegalArgumentException) { }

        try {
            MemorySyncPolicy.validateBackupRecords(
                listOf(UnifiedMemoryRepository.MemoryRecord("oversized", "x".repeat(100_001)))
            )
            fail("Oversized memory values must be rejected")
        } catch (_: IllegalArgumentException) { }

        try {
            MemorySyncPolicy.validateBackupRecords(
                (0..100).map { UnifiedMemoryRepository.MemoryRecord("record_$it", "value") }
            )
            fail("More than 100 records must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun cloudSyncRequiresExplicitConsent() {
        try {
            MemorySyncPolicy.requireCloudConsent(false)
            fail("Cloud sync must require explicit consent")
        } catch (_: IllegalArgumentException) { }
        MemorySyncPolicy.requireCloudConsent(true)
    }

    @Test fun recordKeyAndPayloadAreBounded() {
        MemorySyncPolicy.validateRecord("profile_notes", "User-approved note")
        try {
            MemorySyncPolicy.validateRecord("../private", "note")
            fail("Path-like keys must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            MemorySyncPolicy.validateRecord("profile", "")
            fail("Empty memory must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            MemorySyncPolicy.validateRecord("profile", "x".repeat(100_001))
            fail("Oversized memory must be rejected")
        } catch (_: IllegalArgumentException) { }
    }
}
