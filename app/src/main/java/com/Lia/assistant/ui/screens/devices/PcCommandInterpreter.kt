package com.Lia.assistant.ui.screens.devices

import org.json.JSONObject

/** Small, allow-listed Hindi/English command parser for the paired Windows companion. */
object PcCommandInterpreter {
    private val secretPattern = Regex("(?i)\\b(password|passcode|otp|one[- ]time (?:password|code|pin)|pin|cvv|cvc|security code|verification code|captcha|secret key|recovery phrase)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी")

    fun parse(input: String): Result<JSONObject> = runCatching {
        val rawCommand = input.trim()
        val command = rawCommand.replace(Regex("\\s+"), " ")
        require(command.isNotBlank()) { "पहले command लिखें या बोलें।" }
        require(rawCommand.length <= 8500) { "Command बहुत लंबा है।" }
        val lower = command.lowercase()
        fun safeWorkflowText(value: String): String {
            val text = value.trim()
            require(text.isNotBlank() && !secretPattern.containsMatchIn(text)) {
                "Credential, OTP, PIN या CAPTCHA सामग्री remote AKKPS command में नहीं भेजी जा सकती।"
            }
            return text
        }

        val akkpsModules = mapOf(
            "open akkps farmers" to "farmers", "open akkps farmer" to "farmers",
            "open akkps plots" to "plots", "open akkps plot" to "plots",
            "open akkps awd reports" to "awd reports", "open akkps profile" to "profile",
            "open akkps data sync" to "data sync", "akkps किसान खोलो" to "farmers",
            "akkps प्लॉट खोलो" to "plots", "akkps एडब्ल्यूडी रिपोर्ट खोलो" to "awd reports"
        )

        val workflowMatch = Regex("^akkps (?:map inspect|inspect map)$", RegexOption.IGNORE_CASE).matches(command)
        val workflowVerify = Regex("^akkps (?:map verify|verify map)$", RegexOption.IGNORE_CASE).matches(command)
        val awdAdd = Regex("^akkps awd add (.+?)\\s*\\|\\s*(.+)$", RegexOption.IGNORE_CASE).find(command)
        val awdAddNatural = Regex("^akkps awd add (.+?)\\s+(?:button|with add button)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)
        val awdFill = Regex("^akkps awd fill (\\{.*})$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(rawCommand)
        val autocomplete = Regex("^akkps autocomplete (.+?)\\s*\\|\\s*(.+?)\\s*\\|\\s*(.+)$", RegexOption.IGNORE_CASE).find(command)
        val autocompleteNatural = Regex("^akkps autocomplete (.+?)\\s+search\\s+(.+?)\\s+(?:choose|select)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)
        val mapTool = Regex("^akkps map (draw|edit) (.+)$", RegexOption.IGNORE_CASE).find(command)
        val docAttach = Regex("^akkps document attach (.+)$", RegexOption.IGNORE_CASE).find(command)
        val docUpload = Regex("^akkps document upload (.+)$", RegexOption.IGNORE_CASE).find(command)
        val kmlAttach = Regex("^akkps boundary attach (.+)$", RegexOption.IGNORE_CASE).find(command)
        val kmlUpload = Regex("^akkps boundary upload (.+)$", RegexOption.IGNORE_CASE).find(command)
        val kmlReopen = Regex("^akkps boundary reopen ([A-Za-z0-9_-]{1,120})$", RegexOption.IGNORE_CASE).find(command)
        val naturalOpenApp = Regex("^(.+?)\\s+(?:app\\s+)?(?:kholo|kholna|khol\\s+do|chalu\\s+karo|open\\s+karo|start\\s+karo|खोलो|खोलना|खोल\\s+दो|चालू\\s+करो)$", RegexOption.IGNORE_CASE).find(command)
        val naturalOpenFile = Regex("^(downloads?|documents?|desktop|pictures?|डाउनलोड|दस्तावेज़|दस्तावेज|डेस्कटॉप|तस्वीरें)\\s+(?:mein|me|में|से|from)\\s+(.+?)\\s+(?:kholo|khol\\s+do|open\\s+karo|खोलो|खोल\\s+दो)$", RegexOption.IGNORE_CASE).find(command)
        val naturalOpenFolder = Regex("^(.+?)\\s+(?:folder|directory|फोल्डर|फ़ोल्डर)\\s+(?:kholo|khol\\s+do|खोलो|खोल\\s+दो)$", RegexOption.IGNORE_CASE).find(command)
        val naturalType = Regex("^(.+?)\\s+(?:likh\\s+do|type\\s+karo|type\\s+kar\\s+do|लिख\\s+दो|टाइप\\s+करो|टाइप\\s+कर\\s+दो)$", RegexOption.IGNORE_CASE).find(command)
        val naturalClick = Regex("^(.+?)\\s+(?:button\\s+dabao|par\\s+click\\s+karo|दबाओ|पर\\s+क्लिक\\s+करो)$", RegexOption.IGNORE_CASE).find(command)
        val naturalVolume = Regex("^(?:volume|आवाज़|आवाज)\\s+(\\d{1,3})\\s+(?:kar\\s+do|कर\\s+दो)$", RegexOption.IGNORE_CASE).find(command)
        val naturalBrightness = Regex("^(?:brightness|चमक)\\s+(\\d{1,3})\\s+(?:kar\\s+do|कर\\s+दो)$", RegexOption.IGNORE_CASE).find(command)
        val websiteWorkflowCommand = when {
            Regex("^(?:website|browser)\\\\s+(?:start|open browser|read|inspect)$", RegexOption.IGNORE_CASE).matches(command) -> command
            Regex("^(?:website|browser)\\\\s+(?:open|go to)\\\\s+(.+)$", RegexOption.IGNORE_CASE).matches(command) -> command
            Regex("^(?:website|page)\\\\s+click\\\\s+(.+)$", RegexOption.IGNORE_CASE).matches(command) -> command
            Regex("^वेबसाइट खोलो\\\\s+(.+)$", RegexOption.IGNORE_CASE).matches(command) -> "website open " + command.substringAfter("वेबसाइट खोलो").trim()
            Regex("^(?:ब्राउज़र खोलो|वेबसाइट शुरू करो)$", RegexOption.IGNORE_CASE).matches(command) -> "website start"
            Regex("^(?:पेज पढ़ो|वेबसाइट पढ़ो|वेबसाइट जांचो)$", RegexOption.IGNORE_CASE).matches(command) -> "website read"
            Regex("^वेबसाइट बटन दबाओ\\\\s+(.+)$", RegexOption.IGNORE_CASE).matches(command) -> "website click " + command.substringAfter("वेबसाइट बटन दबाओ").trim()
            else -> null
        }
        val windowsFileWorkflow = Regex("^(?:windows file workflow|file workflow|फाइल का काम|फ़ाइल का काम)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)
        val directWindowsFileCommand = Regex(
            "^(?:read file|read document|inspect document|create file|write file|create folder|make folder|copy file|move file|rename file|फाइल पढ़ो|फ़ाइल पढ़ो|दस्तावेज पढ़ो|दस्तावेज़ पढ़ो|फाइल बनाओ|फ़ाइल बनाओ|फोल्डर बनाओ|फ़ोल्डर बनाओ|कॉपी करो|कॉपी|फाइल का नाम बदलो|फ़ाइल का नाम बदलो)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(command) ?: Regex(
            "^(?:read|inspect)\\s+(.+\\.(?:txt|md|csv|json|log|pdf|docx|xlsx))$",
            RegexOption.IGNORE_CASE
        ).find(command)
        when {
            websiteWorkflowCommand != null -> {
                require(websiteWorkflowCommand.length in 1..1200 && !secretPattern.containsMatchIn(websiteWorkflowCommand)) {
                    "Website command में credential/OTP/PIN नहीं होना चाहिए और command 1200 अक्षरों तक रखें।"
                }
                JSONObject().put("kind", "website_workflow").put("command", websiteWorkflowCommand)
            }

            windowsFileWorkflow != null || directWindowsFileCommand != null -> {
                val instruction = (windowsFileWorkflow?.groupValues?.get(1) ?: command).trim()
                require(instruction.length in 1..1200 && !secretPattern.containsMatchIn(instruction)) {
                    "File workflow command में credential/OTP/PIN या असुरक्षित content है, या command बहुत लंबी है।"
                }
                JSONObject().put("kind", "windows_file_workflow").put("command", instruction)
            }

            workflowMatch -> JSONObject().put("kind", "akkps_workflow").put("operation", "inspect_map")
            workflowVerify -> JSONObject().put("kind", "akkps_workflow").put("operation", "verify_map_layers")
            awdAdd != null || awdAddNatural != null -> {
                val match = awdAdd ?: awdAddNatural!!
                JSONObject().put("kind", "akkps_workflow").put("operation", "add_awd_row")
                    .put("section", safeWorkflowText(match.groupValues[1])).put("button", safeWorkflowText(match.groupValues[2]))
            }
            awdFill != null -> {
                val values = JSONObject(awdFill.groupValues[1])
                require(values.length() in 1..30) { "AWD fill के लिए 1-30 field values दें।" }
                val keys = values.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = values.opt(key)
                    require(value is String && value.isNotBlank()) { "AWD values केवल non-empty text strings होनी चाहिए।" }
                    safeWorkflowText(key)
                    safeWorkflowText(value)
                }
                JSONObject().put("kind", "akkps_workflow").put("operation", "fill_awd_row").put("values", values)
            }
            autocomplete != null || autocompleteNatural != null -> {
                val match = autocomplete ?: autocompleteNatural!!
                JSONObject().put("kind", "akkps_workflow").put("operation", "autocomplete")
                    .put("field", safeWorkflowText(match.groupValues[1])).put("query", safeWorkflowText(match.groupValues[2]))
                    .put("option", safeWorkflowText(match.groupValues[3]))
            }
            mapTool != null -> JSONObject().put("kind", "akkps_workflow").put("operation", "activate_map_tool")
                .put("tool", mapTool.groupValues[1].lowercase()).put("button", safeWorkflowText(mapTool.groupValues[2]))
            docAttach != null -> JSONObject().put("kind", "akkps_workflow").put("operation", "attach_document").put("field", safeWorkflowText(docAttach.groupValues[1]))
            docUpload != null -> JSONObject().put("kind", "akkps_workflow").put("operation", "upload_document").put("button", safeWorkflowText(docUpload.groupValues[1]))
            kmlAttach != null -> JSONObject().put("kind", "akkps_workflow").put("operation", "attach_boundary_kml").put("field", safeWorkflowText(kmlAttach.groupValues[1]))
            kmlUpload != null -> JSONObject().put("kind", "akkps_workflow").put("operation", "upload_boundary_kml").put("button", safeWorkflowText(kmlUpload.groupValues[1]))
            kmlReopen != null -> JSONObject().put("kind", "akkps_workflow").put("operation", "reopen_plot_after_boundary_upload").put("record_id", kmlReopen.groupValues[1])
            lower in akkpsModules -> JSONObject().put("kind", "akkps_module").put("module", akkpsModules.getValue(lower))
            lower in setOf("open akkps", "open terramark", "akkps खोलो", "टेरामार्क खोलो") ->
                JSONObject().put("kind", "akkps_open")
            lower in setOf("open akkps runner", "akkps runner खोलो", "runner खोलो") ->
                JSONObject().put("kind", "akkps_runner")
            lower in setOf("inspect akkps", "inspect runner", "akkps जांचो", "runner जांचो") ->
                JSONObject().put("kind", "akkps_inspect")
            lower in setOf("home", "desktop", "show desktop", "desktop dikhao", "desktop dikha do", "home par jao", "देस्कटॉप दिखाओ", "डेस्कटॉप दिखाओ", "डेस्कटॉप दिखा दो", "डेस्कटॉप पर जाओ", "होम", "होम पर जाओ") ->
                JSONObject().put("kind", "home")
            lower in setOf("back", "go back", "wapas jao", "peechhe jao", "पीछे जाओ", "वापस जाओ", "वापस चलो") ->
                JSONObject().put("kind", "back")
            lower in setOf("scroll up", "upar scroll karo", "upar scroll", "ऊपर स्क्रॉल", "ऊपर scroll करो", "ऊपर स्क्रोल करो", "ऊपर स्क्रॉल करो") ->
                JSONObject().put("kind", "scroll").put("amount", 5)
            lower in setOf("scroll down", "neeche scroll karo", "neeche scroll", "नीचे स्क्रॉल", "नीचे scroll करो", "नीचे स्क्रोल करो", "नीचे स्क्रॉल करो") ->
                JSONObject().put("kind", "scroll").put("amount", -5)
            lower in setOf("hardware status", "pc status", "कंप्यूटर की स्थिति") ->
                JSONObject().put("kind", "hardware_status")
            naturalOpenFile != null -> {
                val folder = when (naturalOpenFile.groupValues[1].lowercase()) {
                    "downloads", "डाउनलोड" -> "Downloads"
                    "documents", "दस्तावेज", "दस्तावेज़" -> "Documents"
                    "desktop", "डेस्कटॉप" -> "Desktop"
                    else -> "Pictures"
                }
                val name = naturalOpenFile.groupValues[2].trim()
                val path = "$folder/$name"
                require(path.length <= 260 && path.matches(Regex("[A-Za-z0-9 _./-]+")) && path.split("/").none { it == "." || it == ".." }) {
                    "Documents, Downloads, Pictures या Desktop के अंदर relative file path दें।"
                }
                JSONObject().put("kind", "open_file").put("path", path)
            }
            Regex("^(open file|file open|फ़ाइल खोलो|फाइल खोलो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val path = Regex("^(open file|file open|फ़ाइल खोलो|फाइल खोलो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].trim()
                require(path.length <= 260 && path.matches(Regex("[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*")) && path.split("/").none { it == "." || it == ".." }) {
                    "Documents, Downloads या Desktop के अंदर relative file path दें।"
                }
                JSONObject().put("kind", "open_file").put("path", path)
            }
            naturalOpenFolder != null -> {
                val path = naturalOpenFolder.groupValues[1].trim()
                require(path.length <= 260 && path.matches(Regex("[A-Za-z0-9 _./-]+")) && path.split("/").none { it == "." || it == ".." }) {
                    "Documents, Downloads या Desktop के अंदर relative folder path दें।"
                }
                JSONObject().put("kind", "open_folder").put("path", path)
            }
            Regex("^(open folder|open directory|फ़ोल्डर खोलो|फोल्डर खोलो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val path = Regex("^(open folder|open directory|फ़ोल्डर खोलो|फोल्डर खोलो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].trim()
                require(path.length <= 260 && path.matches(Regex("[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*")) && path.split("/").none { it == "." || it == ".." }) {
                    "Documents, Downloads या Desktop के अंदर relative folder path दें।"
                }
                JSONObject().put("kind", "open_folder").put("path", path)
            }
            naturalOpenApp != null && naturalOpenFile == null && naturalOpenFolder == null && naturalOpenApp.groupValues[1].trim().lowercase() !in setOf("akkps", "terramark", "akkps runner", "runner") -> {
                val app = naturalOpenApp.groupValues[1].trim().removeSuffix(" app").trim()
                require(app.length <= 80 && !app.contains(Regex("[\\\\/:]")) && !app.contains("..")) { "App name मान्य नहीं है।" }
                JSONObject().put("kind", "open_app").put("appName", app)
            }
            Regex("^(open|launch|खोलो|खोल)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val app = Regex("^(open|launch|खोलो|खोल)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].trim()
                require(app.length <= 80 && !app.contains(Regex("[\\\\/:]")) && !app.contains("..")) { "App name मान्य नहीं है।" }
                JSONObject().put("kind", "open_app").put("appName", app)
            }
            naturalType != null -> {
                val text = naturalType.groupValues[1].trim()
                require(text.length <= 500 && !secretPattern.containsMatchIn(text)) { "Password, OTP या निजी सुरक्षा जानकारी टाइप नहीं की जा सकती।" }
                JSONObject().put("kind", "type").put("text", text)
            }
            Regex("^(type|enter text|लिखो|टाइप करो|टाइप)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val text = Regex("^(type|enter text|लिखो|टाइप करो|टाइप)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2]
                require(text.length <= 500 && !secretPattern.containsMatchIn(text)) { "Password, OTP या निजी सुरक्षा जानकारी टाइप नहीं की जा सकती।" }
                JSONObject().put("kind", "type").put("text", text)
            }
            Regex("^(volume|आवाज़|आवाज)\\s*(?:to|पर)?\\s*(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val value = Regex("^(volume|आवाज़|आवाज)\\s*(?:to|पर)?\\s*(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].toInt()
                require(value in 0..100) { "Volume 0 से 100 के बीच रखें।" }
                JSONObject().put("kind", "set_volume").put("percent", value)
            }
            naturalVolume != null -> {
                val value = naturalVolume.groupValues[1].toInt()
                require(value in 0..100) { "Volume 0 से 100 के बीच रखें।" }
                JSONObject().put("kind", "set_volume").put("percent", value)
            }
            naturalBrightness != null -> {
                val value = naturalBrightness.groupValues[1].toInt()
                require(value in 0..100) { "Brightness 0 से 100 के बीच रखें।" }
                JSONObject().put("kind", "set_brightness").put("percent", value)
            }
            Regex("^(brightness|चमक)\\s*(?:to|पर)?\\s*(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val value = Regex("^(brightness|चमक)\\s*(?:to|पर)?\\s*(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].toInt()
                require(value in 0..100) { "Brightness 0 से 100 के बीच रखें।" }
                JSONObject().put("kind", "set_brightness").put("percent", value)
            }
            lower in setOf("read screen", "read this screen", "screen ocr", "ocr", "screen padho", "page padho", "screen par kya hai", "स्क्रीन पढ़ो", "स्क्रीन पढ़ दो", "स्क्रीन का टेक्स्ट पढ़ो", "स्क्रीन से टेक्स्ट निकालो", "स्क्रीन पर क्या है") ->
                JSONObject().put("kind", "ocr")
            naturalClick != null -> {
                val label = naturalClick.groupValues[1].trim()
                require(label.isNotBlank() && label.length <= 120) { "Button text 1 से 120 characters तक होना चाहिए।" }
                JSONObject().put("kind", "click_text").put("text", label)
            }
            Regex("^(click text|click button|press button|बटन दबाओ|टेक्स्ट पर क्लिक करो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val label = Regex("^(click text|click button|press button|बटन दबाओ|टेक्स्ट पर क्लिक करो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].trim()
                require(label.isNotBlank() && label.length <= 120) { "Button text 1 से 120 characters तक होना चाहिए।" }
                JSONObject().put("kind", "click_text").put("text", label)
            }
            lower in setOf("enter", "press enter", "एंटर") ->
                JSONObject().put("kind", "key_press").put("chord", "enter")
            lower in setOf("escape", "esc", "press escape") ->
                JSONObject().put("kind", "key_press").put("chord", "escape")
            lower in setOf("alt tab", "switch window", "विंडो बदलो") ->
                JSONObject().put("kind", "key_press").put("chord", "alt+tab")
            else -> error("Command समझ नहीं आया। उदाहरण: Open AKKPS, Open AKKPS Runner, Inspect AKKPS, Open Notepad, desktop, scroll down।")
        }
    }
}
