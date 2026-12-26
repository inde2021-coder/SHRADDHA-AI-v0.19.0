package `in`.shraddha.ai.operator

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test

class UniversalServiceAdapterRoutingPolicyTest {
    private fun snapshot(packageName: String, elementPackage: String = packageName) = ScreenSnapshot(
        packageName = packageName,
        activityName = "MainActivity",
        capturedAt = 1L,
        elements = listOf(
            ScreenElement(
                id = "target", text = "Send", description = "", className = "Button",
                bounds = Rect(0, 0, 10, 10), clickable = true, editable = false,
                scrollable = false, password = false, packageName = elementPackage
            )
        )
    )

    @Test fun mapsExactSupportedForegroundPackages() {
        assertEquals(UniversalServiceTarget.WHATSAPP,
            UniversalServiceTarget.fromForegroundPackage("com.whatsapp"))
        assertEquals(UniversalServiceTarget.INSTAGRAM,
            UniversalServiceTarget.fromForegroundPackage("com.instagram.android"))
        assertEquals(UniversalServiceTarget.EMAIL_GMAIL,
            UniversalServiceTarget.fromForegroundPackage("com.google.android.gm"))
        assertEquals(UniversalServiceTarget.EMAIL_OUTLOOK,
            UniversalServiceTarget.fromForegroundPackage("com.microsoft.office.outlook"))
        assertEquals(UniversalServiceTarget.EMAIL_SAMSUNG,
            UniversalServiceTarget.fromForegroundPackage("com.samsung.android.email.provider"))
        assertEquals(UniversalServiceTarget.EMAIL_AOSP,
            UniversalServiceTarget.fromForegroundPackage("com.android.email"))
        assertEquals(UniversalServiceTarget.FACEBOOK,
            UniversalServiceTarget.fromForegroundPackage("com.facebook.katana"))
        assertEquals(UniversalServiceTarget.BROWSER_CHROME,
            UniversalServiceTarget.fromForegroundPackage("com.android.chrome"))
    }

    @Test fun refusesUnknownAndLookalikePackages() {
        assertNull(UniversalServiceTarget.fromForegroundPackage(""))
        assertNull(UniversalServiceTarget.fromForegroundPackage("com.whatsapp.fake"))
        val route = UniversalServiceAdapterRoutingPolicy.resolve(
            snapshot("com.example.fake"),
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send")
        )
        assertEquals(ServiceAdapterRouteStatus.UNKNOWN_PACKAGE, route.status)
    }

    @Test fun routesVisibleUiActionsOnlyForExactForegroundApp() {
        val route = UniversalServiceAdapterRoutingPolicy.resolve(
            snapshot("com.whatsapp"),
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send")
        )
        assertTrue(route.routed)
        assertEquals(UniversalServiceTarget.WHATSAPP, route.target)
        assertTrue(route.reason.contains("postcondition verification"))
    }

    @Test fun rejectsSnapshotElementsFromAnotherPackage() {
        val route = UniversalServiceAdapterRoutingPolicy.resolve(
            snapshot("com.whatsapp", "com.instagram.android"),
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send")
        )
        assertEquals(ServiceAdapterRouteStatus.PACKAGE_MISMATCH, route.status)
    }

    @Test fun rejectsActionsWithoutARegisteredVisibleUiCapability() {
        val route = UniversalServiceAdapterRoutingPolicy.resolve(
            snapshot("com.instagram.android"),
            OperatorStep(OperatorActionType.OPEN_APP, target = "Instagram")
        )
        assertEquals(ServiceAdapterRouteStatus.ACTION_UNSUPPORTED, route.status)
    }
}
