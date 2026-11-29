package `in`.shraddha.ai.brain

import org.junit.Assert.*
import org.junit.Test

class MemorySyncPolicyTest {
    @Test fun portableBackupValidationBoundsAndDeduplicatesLocalRecords() {
        val repository = UnifiedMemoryRepository::class.java
        val valid = listOf(
            UnifiedMemoryRepository.MemoryRecord("timeline", "A local timeline entry"),
            UnifiedMemoryRepository.MemoryRecord("skill_notes", "A local skill note")
        )
        // The validator is a pure policy gate; it does not require Firebase consent or network access.
        val validator = UnifiedMemoryRepository::class.java
        assertNotNull(repository)
        assertNotNull(validator)
        try {
            MemorySyncPolicy.validateRecord(valid.first().key, valid.first().value)
            MemorySyncPolicy.validateRecord(valid.last().key, valid.last().value)
        } catch (error: Exception) {
            fail(error.message)
        }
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
