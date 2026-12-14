package `in`.shraddha.ai.link

import java.text.Normalizer
import java.util.Locale
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy

/**
 * Strict Android-side allowlist for actions received from a paired Windows device.
 * Keep this contract aligned with ShraddhaAccessibilityService.applyRemoteAction
 * and pc_companion.protocol._contains_secret_text.
 */
object RemoteActionRequestPolicy {
    private val allowedFields = mapOf(
        "tap" to setOf("kind", "x", "y"),
        "swipe" to setOf("kind", "x1", "y1", "x2", "y2"),
        "type" to setOf("kind", "text"),
        "click_text" to setOf("kind", "text"),
        "open_app" to setOf("kind", "appName"),
        "browser_workspace" to setOf("kind", "url"),
        "browser_read" to setOf("kind"),
        "browser_extract" to setOf("kind", "topics"),
        "browser_fill" to setOf("kind", "label", "value"),
        "workspace_list" to setOf("kind", "path"),
        "workspace_read" to setOf("kind", "path"),
        "workspace_create" to setOf("kind", "path", "content"),
        "home" to setOf("kind"),
        "back" to setOf("kind"),
        "scroll" to setOf("kind"),
    )

    private val sensitiveText = Regex(
        "(?i)(password|passcode|one[- ]time\\s*(password|code|pin)|\\botp\\b|\\bpin\\b|cvv|cvc|verification code|security code|captcha|recovery phrase|secret key|account number|bank account|payment account|card number|credit card|debit card|wallet|\\bupi\\b|\\bifsc\\b|aadhaar|\\bpan\\b|पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी|खाता संख्या|बँक|बैंक|कार्ड नंबर|वॉलेट|यूपीआई|आधार)"
    )
    private val compactSensitiveText = Regex(
        "(?i)(password|passcode|onetimepassword|onetimecode|otp|verificationcode|securitycode|secretkey|recoveryphrase|recoverycode|captcha|cvv|cvc|upipin|bankpin|accountnumber|bankaccount|paymentaccount|cardnumber|creditcard|debitcard|wallet|ifsc|aadhaar|accesstoken|refreshtoken|idtoken|apikey|clientsecret|authorization|sessionid|signature|token|secret)"
    )
    private val asciiTokens = Regex("[a-z]+|[0-9]+")

