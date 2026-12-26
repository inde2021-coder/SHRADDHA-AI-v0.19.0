package `in`.shraddha.ai.operator

import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/** A single action proposed from the current UI; future targets are re-resolved at dispatch time. */
data class UniversalVisibleStep(
    val action: OperatorActionType,
    val target: String = "",
    val value: String = "",
    val expectedVisibleText: String = "",
    val explicitlyAuthorizedByUser: Boolean = false,
    val requiresRuntimeTargetResolution: Boolean = false,
    val requiredContextText: String = "",
    val preferredPlatform: UniversalCommandPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
)

/** Validates model output against observed UI evidence and the literal user command. */
object UniversalVisibleTaskPlanner {
    data class Result(val steps: List<UniversalVisibleStep> = emptyList(), val error: String? = null)

    fun parseAndValidate(raw: String, userCommand: String, snapshot: ScreenSnapshot): Result {
        if (raw.length !in 1..20_000) return Result(error = "AI plan size invalid है।")
        if (userCommand.isBlank() || userCommand.length > 3000) return Result(error = "User command invalid है।")
        val tokener = JSONTokener(raw)
        val root = runCatching { tokener.nextValue() as? JSONObject }.getOrNull()
            ?: return Result(error = "AI ने valid JSON plan नहीं दिया।")
        if (runCatching { tokener.nextClean() != '\u0000' }.getOrDefault(true)) {
            return Result(error = "AI plan में JSON के बाद अतिरिक्त सामग्री मिली।")
        }
        val array = root.optJSONArray("steps") ?: return Result(error = "Plan में steps नहीं मिले।")
        if (array.length() !in 1..32) return Result(error = "एक plan में 1 से 32 steps ही स्वीकार हैं।")

        val plannedAppLaunches = (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.takeIf { it.optString("action") == "OPEN_APP" }
                ?.optString("target")?.trim()
        }
        if (plannedAppLaunches.size > 3) {
            return Result(error = "एक workflow में अधिकतम तीन app transitions स्वीकार हैं।")
        }
        if (plannedAppLaunches.distinctBy { it.lowercase(Locale.ROOT) }.size != plannedAppLaunches.size) {
            return Result(error = "एक ही app को बार-बार खोलने वाला multi-app plan रोका गया।")
        }
        if (plannedAppLaunches.size > 1) {
            val command = userCommand.lowercase(Locale.ROOT)
            val explicitTransition = listOf(
                "then open", "then switch", "switch to", "open next", "after that open",
                "फिर खोल", "इसके बाद खोल", "बदलकर खोल", "दूसरे ऐप में"
            ).any(command::contains)
            if (!explicitTransition || plannedAppLaunches.any { app ->
                    app.isBlank() || !containsMention(userCommand, app)
                }) {
                return Result(error = "हर अतिरिक्त app के लिए उसका नाम और स्पष्ट transition command आवश्यक है।")
            }
        }

        val preferredPlatform = preferredPlatformForCommand(userCommand)

        val serviceRequirement = if (preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION) {
            null
        } else explicitServiceRequirement(userCommand)
        if (serviceRequirement != null) {
            val plannedAppLaunches = (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.takeIf { it.optString("action") == "OPEN_APP" }
                    ?.optString("target")?.trim()
            }
            val policyError = ExplicitServiceWorkflowPolicy.validate(
                foregroundPackage = snapshot.packageName,
                allowedPackages = serviceRequirement.packages,
                requiredAppName = serviceRequirement.appName,
                firstAction = array.optJSONObject(0)?.optString("action").orEmpty(),
                firstTarget = array.optJSONObject(0)?.optString("target").orEmpty(),
                plannedAppLaunches = plannedAppLaunches,
                userCommand = userCommand
            )
            if (policyError != null) return Result(error = policyError)
        }

        val requestedLikeCount = requestedLikeCount(userCommand)
        val steps = mutableListOf<UniversalVisibleStep>()
        var screenMayHaveChanged = false
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: return Result(error = "Step $index का format गलत है।")
            val action = runCatching { OperatorActionType.valueOf(item.optString("action").uppercase(Locale.ROOT)) }.getOrNull()
                ?: return Result(error = "Step $index में unsupported action है।")
            val target = item.optString("target").trim()
            val value = item.optString("value")
            val expected = item.optString("expectedVisibleText").trim()
            val requestedContext = item.optString("requiredContextText").trim()
            val normalizedTarget = target.lowercase(Locale.ROOT).trim()
            val isCommentPostControl = normalizedTarget in setOf("post", "post button", "पोस्ट", "पोस्ट बटन")
            val typedCommentBeforeAction = steps.lastOrNull {
                it.action == OperatorActionType.TYPE_TEXT
            }?.value.orEmpty()
            val explicitCommentFlow = isCommentPostControl && typedCommentBeforeAction.isNotBlank() &&
                userCommand.contains(typedCommentBeforeAction, ignoreCase = true) &&
                listOf("comment", "कमेंट", "टिप्पणी").any { userCommand.contains(it, ignoreCase = true) }
            if (target.length > 120 || value.length > 1000 || expected.length > 120 || requestedContext.length > 160) {
                return Result(error = "Step $index की सीमा पार हुई।")
            }
            if (preferredPlatform != UniversalCommandPlatform.WINDOWS_COMPANION &&
                !screenMayHaveChanged && expected.isNotBlank() && snapshot.elements.any { element ->
                    element.text.contains(expected, true) || element.description.contains(expected, true) ||
                        element.hintText.contains(expected, true)
                }) return Result(error = "Step $index का expected result पहले से स्क्रीन पर है; verification अनुमानित नहीं होगा।")

            if (preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION &&
                action !in setOf(
                    OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT,
                    OperatorActionType.TYPE_TEXT, OperatorActionType.BACK, OperatorActionType.HOME,
                    OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD
                )) {
                return Result(error = "Windows PC पर इस action के लिए अभी independently verified adapter उपलब्ध नहीं है; इसे Android या supported browser route पर चलाएँ।")
            }
            if (preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION &&
                action == OperatorActionType.TYPE_TEXT && value.length > 500) {
                return Result(error = "Windows PC पर text entry की सीमा 500 characters है।")
            }
            if (preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION &&
                action == OperatorActionType.TYPE_TEXT &&
                target.lowercase(Locale.ROOT) in setOf("terminal", "powershell", "command prompt", "command line", "cmd", "open", "run")) {
                return Result(error = "Windows PC पर Terminal/PowerShell में command typing अभी supported नहीं है।")
            }
            var explicitlyAuthorized = false
            // Windows navigation must resolve against a fresh PC UIA snapshot,
            // never against the unrelated Android phone snapshot.
            var deferredTarget = preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION &&
                action in setOf(
                    OperatorActionType.BACK, OperatorActionType.HOME,
                    OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD
                )
            var requiredContext = ""
            when (action) {
                OperatorActionType.OPEN_APP -> {
                    if (target.isBlank() || !containsMention(userCommand, target)) {
                        return Result(error = "ऐप का नाम user command में स्पष्ट नहीं है।")
                    }
                    if (!UniversalOpenAppIntentPolicy.isExplicitlyRequested(userCommand) &&
                        serviceRequirement?.appName?.equals(target, ignoreCase = true) != true) {
                        return Result(error = "ऐप का नाम आया है, लेकिन उसे खोलने का स्पष्ट आदेश नहीं है। OPEN_APP step रोका गया।")
                    }
                    if (hasNegatedIntent(userCommand, listOf("open", "launch", "start", "खोल", "चालू करो", "शुरू करो"))) {
                        return Result(error = "User command में app खोलने का निषेध है; OPEN_APP step रोका गया।")
                    }
                    if (value.isNotEmpty()) return Result(error = "OPEN_APP step में अतिरिक्त value स्वीकार नहीं है।")
                }
                OperatorActionType.CLICK_TEXT -> {
                    if (preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION && isLikeTarget(target)) {
                        return Result(error = "Windows PC पर Like के लिए exact post-context verifier उपलब्ध नहीं है; यह action अभी Android Instagram route पर ही चलाएँ।")
                    }
                    val matches = snapshot.elements.filter { e ->
                        e.clickable && !e.password && listOf(e.text, e.description)
                            .any { it.isNotBlank() && it.trim().equals(target, true) }
                    }
                    if (target.isBlank()) return Result(error = "Step $index का clickable target खाली है।")
                    if (expected.isBlank()) {
                        return Result(error = "Step $index के click के लिए स्पष्ट postcondition text आवश्यक है।")
                    }
                    // Generated plans may add only controls named by the user, plus a
                    // small set of neutral navigation controls needed to reach that target.
                    val explicitlyActionTarget = isHighImpactTarget(target) || isLikeTarget(target)
                    if (!containsMention(userCommand, target) &&
                        !isSafeNavigationTarget(target) && !explicitlyActionTarget) {
                        return Result(error = "Step $index का target user command के scope में नहीं है; अतिरिक्त कार्रवाई रोकी गई।")
                    }
                    if (preferredPlatform != UniversalCommandPlatform.WINDOWS_COMPANION &&
                        matches.size != 1 && !screenMayHaveChanged) {
                        return Result(error = "Step $index का clickable target स्क्रीन पर exact और unique नहीं है।")
                    }
                    // Windows targets are resolved again by the companion's live UIA tree;
                    // the phone has no authority to supply or guess desktop coordinates.
                    deferredTarget = preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION ||
                        screenMayHaveChanged || matches.size != 1
                    if (value.isNotEmpty()) return Result(error = "Click step में अतिरिक्त value स्वीकार नहीं है।")
                    if (isLikeTarget(target)) {
                        val explicitLike = listOf("like", "लाइक", "पसंद").any {
                            userCommand.contains(it, ignoreCase = true)
                        } && !hasNegatedIntent(userCommand, listOf("like", "लाइक", "पसंद"))
                        val verifiedLikedState = listOf("unlike", "liked", " unlike", "अनलाइक", "पसंद किया")
                            .any { expected.contains(it, ignoreCase = true) }
                        if (!explicitLike || !verifiedLikedState) {
                            return Result(error = "Like action के लिए explicit user intent और Unlike/Liked postcondition आवश्यक है।")
                        }
                        requiredContext = requestedContext
                        if (requiredContext.isBlank()) {
                            return Result(error = "Like के लिए उसी Reel/Post का exact visible context देना आवश्यक है; बिना target पहचान के Like नहीं होगा।")
                        }
                        if (!screenMayHaveChanged &&
                            !OperatorPostconditionPolicy.hasUniqueVisibleContext(snapshot, requiredContext)) {
                            return Result(error = "Like target का post context स्क्रीन पर exact और unique नहीं है।")
                        }
                        explicitlyAuthorized = true
                    }
                    // Like has its own explicit-intent, unique-post-context and Unlike-state verifier above.
                    // Do not route it through the generic destructive-action branch a second time.
                    if (isHighImpactTarget(target) && !isLikeTarget(target)) {
                        val isSendButton = isSendTarget(target)
                        if (isSendButton) {
                            requiredContext = explicitSendRecipient(userCommand, steps, expected).orEmpty()
                            explicitlyAuthorized = requiredContext.isNotBlank() &&
                                isExplicitSendSequence(userCommand, target, expected, steps)
                            if (!explicitlyAuthorized) {
                                return Result(error = "Send के लिए exact recipient, typed message और explicit send command आवश्यक है।")
                            }
                        } else if (!isExplicitHighImpactIntent(userCommand, target, expected, steps)) {
                            return Result(error = "इस public/destructive action के लिए command में exact intent और visible postcondition आवश्यक है।")
                        }
                        if (explicitCommentFlow) {
                            requiredContext = requestedContext
                            if (requiredContext.isBlank()) {
                                return Result(error = "Comment पोस्ट करने से पहले उसी post का exact visible context देना आवश्यक है।")
                            }
                            if (!screenMayHaveChanged &&
                                !OperatorPostconditionPolicy.hasUniqueVisibleContext(snapshot, requiredContext)) {
                                return Result(error = "Comment target का post context स्क्रीन पर exact और unique नहीं है।")
                            }
                            explicitlyAuthorized = true
                        }
                    }
                }
                OperatorActionType.LONG_CLICK -> {
                    val matches = snapshot.elements.filter { e ->
                        e.longClickable && !e.password && listOf(e.text, e.description)
                            .any { it.isNotBlank() && it.trim().equals(target, true) }
                    }
                    if (target.isBlank() || !containsMention(userCommand, target)) {
                        return Result(error = "Long-press target user command में स्पष्ट होना चाहिए।")
                    }
                    if (expected.isBlank()) {
                        return Result(error = "Long-press के बाद दिखने वाला postcondition text आवश्यक है।")
                    }
                    if (matches.size != 1 && !screenMayHaveChanged) {
                        return Result(error = "Long-press target exact और unique नहीं है।")
                    }
                    if (value.isNotBlank()) return Result(error = "Long-click step में अतिरिक्त value स्वीकार नहीं है।")
                    deferredTarget = screenMayHaveChanged || matches.size != 1
                }
                OperatorActionType.SELECT_FILE -> {
                    if (target.isBlank() || !containsMention(userCommand, target)) {
                        return Result(error = "चुनी जाने वाली file का exact नाम user command में स्पष्ट नहीं है।")
                    }
                    if (value.isNotBlank()) return Result(error = "SELECT_FILE step में अतिरिक्त value स्वीकार नहीं है।")
                    if (expected.isBlank() || !expected.equals(target, true)) {
                        return Result(error = "चुनी गई file का exact नाम post-selection verification में देना आवश्यक है।")
                    }
                    deferredTarget = screenMayHaveChanged
                }
                OperatorActionType.TYPE_TEXT -> {
                    val matches = snapshot.elements.filter { e ->
                        e.editable && !e.password && listOf(e.id, e.text, e.description, e.hintText)
                            .any { it.isNotBlank() && it.trim().equals(target, true) }
                    }
                    if (target.isBlank()) return Result(error = "Step $index का editable field target खाली है।")
                    if (preferredPlatform != UniversalCommandPlatform.WINDOWS_COMPANION &&
                        matches.size != 1 && !screenMayHaveChanged) {
                        return Result(error = "Step $index का editable field exact और unique नहीं है।")
                    }
                    // Windows resolves the exact focused Edit control on the PC itself.
                    deferredTarget = preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION ||
                        screenMayHaveChanged || matches.size != 1
                    if (value.isBlank() || !userCommand.contains(value, ignoreCase = true)) {
                        return Result(error = "Step $index का typed value user command में नहीं मिला; अनुमानित data रोका गया।")
                    }
                }
                OperatorActionType.BACK, OperatorActionType.HOME,
                OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD,
                OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
                OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT -> {
                    if (target.isNotBlank() || value.isNotBlank()) {
                        return Result(error = "Navigation step में target/value नहीं होना चाहिए।")
                    }
                    val navigationVerbs = when (action) {
                        OperatorActionType.BACK -> listOf("back", "go back", "वापस", "पीछे जाए")
                        OperatorActionType.HOME -> listOf("home", "show desktop", "desktop दिखाओ", "डेस्कटॉप दिखाओ", "डेस्कटॉप पर जाओ", "होम", "मुख्य स्क्रीन", "होम स्क्रीन")
                        OperatorActionType.SCROLL_FORWARD -> listOf("scroll down", "scroll forward", "नीचे स्क्रॉल", "आगे स्क्रॉल")
                        OperatorActionType.SCROLL_BACKWARD -> listOf("scroll up", "scroll back", "ऊपर स्क्रॉल", "पीछे स्क्रॉल")
                        OperatorActionType.SWIPE_UP -> listOf("swipe up", "ऊपर स्वाइप", "स्वाइप ऊपर")
                        OperatorActionType.SWIPE_DOWN -> listOf("swipe down", "नीचे स्वाइप", "स्वाइप नीचे")
                        OperatorActionType.SWIPE_LEFT -> listOf("swipe left", "बाएँ स्वाइप", "बाएं स्वाइप")
                        OperatorActionType.SWIPE_RIGHT -> listOf("swipe right", "दाएँ स्वाइप", "दाएं स्वाइप")
                        else -> emptyList()
                    }
                    val explicitlyRequestedNavigation = navigationVerbs.any {
                        userCommand.contains(it, ignoreCase = true)
                    } && !hasNegatedIntent(userCommand, navigationVerbs)
                    val feedAdvancement = action == OperatorActionType.SCROLL_FORWARD &&
                        requestedLikeCount != null &&
                        steps.any { it.action == OperatorActionType.CLICK_TEXT && isLikeTarget(it.target) } &&
                        steps.count { it.action == OperatorActionType.CLICK_TEXT && isLikeTarget(it.target) } < requestedLikeCount
                    val navigationIntent = explicitlyRequestedNavigation || feedAdvancement
                    if (!navigationIntent) {
                        return Result(error = "यह navigation action user command में स्पष्ट नहीं है; अतिरिक्त navigation रोकी गई।")
                    }
                    if (expected.isBlank()) {
                        return Result(error = "हर navigation step के लिए नई स्क्रीन पर दिखने वाला exact postcondition text आवश्यक है।")
                    }
                    if (action in setOf(OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD)) {
                        deferredTarget = preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION ||
                            screenMayHaveChanged
                        if (preferredPlatform != UniversalCommandPlatform.WINDOWS_COMPANION &&
                            !screenMayHaveChanged && snapshot.elements.count { it.scrollable } != 1) {
                            return Result(error = "वर्तमान स्क्रीन पर एक unique scrollable area नहीं मिला; scroll अनुमान से नहीं किया जाएगा।")
                        }
                    } else if (preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION) {
                        // Navigation is resolved and verified against the paired PC's own UIA tree,
                        // never against the unrelated Android phone snapshot.
                        deferredTarget = true
                    } else if (action in setOf(
                            OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
                            OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT
                        )) {
                        deferredTarget = screenMayHaveChanged
                    }
                }
            }
            steps += UniversalVisibleStep(
                action = action,
                target = target,
                value = value,
                expectedVisibleText = expected,
                explicitlyAuthorizedByUser = explicitlyAuthorized,
                requiresRuntimeTargetResolution = deferredTarget,
                requiredContextText = requiredContext,
                preferredPlatform = preferredPlatform
            )
            if (action in setOf(
                    OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT,
                    OperatorActionType.BACK, OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD,
                    OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
                    OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT,
                    OperatorActionType.LONG_CLICK, OperatorActionType.SELECT_FILE, OperatorActionType.TYPE_TEXT
                )) screenMayHaveChanged = true
        }
        if (requestedLikeCount != null) {
            if (requestedLikeCount !in 1..8) return Result(error = "एक command में 1 से 8 तक Like actions ही plan किए जा सकते हैं।")
            val likeIndices = steps.indices.filter { index ->
                steps[index].action == OperatorActionType.CLICK_TEXT && isLikeTarget(steps[index].target)
            }
            if (likeIndices.size != requestedLikeCount) {
                return Result(error = "आपने $requestedLikeCount items Like करने को कहा है, लेकिन plan में ${likeIndices.size} Like actions हैं। Exact count verify नहीं हुआ; कोई action execute नहीं किया जाएगा।")
            }
            likeIndices.zipWithNext().forEach { (previous, next) ->
                if (steps.subList(previous + 1, next).none { it.action == OperatorActionType.SCROLL_FORWARD }) {
                    return Result(error = "हर अगले Reel/Post से पहले feed को आगे बढ़ाना आवश्यक है। एक ही item पर दोबारा Like नहीं किया जाएगा।")
                }
            }
        }
        return Result(steps = steps)
    }

    /** The PC route is selected only when the user's own command names a desktop/PC target. */
    fun preferredPlatformForCommand(command: String): UniversalCommandPlatform {
        val explicitPcTarget = Regex(
            "(?iu)(?:\\b(?:windows|pc|computer|desktop|laptop)\\b|पीसी|कंप्यूटर|डेस्कटॉप|लैपटॉप)"
        ).containsMatchIn(command)
        return if (explicitPcTarget) UniversalCommandPlatform.WINDOWS_COMPANION
        else UniversalCommandPlatform.ANDROID_ACCESSIBILITY
    }

    /**
     * Creates the planner context for the requested platform. PC planning must not
     * depend on the unrelated Android foreground screen; the Windows adapter performs
     * its own fresh UIA target and postcondition checks before/after every action.
     */
    fun planningSnapshotForCommand(
        command: String,
        androidSnapshotProvider: () -> ScreenSnapshot?
    ): ScreenSnapshot? {
        return if (preferredPlatformForCommand(command) == UniversalCommandPlatform.WINDOWS_COMPANION) {
            ScreenSnapshot(
                packageName = "windows.desktop",
                activityName = "WindowsCompanion",
                capturedAt = System.currentTimeMillis(),
                elements = emptyList()
            )
        } else {
            androidSnapshotProvider()
        }
    }

    /**
     * Extract an explicit count only when the user names a like action and a feed-item noun.
     * This lets the validator reject under/over-planned batches instead of trusting model prose.
     */
    private fun requestedLikeCount(command: String): Int? {
        val likeVerbs = listOf("like", "लाइक", "पसंद")
        if (likeVerbs.none { command.contains(it, ignoreCase = true) } ||
            hasNegatedIntent(command, likeVerbs)
        ) return null
        val countMatch = Regex(
            """(?iu)(?:\b(?:first|top)\s+|(?:पहली|पहले|शुरुआती)\s*)?(\d+|one|two|three|four|five|six|seven|eight|nine|ten|एक|दो|तीन|चार|पाँच|पांच|छह|सात|आठ|नौ|दस)\s+(?:reels?|posts?|videos?|items?|रील(?:्स)?|पोस्ट|वीडियो)"""
        ).find(command) ?: return null
        val token = countMatch.groupValues[1].lowercase(Locale.ROOT)
        val words = mapOf(
            "one" to 1, "एक" to 1, "two" to 2, "दो" to 2, "three" to 3, "तीन" to 3,
            "four" to 4, "चार" to 4, "five" to 5, "पाँच" to 5, "पांच" to 5,
            "six" to 6, "छह" to 6, "seven" to 7, "सात" to 7, "eight" to 8, "आठ" to 8,
            "nine" to 9, "नौ" to 9, "ten" to 10, "दस" to 10
        )
        return token.toLongOrNull()?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
            ?: if (token.all { it.isDigit() }) Int.MAX_VALUE else words[token]
    }

    private data class ExplicitServiceRequirement(val appName: String, val packages: Set<String>)

    private fun explicitServiceRequirement(command: String): ExplicitServiceRequirement? {
        val normalized = command.lowercase(Locale.ROOT)
        return when {
            listOf("whatsapp", "व्हाट्सएप", "व्हाट्सऐप").any { normalized.contains(it) } ->
                ExplicitServiceRequirement("WhatsApp", setOf("com.whatsapp", "com.whatsapp.w4b"))
            listOf("instagram", "इंस्टाग्राम").any { normalized.contains(it) } ->
                ExplicitServiceRequirement("Instagram", setOf("com.instagram.android"))
            listOf("facebook", "फेसबुक").any { normalized.contains(it) } ->
                ExplicitServiceRequirement("Facebook", setOf("com.facebook.katana", "com.facebook.lite"))
            normalized.contains("gmail") ->
                ExplicitServiceRequirement("Gmail", setOf("com.google.android.gm"))
            normalized.contains("outlook") ->
                ExplicitServiceRequirement("Outlook", setOf("com.microsoft.office.outlook"))
            else -> null
        }
    }

    private fun isSafeNavigationTarget(value: String): Boolean =
        value.lowercase(Locale.ROOT).trim() in setOf(
            "search", "search bar", "chats", "chat", "messages", "message",
            "contacts", "खोज", "खोजें", "चैट", "संदेश", "संपर्क"
        )

    private fun isLikeTarget(value: String): Boolean =
        value.lowercase().trim() in setOf("like", "like button", "लाइक", "पसंद")

    private fun isSendTarget(value: String): Boolean {
        val normalized = value.lowercase(Locale.ROOT).trim()
        return normalized in setOf("send", "send message", "भेजें", "भेजो", "सेंड") ||
            normalized.contains("send") || normalized.contains("भेज") || normalized.contains("सेंड")
    }

    private fun isHighImpactTarget(value: String): Boolean {
        val normalized = value.lowercase().trim()
        val blocked = listOf(
            "delete", "remove", "send", "pay", "transfer", "purchase", "buy",
            "publish", "post", "submit", "confirm", "place order", "share", "forward", "follow", "unfollow", "comment",
            "हटाओ", "मिटाओ", "भुगतान", "पैसे भेज", "खरीद", "पोस्ट करो", "भेजो", "पुष्टि करो", "जमा करो", "सबमिट"
        )
        return blocked.any { normalized.contains(it) }
    }

    private fun isExplicitHighImpactIntent(
        command: String,
        target: String,
        expected: String,
        previous: List<UniversalVisibleStep>
    ): Boolean {
        if (expected.isBlank()) return false
        val normalizedTarget = target.lowercase(Locale.ROOT).trim()
        val verbs = when {
            normalizedTarget.contains("share") || normalizedTarget.contains("forward") ||
                normalizedTarget.contains("शेयर") -> listOf("share", "forward", "शेयर", "साझा")
            normalizedTarget.contains("follow") || normalizedTarget.contains("अनुसरण") ||
                normalizedTarget.contains("फॉलो") -> listOf("follow", "unfollow", "फॉलो", "अनुसरण")
            normalizedTarget.contains("comment") || normalizedTarget.contains("टिप्पणी") ||
                normalizedTarget.contains("कमेंट") -> listOf("comment", "टिप्पणी", "कमेंट")
            normalizedTarget.contains("delete") || normalizedTarget.contains("remove") ||
                normalizedTarget.contains("हट") || normalizedTarget.contains("मिट") ->
                listOf("delete", "remove", "हटाओ", "हटाएं", "मिटाओ", "मिटाएं")
            normalizedTarget.contains("pay") || normalizedTarget.contains("transfer") ||
                normalizedTarget.contains("भुगतान") -> listOf("pay", "transfer", "भुगतान", "पैसे भेज")
            normalizedTarget.contains("publish") || normalizedTarget.contains("प्रकाशित") ->
                listOf("publish", "publish now", "प्रकाशित करो", "प्रकाशित करें")
            normalizedTarget == "post" || normalizedTarget.contains("post button") ||
                normalizedTarget == "पोस्ट" || normalizedTarget.contains("पोस्ट बटन") -> {
                val typedComment = previous.lastOrNull { it.action == OperatorActionType.TYPE_TEXT }?.value.orEmpty()
                val explicitCommentFlow = typedComment.isNotBlank() &&
                    command.contains(typedComment, ignoreCase = true) &&
                    listOf("comment", "कमेंट", "टिप्पणी").any { command.contains(it, ignoreCase = true) }
                if (explicitCommentFlow) listOf("comment", "कमेंट", "टिप्पणी")
                else listOf("post this", "post it", "post a", "post the", "post now", "पोस्ट करो", "पोस्ट करें")
            }
            normalizedTarget.contains("submit") || normalizedTarget.contains("जमा") ->
                listOf("submit", "जमा करो", "जमा करें", "सबमिट")
            else -> listOf("delete", "remove", "pay", "transfer", "purchase", "buy", "publish", "submit", "confirm")
        }
        val isPostControl = normalizedTarget == "post" || normalizedTarget.contains("post button") ||
            normalizedTarget == "पोस्ट" || normalizedTarget.contains("पोस्ट बटन")
        if (isPostControl && hasNegatedIntent(command, listOf("post", "पोस्ट"))) return false
        return !hasNegatedIntent(command, verbs) && verbs.any { command.contains(it, ignoreCase = true) }
    }

    private fun explicitSendRecipient(
        command: String,
        previous: List<UniversalVisibleStep>,
        expectedMessage: String
    ): String? {
        val navigationLabels = setOf(
            "chats", "chat", "search", "messages", "message", "contacts", "contact",
            "new chat", "start chat", "compose", "inbox", "back", "close", "cancel",
            "खोज", "चैट", "संदेश", "संपर्क", "नई चैट", "नया चैट", "संदेश लिखें"
        )
        val messageIndex = previous.indexOfLast {
            it.action == OperatorActionType.TYPE_TEXT &&
                it.value == expectedMessage && expectedMessage.isNotBlank()
        }
        if (messageIndex <= 0) return null
        return previous.take(messageIndex).lastOrNull {
            it.action == OperatorActionType.CLICK_TEXT &&
                it.target.lowercase().trim() !in navigationLabels &&
                containsMention(command, it.target)
        }?.target
    }

    private fun isExplicitSendSequence(
        command: String,
        sendTarget: String,
        expected: String,
        previous: List<UniversalVisibleStep>
    ): Boolean {
        if (!isSendTarget(sendTarget)) return false
        val sendVerbs = listOf("send", "भेजो", "भेजना", "भेजें", "सेंड")
        val explicitVerb = sendVerbs.any { command.contains(it, ignoreCase = true) } &&
            !hasNegatedIntent(command, sendVerbs)
        if (!explicitVerb || expected.isBlank()) return false
        val messageWasTyped = previous.any {
            it.action == OperatorActionType.TYPE_TEXT && it.value.isNotBlank() &&
                it.value == expected && command.contains(it.value, ignoreCase = true)
        }
        val recipient = explicitSendRecipient(command, previous, expected)
        val explicitRecipientWasSelected = recipient != null &&
            isOneToOneRecipientIntent(command, recipient, expected)
        return messageWasTyped && explicitRecipientWasSelected
    }

    /** Reject recipient conjunctions/separators in the command, but ignore the dictated message body. */
    private fun isOneToOneRecipientIntent(command: String, recipient: String, expectedMessage: String): Boolean {
        if (recipient.isBlank() || expectedMessage.isBlank()) return false
        val withoutMessage = command.replace(expectedMessage, " ", ignoreCase = true)
        val index = withoutMessage.indexOf(recipient, ignoreCase = true)
        if (index < 0) return false
        val before = withoutMessage.substring(maxOf(0, index - 48), index)
        val after = withoutMessage.substring(
            index + recipient.length,
            minOf(withoutMessage.length, index + recipient.length + 48)
        )
        val connectorBefore = Regex(
            """(?iu)(?:\b(?:and|or)\b|[,/&;+]|और|आणि)\s*$"""
        ).containsMatchIn(before)
        val connectorAfter = Regex(
            """(?iu)^\s*(?:(?:and|or)\b|[,/&;+]|और|आणि)\s*[\p{L}\p{M}\p{N}]"""
        ).containsMatchIn(after)
        val groupContext = Regex(
            """(?iu)(?:\b(?:all|everyone|everybody|group|broadcast|team)\b|सर्वांना|सबको|सभी|ग्रुप|समूह)"""
        ).containsMatchIn(before.takeLast(32) + " " + after.take(32))
        return !connectorBefore && !connectorAfter && !groupContext
    }

    private fun hasNegatedIntent(command: String, verbs: List<String>): Boolean {
        val normalized = command.lowercase(Locale.ROOT)
        for (verb in verbs) {
            val needle = verb.lowercase(Locale.ROOT)
            if (needle.isBlank()) continue
            var from = 0
            while (from < normalized.length) {
                val index = normalized.indexOf(needle, from)
                if (index < 0) break
                val prefix = normalized.substring(maxOf(0, index - 48), index)
                val suffix = normalized.substring(index + needle.length, minOf(normalized.length, index + needle.length + 24))
                val negatedBefore = Regex(
                    """(?is)(?:\b(?:do\s+not|don't|dont|never|avoid|without|not)\b|मत|ना|नहीं)(?:[\s\p{Punct}]+[\p{L}\p{M}0-9]+){0,2}[\s\p{Punct}]*$"""
                ).containsMatchIn(prefix)
                val negatedAfter = Regex("""(?is)^\s*(?:not\b|never\b|मत|ना|नहीं)""")
                    .containsMatchIn(suffix)
                if (negatedBefore || negatedAfter) return true
                from = index + needle.length
            }
        }
        return false
    }

    private fun containsMention(command: String, target: String): Boolean {
        if (target.isBlank()) return false
        val exactToken = Regex(
            """(?iu)(?<![\p{L}\p{M}\p{N}_])${Regex.escape(target)}(?![\p{L}\p{M}\p{N}_])"""
        )
        return exactToken.containsMatchIn(command)
    }
}
