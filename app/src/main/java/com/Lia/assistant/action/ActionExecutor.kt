package com.Lia.assistant.action

import android.content.Context
import com.Lia.assistant.agent.NovaAccessibilityService
import com.Lia.assistant.license.AccessKeyManager
import com.Lia.assistant.forge.ForgeController
import com.Lia.assistant.data.VoiceGatewaySettings
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService as DeviceAccessibilityService
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy
import `in`.shraddha.ai.operator.learning.AppProfileStore
import `in`.shraddha.ai.operator.learning.WorkflowCheckpointStore
import `in`.shraddha.ai.operator.CommandReferenceType
import `in`.shraddha.ai.operator.CommandReferenceResolution
import `in`.shraddha.ai.operator.CommandFollowUpContextRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.CancellationException
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

object ActionExecutor {

    internal fun safePairedPcAppName(raw: String): String? {
        val name = raw.trim()
        if (name.isBlank() || name.length > 80 || name.any { it == '\\' || it == '/' || it == ':' || it == '\u0000' } || ".." in name) return null
        return name
    }

    internal fun safePairedPcBrowserUrl(raw: String): String? {
        if (raw.length !in 8..2048 || raw.any { it.isISOControl() }) return null
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.port !in listOf(-1, 443)) return null
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal") ||
            host.endsWith(".test") || host.matches(Regex("\\d{1,3}(?:\\.\\d{1,3}){3}")) || host.contains(':')) return null
        val sensitiveKeys = setOf("token", "access_token", "refresh_token", "id_token", "api_key",
            "apikey", "client_secret", "secret", "password", "passcode", "otp", "code", "auth",
            "authorization", "session", "sessionid", "signature", "sig")
        val keys = (uri.rawQuery.orEmpty() + "&" + uri.rawFragment.orEmpty()).split("&")
            .filter { it.isNotBlank() }.map {
                runCatching { URLDecoder.decode(it.substringBefore("="), Charsets.UTF_8.name()).lowercase() }
                    .getOrDefault(it.substringBefore("=").lowercase())
            }
        if (keys.any { it in sensitiveKeys }) return null
        return uri.toASCIIString()
    }

    internal fun safePairedPcRelativePath(raw: String, allowRoot: Boolean = false): String? {
        val path = raw.trim()
        if (path.isBlank()) return if (allowRoot) "." else null
        if (path.length > 500 || path.any { it.isISOControl() } ||
            path.startsWith('/') || path.startsWith('\\') ||
            path.contains(':') || path.split('/', '\\').any { it == ".." }) return null
        return path
    }

    suspend fun execute(context: Context, toolName: String, args: JSONObject, withinMainBrainTask: Boolean = false): JSONObject {
        val result = JSONObject()

        // Licensing check
        if (!AccessKeyManager.isAccessGranted()) {
            result.put("status", "error")
            result.put("action", "license_required")
            result.put("message", "A valid access key is required to use this direct capability. Please enter your access key in Profile Settings.")
            return result
        }


        when (toolName) {


            "inspect_akkps_runner" -> {
                `in`.shraddha.ai.operator.website.AkkpsPageInventory.clear(context)
                val launch = android.content.Intent(context, `in`.shraddha.ai.operator.website.AkkpsRunnerActivity::class.java)
                    .putExtra(`in`.shraddha.ai.operator.website.AkkpsRunnerActivity.EXTRA_RUNNER_INSPECT, true)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                context.startActivity(launch)
                result.put("status", "needs_user_action").put("action", "akkps_runner_inspection_started")
                    .put("message", "AKKPS Runner खुल गया है। Login आप स्वयं करें; authenticated Runner page load होने पर safe module/form inventory अपने आप capture होगी।")
            }

            "get_akkps_runner_inventory" -> {
                val inventory = `in`.shraddha.ai.operator.website.AkkpsPageInventory.last(context)
                    ?: return result.put("status", "needs_user_action").put("message", "अभी AKKPS Runner inventory उपलब्ध नहीं है। पहले inspect_akkps_runner चलाएँ और वेबसाइट में स्वयं Login करें।")
                val capturedAt = inventory.optLong("capturedAt", 0L)
                if (capturedAt <= 0L || System.currentTimeMillis() - capturedAt > 30 * 60 * 1000L) {
                    return result.put("status", "needs_user_action").put("message", "AKKPS page inventory पुरानी है। वर्तमान login session में inspect_akkps_runner दोबारा चलाएँ।")
                }
                result.put("status", "success")
                    .put("inventory", inventory)
                    .put("summary", `in`.shraddha.ai.operator.website.AkkpsPageInventory.summary(inventory))
                    .put("message", "यह केवल safe page structure है; farmer rows, form values, cookies और credentials इसमें शामिल नहीं हैं।")
            }

            "open_akkps_runner" -> {
                `in`.shraddha.ai.operator.website.AkkpsPageInventory.clear(context)
                val command = args.optString("command").trim()
                if (command.length > 3000) return result.put("status", "error").put("message", "AKKPS command अधिकतम 3000 characters की हो सकती है।")
                if (Regex("(?i)\\b(password|passcode|otp|one[- ]time (?:password|code|pin)|pin|cvv|cvc|captcha|security code|verification code|recovery phrase|secret key)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी").containsMatchIn(command)) {
                    return result.put("status", "error").put("message", "Password, OTP, PIN या CAPTCHA सामग्री Runner command में नहीं भेजी जा सकती। वेबसाइट पर स्वयं दर्ज करें।")
                }
                val launch = android.content.Intent(context, `in`.shraddha.ai.operator.website.AkkpsRunnerActivity::class.java)
                    .putExtra(`in`.shraddha.ai.operator.website.AkkpsRunnerActivity.EXTRA_RUNNER_COMMAND, command)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                context.startActivity(launch)
                result.put("status", "needs_user_action").put("action", "akkps_runner_opened")
                    .put("command_loaded", command.isNotBlank())
                    .put("message", if (command.isBlank())
                        "AKKPS Runner खुल गया है। Login आप स्वयं करें; उसके बाद Inspect से पेज और उपलब्ध modules पहचानें। Password/OTP Shraddha AI को नहीं दिए जाते।"
                    else "AKKPS Runner खुल गया है। आपकी command authenticated Runner पेज लोड होने पर चलायी जाएगी; fields review होंगे और Submit अलग पुष्टि माँगेगा। Password/OTP Shraddha AI को नहीं दिए जाते।")
            }

            "list_paired_devices" -> {
                val devices = `in`.shraddha.ai.link.DeviceLinkManager.pairedDevices()
                val array = org.json.JSONArray()
                devices.forEach { peer ->
                    array.put(JSONObject().put("device_id", peer.id).put("name", peer.name)
                        .put("online", peer.online).put("platform", peer.platform))
                }
                result.put("status", "success").put("devices", array)
                    .put("message", if (devices.isEmpty()) "कोई paired device अभी relay पर उपलब्ध नहीं है। Device Universe में pairing/connection जाँचें।"
                        else "Paired device list relay से पढ़ी गई है। Offline device पर command नहीं भेजी जा सकती।")
            }
            "control_paired_pc" -> {
                val target = args.optString("target_device_id").trim()
                val kind = args.optString("kind").trim().lowercase()
                if (!target.matches(Regex("[A-Za-z0-9_-]{8,128}"))) return result.put("status", "error").put("message", "Exact paired PC device ID आवश्यक है। Device Universe में ID देखें; कोई target अनुमान से नहीं चुना जाएगा।")
                val peer = `in`.shraddha.ai.link.DeviceLinkManager.pairedDevices().firstOrNull { it.id == target }
                    ?: return result.put("status", "error").put("message", "यह device इस समय paired-device list में नहीं है। पहले list_paired_devices चलाएँ।")
                if (!peer.online) return result.put("status", "error").put("message", "${peer.name} अभी offline है; कोई PC command नहीं भेजी गई।")
                val action = JSONObject().put("kind", kind)
                when (kind) {
                    "hardware_status", "back", "home", "akkps_open", "akkps_runner", "akkps_inspect" -> Unit
                    "akkps_module" -> {
                        val module = args.optString("module").trim().lowercase()
                        if (module !in setOf("farmers", "plots", "awd reports", "profile", "data sync")) return result.put("status", "error").put("message", "Unknown AKKPS Runner module.")
                        action.put("module", module)
                    }
                    "akkps_workflow" -> {
                        val operation = args.optString("operation").trim().lowercase()
                        val allowed = setOf("inspect_map", "verify_map_layers", "add_awd_row", "fill_awd_row", "autocomplete", "activate_map_tool", "attach_document", "upload_document", "attach_boundary_kml", "upload_boundary_kml", "reopen_plot_after_boundary_upload")
                        if (operation !in allowed) return result.put("status", "error").put("message", "Unsupported AKKPS workflow operation.")
                        action.put("operation", operation)
                        fun requiredText(key: String, limit: Int): String? {
                            val value = args.optString(key).trim()
                            val secret = Regex("(?i)\\b(password|passcode|otp|one[- ]time (?:password|code|pin)|pin|cvv|cvc|captcha|security code|verification code|secret key|recovery phrase)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी")
                            if (value.isBlank() || value.length > limit || secret.containsMatchIn(value)) return null
                            return value
                        }
                        when (operation) {
                            "add_awd_row" -> {
                                val section = requiredText("section", 100) ?: return result.put("status", "error").put("message", "Exact AWD section required.")
                                val button = requiredText("button", 80) ?: return result.put("status", "error").put("message", "Exact Add-row button label required.")
                                action.put("section", section).put("button", button)
                            }
                            "fill_awd_row" -> {
                                val values = args.optJSONObject("values") ?: return result.put("status", "error").put("message", "AWD field values object required.")
                                if (values.length() !in 1..30) return result.put("status", "error").put("message", "Provide 1-30 AWD field values.")
                                val cleanValues = JSONObject()
                                val keys = values.keys()
                                while (keys.hasNext()) {
                                    val key = keys.next()
                                    val label = key.trim()
                                    val rawValue = values.opt(key)
                                    if (rawValue !is String) return result.put("status", "error").put("message", "AWD values must be text strings.")
                                    val value = rawValue.trim()
                                    if (cleanValues.has(label)) return result.put("status", "error").put("message", "Duplicate normalized AWD field labels are not allowed.")
                                    if (label.isBlank() || label.length > 100 || value.isBlank() || value.length > 2000 ||
                                        Regex("(?i)\\b(password|passcode|otp|one[- ]time (?:password|code|pin)|pin|cvv|cvc|captcha|security code|verification code|secret key|recovery phrase)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी").containsMatchIn(label + " " + value)) {
                                        return result.put("status", "error").put("message", "Unsafe or invalid AWD field/value.")
                                    }
                                    cleanValues.put(label, value)
                                }
                                action.put("values", cleanValues)
                            }
                            "autocomplete" -> {
                                val field = requiredText("field", 100) ?: return result.put("status", "error").put("message", "Exact autocomplete field label required.")
                                val query = requiredText("query", 160) ?: return result.put("status", "error").put("message", "Autocomplete query required.")
                                val option = requiredText("option", 160) ?: return result.put("status", "error").put("message", "Exact autocomplete option required.")
                                action.put("field", field).put("query", query).put("option", option)
                            }
                            "activate_map_tool" -> {
                                val tool = args.optString("tool").trim().lowercase()
                                val button = requiredText("button", 100) ?: return result.put("status", "error").put("message", "Exact Draw/Edit button label required.")
                                if (tool !in setOf("draw", "edit")) return result.put("status", "error").put("message", "Map tool must be draw or edit.")
                                action.put("tool", tool).put("button", button)
                            }
                            "attach_document", "attach_boundary_kml" -> {
                                val field = requiredText("field", 100) ?: return result.put("status", "error").put("message", "Exact document field label required.")
                                action.put("field", field)
                            }
                            "upload_document", "upload_boundary_kml" -> {
                                val button = requiredText("button", 100) ?: return result.put("status", "error").put("message", "Exact upload button label required.")
                                action.put("button", button)
                            }
                            "reopen_plot_after_boundary_upload" -> {
                                val recordId = args.optString("record_id").trim()
                                if (!recordId.matches(Regex("[A-Za-z0-9_-]{1,120}"))) return result.put("status", "error").put("message", "Verified boundary Record ID format invalid.")
                                action.put("record_id", recordId)
                            }
                        }
                    }
                    "tap", "double_click", "right_click" -> {
                        val x = args.optDouble("x", Double.NaN)
                        val y = args.optDouble("y", Double.NaN)
                        if (!x.isFinite() || !y.isFinite() || x !in 0.0..1.0 || y !in 0.0..1.0) {
                            return result.put("status", "error").put("message", "PC pointer coordinates must be normalized between 0 and 1.")
                        }
                        action.put("x", x).put("y", y)
                    }
                    "swipe" -> {
                        val coords = listOf("x1", "y1", "x2", "y2").map { args.optDouble(it, Double.NaN) }
                        if (coords.any { !it.isFinite() || it !in 0.0..1.0 }) {
                            return result.put("status", "error").put("message", "PC swipe coordinates must be normalized between 0 and 1.")
                        }
                        action.put("x1", coords[0]).put("y1", coords[1]).put("x2", coords[2]).put("y2", coords[3])
                    }
                    "type" -> {
                        val text = args.optString("text")
                        if (text.isBlank() || text.length > 500 ||
                            Regex("(?i)\\b(password|passcode|otp|pin|cvv|cvc|captcha|secret key|recovery phrase)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा|गुप्त कुंजी").containsMatchIn(text)) {
                            return result.put("status", "error").put("message", "PC typing text is empty, too long or contains sensitive credential terms.")
                        }
                        action.put("text", text)
                    }
                    "click_text" -> {
                        val label = args.optString("label").trim()
                        if (label.isBlank() || label.length > 120 || label.any { it.isISOControl() }) {
                            return result.put("status", "error").put("message", "PC visible UI label must be 1-120 safe characters.")
                        }
                        action.put("label", label)
                    }
                    "key_press" -> {
                        val chord = args.optString("chord").trim().lowercase()
                        val allowed = setOf("enter", "escape", "tab", "up", "down", "left", "right", "home", "end",
                            "pageup", "pagedown", "ctrl+a", "ctrl+c", "ctrl+f", "ctrl+z", "ctrl+y",
                            "alt+tab", "alt+left", "alt+right", "alt+f4", "win+d")
                        if (chord !in allowed) return result.put("status", "error").put("message", "Unsupported Windows key shortcut.")
                        action.put("chord", chord)
                    }
                    "ocr", "screenshot" -> Unit
                    "browser_open" -> {
                        val url = safePairedPcBrowserUrl(args.optString("url"))
                            ?: return result.put("status", "error").put("message", "Only public HTTPS browser URLs without credentials or local/private hosts are allowed.")
                        action.put("url", url)
                    }
                    "browser_fill" -> {
                        val label = args.optString("label").trim()
                        val value = args.optString("value")
                        val sensitive = Regex("(?i)\\b(password|passcode|otp|pin|cvv|cvc|captcha|secret key|recovery phrase|security code|verification code)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा|गुप्त कुंजी|सुरक्षा कोड|सत्यापन कोड")
                        if (label.isBlank() || label.length > 100 || value.isBlank() || value.length > 2000 ||
                            label.any { it.isISOControl() } || sensitive.containsMatchIn(label + " " + value)) {
                            return result.put("status", "error").put("message", "Browser field label/value is invalid or sensitive.")
                        }
                        action.put("label", label).put("value", value)
                    }
                    "file_open" -> {
                        val path = safePairedPcRelativePath(args.optString("path"))
                            ?: return result.put("status", "error").put("message", "PC file path must be a safe relative path inside the approved workspace.")
                        action.put("path", path)
                    }
                    "clipboard_transform" -> {
                        val operation = args.optString("operation").trim().lowercase()
                        if (operation !in setOf("trim", "uppercase", "lowercase", "collapse_whitespace", "remove_blank_lines")) {
                            return result.put("status", "error").put("message", "Unsupported clipboard transform.")
                        }
                        action.put("operation", operation)
                    }
                    "web_search" -> {
                        val query = args.optString("query").trim()
                        if (query.length !in 2..160) return result.put("status", "error").put("message", "PC web search query must be 2-160 characters.")
                        action.put("query", query)
                    }
                    "file_list" -> {
                        val path = safePairedPcRelativePath(args.optString("path", "."), allowRoot = true)
                            ?: return result.put("status", "error").put("message", "PC folder path must be relative and stay inside the approved workspace.")
                        action.put("path", path)
                    }
                    "file_read" -> {
                        val path = safePairedPcRelativePath(args.optString("path"))
                            ?: return result.put("status", "error").put("message", "PC file path must be a safe relative path inside the approved workspace.")
                        action.put("path", path)
                    }
                    "file_search" -> {
                        val query = args.optString("query").trim()
                        val path = safePairedPcRelativePath(args.optString("path", "."), allowRoot = true)
                        val limit = args.optInt("limit", 20)
                        if (query.isBlank() || query.length > 120 || path == null || limit !in 1..50) {
                            return result.put("status", "error").put("message", "PC file search query/path/limit is invalid.")
                        }
                        action.put("query", query).put("path", path).put("limit", limit)
                    }
                    "file_write" -> {
                        val path = safePairedPcRelativePath(args.optString("path"))
                        val content = args.optString("content")
                        val overwrite = args.optBoolean("overwrite", false)
                        if (path == null || content.length > 256_000) {
                            return result.put("status", "error").put("message", "PC file write path/content is invalid or too large.")
                        }
                        action.put("path", path).put("content", content).put("overwrite", overwrite)
                    }
                    "folder_create", "folder_open" -> {
                        val path = safePairedPcRelativePath(args.optString("path"))
                            ?: return result.put("status", "error").put("message", "PC folder path must be a safe relative path.")
                        action.put("path", path)
                    }
                    "file_manage" -> {
                        val operation = args.optString("operation").trim().lowercase()
                        val path = safePairedPcRelativePath(args.optString("path"))
                        val destination = if (operation == "delete") null else safePairedPcRelativePath(args.optString("destination"))
                        if (operation !in setOf("rename", "move", "copy", "delete") || path == null ||
                            (operation != "delete" && destination == null)) {
                            return result.put("status", "error").put("message", "PC file operation/path is invalid.")
                        }
                        action.put("operation", operation).put("path", path)
                        if (destination != null) action.put("destination", destination)
                    }
                    "system_control" -> {
                        val command = args.optString("command").trim().lowercase()
                        val allowed = setOf("lock", "volume_up", "volume_down", "mute", "brightness_up", "brightness_down",
                            "wifi_settings", "bluetooth_settings", "network_settings", "airplane_mode_settings", "set_brightness", "set_volume")
                        if (command !in allowed) return result.put("status", "error").put("message", "Unsupported Windows system control.")
                        action.put("command", command)
                        if (command == "set_brightness" || command == "set_volume") {
                            val value = args.optInt("value", -1)
                            if (value !in 0..100) return result.put("status", "error").put("message", "PC brightness must be 0-100.")
                            action.put("value", value)
                        }
                    }
                    "media_control" -> {
                        val command = args.optString("command").trim().lowercase()
                        if (command !in setOf("play_pause", "next", "previous", "volume_up", "volume_down", "mute")) {
                            return result.put("status", "error").put("message", "Unsupported Windows media control.")
                        }
                        action.put("command", command)
                    }
                    "set_volume", "set_brightness" -> {
                        val percent = args.optInt("percent", -1)
                        if (percent !in 0..100) return result.put("status", "error").put("message", "PC percent 0 से 100 के बीच होना चाहिए।")
                        action.put("kind", "system_control")
                            .put("command", if (kind == "set_volume") "set_volume" else "set_brightness")
                            .put("value", percent)
                    }
                    "power" -> {
                        val operation = args.optString("operation").trim().lowercase()
                        if (operation !in setOf("shutdown", "restart")) return result.put("status", "error").put("message", "इस build में PC power operation केवल shutdown या restart है।")
                        if (!args.optString("user_confirmed").equals("yes", true)) return result.put("status", "confirmation_required").put("message", "PC $operation से पहले उपयोगकर्ता से स्पष्ट हाँ लें; अभी कोई command नहीं भेजी गई।")
                        action.put("kind", "system_control").put("command", operation)
                    }
                    "open_app" -> {
                        val name = args.optString("name").trim()
                        if (name.isBlank() || name.length > 100) return result.put("status", "error").put("message", "PC app का नाम 1-100 characters होना चाहिए।")
                        action.put("name", name)
                    }
                    "scroll" -> {
                        val amount = args.optInt("amount", 0)
                        if (amount !in -10..10 || amount == 0) return result.put("status", "error").put("message", "Scroll amount -10 से 10 के बीच non-zero होना चाहिए।")
                        action.put("amount", amount)
                    }
                    "ocr_click", "ocr_double_click", "ocr_right_click" -> {
                        val label = args.optString("label").trim()
                        if (label.isBlank() || label.length > 100 || label.any { it.isISOControl() }) {
                            return result.put("status", "error").put("message", "OCR target label 1-100 safe characters का होना चाहिए।")
                        }
                        action.put("label", label)
                    }
                    "ocr_drag" -> {
                        val source = args.optString("source_label").trim()
                        val target = args.optString("target_label").trim()
                        if (source.isBlank() || target.isBlank() || source.length > 100 || target.length > 100 ||
                            source.any { it.isISOControl() } || target.any { it.isISOControl() } ||
                            source.equals(target, ignoreCase = true)) {
                            return result.put("status", "error").put("message", "OCR drag source और target अलग-अलग, 1-100 safe characters के होने चाहिए।")
                        }
                        action.put("source_label", source).put("target_label", target)
                    }
                    "web_search" -> {
                        val query = args.optString("query").trim()
                        if (query.length !in 2..160) return result.put("status", "error").put("message", "PC web search query 2-160 characters की होनी चाहिए।")
                        action.put("query", query)
                    }
                    else -> return result.put("status", "error").put("message", "Unsupported PC control kind.")
                }
                val launch = android.content.Intent(context, `in`.shraddha.ai.MainActivity::class.java)
                    .putExtra("initial_page", "devices")
                    .putExtra("voice_pc_action_json", action.toString())
                    .putExtra("voice_pc_target_id", target)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                context.startActivity(launch)
                result.put("status", "needs_user_action").put("action", "pc_control_approval_requested")
                    .put("target_device_id", target).put("command_kind", kind)
                    .put("message", "Device Control खोला गया है। पहले paired Windows PC से fresh permission ली जाएगी; फिर Windows companion की per-action confirmation होगी। अभी execution confirmed नहीं है।")
            }
            "control_phone" -> {
                val action = args.optString("action").trim().lowercase()
                val percent = args.optInt("percent", -1)
                val hardware = `in`.shraddha.ai.mobile.MobileHardwareController
                when (action) {
                    "status" -> {
                        val data = runCatching { hardware.status(context.applicationContext) }.getOrElse {
                            return result.put("status", "error").put("message", it.localizedMessage ?: "Phone status unavailable.")
                        }
                        result.put("status", "success").put("action", "phone_status")
                            .put("device", JSONObject(data))
                            .put("message", "यह इस Android फोन की उपलब्ध hardware जानकारी है।")
                    }
                    "set_volume", "set_brightness" -> {
                        if (percent !in 0..100) return result.put("status", "error").put("message", "percent 0 से 100 के बीच integer होना चाहिए।")
                        if (action == "set_brightness" && !android.provider.Settings.System.canWrite(context)) {
                            val message = hardware.setBrightness(context.applicationContext, percent)
                            return result.put("status", "needs_user_action").put("action", "modify_system_settings_required")
                                .put("percent", percent).put("message", message)
                        }
                        val message = runCatching {
                            if (action == "set_volume") hardware.setMediaVolume(context.applicationContext, percent)
                            else hardware.setBrightness(context.applicationContext, percent)
                        }.getOrElse { return result.put("status", "error").put("message", it.localizedMessage ?: "Phone control failed.") }
                        result.put("status", "success").put("action", action).put("percent", percent).put("message", message)
                    }
                    "flashlight_on", "flashlight_off" -> {
                        val enabled = action == "flashlight_on"
                        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            val launch = android.content.Intent(context, `in`.shraddha.ai.mobile.MobileCommandCenterActivity::class.java)
                                .putExtra("mobile_control_command", if (enabled) "flashlight on" else "flashlight off")
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(launch)
                            result.put("status", "needs_user_action").put("action", "camera_permission_required")
                                .put("message", "Mobile Command Center खोला गया है। Camera permission स्वीकार करने के बाद flashlight command फिर चलेगी।")
                        } else {
                            val message = runCatching { hardware.setTorch(context.applicationContext, enabled) }
                                .getOrElse { return result.put("status", "error").put("message", it.localizedMessage ?: "Flashlight control failed.") }
                            result.put("status", "success").put("action", action).put("message", message)
                        }
                    }
                    "volume_up", "volume_down" -> {
                        val audio = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
                        audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                            if (action == "volume_up") android.media.AudioManager.ADJUST_RAISE else android.media.AudioManager.ADJUST_LOWER,
                            android.media.AudioManager.FLAG_SHOW_UI)
                        result.put("status", "success").put("action", action).put("message", if (action == "volume_up") "Phone volume बढ़ाया।" else "Phone volume कम किया।")
                    }
                    "media_play_pause", "media_next", "media_previous" -> {
                        val key = when (action) {
                            "media_next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                            "media_previous" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                            else -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        }
                        val audio = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
                        audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key))
                        audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))
                        result.put("status", "success").put("action", action).put("message", "Active Android media session को command भेजा गया।")
                    }
                    "open_settings" -> {
                        val setting = args.optString("setting").trim().lowercase()
                        val allowed = setOf("wifi", "bluetooth", "internet", "mobile_data", "airplane", "display", "sound", "battery", "location", "nfc", "accessibility", "notifications", "apps", "date", "language", "security", "dnd", "rotation", "storage")
                        if (setting !in allowed) return result.put("status", "error").put("message", "Unsupported Android settings key.")
                        context.startActivity(hardware.settingsIntent(setting).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        result.put("status", "needs_user_action").put("action", "android_settings_opened")
                            .put("setting", setting).put("message", "Android का official $setting settings panel खोला गया है; protected changes वहीं confirm करें।")
                    }
                    else -> result.put("status", "error").put("message", "Unsupported control_phone action.")
                }
            }

            "download_file" -> {
                val download = `in`.shraddha.ai.future.DownloadUrlPolicy.validate(args.optString("url"), args.optString("file_name"))
                if (download == null) {
                    result.put("status", "error").put("action", "download_url_rejected")
                    result.put("message", "सिर्फ सार्वजनिक HTTPS URL और मान्य file name से download किया जा सकता है।")
                } else {
                    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
                    val request = android.app.DownloadManager.Request(android.net.Uri.parse(download.httpsUrl))
                        .setTitle(download.fileName).setDescription("Shraddha AI file download")
                        .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, download.fileName)
                    val downloadId = manager.enqueue(request)
                    result.put("status", "queued").put("action", "download_queued").put("download_id", downloadId)
                    result.put("file_name", download.fileName).put("message", "Download Android Download Manager में queue हो गया है। पूरा होने की सूचना Android देगा; अभी download complete होने का दावा नहीं है।")
                }
            }
            "daily_briefing" -> {
                val action = args.optString("action", "ENABLE").uppercase()
                if (action == "DISABLE" || action == "STOP") {
                    val stopped = `in`.shraddha.ai.future.DailyBriefingScheduler.cancel(context)
                    result.put("status", if (stopped.isSuccess) "success" else "error")
                    result.put("action", "daily_briefing_disabled")
                    result.put("message", if (stopped.isSuccess) "Daily Briefing बंद कर दी गई है।" else (stopped.exceptionOrNull()?.message ?: "Briefing बंद नहीं हुई।"))
                } else if (action == "ENABLE" || action == "START" || action == "UPDATE") {
                    val time = args.optString("time", "08:00").trim()
                    val match = Regex("^(?:([01]?[0-9]|2[0-3])):([0-5][0-9])$").matchEntire(time)
                    if (match == null) {
                        result.put("status", "error"); result.put("message", "समय HH:MM (24-hour) format में दें, जैसे 08:00।")
                    } else {
                        val hour = match.groupValues[1].toInt()
                        val minute = match.groupValues[2].toInt()
                        val scheduled = `in`.shraddha.ai.future.DailyBriefingScheduler.schedule(context, args.optString("topics"), hour, minute)
                        result.put("status", if (scheduled.isSuccess) "success" else "error")
                        result.put("action", if (scheduled.isSuccess) "daily_briefing_scheduled" else "daily_briefing_schedule_failed")
                        scheduled.getOrNull()?.let {
                            result.put("topics", it.topics).put("local_time", "%02d:%02d".format(it.hour, it.minute))
                                .put("first_run_in_minutes", it.initialDelayMillis / 60000L)
                        }
                        result.put("message", scheduled.exceptionOrNull()?.message ?: "Daily Briefing schedule हो गई। अगली briefing आपके चुने हुए स्थानीय समय पर, फिर लगभग हर 24 घंटे में आएगी।")
                    }
                } else {
                    result.put("status", "error"); result.put("message", "action ENABLE या DISABLE होना चाहिए।")
                }
            }
            "manage_files" -> {
                val operation = args.optString("operation", "manage").uppercase()
                val allowed = setOf("MANAGE", "FIND", "OPEN", "COPY", "MOVE", "RENAME", "DELETE", "SHARE", "IMPORT", "EXPORT")
                if (operation !in allowed) {
                    result.put("status", "error")
                    result.put("message", "Unsupported file operation.")
                } else {
                    withContext(Dispatchers.Main.immediate) {
                        val intent = android.content.Intent(context, `in`.shraddha.ai.operator.files.FileAccessActivity::class.java)
                            .putExtra("requested_operation", operation)
                        if (context !is android.app.Activity) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                    }
                    result.put("status", "needs_user_action")
                    result.put("action", "file_manager_opened")
                    result.put("operation", operation.lowercase())
                    result.put("message", "फ़ाइल प्रबंधक खुल गया है। फ़ाइल चुनें; Delete/Move/Rename से पहले पुष्टि होगी। Share/Export में Android Sharesheet खुलेगा।")
                }
            }

            "build_website" -> {
                val prompt = args.optString("prompt", "").trim()
                if (prompt.isBlank() || prompt.length > 8000) {
                    result.put("status", "error")
                    result.put("message", "Website prompt must contain 1-8000 characters.")
                } else {
                    val start = withContext(Dispatchers.Main.immediate) { ForgeController.start(context, prompt) }
                    if (start is com.Lia.assistant.forge.ForgeStartResult.Started) {
                        result.put("status", "success")
                        result.put("action", "forge_started")
                    } else {
                        result.put("status", "error")
                        result.put("action", when (start) {
                            is com.Lia.assistant.forge.ForgeStartResult.MissingKey -> "provider_key_missing"
                            is com.Lia.assistant.forge.ForgeStartResult.Offline -> "offline"
                            is com.Lia.assistant.forge.ForgeStartResult.Busy -> "forge_busy"
                            is com.Lia.assistant.forge.ForgeStartResult.NothingToEdit -> "nothing_to_edit"
                            else -> "forge_start_failed"
                        })
                    }
                    result.put("message", start.message)
                }
            }
            "open_app" -> {
                val appName = args.optString("app_name", "").trim()
                val apps = InstalledAppLabelCache.get(context)
                val resolution = CommandFollowUpContextRuntime.resolve(appName, CommandReferenceType.APP)
                val priorAppReference = (resolution as? CommandReferenceResolution.Resolved)?.reference
                val packageName = when (resolution) {
                    is CommandReferenceResolution.Resolved -> {
                        val remembered = resolution.reference
                        // Revalidate the remembered app against the currently installed app list.
                        AppLauncher.findApp(remembered.displayLabel, apps)
                            ?.takeIf { it == remembered.stableId }
                    }
                    CommandReferenceResolution.NoReferenceRequested ->
                        if (appName.isNotBlank()) AppLauncher.findApp(appName, apps) else null
                    CommandReferenceResolution.MissingOrExpired,
                    CommandReferenceResolution.TypeMismatch -> null
                }

                if (packageName == null) {
                    result.put("status", "needs_clarification")
                    result.put("action", "app_reference_missing_or_unavailable")
                    result.put("message", "कौन-सा app खोलना है? पिछले चयन की अवधि समाप्त हो गई है या वह app अब उपलब्ध नहीं है।")
                    return result
                }
                val launched = AppLauncher.launch(context, packageName)
                if (launched) {
                    CommandFollowUpContextRuntime.remember(
                        CommandReferenceType.APP, packageName,
                        priorAppReference?.displayLabel ?: appName.ifBlank { packageName }
                    )
                    result.put("status", "success")
                    result.put("action", "app_opened")
                    result.put("package", packageName)
                } else {
                    result.put("status", "error")
                    result.put("action", "launch_failed")
                }
            }

            "call_contact" -> {
                val query = args.optString("contact_name", "").trim()
                val contactLookup = lookupContactWithFollowUp(context, query)
                if (contactLookup == null) {
                    result.put("status", "needs_clarification")
                    result.put("action", "contact_reference_missing_or_expired")
                    result.put("message", "किस व्यक्ति को कॉल करना है? पिछले contact का चयन उपलब्ध नहीं है; नाम दोबारा बताइए।")
                    return result
                }

                when (val lookup = contactLookup) {
                    is ContactLookupResult.Found -> {
                        if (ContactResolver.isDirectPhoneNumber(query)) {
                            val dialIntent = android.content.Intent(
                                context,
                                `in`.shraddha.ai.phone.PhoneAgentActivity::class.java
                            ).setData(android.net.Uri.fromParts("tel", lookup.phoneNumber, null))
                                .addFlags(
                                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                                )
                            context.startActivity(dialIntent)
                            result.put("status", "needs_user_action")
                            result.put("action", "number_call_confirmation_required")
                            result.put("message", "Phone screen पर नंबर जाँचें और Confirm call दबाएँ। बिना आपकी पुष्टि कॉल नहीं लगेगी।")
                        } else {
                            val launch = android.content.Intent(
                                context,
                                `in`.shraddha.ai.phone.PhoneAgentActivity::class.java
                            ).putExtra(
                                `in`.shraddha.ai.phone.PhoneAgentActivity.EXTRA_PENDING_CONTACT_QUERY,
                                lookup.displayName
                            ).addFlags(
                                android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                    android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                            )
                            context.startActivity(launch)
                            result.put("status", "needs_user_action")
                            result.put("action", "contact_call_confirmation_required")
                            result.put("message", "${lookup.displayName} मिला। Phone screen पर नाम जाँचें और कॉल लगाने से पहले पुष्टि करें।")
                        }
                        result.put("contact", lookup.displayName)
                        result.put("number", lookup.phoneNumber)
                    }
                    is ContactLookupResult.Ambiguous -> {
                        result.put("status", "needs_clarification")
                        result.put("action", "ambiguous_contact")
                        result.put("candidates", JSONArray().apply { lookup.candidates.forEach { put(it.first) } })
                        result.put("message", "एक से अधिक contacts मिले। पूरा नाम बताइए; अभी कोई call नहीं किया गया।")
                    }
                    is ContactLookupResult.NoPermission -> {
                        val launch = android.content.Intent(
                            context,
                            `in`.shraddha.ai.phone.PhoneAgentActivity::class.java
                        ).putExtra(
                            `in`.shraddha.ai.phone.PhoneAgentActivity.EXTRA_PENDING_CONTACT_QUERY,
                            query
                        ).addFlags(
                            android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                        context.startActivity(launch)
                        result.put("status", "needs_user_action")
                        result.put("action", "contacts_permission_flow_started")
                        result.put("message", "Contacts permission देने के लिए Phone screen खुल गई है। अनुमति देने के बाद contact की पुष्टि करके कॉल लगाएँ।")
                    }
                    is ContactLookupResult.NotFound -> {
                        result.put("status", "error")
                        result.put("action", "contact_not_found")
                        result.put("query", query)
                    }
                }
            }

            "message_contact" -> {
                val contactName = args.optString("contact_name", "").trim()
                val messageText = args.optString("message", "").trim()
                val targetApp = args.optString("app", "sms").lowercase().trim()

                if (targetApp !in setOf("sms", "whatsapp")) {
                    result.put("status", "error").put("action", "unsupported_message_channel")
                    result.put("message", "Only SMS and WhatsApp are supported.")
                    return result
                }
                if (messageText.isEmpty() || messageText.length > 4000) {
                    result.put("status", "error")
                    result.put("message", "Message body is required")
                    return result
                }

                val lookup = lookupContactWithFollowUp(context, contactName)
                if (lookup == null) {
                    result.put("status", "needs_clarification")
                    result.put("action", "contact_reference_missing_or_expired")
                    result.put("message", "किसे संदेश भेजना है? पिछला contact चयन उपलब्ध नहीं है; नाम दोबारा बताइए।")
                    return result
                }
                val phoneNumber = when (lookup) {
                    is ContactLookupResult.Found -> lookup.phoneNumber
                    is ContactLookupResult.Ambiguous -> {
                        result.put("status", "needs_clarification")
                        result.put("action", "ambiguous_contact")
                        result.put("candidates", JSONArray().apply { lookup.candidates.forEach { put(it.first) } })
                        result.put("message", "कई contacts मिले। सही व्यक्ति का पूरा नाम बताइए; कोई संदेश नहीं भेजा गया।")
                        return result
                    }
                    ContactLookupResult.NoPermission -> {
                        result.put("status", "error")
                        result.put("action", "contacts_permission_required")
                        result.put("message", "नाम से contact खोजने के लिए Shraddha AI → Permissions → Enable Contacts + Calling/SMS चालू करें; या पूरा phone number दें।")
                        return result
                    }
                    ContactLookupResult.NotFound -> {
                        if (ContactResolver.isDirectPhoneNumber(contactName)) contactName else {
                            result.put("status", "error")
                            result.put("action", "recipient_not_found")
                            result.put("message", "Recipient was not found in contacts. Provide a full phone number.")
                            return result
                        }
                    }
                }

                if (!MessageApprovalPolicy.isValidE164(phoneNumber)) {
                    result.put("status", "error").put("action", "invalid_recipient_number")
                    result.put("message", "Contact number must include country code in E.164 format, for example +919876543210.")
                    return result
                }

                val isWhatsApp = targetApp == "whatsapp"
                val channel = if (isWhatsApp) "whatsapp" else "sms"
                if (messageText.isBlank() || messageText.length > 4000) {
                    result.put("status", "error").put("action", "invalid_message_request")
                    result.put("message", "Message must contain 1 to 4000 characters.")
                    return result
                }
                if (openMessageReview(context, channel, phoneNumber, messageText)) {
                    result.put("status", "review_required").put("action", "message_review_opened")
                    result.put("recipient", phoneNumber)
                    result.put("message_preview", messageText)
                    result.put("message", "पूरा recipient और message review screen पर दिखाया गया है। उपयोगकर्ता की अंतिम पुष्टि के बिना कोई संदेश नहीं भेजा जाएगा।")
                } else {
                    result.put("status", "error").put("action", "message_review_unavailable")
                    result.put("message", "Message review screen नहीं खुल सकी; कोई संदेश नहीं भेजा गया।")
                }
            }

            "read_screen" -> {
                val snapshot = DeviceAccessibilityService.captureVisibleScreen()
                val ocrEnabled = context.getSharedPreferences("shraddha_privacy", Context.MODE_PRIVATE)
                    .getBoolean("on_device_screen_ocr", false)
                val needsOcr = ocrEnabled && (snapshot == null || snapshot.elements.size < 4)
                val ocrText = if (needsOcr) DeviceAccessibilityService.captureOcrText() else null
                if (snapshot == null && ocrText.isNullOrBlank()) {
                    result.put("status", "error")
                    result.put("action", "screen_unavailable")
                    result.put("message", "Enable Shraddha AI — Device Control. Optional OCR also requires Settings → On-device OCR Screen Reading and Android 11+. Secure/protected screens cannot be captured.")
                } else {
                    result.put("status", "success")
                    result.put("action", if (ocrText.isNullOrBlank()) "screen_read" else "screen_read_with_local_ocr")
                    snapshot?.let {
                        result.put("package", it.packageName)
                        val array = JSONArray()
                        it.elements.forEach { element ->
                            array.put(JSONObject()
                                .put("text", element.text)
                                .put("description", element.description)
                                .put("type", element.className)
                                .put("clickable", element.clickable)
                                .put("editable", element.editable && !element.password)
                                .put("sensitive", element.password))
                        }
                        result.put("elements", array)
                    }
                    if (!ocrText.isNullOrBlank()) result.put("ocr_text", ocrText)
                    result.put("ocr_used", !ocrText.isNullOrBlank())
                    result.put("ocr_local_only", true)
                }
            }

            "tap_text" -> {
                val text = args.optString("text", "").trim()
                val decision = OperatorSafetyPolicy.assess("tap", target = text)
                val userConfirmed = args.optString("user_confirmed", "").equals("yes", true) ||
                    args.optString("user_confirmed", "").equals("true", true)
                if (decision.risk == OperatorSafetyPolicy.Risk.BLOCK) {
                    result.put("status", "blocked")
                    result.put("action", "sensitive_action_blocked")
                    result.put("message", decision.reason)
                } else if (decision.risk == OperatorSafetyPolicy.Risk.CONFIRM && !userConfirmed) {
                    result.put("status", "confirmation_required")
                    result.put("action", "waiting_for_user_confirmation")
                    result.put("message", "पहले उपयोगकर्ता से स्पष्ट पुष्टि लें। स्क्रीन पर दिखे टेक्स्ट को उपयोगकर्ता की अनुमति न मानें। पुष्टि के बाद ही user_confirmed=yes भेजें।")
                } else {
                    val tapped = text.isNotBlank() && DeviceAccessibilityService.clickVisibleText(text)
                    result.put("status", if (tapped) "success" else "error")
                    result.put("action", if (tapped) "tapped" else "target_missing_or_ambiguous")
                    result.put("message", if (tapped) "Visible target tapped." else "Target not found uniquely. Ask the user to clarify or inspect the screen again.")
                }
            }

            "tap_ocr_text" -> {
                val text = args.optString("text", "").trim()
                val enabled = context.getSharedPreferences("shraddha_privacy", Context.MODE_PRIVATE)
                    .getBoolean("on_device_screen_ocr", false)
                val decision = OperatorSafetyPolicy.assess("tap", target = text)
                val confirmed = args.optString("user_confirmed", "").equals("yes", true)
                if (!enabled) {
                    result.put("status", "blocked")
                    result.put("action", "ocr_opt_in_required")
                    result.put("message", "पहले Settings में On-device OCR Screen Reading को ON करें।")
                } else if (decision.risk == OperatorSafetyPolicy.Risk.BLOCK) {
                    result.put("status", "blocked")
                    result.put("action", "sensitive_action_blocked")
                    result.put("message", decision.reason)
                } else if (decision.risk == OperatorSafetyPolicy.Risk.CONFIRM && !confirmed) {
                    result.put("status", "confirmation_required")
                    result.put("action", "waiting_for_user_confirmation")
                    result.put("message", "इस OCR target पर tap करने से पहले उपयोगकर्ता की स्पष्ट पुष्टि लें।")
                } else {
                    val targets = DeviceAccessibilityService.captureOcrTargets().orEmpty()
                    val exact = targets.filter { !it.sensitive && it.text.equals(text, true) }
                    val matches = if (exact.isNotEmpty()) exact else targets.filter { !it.sensitive && it.text.contains(text, true) }
                    val tapped = if (text.isNotBlank() && matches.size == 1) {
                        DeviceAccessibilityService.remoteTap(matches.single().centerX, matches.single().centerY)
                    } else false
                    result.put("status", if (tapped) "success" else "error")
                    result.put("action", if (tapped) "ocr_target_tapped" else "ocr_target_missing_or_ambiguous")
                    result.put("message", if (tapped) "Unique OCR target tapped; inspect the screen again to verify the result." else "OCR target was not unique or could not be tapped. Ask the user to clarify.")
                }
            }

            "type_text" -> {
                val text = args.optString("text", "")
                val typed = DeviceAccessibilityService.fillFocusedField(text)
                result.put("status", if (typed) "success" else "error")
                result.put("action", if (typed) "typed" else "field_missing_or_sensitive")
                result.put("message", if (typed) "Text entered into the focused non-sensitive field." else "No safe focused field found. Password, OTP, PIN and sensitive fields are blocked.")
            }

            "scroll_screen" -> {
                val direction = args.optString("direction", "forward").lowercase()
                val scrolled = when (direction) {
                    "backward", "up" -> DeviceAccessibilityService.scrollBackward()
                    "forward", "down" -> DeviceAccessibilityService.scrollForward()
                    else -> false
                }
                result.put("status", if (scrolled) "success" else "error")
                result.put("action", if (scrolled) "scrolled" else "no_scrollable_target")
            }

            "swipe_screen" -> {
                val direction = args.optString("direction", "").lowercase()
                val points = when (direction) {
                    "up" -> floatArrayOf(0.50f, 0.78f, 0.50f, 0.28f)
                    "down" -> floatArrayOf(0.50f, 0.28f, 0.50f, 0.78f)
                    "left" -> floatArrayOf(0.82f, 0.50f, 0.18f, 0.50f)
                    "right" -> floatArrayOf(0.18f, 0.50f, 0.82f, 0.50f)
                    else -> null
                }
                val swiped = points?.let { DeviceAccessibilityService.remoteSwipe(it[0], it[1], it[2], it[3]) } ?: false
                result.put("status", if (swiped) "success" else "error")
                result.put("action", if (swiped) "swipe_dispatched" else "invalid_direction_or_accessibility_off")
            }

            "go_back" -> {
                val ok = DeviceAccessibilityService.goBack()
                result.put("status", if (ok) "success" else "error")
                result.put("action", if (ok) "done" else "accessibility_not_enabled")
            }

            "go_home" -> {
                val ok = DeviceAccessibilityService.goHome()
                result.put("status", if (ok) "success" else "error")
                result.put("action", if (ok) "done" else "accessibility_not_enabled")
            }

            "start_app_workflow_training" -> {
                val appName = args.optString("app_name", "").trim().take(120)
                val workflowName = args.optString("workflow_name", "").trim().take(120)
                if (appName.isBlank()) {
                    result.put("status", "error").put("action", "training_app_name_required")
                        .put("message", "जिस ऐप को सिखाना है उसका नाम बताइए।")
                } else {
                    withContext(Dispatchers.Main.immediate) {
                        val launch = android.content.Intent(context, `in`.shraddha.ai.operator.learning.AppTrainingActivity::class.java)
                            .putExtra("training_app_name", appName)
                            .putExtra("training_workflow_name", workflowName)
                        if (context !is android.app.Activity) launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(launch)
                    }
                    result.put("status", "needs_user_action").put("action", "app_training_lab_opened")
                        .put("app_name", appName).put("workflow_name", workflowName)
                        .put("message", "App Training Lab खुल गया है। अब target app खोलकर स्क्रीन और steps स्वयं चुनें; कोई background recording या action नहीं चल रहा।")
                }
            }

            "list_app_workflows" -> {
                val profiles = AppProfileStore(context).all()
                val array = JSONArray()
                profiles.forEach { profile ->
                    val workflows = JSONArray()
                    val resumable = JSONArray()
                    val checkpointStore = WorkflowCheckpointStore(context.applicationContext)
                    profile.workflows.forEach { (workflowName, steps) ->
                        workflows.put(workflowName)
                        checkpointStore.get(profile.packageName, workflowName)?.let { checkpoint ->
                            val valid = checkpoint.workflowHash == checkpointStore.fingerprint(steps) &&
                                checkpoint.totalSteps == steps.size &&
                                checkpoint.state in setOf("READY", "PAUSED", "WAITING_CONFIRMATION")
                            if (valid) resumable.put(JSONObject()
                                .put("workflow_name", workflowName)
                                .put("state", checkpoint.state)
                                .put("next_step", checkpoint.nextStep + 1)
                                .put("total_steps", checkpoint.totalSteps))
                        }
                    }
                    array.put(JSONObject()
                        .put("app_name", profile.displayName)
                        .put("package_name", profile.packageName)
                        .put("workflows", workflows)
                        .put("resumable_checkpoints", resumable))
                }
                result.put("status", "success")
                result.put("profiles", array)
                result.put("message", if (profiles.isEmpty()) "No app workflows have been trained yet. Open Control Any App → App Training to teach one." else "Saved app workflows are listed.")
            }

            "run_app_workflow" -> {
                val appQuery = args.optString("app_name", "").trim()
                val workflowQuery = args.optString("workflow_name", "").trim()
                if (appQuery.isBlank() || workflowQuery.isBlank()) {
                    result.put("status", "error")
                    result.put("action", "app_and_workflow_required")
                    result.put("message", "Provide the trained app name and exact saved workflow name.")
                } else {
                    val profiles = AppProfileStore(context).all()
                    val appMatches = profiles.filter {
                        it.displayName.equals(appQuery, true) || it.packageName.equals(appQuery, true)
                    }.ifEmpty {
                        profiles.filter { it.displayName.contains(appQuery, true) }
                    }
                    if (appMatches.size != 1) {
                        result.put("status", "error")
                        result.put("action", if (appMatches.isEmpty()) "app_profile_not_found" else "app_profile_ambiguous")
                        result.put("message", if (appMatches.isEmpty()) "No trained profile for this app. Open Control Any App → App Training first." else "More than one trained app matches. Ask the user to specify the exact app name.")
                    } else {
                        val profile = appMatches.single()
                        val workflowMatches = profile.workflows.keys.filter { it.equals(workflowQuery, true) }
                        if (workflowMatches.size != 1) {
                            result.put("status", "error")
                            result.put("action", "workflow_not_found_or_ambiguous")
                            result.put("message", "No unique saved workflow matches that name. Ask the user to choose one from the saved workflow list.")
                        } else {
                            val workflowName = workflowMatches.single()
                            val values = linkedMapOf<String, String>()
                            val rawValues = runCatching { JSONObject(args.optString("values_json", "{}")) }.getOrNull()
                            if (rawValues != null) {
                                val keys = rawValues.keys()
                                var count = 0
                                while (keys.hasNext() && count < 30) {
                                    val key = keys.next().take(80)
                                    val value = rawValues.optString(key, "").take(2000)
                                    if (key.isNotBlank() && value.isNotBlank()) values[key] = value
                                    count++
                                }
                            }
                            val steps = profile.workflows[workflowName].orEmpty()
                            val blocked = steps.firstOrNull { step ->
                                val value = values[step.inputTemplate] ?: step.inputTemplate
                                OperatorSafetyPolicy.assess(step.action, step.targetLabel, value).risk == OperatorSafetyPolicy.Risk.BLOCK
                            }
                            val confirmed = args.optString("user_confirmed", "").equals("yes", true)
                            if (blocked != null) {
                                result.put("status", "blocked")
                                result.put("action", "sensitive_workflow_blocked")
                                result.put("message", "This workflow targets a protected password/OTP/PIN or sensitive field and cannot be automated.")
                            } else {
                                val runResult = withContext(Dispatchers.IO) {
                                    var detail = "Workflow did not complete."
                                    val ok = `in`.shraddha.ai.future.MainBrain.runLearnedWorkflow(
                                        context.applicationContext, profile, workflowName, values,
                                        confirmed, args.optBoolean("resume", false),
                                        withinMainBrainTask = withinMainBrainTask,
                                        onEvent = { event -> detail = "${event.state}: ${event.message}" }
                                    )
                                    ok to detail
                                }
                                val waitingForApproval = runResult.second.startsWith("WAITING_CONFIRMATION:")
                                result.put("status", when { runResult.first -> "success"; waitingForApproval -> "confirmation_required"; else -> "error" })
                                result.put("action", when { runResult.first -> "workflow_completed"; waitingForApproval -> "waiting_for_user_confirmation"; else -> "workflow_stopped" })
                                result.put("message", runResult.second)
                                result.put("app", profile.displayName)
                                result.put("workflow", workflowName)
                            }
                        }
                    }
                }
            }

            "execute_social_media_task" -> {
                val platform = args.optString("platform", "").trim().lowercase()
                val action = args.optString("action", "TEXT_POST").trim().uppercase()
                val mode = args.optString("mode", "DRAFT").trim().uppercase()
                val text = args.optString("text").ifBlank { args.optString("caption") }.trim()
                val validationError = SocialPublishApprovalPolicy.validate(platform, action, text)
                val maxLength = SocialPublishApprovalPolicy.maxCharacters(platform)
                when {
                    validationError != null -> {
                        result.put("status", "error")
                        result.put("action", if (maxLength == 0) "unsupported_social_platform_or_format" else "invalid_social_post")
                        result.put("platform", platform)
                        result.put("character_limit", maxLength)
                        result.put("message", validationError)
                    }
                    mode == "DRAFT" -> {
                        result.put("status", "draft")
                        result.put("action", "social_post_draft_ready")
                        result.put("platform", platform)
                        result.put("text_preview", text)
                        result.put("message", "Draft prepared only. Nothing was sent. Set mode=PUBLISH to request the exact-preview confirmation.")
                    }
                    mode != "PUBLISH" -> {
                        result.put("status", "error")
                        result.put("action", "invalid_social_publish_mode")
                        result.put("message", "mode must be DRAFT or PUBLISH.")
                    }
                    !SocialPublishApprovalPolicy.isApproved(
                        platform = platform,
                        exactText = text,
                        userConfirmed = args.optString("user_confirmed", "").equals("yes", true),
                        confirmedPlatform = args.optString("confirmed_platform", ""),
                        confirmedText = args.optString("confirmed_text", "")
                    ) -> {
                        result.put("status", "confirmation_required")
                        result.put("action", "social_publish_confirmation_required")
                        result.put("platform", platform)
                        result.put("text_preview", text)
                        result.put("message", "इस exact post को ${platform} पर प्रकाशित करने से पहले उपयोगकर्ता को पूरा preview दिखाएँ। केवल स्पष्ट अनुमति मिलने पर user_confirmed=yes, confirmed_platform और confirmed_text को इसी preview के अक्षरशः बराबर देकर दोबारा call करें। अभी कुछ प्रकाशित नहीं हुआ है।")
                    }
                    else -> {
                        val config = VoiceGatewaySettings.get(context)
                        if (config.baseUrl.isBlank() || config.gatewayToken.isBlank()) {
                            result.put("status", "error")
                            result.put("action", "social_backend_not_configured")
                            result.put("message", "पहले Settings में HTTPS backend URL और gateway token configure करें। Social platform credentials केवल backend environment में रखें।")
                        } else {
                            val response = publishSocialPost(config.baseUrl, config.gatewayToken, platform, text)
                            response.onSuccess { raw ->
                                val body = runCatching { JSONObject(raw) }.getOrNull()
                                if (body != null && body.optBoolean("ok") && body.optString("platform") == platform) {
                                    val postId = body.optString("postId").ifBlank { body.optString("messageId") }
                                    result.put("status", "success")
                                    result.put("action", "social_post_published")
                                    result.put("platform", platform)
                                    result.put("post_id", postId)
                                    result.put("message", "Post accepted by ${platform}. Reference: ${postId.ifBlank { "accepted" }}. Verify it on the platform.")
                                    runCatching { `in`.shraddha.ai.future.LocalAuditTrail(context).append("social_publish", platform, "User-confirmed text post") }
                                } else {
                                    result.put("status", "error")
                                    result.put("action", "social_publish_rejected")
                                    result.put("message", body?.optString("error")?.ifBlank { "Platform did not confirm publication." } ?: "Backend returned an unreadable publication response.")
                                }
                            }.onFailure {
                                result.put("status", "error")
                                result.put("action", "social_publish_failed")
                                result.put("message", "Publication failed: ${it.message ?: "backend or platform error"}. Check the platform before retrying to avoid duplicate posts.")
                            }
                        }
                    }
                }
            }

            "execute_whatsapp_task" -> {
                val action = args.optString("action", "").uppercase()
                if (action != "SEND_MESSAGE") {
                    result.put("status", "unsupported")
                    result.put("action", "whatsapp_action_not_implemented")
                    result.put("message", "Only SEND_MESSAGE draft preparation is supported. Reading/searching chats and chat management are not implemented.")
                } else {
                    val recipient = args.optString("phone_number").ifBlank { args.optString("contact_name") }.trim()
                    val message = args.optString("message").trim()
                    if (recipient.isBlank() || message.isBlank()) {
                        result.put("status", "error")
                        result.put("message", "A recipient and message body are required.")
                    } else {
                        val lookup = ContactResolver.lookup(context, recipient)
                        val number = when (lookup) {
                            is ContactLookupResult.Found -> lookup.phoneNumber
                            is ContactLookupResult.Ambiguous -> {
                                result.put("status", "needs_clarification")
                                result.put("action", "ambiguous_contact")
                                result.put("candidates", JSONArray().apply { lookup.candidates.forEach { put(it.first) } })
                                result.put("message", "कई contacts मिले। सही प्राप्तकर्ता का पूरा नाम बताइए; अभी संदेश नहीं भेजा गया।")
                                return result
                            }
                            ContactLookupResult.NoPermission -> if (ContactResolver.isDirectPhoneNumber(recipient)) recipient else ""
                            ContactLookupResult.NotFound -> if (ContactResolver.isDirectPhoneNumber(recipient)) recipient else ""
                        }
                        if (number.isBlank()) {
                            result.put("status", "error")
                            result.put("action", "recipient_not_found")
                            result.put("message", "Provide a full phone number or grant Contacts permission.")
                        } else if (!MessageApprovalPolicy.isValidE164(number) || message.length > 4000) {
                            result.put("status", "error").put("action", "invalid_message_request")
                                .put("message", "Recipient must be E.164 and message must be at most 4000 characters.")
                        } else {
                            if (openMessageReview(context, "whatsapp", number, message)) {
                                result.put("status", "review_required").put("action", "message_review_opened")
                                result.put("recipient", number)
                                result.put("message_preview", message)
                                result.put("message", "पूरा WhatsApp recipient और message review screen पर दिखाया गया है। अंतिम पुष्टि के बिना कोई संदेश नहीं भेजा जाएगा।")
                            } else {
                                result.put("status", "error").put("action", "message_review_unavailable")
                                result.put("message", "Message review screen नहीं खुल सकी; कोई WhatsApp संदेश नहीं भेजा गया।")
                            }
                        }
                    }
                }
            }

            "whatsapp_task_control" -> {
                result.put("status", "unsupported")
                result.put("action", "manual_confirmation_only")
                result.put("message", "Shraddha AI will not auto-send or auto-confirm messages. Review and send the draft inside WhatsApp.")
            }

            else -> {
                result.put("error", "Unknown tool: $toolName")
            }
        }

        return result
    }

    /** Opens the non-exported final review UI; model-supplied confirmation flags are never trusted. */
    private fun openMessageReview(context: Context, channel: String, recipient: String, message: String): Boolean =
        runCatching {
            context.startActivity(android.content.Intent(context, MessageReviewActivity::class.java).apply {
                putExtra(MessageReviewActivity.EXTRA_CHANNEL, channel)
                putExtra(MessageReviewActivity.EXTRA_RECIPIENT, recipient)
                putExtra(MessageReviewActivity.EXTRA_BODY, message)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.isSuccess

    private suspend fun publishSocialPost(baseUrl: String, gatewayToken: String, platform: String, exactText: String): Result<String> {
        val firebaseUser = FirebaseAuth.getInstance().currentUser
            ?: return Result.failure(IllegalStateException("Sign in to the authorized Firebase owner account before social publishing."))
        val firebaseIdToken = try {
            firebaseUser.getIdToken(false).await().token
                ?: throw IllegalStateException("Could not obtain Firebase owner authentication token.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return Result.failure(error)
        }
        return suspendCancellableCoroutine { continuation ->
            DeviceLinkManager.publishSocialPost(
                baseUrl, gatewayToken, platform, exactText,
                userConfirmed = true, confirmedPlatform = platform, confirmedText = exactText,
                firebaseIdToken = firebaseIdToken,
                onCall = { request -> continuation.invokeOnCancellation { request.cancel() } }
            ) { response ->
                if (continuation.isActive) continuation.resume(response)
            }
        }
    }


    private fun lookupContactWithFollowUp(context: Context, query: String): ContactLookupResult? {
        return when (val resolution = CommandFollowUpContextRuntime.resolve(query, CommandReferenceType.CONTACT)) {
            is CommandReferenceResolution.Resolved -> {
                val reference = resolution.reference
                when (val current = ContactResolver.lookup(context, reference.displayLabel)) {
                    is ContactLookupResult.Found ->
                        current.takeIf { it.phoneNumber == reference.stableId }
                            ?: ContactLookupResult.NotFound
                    else -> current
                }
            }
            CommandReferenceResolution.NoReferenceRequested -> {
                if (query.isBlank()) return ContactLookupResult.NotFound
                ContactResolver.lookup(context, query).also { found ->
                    if (found is ContactLookupResult.Found) {
                        CommandFollowUpContextRuntime.remember(
                            CommandReferenceType.CONTACT, found.phoneNumber, found.displayName
                        )
                    }
                }
            }
            CommandReferenceResolution.MissingOrExpired,
            CommandReferenceResolution.TypeMismatch -> null
        }
    }
}
