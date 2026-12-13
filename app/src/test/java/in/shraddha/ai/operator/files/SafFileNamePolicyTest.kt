package `in`.shraddha.ai.operator.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafFileNamePolicyTest {
    @Test fun acceptsOrdinaryUnicodeAndSpacedNames() {
        assertTrue(SafFileNamePolicy.isValid("Wedding Photos"))
        assertTrue(SafFileNamePolicy.isValid("शादी की तस्वीरें"))
        assertTrue(SafFileNamePolicy.isValid("invoice-2026.pdf"))
    }

    @Test fun rejectsEmptyTraversalSeparatorsAndControlCharacters() {
        assertFalse(SafFileNamePolicy.isValid(""))
        assertFalse(SafFileNamePolicy.isValid("  "))
        assertFalse(SafFileNamePolicy.isValid("."))
        assertFalse(SafFileNamePolicy.isValid(".."))
        assertFalse(SafFileNamePolicy.isValid("../private"))
        assertFalse(SafFileNamePolicy.isValid("folder\\\\child"))
        assertFalse(SafFileNamePolicy.isValid("name\nother"))
        assertFalse(SafFileNamePolicy.isValid(" trailing "))
    }

    @Test fun rejectsNamesOverProviderSafeLimit() {
        assertFalse(SafFileNamePolicy.isValid("a".repeat(121)))
    }
}
