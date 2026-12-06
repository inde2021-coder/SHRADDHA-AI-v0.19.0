package com.Lia.assistant.ui.screens.devices

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Small, allow-listed Hindi/English command parser for the paired Windows companion. */
object PcCommandInterpreter {
    private val secretPattern = Regex("(?i)\\b(password|passcode|otp|one[- ]time (?:password|code|pin)|pin|cvv|cvc|security code|verification code|captcha|secret key|recovery phrase)\\b|पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|सत्यापन कोड|गुप्त कुंजी")

    private fun safeBrowserUrl(raw: String): String {
        val candidate = if (raw.contains("://")) raw else "https://$raw"
        val uri = runCatching { URI(candidate) }.getOrElse {
            throw IllegalArgumentException("सही public HTTPS website address दें।")
        }
        val host = uri.host?.lowercase()
        require(uri.scheme.equals("https", true) && !host.isNullOrBlank() &&
            uri.userInfo == null && uri.port in listOf(-1, 443)) {
            "केवल valid public HTTPS website खोल सकते हैं।"
        }
        require(
            host != "localhost" && !host.endsWith(".local") && !host.endsWith(".internal") &&
                !host.matches(Regex("\\d{1,3}(?:\\.\\d{1,3}){3}")) && !host.contains(":")
        ) {
            "Private या literal IP website address blocked है।"
        }
        val sensitiveKeys = setOf("token", "access_token", "refresh_token", "id_token", "api_key",
            "apikey", "client_secret", "secret", "password", "passcode", "otp", "code",
            "auth", "authorization", "session", "sessionid", "signature", "sig")
        val queryKeys = (uri.rawQuery.orEmpty() + "&" + uri.rawFragment.orEmpty())
            .split("&").filter { it.isNotBlank() }
            .map { URLDecoder.decode(it.substringBefore("="), StandardCharsets.UTF_8.name()).lowercase() }
        require(queryKeys.none { it in sensitiveKeys }) {
            "URL में credential/session parameter है। Website को बिना token के खोलकर manually sign in करें।"
        }
        require(!secretPattern.containsMatchIn(uri.toString())) {
            "Website URL में sensitive जानकारी हो सकती है।"
        }
        return uri.toASCIIString()
    }

    private fun browserWorkspace(url: String) =
        JSONObject().put("kind", "browser_open").put("url", safeBrowserUrl(url))

