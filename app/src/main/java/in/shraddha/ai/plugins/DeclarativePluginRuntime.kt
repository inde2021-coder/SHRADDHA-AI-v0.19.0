package `in`.shraddha.ai.plugins

import android.Manifest
import android.app.NotificationChannel
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import java.util.UUID

data class AuthorizedPluginAction(
    val pluginId: String,
    val pluginName: String,
    val actionIndex: Int,
    val capabilities: Set<String>,
    val type: String,
    val title: String,
    val body: String,
    val url: String? = null
)

internal fun isSafePluginText(value: String, maxLength: Int, allowMultiline: Boolean = false): Boolean =
    value.length <= maxLength && value.none { character ->
        val type = Character.getType(character.code)
        type == Character.FORMAT.toInt() ||
            (type == Character.CONTROL.toInt() &&
                !(allowMultiline && character in charArrayOf('\n', '\r', '\t')))
    }

internal fun isSafePluginHttpsUrl(value: String): Boolean = runCatching {
    require(value.length in 1..2048 && value.none {
        it.isWhitespace() || Character.getType(it.code) == Character.CONTROL.toInt() ||
            Character.getType(it.code) == Character.FORMAT.toInt() || it == '\\\\'
    })
    val uri = java.net.URI(value)
    val rawHost = uri.host?.lowercase(java.util.Locale.ROOT) ?: return@runCatching false
    val trailingDots = rawHost.length - rawHost.trimEnd('.').length
    if (trailingDots > 1) return@runCatching false
    val host = rawHost.removeSuffix(".")
    val labels = host.split('.')
    val validDns = host.length in 4..253 && labels.size >= 2 && labels.all { label ->
        label.length in 1..63 && label.matches(Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"))
    }
    val numericHost = Regex("(?i)(?:0x[0-9a-f]+|[0-9]+)(?:\\\\.(?:0x[0-9a-f]+|[0-9]+))*").matches(host)
    val blockedSuffixes = setOf(
        ".local", ".localhost", ".internal", ".lan", ".home", ".home.arpa",
        ".test", ".invalid", ".example", ".onion", ".corp", ".intranet"
    )
    val sensitiveQueryKeys = setOf(
        "token", "access_token", "refresh_token", "id_token", "api_key", "apikey",
        "client_secret", "secret", "password", "passcode", "otp", "code", "auth",
        "authorization", "session", "sessionid", "session_token", "auth_token",
        "state", "nonce", "ticket", "jwt", "signature", "sig"
    )
    val queryKeys = uri.rawQuery.orEmpty().split("&").filter { it.isNotBlank() }.map { part ->
        java.net.URLDecoder.decode(part.substringBefore("="), Charsets.UTF_8.name())
            .lowercase(java.util.Locale.ROOT)
    }
    uri.scheme.equals("https", true) && uri.rawUserInfo == null &&
        uri.port in setOf(-1, 443) && uri.rawFragment == null &&
        (uri.rawAuthority.equals(rawHost, true) || uri.rawAuthority.equals("$rawHost:443", true)) &&
        validDns && !numericHost && blockedSuffixes.none { host.endsWith(it) } &&
        host != "localhost" && queryKeys.none { it in sensitiveQueryKeys }
}.getOrDefault(false)

object PluginActionPolicy {
    /** Verifies that the gateway's displayable manifest is exactly the signed manifest supplied by the user. */
    fun verifyManifest(response: JSONObject, signedManifest: JSONObject): JSONObject {
        require(response.optBoolean("ok")) { "Plugin gateway did not confirm verification." }
        val verified = response.optJSONObject("plugin") ?: error("Verified plugin details are missing.")
        require(verified.optBoolean("verified") &&
            verified.optString("execution") == "declarative-allowlisted-only") {
            "Gateway did not return a verified declarative plugin."
        }
        val signedName = signedManifest.optString("name").trim()
        require(signedManifest.optString("id").matches(Regex("[a-z][a-z0-9._-]{2,63}")) &&
            signedName.isNotBlank() && isSafePluginText(signedName, 80) &&
            verified.optString("id") == signedManifest.optString("id") &&
            verified.optString("name") == signedName &&
            isSafePluginText(verified.optString("name"), 80) &&
            verified.optString("version") == signedManifest.optString("version") &&
            verified.optString("keyId") == signedManifest.optString("keyId")) {
            "Verified plugin identity does not match the signed manifest."
        }
        val expectedCapabilities = signedManifest.optJSONArray("capabilities")
            ?: error("Signed manifest capabilities are missing.")
        val actualCapabilities = verified.optJSONArray("capabilities")
            ?: error("Verified plugin capabilities are missing.")
        val expectedCapabilityList = (0 until expectedCapabilities.length()).map { expectedCapabilities.getString(it) }
        val actualCapabilityList = (0 until actualCapabilities.length()).map { actualCapabilities.getString(it) }
        require(expectedCapabilityList.distinct().size == expectedCapabilityList.size &&
            actualCapabilityList.distinct().size == actualCapabilityList.size &&
            expectedCapabilityList.toSet() == actualCapabilityList.toSet()) {
            "Verified plugin capabilities differ from the signed manifest."
        }
        val expectedActions = signedManifest.optJSONArray("actions") ?: error("Signed manifest actions are missing.")
        val actualActions = verified.optJSONArray("actions") ?: error("Verified plugin actions are missing.")
        require(expectedActions.length() == actualActions.length()) {
            "Verified plugin action list differs from the signed manifest."
        }
        for (index in 0 until expectedActions.length()) {
            val expected = expectedActions.optJSONObject(index) ?: error("Signed manifest action is malformed.")
            val actual = actualActions.optJSONObject(index) ?: error("Verified plugin action is malformed.")
            val expectedKeys = expected.keys().asSequence().toSet()
            val actualKeys = actual.keys().asSequence().toSet()
            require(expectedKeys == actualKeys && expectedKeys.all { key ->
                expected.opt(key)?.toString() == actual.opt(key)?.toString()
            }) { "Verified plugin action $index differs from the signed manifest." }
            val type = expected.optString("type")
            val title = expected.optString("title")
            val body = expected.optString("body")
            when (type) {
                "create_note" -> require(expectedKeys == setOf("type", "title", "body") &&
                    title.isNotBlank() && isSafePluginText(title, 120) &&
                    isSafePluginText(body, 4000, allowMultiline = true)) {
                    "Signed plugin note content is invalid."
                }
                "show_notification" -> require(expectedKeys == setOf("type", "title", "body") &&
                    title.isNotBlank() && isSafePluginText(title, 80) &&
                    isSafePluginText(body, 240, allowMultiline = true)) {
                    "Signed plugin notification content is invalid."
                }
                "copy_text" -> require(expectedKeys == setOf("type", "title", "body") &&
                    title.isNotBlank() && isSafePluginText(title, 80) &&
                    body.isNotEmpty() && isSafePluginText(body, 4000, allowMultiline = true)) {
                    "Signed plugin clipboard content is invalid."
                }
                "open_https_url" -> require(expectedKeys == setOf("type", "title", "url") &&
                    title.isNotBlank() && isSafePluginText(title, 80) &&
                    isSafePluginHttpsUrl(expected.optString("url"))) {
                    "Signed plugin URL content is invalid."
                }
                else -> error("Signed plugin action is unsupported.")
            }
        }
        return verified
    }

    fun parse(
        response: JSONObject,
        expectedActionIndex: Int? = null,
        expectedPluginId: String? = null,
        expectedVersion: String? = null,
        expectedAction: JSONObject? = null,
        expectedCapabilities: Set<String>? = null
    ): AuthorizedPluginAction {
        require(response.optBoolean("ok") && response.optBoolean("verified")) { "Plugin action was not verified by the trusted gateway." }
        require(response.optString("execution") == "client-local-allowlisted" && !response.optBoolean("codeExecution", true)) {
            "Executable plugin content is not permitted."
        }
        require(response.optBoolean("requiresLocalExecution")) { "Plugin response is not a local action authorization." }
        val pluginId = response.optString("pluginId")
        val pluginName = response.optString("pluginName").trim()
        val version = response.optString("version")
        require(pluginId.matches(Regex("[a-z][a-z0-9._-]{2,63}")) &&
            (expectedPluginId == null || pluginId == expectedPluginId)) { "Plugin identity does not match the signed manifest." }
        require(pluginName.isNotBlank() && isSafePluginText(pluginName, 120)) { "Plugin name is invalid." }
        require(version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")) &&
            (expectedVersion == null || version == expectedVersion)) { "Plugin version does not match the signed manifest." }
        val capabilitiesJson = response.optJSONArray("capabilities") ?: error("Plugin capabilities are missing.")
        val capabilityList = (0 until capabilitiesJson.length()).map { capabilitiesJson.getString(it) }
        val allowedCapabilities = setOf("create_note", "show_notification", "copy_text", "open_https_url")
        require(capabilityList.isNotEmpty() && capabilityList.size <= allowedCapabilities.size &&
            capabilityList.distinct().size == capabilityList.size &&
            capabilityList.all { it in allowedCapabilities }) { "Plugin capabilities are invalid or unsupported." }
        val capabilities = capabilityList.toSet()
        require(expectedCapabilities == null || capabilities == expectedCapabilities) {
            "Gateway authorization capabilities differ from the signed manifest."
        }
        val action = response.optJSONObject("action") ?: error("Authorized action is missing.")
        if (expectedAction != null) {
            val expectedKeys = expectedAction.keys().asSequence().toSet()
            val actualKeys = action.keys().asSequence().toSet()
            require(expectedKeys == actualKeys && expectedKeys.all { key ->
                expectedAction.opt(key)?.toString() == action.opt(key)?.toString()
            }) {
                "Gateway authorized action content differs from the signed manifest."
            }
        }
        val type = action.optString("type")
        require(type in setOf("create_note", "show_notification", "copy_text", "open_https_url")) { "Plugin action is not allowlisted." }
        val title = action.optString("title")
        val body = action.optString("body")
        val url = action.optString("url").takeIf { it.isNotBlank() }
        val fields = action.keys().asSequence().toSet()
        when (type) {
            "create_note" -> {
                require("create_note" in capabilities) { "Plugin did not declare create_note capability." }
                require(title.isNotBlank() && isSafePluginText(title, 120) && isSafePluginText(body, 4000, allowMultiline = true)) { "Plugin note content is invalid." }
                require(fields == setOf("type", "title", "body")) { "Plugin note has unsupported fields." }
            }
            "show_notification" -> {
                require("show_notification" in capabilities) { "Plugin did not declare show_notification capability." }
                require(title.isNotBlank() && isSafePluginText(title, 80) && isSafePluginText(body, 240, allowMultiline = true)) { "Plugin notification content is invalid." }
                require(fields == setOf("type", "title", "body")) { "Plugin notification has unsupported fields." }
            }
            "copy_text" -> {
                require("copy_text" in capabilities) { "Plugin did not declare copy_text capability." }
                require(title.isNotBlank() && isSafePluginText(title, 80) && body.isNotEmpty() && isSafePluginText(body, 4000, allowMultiline = true)) { "Plugin clipboard content is invalid." }
                require(fields == setOf("type", "title", "body")) { "Plugin clipboard action has unsupported fields." }
            }
            "open_https_url" -> {
                require("open_https_url" in capabilities) { "Plugin did not declare open_https_url capability." }
                require(title.isNotBlank() && isSafePluginText(title, 80) && url != null && url.length <= 2048) { "Plugin URL action is invalid." }
                require(isSafePluginHttpsUrl(url)) {
                    "Plugin URL must be a public HTTPS address without local hosts, credentials or secret query parameters."
                }
                require(fields == setOf("type", "title", "url")) { "Plugin URL action has unsupported fields." }
            }
        }
        val index = response.optInt("actionIndex", -1)
        require(index >= 0 && (expectedActionIndex == null || index == expectedActionIndex)) {
            "Gateway authorized a different action than the one the user selected."
        }
        return AuthorizedPluginAction(pluginId, pluginName, index, capabilities, type, title, body, url)
    }
}

/** Executes four bounded built-in local handlers; never loads plugin code, DEX, scripts or remote code. */
object DeclarativePluginRuntime {
    fun execute(context: Context, action: AuthorizedPluginAction, userConfirmed: Boolean): Result<String> = runCatching {
        require(userConfirmed) { "Explicit confirmation is required before running a plugin action." }
        // Keep the execution boundary safe even if a future caller constructs the
        // data class directly instead of going through PluginActionPolicy.parse().
        val supportedCapabilities = setOf("create_note", "show_notification", "copy_text", "open_https_url")
        require(action.pluginId.matches(Regex("[a-z][a-z0-9._-]{2,63}")) &&
            action.actionIndex >= 0 &&
            action.capabilities.isNotEmpty() &&
            action.capabilities.size <= supportedCapabilities.size &&
            action.capabilities.all { it in supportedCapabilities } &&
            action.type in supportedCapabilities &&
            action.type in action.capabilities) {
            "Plugin action identity or declared capability is invalid."
        }
        require(action.pluginName.isNotBlank() && isSafePluginText(action.pluginName, 120) &&
            action.title.isNotBlank() && isSafePluginText(action.title, 120) &&
            isSafePluginText(action.body, 4000, allowMultiline = true)) {
            "Plugin action content is invalid."
        }
        when (action.type) {
            "show_notification" -> require(action.title.length <= 80 && isSafePluginText(action.title, 80) &&
                isSafePluginText(action.body, 240, allowMultiline = true)) {
                "Plugin notification content is invalid."
            }
            "copy_text" -> require(action.title.length <= 80 && isSafePluginText(action.title, 80) &&
                action.body.isNotEmpty() && isSafePluginText(action.body, 4000, allowMultiline = true)) {
                "Plugin clipboard content is invalid."
            }
            "open_https_url" -> {
                require(action.title.length <= 80 && !action.url.isNullOrBlank() && action.url.length <= 2048) {
                    "Plugin URL action is invalid."
                }
                require(isSafePluginHttpsUrl(requireNotNull(action.url))) {
                    "Plugin URL must be a public HTTPS address without local hosts, credentials or secret query parameters."
                }
            }
        }
        when (action.type) {
            "create_note" -> {
                val key = "plugin_note_" + UUID.randomUUID().toString().replace("-", "")
                val record = JSONObject().put("pluginId", action.pluginId)
                    .put("title", action.title).put("body", action.body)
                    .put("createdAt", System.currentTimeMillis()).toString()
                EncryptedFeatureStore(context.applicationContext).put(key, record).getOrThrow()
                "Saved encrypted note: ${action.title}"
            }
            "copy_text" -> {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(action.title, action.body))
                "Copied approved text: " + action.title
            }
            "open_https_url" -> {
                val uri = Uri.parse(requireNotNull(action.url))
                val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                require(context.packageManager.resolveActivity(view, 0) != null) { "No browser is available to open this link." }
                context.startActivity(Intent.createChooser(view, action.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opened link chooser for " + action.title
            }
            "show_notification" -> {
                require(NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                    "Notifications are disabled. Enable notifications in Android settings first."
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    require(ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                        "Notification permission is not granted."
                    }
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= 26) {
                    manager.createNotificationChannel(NotificationChannel("shraddha_plugin_actions", "Approved plugin actions", NotificationManager.IMPORTANCE_DEFAULT))
                }
                NotificationManagerCompat.from(context).notify(
                    (action.pluginId + action.actionIndex).hashCode(),
                    NotificationCompat.Builder(context, "shraddha_plugin_actions")
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle(action.title).setContentText(action.body)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(action.body))
                        .setAutoCancel(true).build()
                )
                "Notification displayed: ${action.title}"
            }
            else -> error("Plugin action is not allowlisted.")
        }
    }
}
