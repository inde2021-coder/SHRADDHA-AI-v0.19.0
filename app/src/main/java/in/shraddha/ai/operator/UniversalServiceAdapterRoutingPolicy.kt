package `in`.shraddha.ai.operator

/**
 * Identifies supported third-party foreground apps before a visible-UI command is routed.
 *
 * This is a routing boundary, not proof that a provider action succeeded. Send/Like/
 * Follow/Comment/Share must still pass the live target planner and provider-specific
 * postcondition verifier before the caller may report success.
 */
enum class UniversalServiceTarget(val adapterId: String, val packages: Set<String>) {
    WHATSAPP("whatsapp_android", setOf("com.whatsapp", "com.whatsapp.w4b")),
    INSTAGRAM("instagram_android", setOf("com.instagram.android")),
    EMAIL_GMAIL("email_gmail_android", setOf("com.google.android.gm")),
    EMAIL_OUTLOOK("email_outlook_android", setOf("com.microsoft.office.outlook")),
    EMAIL_SAMSUNG("email_samsung_android", setOf("com.samsung.android.email.provider")),
    EMAIL_AOSP("email_aosp_android", setOf("com.android.email")),
    FACEBOOK("facebook_android", setOf("com.facebook.katana")),
    BROWSER_CHROME("browser_chrome_android", setOf("com.android.chrome")),
    BROWSER_EDGE("browser_edge_android", setOf("com.microsoft.emmx")),
    BROWSER_FIREFOX("browser_firefox_android", setOf("org.mozilla.firefox"));

    companion object {
        fun fromForegroundPackage(packageName: String): UniversalServiceTarget? {
            val normalized = packageName.trim().lowercase()
            if (normalized.isEmpty()) return null
            return entries.singleOrNull { target ->
                target.packages.any { it == normalized }
            }
        }
    }
}

enum class ServiceAdapterRouteStatus { ROUTED, UNKNOWN_PACKAGE, PACKAGE_MISMATCH, ACTION_UNSUPPORTED }

data class ServiceAdapterRoute(
    val status: ServiceAdapterRouteStatus,
    val target: UniversalServiceTarget? = null,
    val reason: String
) {
    val routed: Boolean get() = status == ServiceAdapterRouteStatus.ROUTED
}

/**
 * Resolves only the exact foreground package. It deliberately does not guess from
 * command wording, app labels, URLs, or a stale screen snapshot.
 */
object UniversalServiceAdapterRoutingPolicy {
    private val visibleUiActions = setOf(
        OperatorActionType.CLICK_TEXT,
        OperatorActionType.TYPE_TEXT,
        OperatorActionType.BACK,
        OperatorActionType.SCROLL_FORWARD,
        OperatorActionType.SCROLL_BACKWARD
    )

    fun resolve(snapshot: ScreenSnapshot, step: OperatorStep): ServiceAdapterRoute {
        val target = UniversalServiceTarget.fromForegroundPackage(snapshot.packageName)
            ?: return ServiceAdapterRoute(
                ServiceAdapterRouteStatus.UNKNOWN_PACKAGE,
                reason = "Foreground package is not mapped to a supported service adapter."
            )

        if (snapshot.elements.any { element ->
                element.packageName.isNotBlank() && element.packageName != snapshot.packageName
            }) {
            return ServiceAdapterRoute(
                ServiceAdapterRouteStatus.PACKAGE_MISMATCH,
                target,
                "Snapshot contains elements from a different package; refusing cross-app routing."
            )
        }

        if (step.action !in visibleUiActions) {
            return ServiceAdapterRoute(
                ServiceAdapterRouteStatus.ACTION_UNSUPPORTED,
                target,
                "This service route supports visible UI navigation only; action requires a separately verified capability."
            )
        }

        return ServiceAdapterRoute(
            ServiceAdapterRouteStatus.ROUTED,
            target,
            "Exact foreground package matched ${target.adapterId}; live target and postcondition verification are still required."
        )
    }
}