    /**
     * Parse a short Windows workflow into individually allow-listed actions.
     * The caller must await each authenticated result before dispatching the next step.
     */
    fun parsePlan(input: String, maxSteps: Int = 32): Result<List<JSONObject>> = runCatching {
        val raw = input.trim()
        require(raw.isNotBlank()) { "पहले PC command लिखें या बोलें।" }
        require(raw.length <= 8500) { "Workflow command बहुत लंबा है।" }
        require(maxSteps in 1..32) { "Workflow में अधिकतम 32 चरण हो सकते हैं।" }
        val parts = Regex(
            "\\s*(?:\\band\\s+then\\b|\\bthen\\b|;|और फिर|इसके बाद|फिर)\\s*",
            RegexOption.IGNORE_CASE
        ).split(raw)
        require(parts.size in 1..maxSteps && parts.all { it.isNotBlank() }) {
            "PC workflow में 1 से $maxSteps स्पष्ट चरण दें।"
        }
        val actions = parts.map { part ->
            parse(part).getOrElse { throw IllegalArgumentException(it.message ?: "PC command समझ नहीं आया।") }
        }
        val fingerprints = actions.map { it.toString() }
        require(fingerprints.size == fingerprints.toSet().size) {
            "एक ही PC action दोहराया गया है; duplicate side effect रोक दिया गया।"
        }
        actions
    }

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
        val webSearch = Regex("^(?:search(?: the web)? for|google|वेब पर खोजो|गूगल पर खोजो|खोजो|ढूंढो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)
        val openWebsite = Regex("^(?:open website|open url|go to|visit|website kholo|वेबसाइट खोलो|इस वेबसाइट पर जाओ|ब्राउज़र में खोलो|browser me kholo|browser mein kholo)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)
        when {
            webSearch != null -> {
                val query = webSearch.groupValues[1].trim()
                require(query.isNotBlank() && query.length <= 300 && !secretPattern.containsMatchIn(query)) {
                    "Search query खाली, बहुत लंबी या sensitive है।"
                }
                val url = "https://www.google.com/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8.name())
                browserWorkspace(url)
            }
            openWebsite != null -> browserWorkspace(openWebsite.groupValues[1].trim().trimEnd('.', ',', ';'))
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
            Regex("^(?:list files|show files|फ़ाइलें दिखाओ|फाइलें दिखाओ)(?: in)?\\s+(Documents|Downloads|Desktop)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val folder = Regex("^(?:list files|show files|फ़ाइलें दिखाओ|फाइलें दिखाओ)(?: in)?\\s+(Documents|Downloads|Desktop)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[1]
                JSONObject().put("kind", "file_list").put("path", folder)
            }
            Regex("^(?:read document|read file|दस्तावेज़ पढ़ो|दस्तावेज पढ़ो|फ़ाइल पढ़ो|फाइल पढ़ो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val path = Regex("^(?:read document|read file|दस्तावेज़ पढ़ो|दस्तावेज पढ़ो|फ़ाइल पढ़ो|फाइल पढ़ो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[1].trim()
                require(path.length <= 260 && path.matches(Regex("(?:Documents|Downloads|Desktop)/[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*")) && path.split("/").none { it == "." || it == ".." }) {
                    "Documents, Downloads या Desktop के अंदर relative text document path दें।"
                }
                JSONObject().put("kind", "file_read").put("path", path)
            }
            Regex("^(?:create document|new document|दस्तावेज़ बनाओ|दस्तावेज बनाओ)\\s+(.+?)\\s+content\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^(?:create document|new document|दस्तावेज़ बनाओ|दस्तावेज बनाओ)\\s+(.+?)\\s+content\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!
                val path = match.groupValues[1].trim()
                val content = safeWorkflowText(match.groupValues[2])
                require(path.length <= 260 && path.matches(Regex("(?:Documents|Downloads|Desktop)/[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*")) && path.split("/").none { it == "." || it == ".." }) {
                    "नई file के लिए Documents, Downloads या Desktop का relative path दें।"
                }
                JSONObject().put("kind", "file_write").put("path", path).put("content", content).put("overwrite", false)
            }
            Regex("^(?:open|visit|go to|खोलो|खोल|जाओ)\\s+(?:github\\s+)?(repository|repo|issues|pull requests|pulls|branches|actions)(?:\\s+(?:on|in|for)\\s+github)?$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val target = Regex("^(?:open|visit|go to|खोलो|खोल|जाओ)\\s+(?:github\\s+)?(repository|repo|issues|pull requests|pulls|branches|actions)(?:\\s+(?:on|in|for)\\s+github)?$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[1].lowercase()
                val base = "https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0"
                val url = when (target) {
                    "issues" -> "$base/issues"
                    "pull requests", "pulls" -> "$base/pulls"
                    "branches" -> "$base/branches"
                    "actions" -> "$base/actions"
                    else -> base
                }
                JSONObject().put("kind", "browser_open").put("url", url)
            }
            Regex("^(?:open|visit|go to|खोलो|खोल|जाओ)\\s+(?:website\\s+)?(github|github\\.com|vercel|vercel\\.com)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val name = Regex("^(?:open|visit|go to|खोलो|खोल|जाओ)\\s+(?:website\\s+)?(github|github\\.com|vercel|vercel\\.com)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[1].lowercase()
                val url = if (name.startsWith("github")) "https://github.com" else "https://vercel.com/dashboard"
                JSONObject().put("kind", "browser_open").put("url", url)
            }
            lower in setOf("vercel dashboard खोलो", "vercel projects खोलो", "open vercel dashboard", "open vercel projects", "vercel deployment dashboard खोलो") ->
                JSONObject().put("kind", "browser_open").put("url", "https://vercel.com/dashboard")
            lower in setOf("github kholo", "github खोलो") ->
                JSONObject().put("kind", "browser_open").put("url", "https://github.com")
            lower in setOf("github repo खोलो", "github repository खोलो", "repository खोलो", "repo खोलो", "open my github repo", "open shraddha ai repository") ->
                JSONObject().put("kind", "browser_open").put("url", "https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0")
            lower in setOf("github issues खोलो", "issues खोलो", "open github issues") ->
                JSONObject().put("kind", "browser_open").put("url", "https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0/issues")
            lower in setOf("github pull requests खोलो", "pull requests खोलो", "open github pull requests", "prs खोलो") ->
                JSONObject().put("kind", "browser_open").put("url", "https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0/pulls")
            lower in setOf("github branches खोलो", "branches खोलो", "open github branches") ->
                JSONObject().put("kind", "browser_open").put("url", "https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0/branches")
            lower in setOf("github actions खोलो", "actions खोलो", "open github actions", "workflow runs खोलो") ->
                JSONObject().put("kind", "browser_open").put("url", "https://github.com/inde2021-coder/SHRADDHA-AI-v0.19.0/actions")
            Regex("^(?:fill field|enter in field)\\s+(.+?)\\s+with\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^(?:fill field|enter in field)\\s+(.+?)\\s+with\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!
                val label = safeWorkflowText(match.groupValues[1])
                val value = safeWorkflowText(match.groupValues[2])
                require(label.length <= 100 && value.length <= 2000) { "Field label या value बहुत लंबा है।" }
                JSONObject().put("kind", "browser_fill").put("label", label).put("value", value)
            }
            Regex("^फील्ड\\s+(.+?)\\s+में\\s+(.+?)\\s+भरो$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^फील्ड\\s+(.+?)\\s+में\\s+(.+?)\\s+भरो$", RegexOption.IGNORE_CASE).find(command)!!
                val label = safeWorkflowText(match.groupValues[1])
                val value = safeWorkflowText(match.groupValues[2])
                require(label.length <= 100 && value.length <= 2000) { "Field label या value बहुत लंबा है।" }
                JSONObject().put("kind", "browser_fill").put("label", label).put("value", value)
            }
            Regex("^(?:select|set)\\s+(?:dropdown|combobox)\\s+(.+?)\\s+(?:to|as)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^(?:select|set)\\s+(?:dropdown|combobox)\\s+(.+?)\\s+(?:to|as)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!
                val label = safeWorkflowText(match.groupValues[1])
                val choice = safeWorkflowText(match.groupValues[2])
                require(label.length <= 100 && choice.length <= 120) { "Dropdown label या option बहुत लंबा है।" }
                JSONObject().put("kind", "browser_choice").put("control", "dropdown").put("label", label).put("choice", choice)
            }
            Regex("^(check|uncheck)\\s+(?:checkbox\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^(check|uncheck)\\s+(?:checkbox\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(command)!!
                val label = safeWorkflowText(match.groupValues[2])
                require(label.length <= 100) { "Checkbox label बहुत लंबा है।" }
                JSONObject().put("kind", "browser_choice").put("control", "checkbox").put("label", label)
                    .put("choice", if (match.groupValues[1].equals("check", true)) "check" else "uncheck")
            }
            Regex("^select\\s+radio\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val label = safeWorkflowText(Regex("^select\\s+radio\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[1])
                require(label.length <= 100) { "Radio label बहुत लंबा है।" }
                JSONObject().put("kind", "browser_choice").put("control", "radio").put("label", label).put("choice", "select")
            }
            Regex("^dropdown\\s+(.+?)\\s+में\\s+(.+?)\\s+चुनो$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^dropdown\\s+(.+?)\\s+में\\s+(.+?)\\s+चुनो$", RegexOption.IGNORE_CASE).find(command)!!
                val label = safeWorkflowText(match.groupValues[1])
                val choice = safeWorkflowText(match.groupValues[2])
                require(label.length <= 100 && choice.length <= 120) { "Dropdown label या option बहुत लंबा है।" }
                JSONObject().put("kind", "browser_choice").put("control", "dropdown").put("label", label).put("choice", choice)
            }
            Regex("^checkbox\\s+(.+?)\\s+(चेक करो|चालू करो|अनचेक करो|बंद करो)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^checkbox\\s+(.+?)\\s+(चेक करो|चालू करो|अनचेक करो|बंद करो)$", RegexOption.IGNORE_CASE).find(command)!!
                val label = safeWorkflowText(match.groupValues[1])
                require(label.length <= 100) { "Checkbox label बहुत लंबा है।" }
                val enabled = match.groupValues[2] in setOf("चेक करो", "चालू करो")
                JSONObject().put("kind", "browser_choice").put("control", "checkbox").put("label", label)
                    .put("choice", if (enabled) "check" else "uncheck")
            }
            Regex("^radio\\s+(.+?)\\s+चुनो$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val label = safeWorkflowText(Regex("^radio\\s+(.+?)\\s+चुनो$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[1])
                require(label.length <= 100) { "Radio label बहुत लंबा है।" }
                JSONObject().put("kind", "browser_choice").put("control", "radio").put("label", label).put("choice", "select")
            }
            Regex("^(?:extract|find|निकालो|खोजकर निकालो)\\s+(price|date|contact|links|headings|summary)(?:\\s+(?:from|on)\\s+(?:this\\s+)?page)?$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val topic = Regex("^(?:extract|find|निकालो|खोजकर निकालो)\\s+(price|date|contact|links|headings|summary)(?:\\s+(?:from|on)\\s+(?:this\\s+)?page)?$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[1].lowercase()
                JSONObject().put("kind", "browser_extract").put("topics", org.json.JSONArray().put(topic))
            }
            lower in setOf("extract page details", "पेज से जानकारी निकालो", "इस पेज से कीमत तारीख और संपर्क निकालो") ->
                JSONObject().put("kind", "browser_extract").put("topics", org.json.JSONArray().put("price").put("date").put("contact"))
            lower in setOf("read page", "read current page", "inspect page", "पेज पढ़ो", "इस पेज को पढ़ो", "पेज की जानकारी निकालो", "वेबसाइट पढ़ो") ->
                JSONObject().put("kind", "ocr")
            lower in setOf("open website workspace", "open browser workspace", "website workspace खोलो", "browser workspace खोलो", "वेबसाइट वर्कस्पेस खोलो", "ब्राउज़र खोलो") ->
                JSONObject().put("kind", "browser_open").put("url", "https://github.com")
            lower in akkpsModules -> JSONObject().put("kind", "akkps_module").put("module", akkpsModules.getValue(lower))
            lower in setOf("open akkps", "open terramark", "akkps खोलो", "टेरामार्क खोलो") ->
                JSONObject().put("kind", "akkps_open")
            lower in setOf("open akkps runner", "akkps runner खोलो", "runner खोलो") ->
                JSONObject().put("kind", "akkps_runner")
            lower in setOf("inspect akkps", "inspect runner", "akkps जांचो", "runner जांचो") ->
                JSONObject().put("kind", "akkps_inspect")
            lower in setOf("home", "desktop", "show desktop", "देस्कटॉप दिखाओ", "डेस्कटॉप दिखाओ", "होम") ->
                JSONObject().put("kind", "home")
            lower in setOf("back", "go back", "पीछे जाओ", "वापस जाओ") ->
                JSONObject().put("kind", "back")
            lower in setOf("scroll up", "ऊपर स्क्रॉल", "ऊपर scroll करो", "ऊपर स्क्रोल करो") ->
                JSONObject().put("kind", "scroll").put("amount", 5)
            lower in setOf("scroll down", "नीचे स्क्रॉल", "नीचे scroll करो", "नीचे स्क्रोल करो") ->
                JSONObject().put("kind", "scroll").put("amount", -5)
            Regex("^(?:drag|खींचो|ड्रैग करो)\\s+(?:from\\s+)?(\\d{1,3})[,\\s]+(\\d{1,3})\\s+(?:to|तक|से)\\s+(\\d{1,3})[,\\s]+(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^(?:drag|खींचो|ड्रैग करो)\\s+(?:from\\s+)?(\\d{1,3})[,\\s]+(\\d{1,3})\\s+(?:to|तक|से)\\s+(\\d{1,3})[,\\s]+(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command)!!
                val points = (1..4).map { match.groupValues[it].toInt() }
                require(points.all { it in 0..100 }) { "Drag coordinates प्रतिशत में 0 से 100 के बीच दें।" }
                JSONObject().put("kind", "swipe")
                    .put("x1", points[0] / 100.0).put("y1", points[1] / 100.0)
                    .put("x2", points[2] / 100.0).put("y2", points[3] / 100.0)
            }
            Regex("^(double click|right click|डबल क्लिक|राइट क्लिक)\\s+(?:at\\s+)?(\\d{1,3})[,\\s]+(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^(double click|right click|डबल क्लिक|राइट क्लिक)\\s+(?:at\\s+)?(\\d{1,3})[,\\s]+(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command)!!
                val x = match.groupValues[2].toInt()
                val y = match.groupValues[3].toInt()
                require(x in 0..100 && y in 0..100) { "PC screen coordinates प्रतिशत में 0 से 100 के बीच दें।" }
                val kind = if (match.groupValues[1].lowercase() in setOf("right click", "राइट क्लिक")) "right_click" else "double_click"
                JSONObject().put("kind", kind).put("x", x / 100.0).put("y", y / 100.0)
            }
            lower in setOf("hardware status", "pc status", "कंप्यूटर की स्थिति") ->
                JSONObject().put("kind", "hardware_status")
            Regex("^(copy|move) file\\s+(.+?)\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null ||
                Regex("^फाइल\\s+(.+?)\\s+को\\s+(.+?)\\s+में\\s+(कॉपी करो|मूव करो)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val english = Regex("^(copy|move) file\\s+(.+?)\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)
                val hindi = Regex("^फाइल\\s+(.+?)\\s+को\\s+(.+?)\\s+में\\s+(कॉपी करो|मूव करो)$", RegexOption.IGNORE_CASE).find(command)
                val operation = if (english != null) english.groupValues[1].lowercase() else if (hindi!!.groupValues[3] == "मूव करो") "move" else "copy"
                val source = safeWorkflowText(english?.groupValues?.get(2) ?: hindi!!.groupValues[1])
                val destination = safeWorkflowText(english?.groupValues?.get(3) ?: hindi!!.groupValues[2])
                val scopedFile = Regex("(?:Documents|Downloads|Desktop)/[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*")
                require(source.length <= 260 && destination.length <= 260 &&
                    scopedFile.matches(source) && scopedFile.matches(destination) &&
                    source.split("/").none { it == "." || it == ".." } &&
                    destination.split("/").none { it == "." || it == ".." }) {
                    "Copy/move के लिए Documents, Downloads या Desktop के अंदर exact relative file paths दें।"
                }
                JSONObject().put("kind", "file_manage").put("operation", operation)
                    .put("path", source).put("destination", destination)
            }
            Regex("^(open file|file open|फ़ाइल खोलो|फाइल खोलो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val path = Regex("^(open file|file open|फ़ाइल खोलो|फाइल खोलो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].trim()
                require(path.length <= 260 && path.matches(Regex("[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*")) && path.split("/").none { it == "." || it == ".." }) {
                    "Documents, Downloads या Desktop के अंदर relative file path दें।"
                }
                JSONObject().put("kind", "file_open").put("path", path)
            }
            Regex("^(open folder|open directory|फ़ोल्डर खोलो|फोल्डर खोलो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val path = Regex("^(open folder|open directory|फ़ोल्डर खोलो|फोल्डर खोलो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].trim()
                require(path.length <= 260 && path.matches(Regex("[A-Za-z0-9 _.-]+(?:/[A-Za-z0-9 _.-]+)*")) && path.split("/").none { it == "." || it == ".." }) {
                    "Documents, Downloads या Desktop के अंदर relative folder path दें।"
                }
                JSONObject().put("kind", "folder_open").put("path", path)
            }
            Regex("^(open|launch|खोलो|खोल)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val app = Regex("^(open|launch|खोलो|खोल)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].trim()
                require(app.length <= 80 && !app.contains(Regex("[\\\\/:]")) && !app.contains("..")) { "App name मान्य नहीं है।" }
                JSONObject().put("kind", "open_app").put("appName", app)
            }
            Regex("^(type|enter text|लिखो|टाइप करो|टाइप)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val text = Regex("^(type|enter text|लिखो|टाइप करो|टाइप)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2]
                require(text.length <= 500 && !secretPattern.containsMatchIn(text)) { "Password, OTP या निजी सुरक्षा जानकारी टाइप नहीं की जा सकती।" }
                JSONObject().put("kind", "type").put("text", text)
            }
            Regex("^(volume|आवाज़|आवाज)\\s*(?:to|पर)?\\s*(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val value = Regex("^(volume|आवाज़|आवाज)\\s*(?:to|पर)?\\s*(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].toInt()
                require(value in 0..100) { "Volume 0 से 100 के बीच रखें।" }
                JSONObject().put("kind", "system_control").put("command", "set_volume").put("value", value)
            }
            Regex("^(brightness|चमक)\\s*(?:to|पर)?\\s*(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val value = Regex("^(brightness|चमक)\\s*(?:to|पर)?\\s*(\\d{1,3})$", RegexOption.IGNORE_CASE).find(command)!!.groupValues[2].toInt()
                require(value in 0..100) { "Brightness 0 से 100 के बीच रखें।" }
                JSONObject().put("kind", "system_control").put("command", "set_brightness").put("value", value)
            }
            lower in setOf("read screen", "screen ocr", "ocr", "स्क्रीन पढ़ो", "स्क्रीन का टेक्स्ट पढ़ो", "स्क्रीन से टेक्स्ट निकालो") ->
                JSONObject().put("kind", "ocr")
            Regex("^(?:drag text|ड्रैग टेक्स्ट|टेक्स्ट खींचो)\\s+(.+?)\\s+(?:to|पर|तक)\\s+(?:text\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^(?:drag text|ड्रैग टेक्स्ट|टेक्स्ट खींचो)\\s+(.+?)\\s+(?:to|पर|तक)\\s+(?:text\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(command)!!
                val source = safeWorkflowText(match.groupValues[1])
                val target = safeWorkflowText(match.groupValues[2])
                require(source.length <= 100 && target.length <= 100 && !source.equals(target, true)) {
                    "Drag source और target अलग-अलग तथा 1-100 characters के होने चाहिए।"
                }
                JSONObject().put("kind", "ocr_drag").put("source_label", source).put("target_label", target)
            }
            Regex("^(double click text|right click text|डबल क्लिक टेक्स्ट|राइट क्लिक टेक्स्ट|टेक्स्ट पर डबल क्लिक करो|टेक्स्ट पर राइट क्लिक करो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command) != null -> {
                val match = Regex("^(double click text|right click text|डबल क्लिक टेक्स्ट|राइट क्लिक टेक्स्ट|टेक्स्ट पर डबल क्लिक करो|टेक्स्ट पर राइट क्लिक करो)\\s+(.+)$", RegexOption.IGNORE_CASE).find(command)!!
                val label = safeWorkflowText(match.groupValues[2])
                require(label.length <= 100) { "Visible text label 1 से 100 characters तक होना चाहिए।" }
                val kind = if (match.groupValues[1].lowercase() in setOf("right click text", "राइट क्लिक टेक्स्ट", "टेक्स्ट पर राइट क्लिक करो")) "ocr_right_click" else "ocr_double_click"
                JSONObject().put("kind", kind).put("label", label)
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
            lower in setOf("alt tab", "press alt tab", "switch window", "विंडो बदलो") ->
                JSONObject().put("kind", "key_press").put("chord", "alt+tab")
            else -> error("Command समझ नहीं आया। उदाहरण: Open AKKPS, Open AKKPS Runner, Inspect AKKPS, Open Notepad, desktop, scroll down।")
        }
    }
}
