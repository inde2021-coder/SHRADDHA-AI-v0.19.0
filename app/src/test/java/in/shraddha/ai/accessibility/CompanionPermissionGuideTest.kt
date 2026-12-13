package `in`.shraddha.ai.accessibility

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionPermissionGuideTest {
    @Test fun detectsExactEnabledAccessibilityComponent() {
        assertTrue(
            CompanionPermissionGuide.isServiceEnabled(
                "other.pkg/.OtherService:in.shraddha.ai/in.shraddha.ai.accessibility.ShraddhaAccessibilityService",
                "in.shraddha.ai/in.shraddha.ai.accessibility.ShraddhaAccessibilityService"
            )
        )
    }

    @Test fun doesNotTreatPartialOrDifferentServiceAsEnabled() {
        assertFalse(
            CompanionPermissionGuide.isServiceEnabled(
                "in.shraddha.ai/.accessibility.OtherService",
                "in.shraddha.ai/.accessibility.ShraddhaAccessibilityService"
            )
        )
        assertFalse(CompanionPermissionGuide.isServiceEnabled(null, ""))
    }

    @Test fun acceptsShortFlattenedComponentName() {
        assertTrue(
            CompanionPermissionGuide.isServiceEnabled(
                "in.shraddha.ai/.accessibility.ShraddhaAccessibilityService",
                "in.shraddha.ai/.accessibility.ShraddhaAccessibilityService"
            )
        )
    }
}
