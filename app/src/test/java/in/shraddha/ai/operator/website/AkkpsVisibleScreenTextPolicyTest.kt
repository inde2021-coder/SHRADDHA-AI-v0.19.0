package `in`.shraddha.ai.operator.website

import org.junit.Assert.assertEquals
import org.junit.Test

class AkkpsVisibleScreenTextPolicyTest {
    @Test fun preservesDevanagariCombiningMarks() {
        assertEquals("किसान का नाम", AkkpsVisibleScreenTextPolicy.normalizeLabel("किसान का नाम"))
        assertEquals("ग्राम पंचायत", AkkpsVisibleScreenTextPolicy.normalizeLabel("ग्राम-पंचायत"))
    }

    @Test fun normalizesCaseSpacingAndCompatibilityForms() {
        assertEquals("farmer name", AkkpsVisibleScreenTextPolicy.normalizeLabel("  FARMER   NAME "))
    }
}
