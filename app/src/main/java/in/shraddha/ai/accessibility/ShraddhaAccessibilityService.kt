package `in`.shraddha.ai.accessibility

import `in`.shraddha.ai.operator.FilePickerPackagePolicy

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.graphics.Path
import android.os.Build
import android.accessibilityservice.GestureDescription
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import android.graphics.Rect
import android.graphics.Bitmap
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import `in`.shraddha.ai.operator.ScreenElement
import `in`.shraddha.ai.operator.ScreenSnapshot
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy

class ShraddhaAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        active = this
    }
    @Volatile private var pendingSensitiveEntry: PendingSensitiveEntry? = null

    private data class PendingSensitiveEntry(
        val packageName: String,
        val targetLabel: String,
        val secret: CharArray,
        val expiresAt: Long,
        val attemptStarted: AtomicBoolean = AtomicBoolean(false)
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Only an explicitly armed, short-lived, one-time secret can be entered.
        // Never read, log, copy, or transmit the event's text.
        val pending = pendingSensitiveEntry ?: return
        if (SystemClock.elapsedRealtime() >= pending.expiresAt) {
            clearPendingSensitiveEntry(pending)
            return
        }
        val eventPackage = event?.packageName?.toString().orEmpty()
        val activePackage = rootInActiveWindow?.let { root ->
            try {
                root.packageName?.toString().orEmpty()
            } finally {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        }.orEmpty()
        if (!SensitiveFieldEntryPolicy.shouldAttempt(
                eventPackage, activePackage, pending.packageName,
                pending.expiresAt, SystemClock.elapsedRealtime()
            )) return
        // Accessibility events can arrive concurrently. Claim the one-time approval
        // before touching the target so duplicate events cannot submit the secret twice.
        if (!pending.attemptStarted.compareAndSet(false, true)) return
        try {
            fillSensitiveFieldOnce(pending, pending.secret.copyOf())
        } finally {
            // An approval authorizes one attempt only, including a failed/ambiguous attempt.
            clearPendingSensitiveEntry(pending)
        }
    }

    private fun clearPendingSensitiveEntry(expected: PendingSensitiveEntry? = null) {
        val pending = pendingSensitiveEntry ?: return
        if (expected != null && pending !== expected) return
        synchronized(pending) {
            if (pendingSensitiveEntry !== pending || (expected != null && pending !== expected)) return
            pendingSensitiveEntry = null
            pending.secret.fill(0.toChar())
        }
    }

    override fun onInterrupt() {
        // A system interruption invalidates the user's one-time approval.
        // Do not keep a password/OTP armed while accessibility is unavailable.
        clearPendingSensitiveEntry()
    }
    override fun onDestroy() {
        clearPendingSensitiveEntry()
        if (active === this) active = null
        super.onDestroy()
    }

    private fun isSensitiveNode(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return true
        // Sensitive labels can be siblings of the EditText inside TextInputLayout.
        // Inspect a bounded ancestor chain and recycle every duplicated node.
        val nearbyLabels = mutableListOf<String>()
        var current: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
        try {
            repeat(4) {
                val ancestor = current ?: return@repeat
                current = null
                try {
                    current = ancestor.parent
                    if (ancestor.isPassword) nearbyLabels += "password"
                    nearbyLabels += listOfNotNull(
                        ancestor.text?.toString(), ancestor.contentDescription?.toString(),
                        ancestor.hintText?.toString(), ancestor.viewIdResourceName
                    )
                    for (index in 0 until ancestor.childCount) {
                        val sibling = ancestor.getChild(index) ?: continue
                        try {
                            nearbyLabels += listOfNotNull(
                                sibling.text?.toString(), sibling.contentDescription?.toString(),
                                sibling.hintText?.toString(), sibling.viewIdResourceName
                            )
                        } finally {
                            @Suppress("DEPRECATION")
                            sibling.recycle()
                        }
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    ancestor.recycle()
                }
            }
        } finally {
            current?.let {
                @Suppress("DEPRECATION")
                it.recycle()
            }
        }
        return SensitiveFieldDetector.isSensitive(false, nearbyLabels) ||
            nearbyLabels.any { SensitiveFieldDetector.containsPrivateIdentifier(it) }
    }

    private fun captureOcrTargetsInternal(done: (Result<List<ScreenOcrEngine.OcrLine>>) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) {
            done(Result.failure(IllegalStateException("On-device OCR screenshot capture requires Android 11 or newer")))
            return
        }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val buffer = screenshot.hardwareBuffer
                    val bitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                    if (bitmap == null) {
                        buffer.close()
                        done(Result.failure(IllegalStateException("Android screenshot buffer unavailable")))
                        return
                    }
                    ScreenOcrEngine.recognize(bitmap) { result ->
                        bitmap.recycle()
                        buffer.close()
                        done(result)
                    }
                }
                override fun onFailure(errorCode: Int) {
                    done(Result.failure(IllegalStateException("Android refused screen OCR capture (code $errorCode). Secure screens may block capture.")))
                }
            })
        } catch (error: Exception) {
            done(Result.failure(error))
        }
    }

    private fun setFocusedText(value: String): Boolean {
        if (value.length > 4_000 || value.any {
                it.isISOControl() ||
                    (Character.getType(it.code) == Character.FORMAT.toInt() && it.code !in setOf(0x200C, 0x200D))
            }) return false
        if (OperatorSafetyPolicy.assess(action = "type_text", value = value).risk != OperatorSafetyPolicy.Risk.LOW) return false
        val root = rootInActiveWindow ?: return false
        try {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
            try {
                // Never enter secrets or interact with password/OTP/PIN fields.
                if (isSensitiveNode(focused) || !focused.isEditable || !focused.isVisibleToUser) return false
                return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                })
            } finally {
                @Suppress("DEPRECATION")
                focused.recycle()
            }
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    /** Collects a bounded clickable subtree label so icon/text buttons cannot hide their action behind a parent. */
    private fun accessibilityNodeContext(node: AccessibilityNodeInfo): String? {
        val labels = mutableListOf<String>()
        labels += listOfNotNull(
            node.text?.toString(), node.contentDescription?.toString(),
            node.hintText?.toString(), node.viewIdResourceName
        )
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        for (index in 0 until node.childCount) node.getChild(index)?.let(queue::addLast)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < 32) {
                val child = queue.removeFirst()
                visited++
                try {
                    if (!child.isEditable && !child.isPassword) {
                        labels += listOfNotNull(
                            child.text?.toString(), child.contentDescription?.toString(),
                            child.hintText?.toString(), child.viewIdResourceName
                        )
                    }
                    for (index in 0 until child.childCount) child.getChild(index)?.let(queue::addLast)
                } finally {
                    @Suppress("DEPRECATION")
                    child.recycle()
                }
            }
            if (queue.isNotEmpty()) return null
            return labels.joinToString(" ").take(400)
        } finally {
            while (queue.isNotEmpty()) {
                @Suppress("DEPRECATION")
                queue.removeFirst().recycle()
            }
        }
    }

    private fun blocksSensitiveGesture(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val root = rootInActiveWindow ?: return true
        val protectedBounds = mutableListOf<SensitiveBounds>()
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < 500) {
                val node = queue.removeFirst()
                visited++
                try {
                    if (node.isVisibleToUser) {
                        val sensitive = isSensitiveNode(node)
                        val label = if (node.isClickable) accessibilityNodeContext(node) else ""
                        val riskyControl = node.isClickable && (
                            label == null || label.isNotBlank() &&
                                OperatorSafetyPolicy.assess("click_text", target = label).risk != OperatorSafetyPolicy.Risk.LOW
                            )
                        if (sensitive || riskyControl) {
                            val rect = Rect()
                            node.getBoundsInScreen(rect)
                            if (!rect.isEmpty) protectedBounds += SensitiveBounds(rect.left, rect.top, rect.right, rect.bottom)
                        }
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
            if (queue.isNotEmpty()) return true
            return SensitiveScreenGuard.blocksGesture(protectedBounds, x1, y1, x2, y2)
        } finally {
            while (queue.isNotEmpty()) {
                @Suppress("DEPRECATION")
                queue.removeFirst().recycle()
            }
        }
    }

    private fun performRemoteTap(xNorm: Float, yNorm: Float): Boolean {
        if (Build.VERSION.SDK_INT < 24) return false
        val metrics = resources.displayMetrics
        val x = (xNorm.coerceIn(0f, 1f) * metrics.widthPixels)
        val y = (yNorm.coerceIn(0f, 1f) * metrics.heightPixels)
        if (blocksSensitiveGesture(x, y, x, y)) return false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 90)).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun performRemoteSwipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        if (Build.VERSION.SDK_INT < 24) return false
        val metrics = resources.displayMetrics
        val startX = x1.coerceIn(0f, 1f) * metrics.widthPixels
        val startY = y1.coerceIn(0f, 1f) * metrics.heightPixels
        val endX = x2.coerceIn(0f, 1f) * metrics.widthPixels
        val endY = y2.coerceIn(0f, 1f) * metrics.heightPixels
        if (blocksSensitiveGesture(startX, startY, endX, endY)) return false
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 350)).build()
        return dispatchGesture(gesture, null, null)
    }


    private fun resolveInstalledAppPackage(query: String): String? {
        val wanted = query.trim()
        if (wanted.isBlank()) return null
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = packageManager.queryIntentActivities(launcher, 0)
        val exactPackages = matches.filter {
            it.loadLabel(packageManager).toString().trim().equals(wanted, ignoreCase = true)
        }.map { it.activityInfo.packageName }.distinct()
        return when {
            exactPackages.size == 1 -> exactPackages.single()
            exactPackages.size > 1 -> null
            else -> {
                val partialPackages = matches.filter {
                    it.loadLabel(packageManager).toString().contains(wanted, ignoreCase = true)
                }.map { it.activityInfo.packageName }.distinct()
                partialPackages.singleOrNull()
            }
        }
    }

    private fun openInstalledApp(query: String): Boolean {
        val selectedPackage = resolveInstalledAppPackage(query) ?: return false
        val launch = packageManager.getLaunchIntentForPackage(selectedPackage) ?: return false
        return try { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(launch); true } catch (_: Exception) { false }
    }

    private fun currentForegroundPackage(): String? {
        val root = rootInActiveWindow ?: return null
        return try {
            root.packageName?.toString()
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    private fun isRequestedAppForeground(query: String): Boolean {
        val expectedPackage = resolveInstalledAppPackage(query) ?: return false
        return currentForegroundPackage() == expectedPackage
    }

    /** Waits for the exact resolved package; timeout is strictly bounded to 10 seconds. */
    private fun awaitPackageForeground(packageName: String, timeoutMillis: Long): Boolean {
        if (!packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) return false
        val timeout = timeoutMillis.coerceIn(1L, 10_000L)
        val deadline = android.os.SystemClock.elapsedRealtime() + timeout
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (currentForegroundPackage() == packageName) return true
            try {
                Thread.sleep(100L)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return currentForegroundPackage() == packageName
    }

    private fun performVisibleTextAction(
        label: String,
        action: Int,
        expectedId: String? = null,
        expectedClassName: String? = null,
        expectedBounds: Rect? = null,
        expectedPackage: String? = null
    ): Boolean {
        val wanted = label.trim()
        if (wanted.isBlank() || wanted.length > 120 || wanted.any {
                it.isISOControl() ||
                    (Character.getType(it.code) == Character.FORMAT.toInt() && it.code !in setOf(0x200C, 0x200D))
            }) return false
        // The OperatorEngine has already obtained explicit confirmation for long presses;
        // this service-level gate independently blocks secret and destructive targets.
        val safety = OperatorSafetyPolicy.assess(action = "click_text", target = wanted)
        if (safety.risk != OperatorSafetyPolicy.Risk.LOW) return false
        val root = rootInActiveWindow ?: return false
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        val candidateKeys = mutableSetOf<String>()
        try {
            if (!expectedPackage.isNullOrBlank() && root.packageName?.toString() != expectedPackage) return false
            val matches = root.findAccessibilityNodeInfosByText(wanted)
            try {
                val exact = matches.filter {
                    it.isVisibleToUser &&
                        (it.text?.toString()?.trim().equals(wanted, true) ||
                            it.contentDescription?.toString()?.trim().equals(wanted, true))
                }
                val searchOrder = if (exact.isNotEmpty()) exact else matches
                searchOrder.forEach { match ->
                    var current: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(match)
                    var depth = 0
                    var resolved: AccessibilityNodeInfo? = null
                    while (current != null && depth++ < 10) {
                        val node = current
                        if (isActionableNode(node, action) && !isSensitiveNode(node)) {
                            resolved = node
                            current = null
                            break
                        }
                        val parent = node.parent
                        @Suppress("DEPRECATION")
                        node.recycle()
                        current = parent
                    }
                    current?.let {
                        @Suppress("DEPRECATION")
                        it.recycle()
                    }
                    val selectedNode = resolved ?: return@forEach
                    val bounds = Rect().also { selectedNode.getBoundsInScreen(it) }
                    val key = listOf(
                        selectedNode.packageName?.toString().orEmpty(),
                        selectedNode.viewIdResourceName.orEmpty(),
                        selectedNode.className?.toString().orEmpty(),
                        bounds.flattenToString()
                    ).joinToString("|")
                    if (candidateKeys.add(key)) candidates += selectedNode
                    else {
                        @Suppress("DEPRECATION")
                        selectedNode.recycle()
                    }
                }
            } finally {
                matches.forEach {
                    @Suppress("DEPRECATION")
                    it.recycle()
                }
            }
            if (candidates.size != 1) return false
            val selected = candidates.single()
            if (!expectedId.isNullOrBlank() && !expectedId.startsWith("node_")) {
                if (selected.viewIdResourceName != expectedId) return false
            } else if (expectedClassName != null && expectedBounds != null) {
                val currentBounds = Rect().also { selected.getBoundsInScreen(it) }
                if (selected.className?.toString().orEmpty() != expectedClassName || currentBounds != expectedBounds) {
                    return false
                }
            }
            return selected.performAction(action)
        } finally {
            candidates.forEach {
                @Suppress("DEPRECATION")
                it.recycle()
            }
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    private fun isActionableNode(node: AccessibilityNodeInfo, action: Int): Boolean {
        if (!node.isVisibleToUser || !node.isEnabled) return false
        return if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK) node.isLongClickable
        else node.isClickable
    }

    private fun clickVisibleText(
        label: String,
        expectedId: String? = null,
        expectedClassName: String? = null,
        expectedBounds: Rect? = null,
        expectedPackage: String? = null
    ): Boolean = performVisibleTextAction(
        label, AccessibilityNodeInfo.ACTION_CLICK, expectedId, expectedClassName, expectedBounds, expectedPackage
    )

    private fun longClickVisibleText(
        label: String,
        expectedId: String? = null,
        expectedClassName: String? = null,
        expectedBounds: Rect? = null,
        expectedPackage: String? = null
    ): Boolean = performVisibleTextAction(
        label, AccessibilityNodeInfo.ACTION_LONG_CLICK, expectedId, expectedClassName, expectedBounds, expectedPackage
    )

    private fun performObservedScroll(
        forward: Boolean,
        expectedId: String? = null,
        expectedClassName: String? = null,
        expectedBounds: Rect? = null,
        expectedPackage: String? = null
    ): Boolean {
        val root = rootInActiveWindow ?: return false
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        queue.add(root)
        try {
            if (!expectedPackage.isNullOrBlank() && root.packageName?.toString() != expectedPackage) return false
            var visited = 0
            while (queue.isNotEmpty() && visited < 500) {
                val node = queue.removeFirst()
                visited++
                try {
                    if (node.isVisibleToUser && node.isEnabled && node.isScrollable && !isSensitiveNode(node)) {
                        candidates += AccessibilityNodeInfo.obtain(node)
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
            if (queue.isNotEmpty() || candidates.size != 1) return false
            val selected = candidates.single()
            if (!expectedId.isNullOrBlank() && !expectedId.startsWith("node_")) {
                if (selected.viewIdResourceName != expectedId) return false
            } else if (expectedClassName != null && expectedBounds != null) {
                val currentBounds = Rect().also { selected.getBoundsInScreen(it) }
                if (selected.className?.toString().orEmpty() != expectedClassName || currentBounds != expectedBounds) {
                    return false
                }
            }
            return selected.performAction(
                if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            )
        } finally {
            while (queue.isNotEmpty()) {
                @Suppress("DEPRECATION")
                queue.removeFirst().recycle()
            }
            candidates.forEach {
                @Suppress("DEPRECATION")
                it.recycle()
            }
        }
    }

    private fun clickByResourceId(resourceId: String): Boolean {
        val root = rootInActiveWindow ?: return false
        try {
            if (!resourceId.contains(":id/") || resourceId.length > 240 ||
                resourceId.any { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }
            ) return false
            val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(resourceId) }.getOrDefault(emptyList())
            try {
                val candidates = nodes.filter { node ->
                    val label = listOf(
                        resourceId, node.text?.toString().orEmpty(),
                        node.contentDescription?.toString().orEmpty(), node.hintText?.toString().orEmpty()
                    ).joinToString(" ").take(300)
                    node.isVisibleToUser && node.isEnabled && node.isClickable &&
                        !isSensitiveNode(node) &&
                        OperatorSafetyPolicy.assess("click_text", target = label).risk == OperatorSafetyPolicy.Risk.LOW
                }
                // A repeated resource ID is not enough to identify a unique control.
                if (candidates.size != 1) return false
                return candidates.single().performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } finally {
                nodes.forEach {
                    @Suppress("DEPRECATION")
                    it.recycle()
                }
            }
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    private fun selectFileInPicker(
        fileName: String,
        onFreshObservation: (ScreenSnapshot?) -> Boolean = { it != null }
    ): Boolean {
        if (fileName.isBlank()) return false
        fun observePicker(): Boolean {
            val fresh = captureVisibleScreen() ?: return false
            // The final selection may return to the calling app; that transition
            // must still be observed even though it is no longer a picker package.
            return onFreshObservation(fresh)
        }
        fun waitForUi(): Boolean = try {
            Thread.sleep(450)
            observePicker()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

        var pickerRoot = rootInActiveWindow ?: return false
        if (!FilePickerPackagePolicy.allows(pickerRoot.packageName?.toString().orEmpty())) return false

        // Resolve the exact file against the current picker, then observe the result.
        if (clickVisibleText(fileName, expectedPackage = pickerRoot.packageName?.toString())) return waitForUi()

        // Resolve exactly one search control from a fresh picker snapshot. Never try
        // several labels in sequence: an uncertain first click must not trigger a second.
        val searchSnapshot = captureVisibleScreen() ?: return false
        val searchLabels = setOf("search", "search files", "search in")
        val searchTargets = searchSnapshot.elements.filter { element ->
            element.clickable && !element.password &&
                listOf(element.text, element.description).any {
                    it.trim().lowercase(java.util.Locale.ROOT) in searchLabels
                }
        }
        if (searchTargets.size != 1) return false
        val searchTarget = searchTargets.single()
        val searchLabel = listOf(searchTarget.text, searchTarget.description)
            .firstOrNull { it.trim().lowercase(java.util.Locale.ROOT) in searchLabels }
            ?.trim().orEmpty()
        if (searchLabel.isBlank() || !clickVisibleText(
                searchLabel, searchTarget.id, searchTarget.className, searchTarget.bounds, searchTarget.packageName
            )) return false
        if (!waitForUi()) return false

        pickerRoot = rootInActiveWindow ?: return false
        if (!FilePickerPackagePolicy.allows(pickerRoot.packageName?.toString().orEmpty())) return false
        val searchFields = mutableListOf<AccessibilityNodeInfo>()
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(pickerRoot)
        var visited = 0
        while (queue.isNotEmpty() && visited < 500) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser && node.isEditable && !isSensitiveNode(node)) {
                val labels = listOf(node.viewIdResourceName.orEmpty(), node.hintText?.toString().orEmpty(),
                    node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty())
                if (labels.any { label -> label.equals("Search", true) ||
                    label.equals("Search files", true) || label.equals("Search in", true) }) {
                    searchFields += node
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        if (queue.isNotEmpty()) return false
        if (searchFields.size != 1) return false
        val field = searchFields.single()
        val fieldId = field.viewIdResourceName.orEmpty()
        val fieldClass = field.className?.toString().orEmpty()
        val fieldBounds = Rect().also { field.getBoundsInScreen(it) }
        val fieldHint = field.hintText?.toString().orEmpty()
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, fileName.take(240))
        })) return false
        if (!waitForUi()) return false

        // The exact query must be read back from the same field identity, not any editable field.
        val querySnapshot = captureVisibleScreen() ?: return false
        val queryMatches = querySnapshot.elements.filter { element ->
            element.editable && !element.password && element.text == fileName.take(240) &&
                (if (fieldId.isNotBlank()) element.id == fieldId else
                    element.className == fieldClass && element.bounds == fieldBounds &&
                        (fieldHint.isBlank() || element.hintText.equals(fieldHint, true)))
        }
        if (queryMatches.size != 1) return false

        // Re-resolve the exact filename on the latest picker tree, never on the pre-search tree.
        pickerRoot = rootInActiveWindow ?: return false
        if (!FilePickerPackagePolicy.allows(pickerRoot.packageName?.toString().orEmpty())) return false
        if (!clickVisibleText(fileName, expectedPackage = pickerRoot.packageName?.toString())) return false
        return waitForUi()
    }

    /**
     * Fill only one explicitly identified visible field. A blank or ambiguous target
     * is refused; this prevents dictation from landing in an unrelated form field.
     */
    private fun fillEditableField(
        target: String,
        value: String,
        expectedId: String? = null,
        expectedClassName: String? = null,
        expectedBounds: Rect? = null,
        expectedPackage: String? = null
    ): Boolean {
        val wanted = target.trim()
        if (wanted.isBlank() || value.length > 4000) return false
        val root = rootInActiveWindow ?: return false
        if (!expectedPackage.isNullOrBlank() && root.packageName?.toString() != expectedPackage) return false
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 500) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser && node.isEditable && !isSensitiveNode(node)) {
                val labels = listOf(
                    node.viewIdResourceName.orEmpty(),
                    node.hintText?.toString().orEmpty(),
                    node.text?.toString().orEmpty(),
                    node.contentDescription?.toString().orEmpty()
                )
                if (labels.any { it.isNotBlank() && it.trim().equals(wanted, ignoreCase = true) }) {
                    candidates += node
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        if (queue.isNotEmpty()) return false
        if (candidates.size != 1) return false
        val selected = candidates.single()
        if (!expectedId.isNullOrBlank() && !expectedId.startsWith("node_")) {
            if (selected.viewIdResourceName != expectedId) return false
        } else if (expectedClassName != null && expectedBounds != null) {
            val currentBounds = Rect().also { selected.getBoundsInScreen(it) }
            if (selected.className?.toString().orEmpty() != expectedClassName || currentBounds != expectedBounds) {
                return false
            }
        }
        return selected.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
        )
    }

    private fun fillByResourceId(resourceId: String, value: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (!resourceId.contains(":id/")) return false
        val candidates = runCatching { root.findAccessibilityNodeInfosByViewId(resourceId) }
            .getOrDefault(emptyList())
            .filter { it.isVisibleToUser && it.isEditable && !isSensitiveNode(it) }
        // Never type into the first of several fields sharing the same resource ID.
        if (candidates.size != 1) return false
        return candidates.single().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value.take(4000))
        })
    }

    /**
     * Fill exactly one uniquely-labelled sensitive field in the named foreground app.
     * The secret is never read back, logged, or sent to a model.
     */
    private fun fillSensitiveFieldOnce(pending: PendingSensitiveEntry, secret: CharArray): Boolean {
        val wanted = pending.targetLabel.trim()
        val expectedPackage = pending.packageName
        if (!SensitiveFieldEntryPolicy.isValidTargetLabel(wanted) ||
            !SensitiveFieldEntryPolicy.isValidPackageName(expectedPackage) ||
            !SensitiveFieldEntryPolicy.isValidSecret(secret)) {
            secret.fill(0.toChar())
            return false
        }
        val root = rootInActiveWindow ?: run {
            secret.fill(0.toChar())
            return false
        }
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        return try {
            if (root.packageName?.toString() != expectedPackage) return false
            while (queue.isNotEmpty() && visited < 500) {
                val node = queue.removeFirst()
                visited++
                try {
                    if (node.isVisibleToUser && node.isEnabled && node.isEditable &&
                        (node.isPassword || isSensitiveNode(node))) {
                        val labels = mutableListOf<String>()
                        var ancestor: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
                        try {
                            repeat(4) {
                                val parent = ancestor ?: return@repeat
                                ancestor = null
                                try {
                                    labels += listOfNotNull(
                                        parent.hintText?.toString(),
                                        parent.contentDescription?.toString(),
                                        parent.viewIdResourceName
                                    )
                                    for (index in 0 until parent.childCount) {
                                        val sibling = parent.getChild(index) ?: continue
                                        try {
                                            labels += listOfNotNull(
                                                sibling.text?.toString(),
                                                sibling.contentDescription?.toString(),
                                                sibling.hintText?.toString(),
                                                sibling.viewIdResourceName
                                            )
                                        } finally {
                                            @Suppress("DEPRECATION")
                                            sibling.recycle()
                                        }
                                    }
                                    ancestor = parent.parent
                                } finally {
                                    @Suppress("DEPRECATION")
                                    parent.recycle()
                                }
                            }
                        } finally {
                            ancestor?.let {
                                @Suppress("DEPRECATION")
                                it.recycle()
                            }
                        }
                        if (labels.any { it.isNotBlank() && it.trim().equals(wanted, ignoreCase = true) }) {
                            candidates += AccessibilityNodeInfo.obtain(node)
                        }
                    }
                    for (index in 0 until node.childCount) {
                        node.getChild(index)?.let(queue::addLast)
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
            if (queue.isNotEmpty() || candidates.size != 1) return false

            val liveRoot = rootInActiveWindow ?: return false
            try {
                if (liveRoot.packageName?.toString() != expectedPackage) return false
            } finally {
                @Suppress("DEPRECATION")
                liveRoot.recycle()
            }

            val selected = candidates.single()
            if (!selected.refresh() || selected.packageName?.toString() != expectedPackage ||
                !selected.isVisibleToUser || !selected.isEnabled || !selected.isEditable ||
                !(selected.isPassword || isSensitiveNode(selected))) return false

            synchronized(pending) {
                if (pendingSensitiveEntry !== pending ||
                    SystemClock.elapsedRealtime() >= pending.expiresAt ||
                    !SensitiveFieldEntryPolicy.isValidSecret(secret)
                ) return@synchronized false
                val value = String(secret)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }
                try {
                    selected.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                } finally {
                    args.clear()
                }
            }
        } finally {
            queue.forEach { node ->
                @Suppress("DEPRECATION")
                node.recycle()
            }
            candidates.forEach { node ->
                @Suppress("DEPRECATION")
                node.recycle()
            }
            secret.fill(0.toChar())
        }
    }

    companion object {
        @Volatile private var active: ShraddhaAccessibilityService? = null

        /** Wipe any armed one-time secret when the user invokes Privacy Emergency Stop. */
        fun cancelPendingSensitiveFieldEntry() {
            active?.clearPendingSensitiveEntry()
        }

        fun armSensitiveFieldOnce(target: String, secret: CharArray, expectedPackage: String): Boolean {
            val service = active
            val wanted = target.trim()
            if (service == null ||
                !SensitiveFieldEntryPolicy.isValidTargetLabel(wanted) ||
                !SensitiveFieldEntryPolicy.isValidPackageName(expectedPackage) ||
                !SensitiveFieldEntryPolicy.isValidSecret(secret)) {
                secret.fill(0.toChar())
                return false
            }
            service.clearPendingSensitiveEntry()
            val expiresAt = SystemClock.elapsedRealtime() + 120_000L
            val pending = PendingSensitiveEntry(
                expectedPackage, wanted, secret.copyOf(), expiresAt
            )
            service.pendingSensitiveEntry = pending
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                service.clearPendingSensitiveEntry(pending)
            }, 120_000L)
            secret.fill(0.toChar())
            return true
        }

        suspend fun captureOcrTargets(): List<ScreenOcrEngine.OcrLine>? = suspendCancellableCoroutine { continuation ->
            val service = active
            if (service == null) {
                continuation.resume(null)
            } else {
                service.captureOcrTargetsInternal { result ->
                    if (continuation.isActive) continuation.resume(result.getOrNull())
                }
            }
        }
        suspend fun captureOcrText(): String? =
            captureOcrTargets()?.filterNot { it.sensitive }?.joinToString("\n") { it.text }
                fun fillFocusedField(text: String): Boolean = active?.setFocusedText(text) ?: false
        fun openApp(name: String): Boolean = active?.openInstalledApp(name) ?: false
        fun isRequestedAppForeground(name: String): Boolean = active?.isRequestedAppForeground(name) ?: false
        fun resolveLauncherAppPackage(name: String): String? =
            active?.resolveInstalledAppPackage(name)
        fun awaitPackageForeground(packageName: String, timeoutMillis: Long): Boolean =
            active?.awaitPackageForeground(packageName, timeoutMillis) ?: false
        fun goHome(): Boolean = active?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false
        /** Opens Android's system-owned power menu; the user chooses Power off or Restart. */
        fun showPowerDialog(): Boolean = active?.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) ?: false
        fun captureVisibleScreen(): ScreenSnapshot? {
            val service = active ?: return null
            val root = service.rootInActiveWindow ?: return null
            val packageName = root.packageName?.toString().orEmpty()
            val activityName = root.className?.toString().orEmpty()
            val found = mutableListOf<ScreenElement>()
            val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var count = 0
            try {
                while (queue.isNotEmpty() && count < 1000) {
                    val node = queue.removeFirst()
                    count++
                    try {
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        if (node.isVisibleToUser && (node.text != null || node.contentDescription != null ||
                                node.isClickable || node.isEditable || node.isScrollable)) {
                            val sensitive = service.isSensitiveNode(node)
                            found.add(ScreenElement(
                                id = node.viewIdResourceName ?: "node_$count",
                                text = if (sensitive) "" else node.text?.toString()?.take(300).orEmpty(),
                                description = if (sensitive) "संवेदनशील फ़ील्ड छिपाया गया" else node.contentDescription?.toString()?.take(300).orEmpty(),
                                className = node.className?.toString().orEmpty(),
                                bounds = Rect(rect),
                                clickable = node.isClickable,
                                editable = node.isEditable,
                                scrollable = node.isScrollable,
                                password = sensitive,
                                packageName = node.packageName?.toString().orEmpty(),
                                longClickable = node.isLongClickable,
                                hintText = if (sensitive) "" else node.hintText?.toString().orEmpty()
                            ))
                        }
                        for (index in 0 until node.childCount) {
                            node.getChild(index)?.let(queue::addLast)
                        }
                    } finally {
                        @Suppress("DEPRECATION")
                        node.recycle()
                    }
                }
                // A truncated tree is not a safe basis for unique-target decisions.
                if (queue.isNotEmpty()) return null
                return ScreenSnapshot(
                    packageName = packageName,
                    activityName = activityName,
                    capturedAt = System.currentTimeMillis(),
                    elements = found
                )
            } finally {
                while (queue.isNotEmpty()) {
                    @Suppress("DEPRECATION")
                    queue.removeFirst().recycle()
                }
            }
        }
        /**
         * Capture a fresh post-dispatch Accessibility snapshot and convert it to
         * bounded macro evidence. The caller must capture the before snapshot
         * immediately before dispatch and must not reuse evidence for another step.
         */
        fun captureMacroVerificationEvidence(
            before: ScreenSnapshot,
            expectedVisibleText: String
        ): `in`.shraddha.ai.future.MacroProtocolVerificationEvidence? {
            val after = captureVisibleScreen() ?: return null
            return `in`.shraddha.ai.future.MacroProtocolScreenEvidence.fromSnapshots(
                before = before,
                after = after,
                expectedVisibleText = expectedVisibleText
            )
        }

        fun clickVisibleText(
            label: String,
            expectedId: String? = null,
            expectedClassName: String? = null,
            expectedBounds: Rect? = null,
            expectedPackage: String? = null
        ): Boolean = active?.clickVisibleText(label, expectedId, expectedClassName, expectedBounds, expectedPackage) ?: false
        fun clickByResourceId(resourceId: String): Boolean = active?.clickByResourceId(resourceId) ?: false
        fun longClickVisibleText(
            label: String,
            expectedId: String? = null,
            expectedClassName: String? = null,
            expectedBounds: Rect? = null,
            expectedPackage: String? = null
        ): Boolean = active?.longClickVisibleText(label, expectedId, expectedClassName, expectedBounds, expectedPackage) ?: false
        fun fillEditableField(
            target: String,
            value: String,
            expectedId: String? = null,
            expectedClassName: String? = null,
            expectedBounds: Rect? = null,
            expectedPackage: String? = null
        ): Boolean = active?.fillEditableField(target, value, expectedId, expectedClassName, expectedBounds, expectedPackage) ?: false
        fun fillByResourceId(resourceId: String, value: String): Boolean = active?.fillByResourceId(resourceId, value) ?: false
        fun selectFileInPicker(
            fileName: String,
            onFreshObservation: (ScreenSnapshot?) -> Boolean = { it != null }
        ): Boolean = active?.selectFileInPicker(fileName, onFreshObservation) ?: false
        fun remoteTap(x: Float, y: Float): Boolean = active?.performRemoteTap(x, y) ?: false
        fun remoteSwipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean = active?.performRemoteSwipe(x1, y1, x2, y2) ?: false
        fun applyRemoteAction(action: JSONObject): Boolean {
            val service = active ?: return false
            return when (action.optString("kind")) {
                "tap" -> service.performRemoteTap(action.optDouble("x").toFloat(), action.optDouble("y").toFloat())
                "swipe" -> service.performRemoteSwipe(action.optDouble("x1").toFloat(), action.optDouble("y1").toFloat(), action.optDouble("x2").toFloat(), action.optDouble("y2").toFloat())
                "type" -> service.setFocusedText(action.optString("text").take(2000))
                "click_text" -> service.clickVisibleText(action.optString("text").take(120))
                "open_app" -> service.openInstalledApp(action.optString("appName").take(80))
                "home" -> service.performGlobalAction(GLOBAL_ACTION_HOME)
                "back" -> service.performGlobalAction(GLOBAL_ACTION_BACK)
                "scroll" -> {
                    val amount = action.optDouble("amount", -1.0)
                    service.performObservedScroll(forward = amount < 0.0)
                }
                else -> false
            }
        }
        fun scrollForward(
            expectedId: String? = null,
            expectedClassName: String? = null,
            expectedBounds: Rect? = null,
            expectedPackage: String? = null
        ): Boolean = active?.performObservedScroll(true, expectedId, expectedClassName, expectedBounds, expectedPackage) == true
        fun scrollBackward(
            expectedId: String? = null,
            expectedClassName: String? = null,
            expectedBounds: Rect? = null,
            expectedPackage: String? = null
        ): Boolean = active?.performObservedScroll(false, expectedId, expectedClassName, expectedBounds, expectedPackage) == true
        fun goBack(): Boolean = active?.performGlobalAction(GLOBAL_ACTION_BACK) == true
    }
}
