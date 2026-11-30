package in.shraddha.ai.core.brain

import java.security.MessageDigest
import java.util.Locale

/**
 * Converts explicitly structured Windows/account requests into the small typed
 * capability vocabulary implemented by the Windows companion. Ambiguous requests
 * fail closed and ask one clarification; no arbitrary text is executed.
 */
object WindowsBrainPlanCompiler {
    data class Result(val plan: TaskPlan?, val clarification: String? = null)

    private data class Draft(
        val capability: String,
        val instruction: String,
        val outcome: String
    )

    fun compile(goal: String, source: TaskPlan): Result {
        val text = goal.trim()
        if (text.isBlank()) return Result(null, "कृपया Windows पर करवाने वाला काम बताइए।")
        val lower = text.lowercase(Locale.ROOT)
        if (listOf("do not send", "don't send", "do not publish", "don't publish", "do not submit", "don't submit",
                "do not open", "don't open", "मत भेज", "भेजना नहीं", "पोस्ट मत", "जमा मत", "मत खोलो", "खोलना नहीं").any(lower::contains)) {
            return Result(null, "निर्देश में इस कार्रवाई को न करने की बात है। कोई Windows या account action नहीं बनाया गया।")
        }
        val isInstagram = lower.contains("instagram") || lower.contains("इंस्टाग्राम")
        val drafts = when {
            lower.contains("whatsapp") || lower.contains("व्हाट्सएप") ->
                compileWhatsApp(text)
            isInstagram -> compileInstagram(text)
            lower.contains("email") || lower.contains("gmail") || lower.contains("ईमेल") ->
                compileEmail(text)
            lower.contains("browser") || lower.contains("website") || lower.contains("वेबसाइट") ||
                Regex("https://").containsMatchIn(text) -> compileBrowser(text)
            lower.contains("file") || lower.contains("folder") || lower.contains("pdf") ||
                lower.contains("docx") || lower.contains("xlsx") || lower.contains("pptx") ||
                lower.contains("फाइल") || lower.contains("फोल्डर") || lower.contains("दस्तावेज") -> compileFiles(text)
            else -> null
        } ?: return Result(null, when {
            isInstagram && (lower.contains("like") || lower.contains("लाइक")) ->
                "Instagram Graph API में arbitrary Like endpoint नहीं है। एक post/reel Like करने के लिए उसका पूरा URL दें; फिर visible authenticated Edge UI में Windows operator स्वयं click करके पुष्टि करेगा।"
            isInstagram && lower.contains("share") ->
                "दूसरे व्यक्ति की post को सीधे repost/share करने का Graph API action उपलब्ध नहीं है। अपने account पर story publish करने के लिए public HTTPS image_url और caption दें।"
            isInstagram && (lower.contains("comment") || lower.contains("कमेंट")) ->
                "Comment के लिए connected professional account का media_id या उसी account की post/reel URL और text दें। अन्य accounts की media पर Graph API comment की अनुमति नहीं हो सकती।"
            else ->
                "इस काम के लिए स्पष्ट target या structured details चाहिए। उदाहरण: WhatsApp to=+919876543210 और text: संदेश; Email में to/subject/body; Browser में url/target; Files में approved folder का relative path।"
        })

        if (drafts.isEmpty()) return Result(null, "निर्देश अधूरा है। कृपया प्राप्तकर्ता, URL, लक्ष्य या फाइल पथ स्पष्ट करें।")
        if (drafts.any { it.instruction.length > 2_000 || it.outcome.length > 1_000 }) {
            return Result(null, "इस सुरक्षित Android–Windows handoff में हर step instruction 2,000 और expected result 1,000 अक्षरों तक सीमित है। कृपया सामग्री को छोटे, अलग-अलग approved steps में बाँटें।")
        }
        val steps = drafts.mapIndexed { index, draft ->
            val stepId = sha256(source.id + "|" + draft.capability + "|" + index).take(20)
            TaskStep(
                id = stepId,
                capability = draft.capability,
                instruction = draft.instruction,
                dependsOn = if (index == 0) emptySet() else setOf(
                    sha256(source.id + "|" + drafts[index - 1].capability + "|" + (index - 1)).take(20)
                ),
                risk = RiskLevel.HIGH,
                approval = ApprovalPolicy.ASK_BEFORE_COMMIT,
                expectedOutcome = draft.outcome,
                idempotencyKey = if (index == 0) {
                    source.steps.firstOrNull()?.idempotencyKey ?: sha256(
                        source.userId + "|" + goal.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ") +
                            "|" + draft.capability + "|" + index
                    )
                } else sha256(
                    source.userId + "|" + goal.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ") +
                        "|" + draft.capability + "|" + index
                )
            )
        }
        return Result(source.copy(steps = steps, requiresClarification = false, clarification = null))
    }