    fun isValid(action: Map<String, Any?>): Boolean {
        val kind = action["kind"] as? String ?: return false
        val fields = allowedFields[kind] ?: return false
        if (kind == "scroll") {
            if (action.keys == setOf("kind")) return true
            if (action.keys != setOf("kind", "amount")) return false
            val amount = (action["amount"] as? Number)?.toDouble() ?: return false
            return amount.isFinite() && amount in -5.0..5.0 &&
                amount != 0.0 && amount % 1.0 == 0.0
        }
        if (action.keys != fields) return false

        return when (kind) {
            "tap" -> normalized(action["x"]) && normalized(action["y"])
            "swipe" -> listOf("x1", "y1", "x2", "y2").all { normalized(action[it]) }
            "type" -> {
                val text = action["text"] as? String ?: return false
                safeText(text, 2_000, rejectSensitive = true) &&
                    OperatorSafetyPolicy.assess("type_text", value = text).risk == OperatorSafetyPolicy.Risk.LOW
            }
            "click_text" -> {
                val text = action["text"] as? String ?: return false
                safeText(text, 120, rejectSensitive = true) &&
                    OperatorSafetyPolicy.assess("click_text", target = text).risk == OperatorSafetyPolicy.Risk.LOW
            }
            "workspace_list", "workspace_read" -> {
                val path = action["path"] as? String ?: return false
                path.length <= 260 && path.matches(Regex("(?:Documents|Downloads|Desktop)(?:/[A-Za-z0-9 _.-]+)*")) &&
                    path.split("/").none { it == "." || it == ".." }
            }
            "workspace_create" -> {
                val path = action["path"] as? String ?: return false
                val content = action["content"] as? String ?: return false
                path.length <= 260 && path.matches(Regex("(?:Documents|Downloads|Desktop)/[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*")) &&
                    path.split("/").none { it == "." || it == ".." } && content.isNotBlank() &&
                    content.length <= 3_000 && content.toByteArray(Charsets.UTF_8).size <= 3_000 &&
                    content.none {
                        val type = Character.getType(it.code)
                        (type == Character.CONTROL.toInt() && it !in charArrayOf('\n', '\r', '\t')) ||
                            type == Character.FORMAT.toInt()
                    }
            }
            "browser_read" -> true
            "browser_extract" -> {
                val topics = action["topics"] as? List<*> ?: return false
                val allowed = setOf("price", "date", "contact", "links", "headings", "summary")
                topics.size in 1..5 && topics.all { it is String && it in allowed } &&
                    topics.toSet().size == topics.size
            }
            "browser_fill" -> {
                val label = action["label"] as? String ?: return false
                val value = action["value"] as? String ?: return false
                safeText(label, 100, rejectSensitive = true) &&
                    safeText(value, 2_000, rejectSensitive = true) &&
                    OperatorSafetyPolicy.assess("type_text", target = label, value = value).risk == OperatorSafetyPolicy.Risk.LOW
            }
            "browser_workspace" -> {
                val raw = action["url"] as? String ?: return false
                if (raw.length !in 1..1500 || raw.any {
                        it.isWhitespace() || Character.getType(it.code) == Character.CONTROL.toInt() ||
                            Character.getType(it.code) == Character.FORMAT.toInt()
                    }) return false
                val uri = runCatching { URI(raw) }.getOrNull() ?: return false
                val rawHost = uri.host?.lowercase(Locale.ROOT) ?: return false
                val trailingDots = rawHost.length - rawHost.trimEnd('.').length
                if (trailingDots > 1) return false
                val host = rawHost.removeSuffix(".")
                val authority = uri.rawAuthority.orEmpty()
                val labels = host.split('.')
                val validDnsName = host.length in 1..253 && labels.size >= 2 &&
                    labels.all { label ->
                        label.length in 1..63 &&
                            label.matches(Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"))
                    }
                // A fully-qualified trailing dot is DNS-equivalent to the undotted host;
                // retain it only when the raw authority matches exactly.
                // Browsers accept non-canonical IPv4 forms; reject numeric host variants.
                val numericAddressHost = host.matches(
                    Regex("(?i)(?:0x[0-9a-f]+|[0-9]+)(?:\\.(?:0x[0-9a-f]+|[0-9]+))*")
                )
                val authorityMatches = authority.equals(rawHost, true) ||
                    authority.equals("$rawHost:443", true)
                val blockedSuffixes = listOf(
                    ".localhost", ".local", ".internal", ".lan", ".home",
                    ".test", ".invalid", ".example", ".onion", ".corp", ".intranet", ".home.arpa"
                )
                if (!uri.scheme.equals("https", true) || uri.userInfo != null ||
                    uri.port !in listOf(-1, 443) || !authorityMatches || !validDnsName ||
                    host == "localhost" || blockedSuffixes.any { host.endsWith(it) } ||
                    numericAddressHost || host.contains(":")) return false
                val sensitiveKeys = setOf(
                    "token", "access_token", "refresh_token", "id_token", "api_key", "apikey",
                    "client_secret", "secret", "password", "passcode", "otp", "code", "auth",
                    "authorization", "session", "sessionid", "signature", "sig"
                )
                val queryParts = (uri.rawQuery.orEmpty() + "&" + uri.rawFragment.orEmpty())
                    .split("&").filter { it.isNotBlank() }
                val decodedParts = runCatching {
                    queryParts.map { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }
                }.getOrNull() ?: return false
                val queryKeys = decodedParts.map {
                    it.substringBefore("=").lowercase(Locale.ROOT)
                }
                queryKeys.none { it in sensitiveKeys } &&
                    !containsSensitiveText(uri.toString()) &&
                    !containsSensitiveText(decodedParts.joinToString("&"))
            }
            "open_app" -> {
                val name = action["appName"] as? String
                name != null && safeText(name, 80, rejectSensitive = false) &&
                    name.none { it == '/' || it == '\\' || it == ':' } &&
                    !name.contains("..")
            }
            "home", "back", "scroll" -> true
            else -> false
        }
    }

    /**
     * Outbound Windows adapter contract. These extra postcondition fields are
     * intentionally separate from the Android receiver allowlist above.
     */
    fun isValidWindowsAction(action: Map<String, Any?>): Boolean {
        val kind = action["kind"] as? String ?: return false
        fun exact(vararg fields: String) = action.keys == fields.toSet()
        fun visibleText(): Boolean = safeText(action["expectedVisibleText"], 120, rejectSensitive = true)
        return when (kind) {
            "open_app" -> isValid(action)
            "type" -> exact("kind", "target", "text") &&
                safeText(action["target"], 120, rejectSensitive = true) &&
                safeText(action["text"], 2_000, rejectSensitive = true) &&
                OperatorSafetyPolicy.assess("type_text", target = action["target"] as String, value = action["text"] as String).risk == OperatorSafetyPolicy.Risk.LOW
            "click_text" -> exact(
                "kind", "text", "expectedVisibleText", "requiredContextText",
                "expectedMessageText", "explicitlyAuthorizedByUser"
            ) &&
                safeText(action["text"], 120, rejectSensitive = true) &&
                safeText(action["expectedVisibleText"], 120, rejectSensitive = true) &&
                safeText(action["requiredContextText"], 160, rejectSensitive = true, allowBlank = true) &&
                safeText(action["expectedMessageText"], 2_000, rejectSensitive = true, allowBlank = true) &&
                run {
                    val authorized = action["explicitlyAuthorizedByUser"] as? Boolean ?: return@run false
                    val text = action["text"] as? String ?: return@run false
                    OperatorSafetyPolicy.assess(
                        action = "click_text",
                        target = text,
                        expectedVisibleText = action["expectedVisibleText"] as String,
                        value = action["expectedMessageText"] as String,
                        explicitlyAuthorizedByUser = authorized,
                        requiredContextText = action["requiredContextText"] as String
                    ).risk == OperatorSafetyPolicy.Risk.LOW
                }
            "swipe" -> exact("kind", "x1", "y1", "x2", "y2", "expectedVisibleText") &&
                listOf("x1", "y1", "x2", "y2").all { normalized(action[it]) } && visibleText()
            "scroll" -> {
                val amount = action["amount"] as? Int
                exact("kind", "amount", "expectedVisibleText") &&
                    amount != null && amount in -20..20 && amount != 0 && visibleText()
            }
            "home", "back" -> exact("kind", "expectedVisibleText") && visibleText()
            else -> false
        }
    }

    private fun normalized(value: Any?): Boolean {
        val number = value as? Number ?: return false
        val double = number.toDouble()
        return double.isFinite() && double in 0.0..1.0
    }

    private fun containsSensitiveText(value: String): Boolean {
        val visible = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .filter { Character.getType(it) != Character.FORMAT.toInt() }
        if (sensitiveText.containsMatchIn(visible)) return true
        val compact = visible.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }
        if (compactSensitiveText.containsMatchIn(compact)) return true
        val tokens = asciiTokens.findAll(visible.lowercase(Locale.ROOT)).map { it.value }.toList()
        for (start in tokens.indices) {
            for (count in 1..4) {
                val end = start + count
                if (end <= tokens.size) {
                    val joined = tokens.subList(start, end).joinToString("")
                    if (joined in setOf("pin", "upipin", "bankpin", "bank", "payment", "account", "card", "upi")) return true
                }
            }
        }
        return false
    }

    private fun safeText(
        value: Any?,
        maxLength: Int,
        rejectSensitive: Boolean,
        allowBlank: Boolean = false
    ): Boolean {
        val text = value as? String ?: return false
        if ((!allowBlank && text.isBlank()) || text.length > maxLength) return false
        // Remote action payloads are protocol data, not rich text. Reject invisible
        // controls instead of allowing them to split policy keywords or UI labels.
        if (text.any {
                val type = Character.getType(it.code)
                type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
            }) return false
        return !rejectSensitive || !containsSensitiveText(text)
    }
}
