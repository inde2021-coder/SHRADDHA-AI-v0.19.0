package com.Lia.assistant.agent.core

import android.graphics.Rect
import com.Lia.assistant.agent.NovaAccessibilityService
import java.util.UUID

interface ScreenDriver {
    suspend fun capture(): CapturedScreen?
    suspend fun clickElement(observation: ScreenObservation, element: UiElement): DriverResult
    suspend fun gestureTap(x: Float, y: Float): DriverResult
    suspend fun setText(element: UiElement, text: String): DriverResult
    suspend fun scroll(direction: String): DriverResult
    suspend fun back(): DriverResult
    suspend fun home(): DriverResult
}

class AccessibilityScreenDriver : ScreenDriver {
    private var lastObservationStamp = 0L
    private companion object {
        const val MAX_ACCESSIBILITY_NODES = 1_000
    }

    override suspend fun capture(): CapturedScreen? {
        val service = NovaAccessibilityService.instance ?: return null
        val root = service.rootInActiveWindow ?: return null

        val rootPackageName = root.packageName?.toString() ?: ""
        val rootWindowClass = root.className?.toString() ?: ""
        val elements = mutableListOf<UiElement>()
        val queue = java.util.LinkedList<android.view.accessibility.AccessibilityNodeInfo>()
        queue.add(root)

        val bounds = Rect()
        var visited = 0
        try {
            while (queue.isNotEmpty() && elements.size < 60 && visited < MAX_ACCESSIBILITY_NODES) {
                visited++
                val node = queue.poll() ?: continue
                try {
                    if (!node.isVisibleToUser) continue
                    node.getBoundsInScreen(bounds)
                    val text = if (node.isPassword) "" else node.text?.toString() ?: ""
                    val desc = if (node.isPassword) "" else node.contentDescription?.toString() ?: ""
                    val cls = node.className?.toString() ?: ""
                    if (!bounds.isEmpty && !node.isPassword &&
                        (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable)) {
                        elements.add(
                            UiElement(
                                id = node.viewIdResourceName ?: UUID.randomUUID().toString(),
                                text = text,
                                contentDescription = desc,
                                className = cls,
                                bounds = Rect(bounds),
                                isClickable = node.isClickable,
                                isEditable = node.isEditable,
                                isScrollable = node.isScrollable
                            )
                        )
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                @Suppress("DEPRECATION")
                queue.removeFirst().recycle()
            }
        }

        // Millisecond wall-clock timestamps can collide when captures happen quickly.
        // Keep stamps strictly increasing so an older observation can never look current.
        lastObservationStamp = maxOf(System.currentTimeMillis(), lastObservationStamp + 1L)
        val metrics = service.resources.displayMetrics
        return CapturedScreen(
            rawElements = elements,
            packageName = rootPackageName,
            windowClass = rootWindowClass,
            width = metrics.widthPixels.coerceAtLeast(1),
            height = metrics.heightPixels.coerceAtLeast(1),
            timestamp = lastObservationStamp
        )
    }

    override suspend fun clickElement(observation: ScreenObservation, element: UiElement): DriverResult {
        if (observation.windowStamp != lastObservationStamp || observation.packageName.isBlank()) {
            return DriverResult.STALE
        }
        val service = NovaAccessibilityService.instance ?: return DriverResult.FAILED
        val tapRes = service.tapText(
            element.text.ifEmpty { element.contentDescription },
            expectedPackageName = observation.packageName
        )
        return if (tapRes == "tapped") DriverResult.OK else DriverResult.FAILED
    }

    override suspend fun gestureTap(x: Float, y: Float): DriverResult {
        val service = NovaAccessibilityService.instance ?: return DriverResult.FAILED
        val ok = service.gestureTapAwait(x, y)
        return if (ok) DriverResult.OK else DriverResult.FAILED
    }

    override suspend fun setText(element: UiElement, text: String): DriverResult {
        val service = NovaAccessibilityService.instance ?: return DriverResult.FAILED
        val res = service.typeTextAtBounds(element.bounds, text)
        return if (res == "typed") DriverResult.OK else DriverResult.FAILED
    }

    override suspend fun scroll(direction: String): DriverResult {
        val service = NovaAccessibilityService.instance ?: return DriverResult.FAILED
        val res = service.scroll(direction)
        return if (res == "scrolled") DriverResult.OK else DriverResult.FAILED
    }

    override suspend fun back(): DriverResult {
        val service = NovaAccessibilityService.instance ?: return DriverResult.FAILED
        return if (service.performBack() == "done") DriverResult.OK else DriverResult.FAILED
    }

    override suspend fun home(): DriverResult {
        val service = NovaAccessibilityService.instance ?: return DriverResult.FAILED
        return if (service.performHome() == "done") DriverResult.OK else DriverResult.FAILED
    }
}