    private fun compileWhatsApp(text: String): List<Draft>? {
        val lower = text.lowercase(Locale.ROOT)
        if (listOf("do not send", "don't send", "मत भेज", "भेजना नहीं").any(lower::contains)) return null
        val to = field(text, "to") ?: Regex("(?<!\\w)(\\+?[1-9][0-9]{7,14})(?!\\w)").find(text)?.groupValues?.get(1)
        val message = afterMarker(text, listOf("text:", "text=", "message:", "message=", "संदेश:", "मैसेज:")) ?: field(text, "text")
        if (to == null) return null
        val template = field(text, "template")
        if (template != null) {
            val language = field(text, "language") ?: "en_US"
            val params = field(text, "params") ?: ""
            return listOf(Draft(
                "whatsapp.send_template",
                "to=$to\ntemplate=$template\nlanguage=$language\nparams=$params",
                "WhatsApp approved template API message ID received; delivery receipt is separate."
            ))
        }
        if (message.isNullOrBlank()) return null
        return listOf(Draft("whatsapp.send_text", "to=$to\ntext=$message", "WhatsApp API message ID received; delivery receipt is separate."))
    }

    private fun compileInstagram(text: String): List<Draft>? {
        val lower = text.lowercase(Locale.ROOT)
        val drafts = mutableListOf<Draft>()
        if ((lower.contains("like") || lower.contains("लाइक")) &&
            !listOf("do not like", "don't like", "लाइक मत", "मत लाइक").any(lower::contains)) {
            val url = field(text, "post_url") ?: field(text, "url") ?:
                Regex("https://(?:www\\.)?instagram\\.com/(?:p|reel)/[A-Za-z0-9_-]+/?", RegexOption.IGNORE_CASE).find(text)?.value
                ?: return null
            drafts += Draft("instagram.like_post", "url=$url",
                "Windows operator manually confirmed Like or already-liked state in the authenticated Edge UI.")
        }
        if ((lower.contains("comment") || lower.contains("कमेंट")) &&
            !listOf("do not comment", "don't comment", "कमेंट मत", "मत कमेंट").any(lower::contains)) {
            val media = field(text, "media_id") ?: Regex("(?:media[_ ]?id|मीडिया आईडी)[:= ]+([0-9]{5,40})", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
            val comment = afterMarker(text, listOf("text:", "text=", "comment:", "comment=", "कमेंट:")) ?: field(text, "text")
            if (comment.isNullOrBlank()) return null
            if (media != null) {
                drafts += Draft("instagram.comment_on_media", "media_id=$media\ntext=$comment", "Instagram comment ID returned by official Graph API.")
            } else {
                val postUrl = field(text, "post_url") ?: field(text, "url") ?:
                    Regex("https://(?:www\\.)?instagram\\.com/(?:p|reel)/[A-Za-z0-9_-]+/?", RegexOption.IGNORE_CASE).find(text)?.value
                    ?: return null
                drafts += Draft("instagram.comment_on_owned_url", "url=$postUrl\ntext=$comment", "Instagram Graph API comment ID returned for media owned by the connected account.")
            }
        }
        val storyShare = lower.contains("share") && (lower.contains("story") || lower.contains("स्टोरी"))
        if ((storyShare || lower.contains("publish") || lower.contains("पोस्ट करो" ) || field(text, "image_url") != null) &&
            !listOf("do not publish", "don't publish", "पोस्ट मत", "मत पोस्ट", "do not share", "don't share", "शेयर मत", "मत शेयर").any(lower::contains)) {
            val url = field(text, "image_url") ?: return null
            val caption = field(text, "caption") ?: ""
            val type = if (storyShare || lower.contains("story") || lower.contains("स्टोरी")) "STORIES" else "FEED"
            drafts += Draft("instagram.publish_image", "image_url=$url\ncaption=$caption\nmedia_type=$type",
                "Instagram published media ID returned by official Graph API.")
        }
        return drafts.takeIf { it.isNotEmpty() }
    }

    private fun compileEmail(text: String): List<Draft>? {
        val lower = text.lowercase(Locale.ROOT)
        if (listOf("do not send", "don't send", "मत भेज", "भेजना नहीं").any(lower::contains)) return null
        val to = field(text, "to") ?: Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE).find(text)?.value
        val subject = field(text, "subject") ?: afterMarker(text, listOf("subject:", "subject="))
        val body = afterMarker(text, listOf("body:", "body=", "message:", "संदेश:")) ?: field(text, "body")
        if (to == null || subject.isNullOrBlank() || body.isNullOrBlank()) return null
        val capability = if (text.contains("gmail", true)) "email.send_gmail" else "email.send_graph"
        return listOf(Draft(capability, "to=$to\nsubject=$subject\nbody=$body", "Provider API accepted the send request and returned success."))
    }

