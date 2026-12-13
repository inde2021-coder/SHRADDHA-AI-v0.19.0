package com.Lia.assistant.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy
import kotlin.coroutines.resume
import java.util.LinkedList
import java.util.Locale

class NovaAccessibilityService : AccessibilityService() {

    companion object {
        private const val MAX_ACCESSIBILITY_NODES = 1_000
        @Volatile
        var instance: NovaAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expectedService = android.content.ComponentName(context, NovaAccessibilityService::class.java)
            // Settings stores a colon-separated list of flattened component names.
            // Substring/simple-name matching can report an unrelated service as enabled.
            return enabledServices.split(':').any { flattened ->
                android.content.ComponentName.unflattenFromString(flattened) == expectedService
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Active event stream
    }

    override fun onInterrupt() {
        // Interrupted
    }

    override fun onDestroy() {
        if (instance == this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun safeAccessibilityLabel(value: String, maxLength: Int): String =
        value.filterNot { character ->
            val type = Character.getType(character.code)
            type == Character.CONTROL.toInt() ||
                (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
        }.take(maxLength).trim()

    private fun sensitiveContext(node: AccessibilityNodeInfo): String {
        val labels = mutableListOf<String>()
        var current: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
        var depth = 0
        try {
            while (current != null && depth++ < 10) {
                val candidate = current
                candidate.hintText?.toString()?.let { labels += it }
                candidate.contentDescription?.toString()?.let { labels += it }
                candidate.viewIdResourceName?.let { labels += it }
                val parent = candidate.parent
                @Suppress("DEPRECATION")
                candidate.recycle()
                current = parent
            }
        } finally {
            current?.let {
                @Suppress("DEPRECATION")
                it.recycle()
            }
        }
        return labels.joinToString(" ")
    }

    fun readScreen(maxElements: Int = 40, maxLabelLength: Int = 40): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val outputLimit = maxElements.coerceIn(1, 100)
        val labelLimit = maxLabelLength.coerceIn(1, 160)
        val elements = mutableListOf<String>()
        val queue = LinkedList<AccessibilityNodeInfo>()
        val seen = mutableSetOf<String>()
        var visited = 0
        try {
            queue.add(AccessibilityNodeInfo.obtain(root))
            while (queue.isNotEmpty() && elements.size < outputLimit && visited < MAX_ACCESSIBILITY_NODES) {
                visited++
                val node = queue.poll() ?: continue
                try {
                    if (!node.isVisibleToUser) continue
                    // Never expose an editable field's current value to the agent.
                    val rawText = when {
                        node.isPassword -> ""
                        node.isEditable -> node.hintText?.toString().orEmpty()
                        else -> node.text?.toString() ?: node.contentDescription?.toString().orEmpty()
                    }
                    val text = safeAccessibilityLabel(rawText, labelLimit)
                    val risk = if (text.isBlank()) OperatorSafetyPolicy.Risk.LOW
                        else OperatorSafetyPolicy.assess("read_screen", target = text).risk
                    if (text.isNotEmpty() && text.length <= labelLimit && risk == OperatorSafetyPolicy.Risk.LOW) {
                        val type = when {
                            node.isEditable -> "[input]"
                            node.isClickable -> "[button]"
                            node.isCheckable -> "[checkbox]"
                            else -> "[text]"
                        }
                        val line = "$type $text"
                        if (seen.add(line)) elements.add(line)
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
            while (queue.isNotEmpty()) {
                @Suppress("DEPRECATION")
                queue.removeFirst().recycle()
            }
        }
        return elements
    }

    suspend fun tapText(targetText: String, expectedPackageName: String? = null): String {
        val root = rootInActiveWindow ?: return "element_not_found"
        try {
            // Bind a delayed agent action to the app observed during capture. If the user
            // switches apps before the click executes, never replay the same label elsewhere.
            if (!expectedPackageName.isNullOrBlank() &&
                root.packageName?.toString() != expectedPackageName) return "stale_window"
            val safeTarget = safeAccessibilityLabel(targetText, 100)
            val query = safeTarget.lowercase(Locale.ROOT)
            if (query.isBlank()) return "invalid_target"
            val clickRisk = OperatorSafetyPolicy.assess("click_text", target = query)
            if (clickRisk.risk != OperatorSafetyPolicy.Risk.LOW) return "manual_confirmation_required"
            val node = findNodeMatchingText(root, query) ?: return "element_not_found"
            try {
                if (!node.isEnabled || !node.isVisibleToUser) return "target_not_actionable"
                var current: AccessibilityNodeInfo? = node
                var currentOwned = false
                var parentDepth = 0
                try {
                    while (current != null && parentDepth++ < 12) {
                        val candidate = current
                        if (candidate.isClickable && candidate.isEnabled &&
                            candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "tapped"
                        val next = candidate.parent
                        if (currentOwned) {
                            @Suppress("DEPRECATION")
                            candidate.recycle()
                        }
                        current = next
                        currentOwned = true
                    }
                } finally {
                    if (currentOwned) {
                        @Suppress("DEPRECATION")
                        current?.recycle()
                    }
                }
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                if (bounds.isEmpty) return "target_not_actionable"
                val x = bounds.centerX().toFloat()
                val y = bounds.centerY().toFloat()
                return if (gestureTapAwait(x, y)) "tapped" else "failed"
            } finally {
                @Suppress("DEPRECATION")
                node.recycle()
            }
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    /** Sets text only on the editable node whose current screen bounds match the observed target. */
    fun typeTextAtBounds(targetBounds: Rect, text: String): String {
        if (text.length > 4_000 || targetBounds.isEmpty) return "invalid_text_or_bounds"
        if (text.any { Character.getType(it.code) == Character.CONTROL.toInt() ||
                Character.getType(it.code) == Character.FORMAT.toInt() && it.code !in setOf(0x200C, 0x200D) }) {
            return "invalid_text_or_hidden_controls"
        }
        val root = rootInActiveWindow ?: return "no_active_window"
        var target: AccessibilityNodeInfo? = null
        val queue = LinkedList<AccessibilityNodeInfo>()
        queue.add(AccessibilityNodeInfo.obtain(root))
        val nodeBounds = Rect()
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited++ < MAX_ACCESSIBILITY_NODES) {
                val node = queue.removeFirst()
                try {
                    if (node.isVisibleToUser) {
                        node.getBoundsInScreen(nodeBounds)
                        if (node.isEditable && !node.isPassword && node.isEnabled && nodeBounds == targetBounds) {
                            target = AccessibilityNodeInfo.obtain(node)
                            break
                        }
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
            while (queue.isNotEmpty()) {
                @Suppress("DEPRECATION")
                queue.removeFirst().recycle()
            }
        }
        val editable = target ?: return "target_field_not_found"
        return try {
            val decision = OperatorSafetyPolicy.assess(
                action = "type_text",
                target = sensitiveContext(editable),
                value = text
            )
            if (decision.risk != OperatorSafetyPolicy.Risk.LOW) return "sensitive_field_requires_manual_entry"
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "typed" else "failed"
        } finally {
            @Suppress("DEPRECATION")
            editable.recycle()
        }
    }

        /** Never guesses an input: text is entered only into the actual focused editable node. */
    fun typeText(text: String): String {
        if (text.length > 4_000) return "text_too_long"
        if (text.any { Character.getType(it.code) == Character.CONTROL.toInt() ||
                Character.getType(it.code) == Character.FORMAT.toInt() && it.code !in setOf(0x200C, 0x200D) }) {
            return "invalid_text_or_hidden_controls"
        }
        val root = rootInActiveWindow ?: return "no_focused_field"
        try {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: return "no_focused_field"
            try {
                if (!focused.isEditable || focused.isPassword || !focused.isEnabled || !focused.isVisibleToUser) {
                    return "no_focused_field"
                }
                val decision = OperatorSafetyPolicy.assess(
                    action = "type_text",
                    target = sensitiveContext(focused),
                    value = text
                )
                if (decision.risk != OperatorSafetyPolicy.Risk.LOW) return "sensitive_field_requires_manual_entry"
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                return if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "typed" else "failed"
            } finally {
                @Suppress("DEPRECATION")
                focused.recycle()
            }
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    fun scroll(direction: String): String {
        val normalized = direction.trim().lowercase(Locale.ROOT)
        val action = when (normalized) {
            "backward", "up" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            "forward", "down" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else -> return "invalid_direction"
        }
        val root = rootInActiveWindow ?: return "nothing_scrollable"
        val scrollableNode = try { findFirstScrollable(root) } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        } ?: return "nothing_scrollable"
        return try {
            if (scrollableNode.performAction(action)) "scrolled" else "failed"
        } finally {
            @Suppress("DEPRECATION")
            scrollableNode.recycle()
        }
    }

    fun performBack(): String =
        if (performGlobalAction(GLOBAL_ACTION_BACK)) "done" else "failed"

    fun performHome(): String =
        if (performGlobalAction(GLOBAL_ACTION_HOME)) "done" else "failed"

    /** Waits for Android's gesture callback; dispatch acceptance alone is not action success. */
    suspend fun gestureTapAwait(x: Float, y: Float): Boolean = withContext(Dispatchers.Main.immediate) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return@withContext false
        val metrics = resources.displayMetrics
        if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f ||
            x >= metrics.widthPixels.toFloat() || y >= metrics.heightPixels.toFloat()) return@withContext false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .build()
        suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (continuation.isActive) continuation.resume(true)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (continuation.isActive) continuation.resume(false)
                }
            }, null)
            if (!accepted && continuation.isActive) continuation.resume(false)
        }
    }

    /** Legacy non-suspending dispatch; callers must not treat acceptance as completed execution. */
    fun gestureTap(x: Float, y: Float): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return false
        val metrics = resources.displayMetrics
        if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f ||
            x >= metrics.widthPixels.toFloat() || y >= metrics.heightPixels.toFloat()) return false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .build()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = Unit
            override fun onCancelled(gestureDescription: GestureDescription?) = Unit
        }, null)
    }

    /**
     * Sends only when WhatsApp is foregrounded, the exact phone number is visible,
     * the optional contact name also matches, and the exact dictated text is in an
     * editable field. A generic/ambiguous Send control is never activated.
     */
    suspend fun sendWhatsAppMessage(lookupName: String, expectedNumber: String, message: String): String {
        val digits = expectedNumber.filter { it.isDigit() }
        val expectedName = lookupName.trim().lowercase(Locale.ROOT)
        if (digits.length !in 10..15 || expectedName.length > 100 || message.isBlank() || message.length > 4_096) {
            return "invalid_recipient_or_message"
        }
        for (attempt in 0 until 15) {
            delay(400)
            val root = rootInActiveWindow ?: continue
            try {
                val packageName = root.packageName?.toString().orEmpty()
                if (packageName != "com.whatsapp" && packageName != "com.whatsapp.w4b") continue
                val headerLabels = collectHeaderText(root)
                val headerText = headerLabels.joinToString(" ").lowercase(Locale.ROOT)
                val numberMatches = headerLabels.any { label ->
                    val visibleDigits = label.filter { it.isDigit() }
                    visibleDigits == digits ||
                        (digits.length == 10 && visibleDigits.length in 11..13 && visibleDigits.endsWith(digits))
                }
                val nameMatches = expectedName.isBlank() || headerText.contains(expectedName)
                if (!numberMatches || !nameMatches) continue
                if (!findExactEditableText(root, message)) continue
                val previousVisibleCopies = countExactVisibleMessageNodes(root, message)
                val sendNode = findExactSendNode(root) ?: continue
                val clicked = try {
                    if (!sendNode.isEnabled || !sendNode.isVisibleToUser) {
                        false
                    } else {
                        var current: AccessibilityNodeInfo? = sendNode
                        var currentOwned = false
                        var didClick = false
                        var parentDepth = 0
                        try {
                            while (current != null && parentDepth++ < 12) {
                                val candidate = current
                                if (candidate.isClickable && candidate.isEnabled &&
                                    candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                    didClick = true
                                    break
                                }
                                val next = candidate.parent
                                if (currentOwned) {
                                    @Suppress("DEPRECATION")
                                    candidate.recycle()
                                }
                                current = next
                                currentOwned = true
                            }
                        } finally {
                            if (currentOwned) {
                                @Suppress("DEPRECATION")
                                current?.recycle()
                            }
                        }
                        didClick
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    sendNode.recycle()
                }
                if (clicked) {
                    repeat(15) {
                        delay(400)
                        val afterRoot = rootInActiveWindow ?: return@repeat
                        try {
                            val afterPackage = afterRoot.packageName?.toString().orEmpty()
                            if (afterPackage != "com.whatsapp" && afterPackage != "com.whatsapp.w4b") {
                                return "whatsapp_send_unconfirmed"
                            }
                            val afterHeaders = collectHeaderText(afterRoot)
                            val afterHeaderText = afterHeaders.joinToString(" ").lowercase(Locale.ROOT)
                            val afterNumberMatches = afterHeaders.any { label ->
                                val visibleDigits = label.filter { it.isDigit() }
                                visibleDigits == digits ||
                                    (digits.length == 10 && visibleDigits.length in 11..13 && visibleDigits.endsWith(digits))
                            }
                            if (!afterNumberMatches ||
                                (expectedName.isNotBlank() && !afterHeaderText.contains(expectedName))) {
                                return "whatsapp_recipient_changed"
                            }
                            val composerStillContainsMessage = findExactEditableText(afterRoot, message)
                            val visibleCopies = countExactVisibleMessageNodes(afterRoot, message)
                            if (!composerStillContainsMessage && visibleCopies > previousVisibleCopies) {
                                return "whatsapp_sent"
                            }
                        } finally {
                            @Suppress("DEPRECATION")
                            afterRoot.recycle()
                        }
                    }
                    return "whatsapp_send_unconfirmed"
                }
            } finally {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        }
        return "whatsapp_recipient_not_verified"
    }

    private fun collectHeaderText(root: AccessibilityNodeInfo): List<String> {
        val result = mutableListOf<String>()
        val queue = LinkedList<AccessibilityNodeInfo>()
        val bounds = Rect()
        val headerLimit = (resources.displayMetrics.heightPixels * 0.25f).toInt()
        queue.add(AccessibilityNodeInfo.obtain(root))
        var visited = 0
        try {
            while (queue.isNotEmpty() && result.size < 30 && visited++ < MAX_ACCESSIBILITY_NODES) {
                val node = queue.removeFirst()
                try {
                    if (node.isVisibleToUser) {
                        node.getBoundsInScreen(bounds)
                        if (!bounds.isEmpty && bounds.top in 0..headerLimit) {
                            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it.take(160)) }
                            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it.take(160)) }
                        }
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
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
        return result
    }

        private fun countExactVisibleMessageNodes(root: AccessibilityNodeInfo, expected: String): Int {
        val queue = LinkedList<AccessibilityNodeInfo>()
        val bounds = Rect()
        val seen = mutableSetOf<String>()
        queue.add(AccessibilityNodeInfo.obtain(root))
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited++ < MAX_ACCESSIBILITY_NODES) {
                val node = queue.removeFirst()
                try {
                    if (node.isVisibleToUser && !node.isEditable &&
                        node.text?.toString()?.trim() == expected.trim()) {
                        node.getBoundsInScreen(bounds)
                        if (!bounds.isEmpty) seen.add("${bounds.left}:${bounds.top}:${bounds.right}:${bounds.bottom}")
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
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
        return seen.size
    }

        private fun findExactEditableText(root: AccessibilityNodeInfo, expected: String): Boolean {
        val queue = LinkedList<AccessibilityNodeInfo>()
        queue.add(AccessibilityNodeInfo.obtain(root))
        var matches = 0
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited++ < MAX_ACCESSIBILITY_NODES) {
                val node = queue.removeFirst()
                try {
                    if (node.isVisibleToUser && node.isEnabled && node.isEditable && !node.isPassword &&
                        node.text?.toString()?.trim() == expected.trim()) matches++
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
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
        return matches == 1
    }

        private fun findExactSendNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val allowedLabels = setOf("send", "send message", "भेजें", "भेजो", "सेंड")
        val queue = LinkedList<AccessibilityNodeInfo>()
        val matches = mutableListOf<AccessibilityNodeInfo>()
        queue.add(AccessibilityNodeInfo.obtain(root))
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited++ < MAX_ACCESSIBILITY_NODES) {
                val node = queue.removeFirst()
                try {
                    if (node.isVisibleToUser && node.isEnabled) {
                        val labels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                            .map { it.trim().lowercase(Locale.ROOT) }
                        if (labels.any { it in allowedLabels }) matches.add(AccessibilityNodeInfo.obtain(node))
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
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
        return matches.singleOrNull()?.also { selected ->
            matches.filterNot { it === selected }.forEach {
                @Suppress("DEPRECATION")
                it.recycle()
            }
        } ?: run {
            matches.forEach {
                @Suppress("DEPRECATION")
                it.recycle()
            }
            null
        }
    }

        private fun findNodeMatchingText(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val queue = LinkedList<AccessibilityNodeInfo>()
        val exact = mutableListOf<AccessibilityNodeInfo>()
        val partial = mutableListOf<AccessibilityNodeInfo>()
        queue.add(AccessibilityNodeInfo.obtain(root))
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited++ < MAX_ACCESSIBILITY_NODES) {
                val node = queue.removeFirst()
                try {
                    val text = if (node.isPassword) "" else
                        (node.text?.toString() ?: node.contentDescription?.toString() ?: "")
                            .trim().lowercase(Locale.ROOT)
                    if (node.isVisibleToUser && text.isNotBlank()) {
                        if (text == query) exact.add(AccessibilityNodeInfo.obtain(node))
                        else if (text.contains(query)) partial.add(AccessibilityNodeInfo.obtain(node))
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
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
        val candidates = if (exact.isNotEmpty()) exact else partial
        val selected = candidates.singleOrNull()
        (exact + partial).filterNot { it === selected }.forEach {
            @Suppress("DEPRECATION")
            it.recycle()
        }
        return selected
    }

    private fun findFirstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = LinkedList<AccessibilityNodeInfo>()
        queue.add(AccessibilityNodeInfo.obtain(root))
        var selected: AccessibilityNodeInfo? = null
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited++ < MAX_ACCESSIBILITY_NODES) {
                val node = queue.removeFirst()
                try {
                    if (node.isVisibleToUser && node.isScrollable && node.isEnabled) {
                        selected = AccessibilityNodeInfo.obtain(node)
                        break
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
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
        return selected
    }
}