    private fun compileBrowser(text: String): List<Draft>? {
        val url = field(text, "url") ?: Regex("https://[^\\s]+", RegexOption.IGNORE_CASE).find(text)?.value ?: return null
        if (!url.startsWith("https://", true)) return null
        val lower = text.lowercase(Locale.ROOT)
        val actionRequested = lower.contains("sign in") || lower.contains("login") || lower.contains("लॉगिन") ||
            lower.contains("read") || lower.contains("पढ़") || lower.contains("जानकारी निकाल") ||
            ((lower.contains("click") || lower.contains("क्लिक")) &&
                !listOf("do not click", "don't click", "क्लिक मत", "मत क्लिक").any(lower::contains)) ||
            ((lower.contains("fill") || lower.contains("भर")) &&
                !listOf("do not fill", "don't fill", "मत भरो", "न भरें").any(lower::contains)) ||
            ((lower.contains("download") || lower.contains("डाउनलोड")) &&
                !listOf("do not download", "don't download", "डाउनलोड मत").any(lower::contains)) ||
            ((lower.contains("upload") || lower.contains("अपलोड")) &&
                !listOf("do not upload", "don't upload", "अपलोड मत").any(lower::contains)) ||
            lower.contains("submit") || lower.contains("भेज") || lower.contains("जमा")
        val drafts = mutableListOf<Draft>()
        val wantsLogin = lower.contains("sign in") || lower.contains("login") || lower.contains("लॉगिन")
        if (!actionRequested) drafts += Draft("browser.open_url", "url=$url", "Windows default browser accepted the HTTPS navigation request.")
        if (wantsLogin) drafts += Draft("browser.login_setup", "url=$url", "User completed manual sign-in in the dedicated Edge profile.")
        when {
            lower.contains("read") || lower.contains("पढ़") || lower.contains("जानकारी निकाल") ->
                drafts += Draft("browser.read_page", "url=$url", "Visible page text and page digest returned.")
            (lower.contains("click") || lower.contains("क्लिक")) &&
                !listOf("do not click", "don't click", "क्लिक मत", "मत क्लिक").any(lower::contains) -> {
                val target = field(text, "target") ?: afterMarker(text, listOf("click:", "click=", "क्लिक:")) ?: return null
                val expected = field(text, "expected") ?: field(text, "expected_outcome") ?: return null
                drafts += Draft("browser.click_text", "url=$url\ntarget=$target", expected)
            }
            (lower.contains("fill") || lower.contains("भर")) &&
                !lower.contains("submit") && !lower.contains("जमा") && !lower.contains("भेज") &&
                !listOf("do not fill", "don't fill", "मत भरो", "न भरें").any(lower::contains) ->
                (field(text, "target") ?: field(text, "field"))?.let { target ->
                    val value = field(text, "value") ?: return null
                    drafts += Draft("browser.fill_field", "url=$url\ntarget=$target\nvalue=$value", "The uniquely labelled field contains the requested value; form not submitted.")
                } ?: return null
            (lower.contains("download") || lower.contains("डाउनलोड")) &&
                !listOf("do not download", "don't download", "डाउनलोड मत").any(lower::contains) -> {
                val target = field(text, "target") ?: return null
                val destination = field(text, "destination") ?: return null
                drafts += Draft("browser.download_file", "url=$url\ntarget=$target\ndestination=$destination", "File downloaded into the approved folder and SHA-256 recorded.")
            }
            (lower.contains("upload") || lower.contains("अपलोड")) &&
                !listOf("do not upload", "don't upload", "अपलोड मत").any(lower::contains) -> {
                val target = field(text, "target") ?: return null
                val path = field(text, "path") ?: return null
                val submit = field(text, "submit") ?: return null
                val expected = field(text, "expected") ?: field(text, "expected_outcome") ?: return null
                drafts += Draft("browser.upload_file", "url=$url\ntarget=$target\npath=$path\nsubmit=$submit", expected)
            }
            lower.contains("submit") || lower.contains("भेज") || lower.contains("जमा") -> {
                val submit = field(text, "submit") ?: return null
                val expected = field(text, "expected") ?: field(text, "expected_outcome") ?: return null
                val fields = (1..10).mapNotNull { i ->
                    val label = field(text, "field$i")
                    val value = field(text, "value$i")
                    if (label == null && value == null) null
                    else if (label == null || value == null) return null
                    else "field$i=$label\nvalue$i=$value"
                }
                if (fields.isEmpty()) return null
                drafts += Draft("browser.submit_form", "url=$url\n" + fields.joinToString("\n") + "\nsubmit=$submit", expected)
            }
        }
        return drafts
    }

    private fun compileFiles(text: String): List<Draft>? {
        val lower = text.lowercase(Locale.ROOT)
        val path = field(text, "path") ?: field(text, "file") ?: field(text, "folder")
        val extension = path?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
        val sheet = field(text, "sheet")
        val range = field(text, "range")
        val shouldReadAfter = listOf("then read", "and then read", "फिर पढ़ो", "और पढ़ो").any(lower::contains)
        fun readFollowUp(targetPath: String): Draft? {
            return when (targetPath.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
                "pdf" -> Draft("office.pdf.read", "path=$targetPath", "Bounded PDF page text and SHA-256 returned.")
                "docx" -> Draft("office.word.read", "path=$targetPath", "Word document text and SHA-256 returned.")
                "xlsx" -> {
                    if (sheet == null) null else Draft("office.excel.read", "path=$targetPath\nsheet=$sheet\nrange=${range ?: "A1:Z50"}", "Excel values/formulas returned.")
                }
                "pptx" -> Draft("office.powerpoint.read", "path=$targetPath", "PowerPoint slide text returned.")
                else -> Draft("windows.files.read", "path=$targetPath", "Text file content preview and SHA-256 returned.")
            }
        }
        if (extension == "pdf") {
            return if (lower.contains("read") || lower.contains("open") || lower.contains("खोल") || lower.contains("पढ़") || lower.contains("extract") || lower.contains("निकाल")) {
                listOf(Draft("office.pdf.read", "path=$path", "Bounded PDF page text and SHA-256 returned."))
            } else null
        }
        if (extension == "docx") {
            return when {
                lower.contains("header") || lower.contains("footer") -> {
                    val header = field(text, "header") ?: ""
                    val footer = field(text, "footer") ?: ""
                    if (header.isBlank() && footer.isBlank()) return null
                    val steps = mutableListOf<Draft>()
                    val createsDocument = lower.contains("write") || lower.contains("create") ||
                        lower.contains("लिखो") || lower.contains("बनाओ")
                    if (createsDocument) {
                        val body = officeBlock(text, listOf("content:", "content=", "सामग्री:")) ?: return null
                        val overwrite = if (field(text, "overwrite") == "yes") "\noverwrite=yes" else ""
                        steps += Draft("office.word.write", "path=$path$overwrite\ncontent:\n$body", "Word document saved and SHA-256 returned.")
                    }
                    steps += Draft("office.word.header_footer", "path=$path\nheader=$header\nfooter=$footer", "Word header/footer saved and document digest returned.")
                    if (shouldReadAfter) steps += Draft("office.word.read", "path=$path", "Updated Word document text and digest returned.")
                    steps
                }
                !shouldReadAfter && (lower.contains("read") || lower.contains("पढ़") ||
                    ((lower.contains("open") || lower.contains("खोल")) &&
                        !lower.contains("write") && !lower.contains("edit") && !lower.contains("create")) ) ->
                    listOf(Draft("office.word.read", "path=$path", "Word document text and SHA-256 returned."))
                (lower.contains("write") || lower.contains("create") || lower.contains("लिखो") || lower.contains("बनाओ")) &&
                !listOf("do not write", "don't write", "मत लिखो", "न लिखें").any(lower::contains) -> {
                    val body = officeBlock(text, listOf("content:", "content=", "सामग्री:")) ?: return null
                    val overwrite = if (field(text, "overwrite") == "yes") "\noverwrite=yes" else ""
                    val steps = mutableListOf(Draft("office.word.write", "path=$path$overwrite\ncontent:\n$body", "Word document saved and SHA-256 returned."))
                    if (shouldReadAfter) steps += Draft("office.word.read", "path=$path", "Written Word document text and digest returned.")
                    steps
                }
                else -> null
            }
        }
        if (extension == "xlsx") {
            val createsWorkbook = listOf(
                "create workbook", "create an excel workbook", "new workbook", "new excel workbook", "नया workbook", "नई workbook", "workbook बनाओ", "एक्सेल workbook बनाओ"
            ).any(lower::contains)
            val createsChart = lower.contains("chart") || lower.contains("graph") || lower.contains("चार्ट")
            val writesValues = lower.contains("write") || lower.contains("update") ||
                lower.contains("formula") || lower.contains("लिखो")
            val effectiveSheet = sheet ?: if (createsWorkbook) "Sheet1" else null
            if (createsWorkbook || createsChart || writesValues) {
                val steps = mutableListOf<Draft>()
                if (createsWorkbook) {
                    val sheetName = effectiveSheet ?: "Sheet1"
                    val overwrite = if (field(text, "overwrite") == "yes") "\noverwrite=yes" else ""
                    steps += Draft("office.excel.create_workbook", "path=$path$overwrite\nsheet=$sheetName", "New Excel workbook saved and SHA-256 returned.")
                }
                if (writesValues) {
                    if (effectiveSheet == null || range == null) return null
                    val values = officeBlock(text, listOf("values:", "values=", "मान:")) ?: return null
                    steps += Draft("office.excel.write", "path=$path\nsheet=$effectiveSheet\nrange=$range\nvalues:\n$values", "Excel cell/formula update saved and workbook digest returned.")
                }
                if (createsChart) {
                    if (effectiveSheet == null || range == null || (createsWorkbook && !writesValues)) return null
                    val chartType = field(text, "chart_type") ?: "column"
                    val title = field(text, "title") ?: "Shraddha AI chart"
                    steps += Draft("office.excel.create_chart", "path=$path\nsheet=$effectiveSheet\nrange=$range\nchart_type=$chartType\ntitle=$title", "Excel chart saved and workbook digest returned.")
                }
                if (shouldReadAfter) {
                    if (effectiveSheet == null) return null
                    steps += Draft("office.excel.read", "path=$path\nsheet=$effectiveSheet\nrange=${range ?: "A1:Z50"}", "Excel values/formulas after workflow updates returned.")
                }
                return steps
            }
            return when {
                !shouldReadAfter && (lower.contains("read") || lower.contains("पढ़") ||
                    ((lower.contains("open") || lower.contains("खोल")) &&
                        !lower.contains("write") && !lower.contains("update") && !lower.contains("formula") && !lower.contains("chart"))) ->
                    if (sheet == null) null else listOf(Draft("office.excel.read", "path=$path\nsheet=$sheet\nrange=${range ?: "A1:Z50"}", "Excel values/formulas and workbook digest returned."))
                else -> null
            }
        }
        if (extension == "pptx") {
            return when {
                !shouldReadAfter && (lower.contains("read") || lower.contains("पढ़") ||
                    ((lower.contains("open") || lower.contains("खोल")) &&
                        !lower.contains("slide") && !lower.contains("add"))) ->
                    listOf(Draft("office.powerpoint.read", "path=$path", "PowerPoint slide text and presentation digest returned."))
                lower.contains("slide") || lower.contains("स्लाइड") || lower.contains("add") || lower.contains("जोड़") -> {
                    val title = field(text, "title") ?: return null
                    val body = officeBlock(text, listOf("body:", "body=", "विवरण:")) ?: return null
                    val layout = field(text, "layout")
                    if (layout != null) {
                        val steps = mutableListOf(Draft("office.powerpoint.add_layout_slide", "path=$path\ntitle=$title\nlayout=$layout\nbody:\n$body", "PowerPoint layout slide saved and presentation digest returned."))
                        if (shouldReadAfter) steps += Draft("office.powerpoint.read", "path=$path", "Updated PowerPoint slide text and digest returned.")
                        steps
                    } else {
                        val steps = mutableListOf(Draft("office.powerpoint.append_slide", "path=$path\ntitle=$title\nbody:\n$body", "New PowerPoint slide saved and presentation digest returned."))
                        if (shouldReadAfter) steps += Draft("office.powerpoint.read", "path=$path", "Updated PowerPoint slide text and presentation digest returned.")
                        steps
                    }
                }
                else -> null
            }
        }
        return when {
            lower.contains("create folder") || lower.contains("new folder") || lower.contains("फोल्डर बनाओ") -> {
                val target = path ?: return null
                listOf(Draft("windows.files.create_folder", "path=$target", "Folder created under the approved Windows root."))
            }
            lower.contains("list") || lower.contains("सूची") || lower.contains("दिखाओ") -> {
                val folder = path ?: return null
                listOf(Draft("windows.files.list", "path=$folder", "Directory entries returned from the configured approved root."))
            }
            lower.contains("read") || lower.contains("पढ़") -> {
                val file = path ?: return null
                listOf(Draft("windows.files.read", "path=$file", "Text file content preview and SHA-256 returned."))
            }
            lower.contains("search") || lower.contains("खोज") || lower.contains("ढूंढ") -> {
                val query = field(text, "query") ?: return null
                val folder = path ?: "."
                listOf(Draft("windows.files.search", "path=$folder\nquery=$query", "Bounded search results returned."))
            }
            (lower.contains("delete") || lower.contains("remove") || lower.contains("recycle") ||
                lower.contains("हटाओ") || lower.contains("मिटाओ") || lower.contains("डिलीट")) &&
                !listOf("do not delete", "don't delete", "do not remove", "don't remove", "मत हटाओ", "मत मिटाओ", "डिलीट मत").any(lower::contains) -> {
                val target = path ?: return null
                listOf(Draft("windows.files.recycle", "path=$target", "Item moved to Windows Recycle Bin; original path recorded."))
            }
            (lower.contains("copy") || lower.contains("कॉपी")) &&
                !listOf("do not copy", "don't copy", "कॉपी मत").any(lower::contains) -> {
                val sourcePath = field(text, "source") ?: return null
                val destination = field(text, "destination") ?: return null
                val steps = mutableListOf(Draft("windows.files.copy", "source=$sourcePath\ndestination=$destination", "Copied file digest and destination confirmed."))
                if (shouldReadAfter) steps += readFollowUp(destination) ?: return null
                steps
            }
            (lower.contains("move") || lower.contains("rename") || lower.contains("स्थानांतरित")) &&
                !listOf("do not move", "don't move", "मत हटाओ", "स्थानांतरित मत").any(lower::contains) -> {
                val sourcePath = field(text, "source") ?: return null
                val destination = field(text, "destination") ?: return null
                val steps = mutableListOf(Draft("windows.files.move", "source=$sourcePath\ndestination=$destination", "Moved file digest and destination confirmed."))
                if (shouldReadAfter) steps += readFollowUp(destination) ?: return null
                steps
            }
            lower.contains("write") || lower.contains("create") || lower.contains("लिखो") || lower.contains("बनाओ") -> {
                val file = path ?: return null
                val body = afterMarker(text, listOf("content:", "content=", "सामग्री:")) ?: return null
                val overwrite = if (field(text, "overwrite") == "yes") "overwrite=yes\n" else ""
                val steps = mutableListOf(Draft("windows.files.write", "path=$file\n$overwrite" + "content:\n$body", "File written atomically and SHA-256 returned."))
                if (shouldReadAfter) steps += readFollowUp(file) ?: return null
                steps
            }
            else -> null
        }
    }

    /**
     * Office content blocks may be followed by a workflow instruction. Keep that
     * instruction out of the document/cell/slide payload while preserving body text.
     */
    private fun officeBlock(text: String, markers: List<String>): String? {
        val raw = afterMarker(text, markers) ?: return null
        val stop = Regex(
            "(?im)\\n?\\s*(?:and\\s+then\\s+read|then\\s+read|फिर\\s+पढ़ो|और\\s+पढ़ो)\\s*$"
        )
        return raw.replace(stop, "").trimEnd().takeIf { it.isNotBlank() }
    }

    private fun field(text: String, name: String): String? =
        Regex("(?im)^\\s*" + Regex.escape(name) + "\\s*=\\s*(.+?)\\s*$")
            .find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    private fun afterMarker(text: String, markers: List<String>): String? {
        val lower = text.lowercase(Locale.ROOT)
        val match = markers.mapNotNull { marker ->
            val index = lower.indexOf(marker.lowercase(Locale.ROOT))
            if (index >= 0) index to (index + marker.length) else null
        }.minByOrNull { it.first } ?: return null
        return text.substring(match.second).trim().takeIf { it.isNotEmpty() }
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
