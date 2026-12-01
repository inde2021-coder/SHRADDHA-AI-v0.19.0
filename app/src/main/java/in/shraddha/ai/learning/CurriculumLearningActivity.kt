package `in`.shraddha.ai.learning

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import `in`.shraddha.ai.brain.TrainingCurriculumInstaller

/** Offline curriculum browser with encrypted progress and PIN-gated guardian controls. */
class CurriculumLearningActivity : Activity() {
    private val progress by lazy { CurriculumProgressStore(this) }
    private lateinit var root: LinearLayout
    private lateinit var dashboard: TextView
    private var learningLocked = false
    private var sessionStarted = false
    private var limitDialogVisible = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private val progressTicker = object : Runnable {
        override fun run() {
            if (!isFinishing && ::dashboard.isInitialized) {
                refreshDashboard()
                uiHandler.postDelayed(this, 5_000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val installed = TrainingCurriculumInstaller.install(applicationContext)
        if (installed.isFailure) {
            showFatal("ऑफलाइन पाठ्यक्रम लोड नहीं हुआ: ${installed.exceptionOrNull()?.message}")
            return
        }
        buildHome()
    }

    override fun onResume() {
        super.onResume()
        if (!::root.isInitialized) return
        val snapshot = progress.snapshot()
        learningLocked = snapshot.guardianMode &&
            snapshot.usedTodayMinutes >= snapshot.dailyLimitMinutes &&
            snapshot.guardianOverrideUntilMillis <= System.currentTimeMillis()
        if (learningLocked) showDailyLimitDialog()
        else startStudySession()
        refreshDashboard()
        uiHandler.removeCallbacks(progressTicker)
        uiHandler.postDelayed(progressTicker, 5_000L)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(progressTicker)
        if (sessionStarted) {
            progress.endSession()
            sessionStarted = false
        }
        super.onPause()
    }

    private fun buildHome() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 24, 22, 28)
            setBackgroundColor(0xFF07111C.toInt())
        }
        root.addView(TextView(this).apply {
            text = "SHRADDHA AI  •  LEARNING LIBRARY"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(0xFFF4F8FF.toInt())
            setPadding(0, 4, 0, 8)
        })
        root.addView(TextView(this).apply {
            text = "ऑफलाइन पाठ • अध्याय-दर-अध्याय अध्ययन • आपकी प्रगति इसी फोन में सुरक्षित"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFF9FB5C8.toInt())
            setPadding(0, 0, 0, 16)
        })
        dashboard = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFFE7F4FF.toInt())
            setPadding(14, 14, 14, 14)
            setBackgroundColor(0xFF142638.toInt())
        }
        root.addView(dashboard, matchWrap())
        root.addView(actionButton("अभिभावक नियंत्रण", "PIN, Guardian Mode और दैनिक समय सीमा") { openGuardianControls() })
        fun capabilityStatus(state: LanguageModelCapabilityCatalog.State): String = when (state) {
            LanguageModelCapabilityCatalog.State.READY_TO_DOWNLOAD -> "डाउनलोड व checksum सत्यापन आवश्यक"
            LanguageModelCapabilityCatalog.State.USER_IMPORT_REQUIRED -> "लाइसेंसयुक्त voice pack स्वयं import करें"
            LanguageModelCapabilityCatalog.State.CHECKSUM_BLOCKED -> "सुरक्षा जाँच ने model रोक दिया"
            LanguageModelCapabilityCatalog.State.CANDIDATE_NOT_INTEGRATED -> "अभी इस runtime में उपलब्ध नहीं"
            LanguageModelCapabilityCatalog.State.COMMUNITY_DATA_REQUIRED -> "स्थानीय समुदाय के सत्यापित data की जरूरत"
        }
        root.addView(TextView(this).apply {
            text = "भाषा मॉडल स्थिति\n" + LanguageModelCapabilityCatalog.languages.joinToString("\n\n") {
                "${it.name}\nASR: ${it.asrCandidate} — ${capabilityStatus(it.asrState)}" +
                    "\nTTS: ${it.ttsCandidate} — ${capabilityStatus(it.ttsState)}" +
                    "\nअनुवाद: ${it.translationCandidate} — ${capabilityStatus(it.translationState)}" +
                    "\n${it.note}"
            }
            textSize = 11f
            setTextColor(0xFFB8C9D8.toInt())
            setPadding(12, 12, 12, 12)
            setBackgroundColor(0xFF102131.toInt())
        })
        root.addView(sectionTitle("श्रीमद्भगवद्गीता  •  18 अध्याय"))
        root.addView(TextView(this).apply {
            text = "700 श्लोकों का स्रोत/संरचना सत्यापन किया गया है। संस्कृत विद्वान की पंक्ति-दर-पंक्ति समीक्षा अभी लंबित है।"
            textSize = 11f
            setTextColor(0xFFFFD38A.toInt())
            setPadding(8, 4, 8, 10)
        })
        val chapterCounts = listOf(47, 72, 43, 42, 29, 47, 30, 28, 34, 42, 55, 20, 34, 27, 20, 24, 28, 78)
        val chapterNames = listOf(
            "अर्जुनविषाद योग", "सांख्य योग", "कर्म योग", "ज्ञान-कर्म-संन्यास योग",
            "कर्म-संन्यास योग", "ध्यान योग", "ज्ञान-विज्ञान योग", "अक्षरब्रह्म योग",
            "राजविद्या-राजगुह्य योग", "विभूति योग", "विश्वरूप-दर्शन योग", "भक्ति योग",
            "क्षेत्र-क्षेत्रज्ञ विभाग योग", "गुणत्रय विभाग योग", "पुरुषोत्तम योग",
            "दैवासुर सम्पद विभाग योग", "श्रद्धात्रय विभाग योग", "मोक्ष-संन्यास योग"
        )
        chapterCounts.forEachIndexed { index, count ->
            val chapter = index + 1
            val done = progress.snapshot().completedVerses.count { it.startsWith("$chapter.") }
            root.addView(actionButton(
                "अध्याय $chapter  •  ${chapterNames[index]}",
                "$done / $count श्लोक पूरे"
            ) { showChapter(chapter) })
        }
        root.addView(sectionTitle("बच्चों के इंटरैक्टिव अभ्यास"))
        root.addView(actionButton("वर्कशीट बनाएँ", "उम्र और विषय के अनुसार ऑफलाइन प्रश्न") { openWorksheetMaker() })
        root.addView(actionButton("कहानी से सीखें", "हिंदी कहानी, समझ और चर्चा के प्रश्न") { openStoryLearning() })
        root.addView(actionButton("वर्चुअल अबेकस", "इकाई और दहाई के मोती जोड़ें/घटाएँ") { openAbacusBoard() })
        root.addView(actionButton("ड्रॉइंग टीचर", "स्क्रीन पर चित्र बनाएँ और अभ्यास करें") { openDrawingTeacher() })
        root.addView(actionButton("वर्चुअल साइंस लैब", "पौधे की वृद्धि का सुरक्षित सिमुलेशन") { openScienceLab() })
        root.addView(actionButton("इंटरैक्टिव क्विज़", "उम्र के अनुसार प्रश्न और संकेत") { openLearningQuiz() })
        root.addView(actionButton("स्टेप-बाय-स्टेप मैथ सॉल्वर", "जोड़, घटाव, गुणा, भाग और ब्रैकेट") { openMathSolver() })
        root.addView(sectionTitle("अन्य पाठ्यक्रम"))
        TrainingCurriculumInstaller.catalog
            .filterNot { it.id.startsWith("curriculum_gita_chapter_") }
            .forEach { pack ->
                val snapshot = progress.snapshot()
                val completed = pack.id in snapshot.completedPacks
                val review = CurriculumReviewRegistry.forPack(pack.id)?.statusLabel ?: "समीक्षा स्थिति उपलब्ध नहीं"
                root.addView(actionButton(pack.title, if (completed) "पढ़ा गया ✓ • $review" else "${pack.audience} • $review") {
                    showLesson(pack.id, pack.title, pack.assetPath)
                })
            }
        root.addView(actionButton("वापस", "मुख्य स्क्रीन पर जाएँ") { finish() })
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        refreshDashboard()
    }

    private fun refreshDashboard() {
        if (!::dashboard.isInitialized) return
        val s = progress.snapshot()
        if (s.guardianMode && s.usedTodayMinutes >= s.dailyLimitMinutes &&
            s.guardianOverrideUntilMillis <= System.currentTimeMillis() && !learningLocked) {
            learningLocked = true
            if (sessionStarted) {
                progress.endSession()
                sessionStarted = false
            }
            showDailyLimitDialog()
        }
        val completed = s.completedVerses.size.coerceAtMost(700)
        dashboard.text = buildString {
            append("गीता प्रगति: $completed / 700 श्लोक")
            append("  •  ${(completed * 100 / 700)}%")
            append("\nअध्ययन समय: ${s.usedTodayMinutes} / ${s.dailyLimitMinutes} मिनट")
            append("\nGuardian Mode: ${if (s.guardianMode) "चालू" else "बंद"}")
            if (s.guardianOverrideUntilMillis > System.currentTimeMillis()) {
                val minutesLeft = ((s.guardianOverrideUntilMillis - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1L)
                append("\nअभिभावक की अतिरिक्त अनुमति: लगभग $minutesLeft मिनट शेष")
            }
            if (learningLocked) append("\nआज की समय सीमा पूरी — अभिभावक PIN आवश्यक")
        }
    }

    private fun showChapter(chapter: Int) {
        if (learningLocked) return showDailyLimitDialog()
        val path = "training/gita/chapter-%02d-700-v1.json".format(chapter)
        val json = runCatching {
            assets.open(path).bufferedReader().use { JSONObject(it.readText()) }
        }.getOrElse { return showMessage("अध्याय नहीं खुला", it.message ?: "Asset error") }
        val verses = json.getJSONArray("verses")
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 8, 12, 8) }
        for (i in 0 until verses.length()) {
            val verse = verses.getJSONObject(i)
            val ref = verse.getString("ref")
            val completed = ref in progress.snapshot().completedVerses
            val preview = verse.getString("sanskrit").replace("\n", " ").take(92)
            list.addView(actionButton(
                "$ref  ${if (completed) "✓" else ""}",
                preview
            ) { showVerse(verse) })
        }
        if (chapter == 13) list.addView(TextView(this).apply { text = "कुछ संस्करण अर्जुन के प्रश्न को अलग 13.1 गिनते हैं। यहाँ सामान्य 700-श्लोक क्रम रखा गया है; वैकल्पिक पाठ metadata में सुरक्षित है।"; setTextColor(0xFFFFD38A.toInt()); setPadding(12, 10, 12, 10) }, 0)
        val scroll = ScrollView(this).apply { addView(list) }
        AlertDialog.Builder(this)
            .setTitle("अध्याय $chapter  •  ${verses.length()} श्लोक")
            .setView(scroll)
            .setPositiveButton("बंद करें", null)
            .show()
    }

    private fun showVerse(verse: JSONObject) {
        if (learningLocked) return showDailyLimitDialog()
        val ref = verse.getString("ref")
        val speakerLabel = when (verse.optString("speaker").lowercase()) {
            "krishna" -> "श्रीकृष्ण"
            "arjuna" -> "अर्जुन"
            "sanjaya" -> "संजय"
            else -> "स्रोत में स्पष्ट नहीं"
        }
        val text = buildString {
            append("श्लोक $ref  •  वक्ता: $speakerLabel\n\n")
            append(verse.getString("sanskrit"))
            append("\n\nIAST / Transliteration\n")
            append(verse.getString("transliteration"))
            append("\n\nशब्दार्थ (स्रोत-प्रदत्त; विशेषज्ञ समीक्षा बाकी)\n")
            append(verse.getString("wordGloss"))
            append("\n\nस्वयं समझने के प्रश्न\n")
            append("1. इस श्लोक में कौन-सा मुख्य विचार दिखाई देता है?\n")
            append("2. शब्दार्थ में दिए दो शब्दों का अर्थ अपने शब्दों में बताइए।\n")
            append("3. इस विचार से जुड़ा एक रोज़मर्रा का उदाहरण सोचिए।\n")
            append("\nये चिंतन-प्रश्न हैं, शास्त्रीय टीका या प्रमाणित उत्तर नहीं।")
        }
        AlertDialog.Builder(this)
            .setTitle("भगवद्गीता $ref")
            .setMessage(text)
            .setPositiveButton(if (ref in progress.snapshot().completedVerses) "पूरा किया ✓" else "पढ़ लिया — पूरा चिह्नित करें") { _, _ ->
                if (!learningLocked) {
                    progress.markVerseComplete(ref)
                    refreshDashboard()
                }
            }
            .setNegativeButton("बंद", null)
            .show()
    }

    private fun showLesson(id: String, title: String, assetPath: String) {
        if (learningLocked) return showDailyLimitDialog()
        val lessonContent = runCatching { assets.open(assetPath).bufferedReader().use { it.readText() } }
            .getOrElse { return showMessage(title, it.message ?: "Asset error") }
        // Put the most time-critical infant-care safety rules above the long lesson text,
        // so caregivers do not need to scroll to find emergency referral guidance.
        val content = if (id == "curriculum_baby_care_0_2_v1") {
            """
            ⚠️ शिशु सुरक्षा — पहले पढ़ें

            सांस लेने में कठिनाई, होंठ/त्वचा नीली या धूसर होना, बेहोशी, दौरा, गंभीर चोट,
            दम घुटने या ज़हर की आशंका, अथवा बच्चा बहुत गंभीर रूप से बीमार दिखे:
            तुरंत आपात चिकित्सा सहायता लें। AI उत्तर की प्रतीक्षा न करें।

            3 महीने से कम उम्र के शिशु को बुखार हो, दूध/फीड बहुत कम ले, पेशाब वाले
            नैपी स्पष्ट रूप से कम हों या असामान्य सुस्ती हो: तुरंत चिकित्सकीय जाँच कराएँ।

            यह पाठ सामान्य caregiver शिक्षा है — निदान, दवा की खुराक या डॉक्टर का विकल्प नहीं।
            शहद 12 महीने से कम उम्र में न दें और शिशु को कभी न झकझोरें।

            ────────────────────────

            $lessonContent
            """.trimIndent()
        } else lessonContent
        val text = TextView(this).apply {
            this.text = content
            textSize = 13f
            setTextColor(0xFFE8F2FB.toInt())
            setPadding(18, 14, 18, 14)
        }
        val scroll = ScrollView(this).apply { addView(text) }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("पाठ पूरा किया") { _, _ ->
                progress.markPackComplete(id)
                refreshDashboard()
            }
            .setNegativeButton("बंद", null)
            .show()
    }


    private fun openWorksheetMaker() {
        if (learningLocked) return showDailyLimitDialog()
        val age = EditText(this).apply { hint = "उम्र 3–10"; inputType = InputType.TYPE_CLASS_NUMBER; setText("6") }
        val topics = arrayOf("गणित", "हिंदी भाषा", "English", "विज्ञान")
        var topic = 0
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0)
            addView(TextView(this@CurriculumLearningActivity).apply { text = "बच्चे की उम्र"; setTextColor(Color.WHITE) })
            addView(age)
            addView(android.widget.Spinner(this@CurriculumLearningActivity).apply {
                adapter = android.widget.ArrayAdapter(this@CurriculumLearningActivity, android.R.layout.simple_spinner_dropdown_item, topics)
                onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { topic = position }
                }
            })
        }
        AlertDialog.Builder(this).setTitle("ऑफलाइन वर्कशीट").setView(form)
            .setNegativeButton("रद्द", null).setPositiveButton("बनाएँ") { _, _ ->
                val years = age.text.toString().toIntOrNull()
                if (years == null || years !in 3..10) showMessage("उम्र जाँचें", "उम्र 3 से 10 वर्ष चुनें।")
                else showGeneratedWorksheet(years, topic)
            }.show()
    }

    private fun showGeneratedWorksheet(age: Int, topic: Int) {
        val level = if (age <= 5) 0 else if (age <= 8) 1 else 2
        val heading = arrayOf("गणित", "हिंदी भाषा", "English", "विज्ञान")[topic]
        val sets = arrayOf(
            arrayOf(
                arrayOf("एक और एक कितने होते हैं?", "तीन तक गिनकर दिखाएँ।", "दो खिलौनों में एक और जोड़ें तो कितने?"),
                arrayOf("28 + 15 = ?", "52 − 18 = ?", "347 का विस्तारित रूप लिखें।"),
                arrayOf("3/4 और 2/4 में कौन बड़ा है?", "12.50 + 3.25 = ?", "48 का 25% कितना है?")
            ),
            arrayOf(
                arrayOf("'माँ' शब्द पहचानें।", "'फल' का नाम बताइए।", "अपना पसंदीदा रंग बताइए।"),
                arrayOf("वाक्य में कौन पढ़ता है: सीमा किताब पढ़ती है?", "'पानी' से वाक्य बनाएँ।", "'खुशी' का समानार्थी लिखें।"),
                arrayOf("पसंदीदा त्योहार पर पाँच वाक्य लिखें।", "संज्ञा और क्रिया का उदाहरण दें।", "मुख्य विचार कैसे पहचानेंगे?")
            ),
            arrayOf(
                arrayOf("Name one animal.", "Point to something green.", "Say hello."),
                arrayOf("Use 'plant' in a sentence.", "Plural of 'child'?", "Ravi waters a plant. What does Ravi water?"),
                arrayOf("Write about clean water.", "Find the adjective: bright sun.", "Give a synonym for careful.")
            ),
            arrayOf(
                arrayOf("दिन में आसमान में क्या दिखता है?", "एक पक्षी का नाम बताइए।", "पौधे को पानी कौन देता है?"),
                arrayOf("पौधे को बढ़ने के लिए तीन चीज़ें?", "अवलोकन और अनुमान में अंतर?", "पानी के चक्र का एक चरण?"),
                arrayOf("निष्पक्ष प्रयोग में एक समय में एक चीज़ क्यों बदलते हैं?", "वाष्पीकरण क्या है?", "निष्कर्ष की एक सीमा बताइए।")
            )
        )
        val expectedMath = arrayOf(
            arrayOf("2", "3", "3"),
            arrayOf("43", "34", "300+40+7"),
            arrayOf("3/4", "15.75", "12")
        )
        val expected = expectedMath[level]
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 12, 18, 12)
        }
        body.addView(TextView(this).apply {
            text = "उम्र: $age वर्ष  •  विषय: $heading\nयह अभ्यास है, परीक्षा नहीं। मौखिक, लिखित या इशारे से उत्तर स्वीकार करें।"
            textSize = 14f
            setTextColor(0xFFEAF4FF.toInt())
        })
        val answerInputs = mutableListOf<EditText>()
        sets[topic][level].forEachIndexed { index, question ->
            body.addView(TextView(this).apply {
                text = "${index + 1}. $question"
                textSize = 15f
                setTextColor(0xFFEAF4FF.toInt())
                setPadding(0, 16, 0, 4)
            })
            val input = EditText(this).apply {
                hint = if (topic == 0) "अपना उत्तर लिखें" else "उत्तर (वैकल्पिक)"
                setTextColor(0xFFFFFFFF.toInt())
                setHintTextColor(0xFF9FB5C8.toInt())
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
            answerInputs.add(input)
            body.addView(input)
        }
        val feedback = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF77DDE8.toInt())
            setPadding(0, 14, 0, 4)
        }
        body.addView(Button(this).apply {
            text = if (topic == 0) "उत्तर जाँचें" else "अभिभावक के लिए समीक्षा संकेत"
            isAllCaps = false
            setOnClickListener {
                if (topic == 0) {
                    val attemptedIndices = answerInputs.indices.filter {
                        answerInputs[it].text.toString().isNotBlank()
                    }
                    val score = attemptedIndices.count { index ->
                        normalizeWorksheetAnswer(answerInputs[index].text.toString()) ==
                            normalizeWorksheetAnswer(expected[index])
                    }
                    val attempted = attemptedIndices.size
                    feedback.text = if (attempted == 0) {
                        "पहले उत्तर लिखें या बोलकर अभ्यास करें।"
                    } else {
                        "जाँचे गए उत्तर: $score / $attempted सही।\nगलत उत्तर पर संकेत देखें और दोबारा प्रयास करें।"
                    }
                } else {
                    feedback.text = "यह खुला अभ्यास है। उत्तरों को बच्चे के अपने शब्दों, इशारों या उदाहरणों के आधार पर अभिभावक/शिक्षक जाँचें। Shraddha इन्हें गलत घोषित नहीं करेगी।"
                }
            }
        })
        body.addView(feedback)
        AlertDialog.Builder(this).setTitle("$heading • अभ्यास पत्र")
            .setView(ScrollView(this).apply { addView(body) })
            .setNeutralButton("उत्तर संकेत") { _, _ ->
                val hints = when (topic) {
                    0 -> "संकेत: ${expected.joinToString(" • ")}"
                    1 -> "खुले उत्तर स्वीकार करें; बच्चे के अपने शब्द और क्षेत्रीय भाषा भी मान्य हैं।"
                    2 -> "उचित वैकल्पिक उत्तर स्वीकार करें; वाक्य और उदाहरण बच्चे स्वयं चुन सकते हैं।"
                    else -> "उदाहरण: पानी, हवा, प्रकाश; अवलोकन प्रत्यक्ष तथ्य है, अनुमान संभावित व्याख्या; वाष्पीकरण।"
                }
                showMessage("उत्तर संकेत", hints)
            }
            .setPositiveButton("बंद", null).show()
    }

    private fun normalizeWorksheetAnswer(value: String): String =
        value.lowercase()
            .replace("₹", "")
            .replace(",", "")
            .replace(Regex("\\s+"), "")
            .replace("रुपये", "")
            .trim()

    private fun openMathSolver() {
        if (learningLocked) return showDailyLimitDialog()
        val expression = EditText(this).apply {
            hint = "उदा. (12 + 3) × 4"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
        }
        val output = TextView(this).apply {
            text = "गणित का सवाल लिखें। यह सॉल्वर पूरी तरह ऑफलाइन है।"
            textSize = 14f
            setTextColor(0xFFEAF4FF.toInt())
            setPadding(4, 14, 4, 8)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 12, 20, 8)
            addView(TextView(this@CurriculumLearningActivity).apply {
                text = "समर्थित: +  −  ×  ÷  और ( )  •  दशमलव संख्याएँ"
                textSize = 12f
                setTextColor(0xFF77DDE8.toInt())
            })
            addView(expression)
            addView(Button(this@CurriculumLearningActivity).apply {
                text = "हल करें"
                isAllCaps = false
                setOnClickListener {
                    val normalized = expression.text.toString()
                        .replace("×", "*").replace("÷", "/").replace("−", "-")
                        .map { ch -> if (ch in '०'..'९') ('0' + (ch - '०')) else ch }
                        .joinToString("")
                    val solved = runCatching { ArithmeticParser(normalized).solve() }
                    output.text = solved.fold(
                        onSuccess = { (answer, steps) ->
                            buildString {
                                append("समाधान के चरण\n")
                                if (steps.isEmpty()) append("दी गई संख्या को पढ़ें।\n")
                                else steps.forEachIndexed { index, step ->
                                    append("${index + 1}. $step\n")
                                }
                                append("\nअंतिम उत्तर: ${formatMathAnswer(answer)}")
                            }
                        },
                        onFailure = { "सवाल समझ नहीं आया: ${it.message ?: "अमान्य गणितीय अभिव्यक्ति"}\nउदाहरण: (12 + 3) × 4" }
                    )
                }
            })
            addView(output)
        }
        AlertDialog.Builder(this).setTitle("ऑफलाइन मैथ सॉल्वर")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("बंद", null).show()
    }

    private fun formatMathAnswer(value: Double): String {
        if (!value.isFinite()) return "परिणाम उपलब्ध नहीं"
        val nearest = kotlin.math.round(value)
        return if (kotlin.math.abs(value - nearest) < 0.0000001) {
            nearest.toLong().toString()
        } else {
            String.format(java.util.Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
        }
    }

    /** Small recursive-descent parser; never evaluates user text as executable code. */
    private class ArithmeticParser(private val source: String) {
        private var cursor = 0
        private val steps = mutableListOf<String>()

        fun solve(): Pair<Double, List<String>> {
            require(source.isNotBlank()) { "पहले सवाल लिखें।" }
            require(source.length <= 100) { "सवाल 100 अक्षरों से छोटा रखें।" }
            val result = parseExpression()
            skipSpaces()
            require(cursor == source.length) { "अतिरिक्त या गलत चिन्ह मिला।" }
            require(result.isFinite()) { "परिणाम बहुत बड़ा है।" }
            return result to steps.toList()
        }

        private fun parseExpression(): Double {
            var value = parseTerm()
            while (true) {
                skipSpaces()
                val operator = peek()
                if (operator != '+' && operator != '-') return value
                cursor++
                val right = parseTerm()
                val next = if (operator == '+') value + right else value - right
                steps.add("${format(value)} ${if (operator == '+') "+" else "−"} ${format(right)} = ${format(next)}")
                value = next
            }
        }

        private fun parseTerm(): Double {
            var value = parseFactor()
            while (true) {
                skipSpaces()
                val operator = peek()
                if (operator != '*' && operator != '/') return value
                cursor++
                val right = parseFactor()
                if (operator == '/') require(kotlin.math.abs(right) > 0.0000000001) {
                    "शून्य से भाग नहीं दे सकते।"
                }
                val next = if (operator == '*') value * right else value / right
                steps.add("${format(value)} ${if (operator == '*') "×" else "÷"} ${format(right)} = ${format(next)}")
                value = next
            }
        }

        private fun parseFactor(): Double {
            skipSpaces()
            val sign = when (peek()) {
                '+' -> { cursor++; 1.0 }
                '-' -> { cursor++; -1.0 }
                else -> 1.0
            }
            skipSpaces()
            if (peek() == '(') {
                cursor++
                val value = parseExpression()
                skipSpaces()
                require(peek() == ')') { "ब्रैकेट बंद करें।" }
                cursor++
                return sign * value
            }
            val start = cursor
            var decimalSeen = false
            while (cursor < source.length) {
                val ch = source[cursor]
                when {
                    ch in '0'..'9' -> cursor++
                    ch == '.' && !decimalSeen -> { decimalSeen = true; cursor++ }
                    else -> break
                }
            }
            require(cursor > start && source.substring(start, cursor) != ".") {
                "यहाँ संख्या अपेक्षित है।"
            }
            val number = source.substring(start, cursor).toDoubleOrNull()
                ?: throw IllegalArgumentException("संख्या सही नहीं है।")
            return sign * number
        }

        private fun skipSpaces() {
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
        }

        private fun peek(): Char? = source.getOrNull(cursor)

        private fun format(value: Double): String =
            if (kotlin.math.abs(value - kotlin.math.round(value)) < 0.0000001) {
                kotlin.math.round(value).toLong().toString()
            } else String.format(java.util.Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
    }

    /** A safe, offline model of how water and light affect a seedling. */
    private fun openScienceLab() {
        if (learningLocked) return showDailyLimitDialog()
        val water = android.widget.CheckBox(this).apply {
            text = "पौधे को पर्याप्त पानी मिलता है"
            setTextColor(0xFFEAF4FF.toInt())
            isChecked = true
        }
        val light = android.widget.CheckBox(this).apply {
            text = "पौधे को पर्याप्त रोशनी मिलती है"
            setTextColor(0xFFEAF4FF.toInt())
            isChecked = true
        }
        val result = TextView(this).apply {
            text = "पानी और रोशनी बदलकर देखें कि पौधे पर क्या असर हो सकता है।"
            textSize = 14f
            setTextColor(0xFF77DDE8.toInt())
            setPadding(0, 14, 0, 8)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 12, 20, 8)
            addView(TextView(this@CurriculumLearningActivity).apply {
                text = "प्रयोग: बीज से नन्हा पौधा"
                textSize = 17f
                setTextColor(0xFFEAF4FF.toInt())
            })
            addView(TextView(this@CurriculumLearningActivity).apply {
                text = "यह केवल स्क्रीन पर चलने वाला शैक्षिक सिमुलेशन है। असली पौधों के परिणाम मिट्टी, तापमान और बीज के अनुसार बदलते हैं।"
                textSize = 12f
                setTextColor(0xFFB8C9D8.toInt())
                setPadding(0, 8, 0, 10)
            })
            addView(water)
            addView(light)
            addView(Button(this@CurriculumLearningActivity).apply {
                text = "सिमुलेशन चलाएँ"
                isAllCaps = false
                setOnClickListener {
                    result.text = when {
                        water.isChecked && light.isChecked ->
                            "दोनों उपलब्ध: बीज को अंकुरित होने और पौधे को बढ़ने के लिए सामान्यतः बेहतर परिस्थितियाँ मिलती हैं।"
                        water.isChecked ->
                            "पानी है, रोशनी कम है: अंकुर निकल सकता है, लेकिन आगे की स्वस्थ वृद्धि प्रभावित हो सकती है।"
                        light.isChecked ->
                            "रोशनी है, पानी नहीं: बीज और पौधे को पानी की कमी से वृद्धि में कठिनाई हो सकती है।"
                        else ->
                            "पानी और रोशनी दोनों कम: अंकुरण और वृद्धि रुक सकती है। पौधे की जरूरतें पूरी करना जरूरी है।"
                    }
                }
            })
            addView(result)
        }
        AlertDialog.Builder(this).setTitle("वर्चुअल साइंस लैब")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("बंद", null).show()
    }

    /** Age-banded offline multiple-choice quiz; answers remain in this screen only. */
    private fun openLearningQuiz() {
        if (learningLocked) return showDailyLimitDialog()
        val age = EditText(this).apply {
            hint = "उम्र 3–10 वर्ष"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("6")
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 8, 20, 0)
            addView(TextView(this@CurriculumLearningActivity).apply {
                text = "बच्चे की उम्र के अनुसार प्रश्न चुनेंगे। यह अभ्यास है, परीक्षा नहीं।"
                setTextColor(0xFFEAF4FF.toInt())
            })
            addView(age)
        }
        AlertDialog.Builder(this).setTitle("इंटरैक्टिव क्विज़")
            .setView(form).setNegativeButton("रद्द", null)
            .setPositiveButton("शुरू करें") { _, _ ->
                val years = age.text.toString().toIntOrNull()
                if (years == null || years !in 3..10) {
                    showMessage("उम्र जाँचें", "उम्र 3 से 10 वर्ष के बीच रखें।")
                } else {
                    runLearningQuiz(if (years <= 5) 0 else if (years <= 8) 1 else 2)
                }
            }.show()
    }

    private fun runLearningQuiz(level: Int) {
        data class QuizQuestion(
            val prompt: String,
            val options: Array<String>,
            val answer: Int,
            val hint: String
        )
        val questions = when (level) {
            0 -> listOf(
                QuizQuestion("एक और एक कितने?", arrayOf("1", "2", "3"), 1, "एक चीज़ के साथ एक और चीज़ गिनें।"),
                QuizQuestion("घास का सामान्य रंग?", arrayOf("हरा", "नीला", "काला"), 0, "पेड़ों की पत्तियों जैसा रंग सोचें।"),
                QuizQuestion("कौन उड़ सकता है?", arrayOf("मछली", "चिड़िया", "गाय"), 1, "इसके पंख होते हैं।"),
                QuizQuestion("दिन में आकाश में क्या चमकता है?", arrayOf("सूरज", "तारा", "दीया"), 0, "यह दिन को रोशन करता है।"),
                QuizQuestion("दो के बाद कौन-सी संख्या?", arrayOf("1", "3", "5"), 1, "एक, दो, फिर आगे गिनें।")
            )
            1 -> listOf(
                QuizQuestion("28 + 15 = ?", arrayOf("33", "43", "53"), 1, "20 + 10 और 8 + 5 अलग जोड़ें।"),
                QuizQuestion("पौधे को क्या चाहिए?", arrayOf("पानी और रोशनी", "प्लास्टिक", "धुआँ"), 0, "पौधे की देखभाल के बारे में सोचें।"),
                QuizQuestion("'बच्चे' का एकवचन?", arrayOf("बच्चा", "बच्चियाँ", "बच्चों"), 0, "एक व्यक्ति के लिए शब्द चुनें।"),
                QuizQuestion("एक सप्ताह में कितने दिन?", arrayOf("5", "6", "7"), 2, "सोमवार से रविवार तक गिनें।"),
                QuizQuestion("पानी गर्म होकर भाप बने तो?", arrayOf("जमना", "वाष्पीकरण", "पिघलना"), 1, "तरल से गैस बनने की प्रक्रिया।")
            )
            else -> listOf(
                QuizQuestion("347 का विस्तारित रूप?", arrayOf("300+40+7", "30+4+7", "300+7"), 0, "सैकड़ा, दहाई और इकाई अलग करें।"),
                QuizQuestion("48 का 25% कितना?", arrayOf("8", "12", "24"), 1, "25% एक चौथाई के बराबर है।"),
                QuizQuestion("पौधे भोजन बनाने में किसका उपयोग करते हैं?", arrayOf("प्रकाश", "प्लास्टिक", "रेत ही"), 0, "प्रकाश संश्लेषण याद करें।"),
                QuizQuestion("वाक्य में क्रिया चुनें: 'सीमा किताब पढ़ती है।'", arrayOf("सीमा", "किताब", "पढ़ती है"), 2, "काम बताने वाला शब्द खोजें।"),
                QuizQuestion("निष्पक्ष प्रयोग में सामान्यतः क्या बदलते हैं?", arrayOf("एक समय में एक कारक", "सभी कारक", "कोई माप नहीं"), 0, "तुलना के लिए बाकी स्थितियाँ समान रखें।")
            )
        }
        var score = 0
        var attempted = 0
        fun showQuestion(index: Int) {
            if (index >= questions.size) {
                showMessage(
                    "क्विज़ पूरा हुआ",
                    "प्रयास किए गए: $attempted / ${questions.size}\nसही उत्तर: $score\nगलत उत्तर सीखने का अवसर हैं। संकेत देखकर फिर अभ्यास करें।"
                )
                return
            }
            val question = questions[index]
            var selected = -1
            AlertDialog.Builder(this)
                .setTitle("प्रश्न ${index + 1} / ${questions.size}")
                .setMessage(question.prompt)
                .setSingleChoiceItems(question.options, -1) { _, which -> selected = which }
                .setNeutralButton("संकेत") { _, _ ->
                    showMessage("छोटा संकेत", question.hint)
                    showQuestion(index)
                }
                .setNegativeButton("छोड़ें") { _, _ -> showQuestion(index + 1) }
                .setPositiveButton("जाँचें") { _, _ ->
                    if (selected < 0) {
                        showMessage("एक विकल्प चुनें", "उत्तर देने के लिए कोई विकल्प चुनें।")
                        showQuestion(index)
                    } else {
                        attempted++
                        if (selected == question.answer) score++
                        val feedback = if (selected == question.answer) {
                            "सही प्रयास! आगे बढ़ें।"
                        } else {
                            "अच्छा प्रयास। संकेत: ${question.hint}"
                        }
                        AlertDialog.Builder(this).setTitle("उत्तर पर प्रतिक्रिया")
                            .setMessage(feedback).setPositiveButton("अगला") { _, _ ->
                                showQuestion(index + 1)
                            }.show()
                    }
                }.show()
        }
        showQuestion(0)
    }

    private fun openStoryLearning() {
        if (learningLocked) return showDailyLimitDialog()
        val titles = arrayOf("नीम का नन्हा पौधा", "ईमानदार छोटी चिड़िया", "मिलकर बना सुरक्षित रास्ता")
        val stories = arrayOf(
            "मीरा ने देखा कि आँगन का नन्हा पौधा झुक रहा है। उसने दादी को बुलाया। दोनों ने मिट्टी देखी और जरूरत के अनुसार पानी दिया। अगले दिन मीरा ने नई पत्ती देखी।",
            "एक छोटी चिड़िया को रास्ते में सिक्का मिला। उसने उसे दुकानदार को दिखाया ताकि मालिक को लौटाया जा सके। चिड़िया ने सीखा कि ईमानदारी से भरोसा बढ़ता है।",
            "बारिश के बाद रास्ते में पानी भर गया। बच्चों ने अकेले पार करने के बजाय बड़े व्यक्ति को बुलाया। सबने मिलकर सुरक्षित रास्ता चुना।"
        )
        val qs = arrayOf(
            arrayOf("पौधा कैसा दिख रहा था?", "मीरा ने किससे मदद ली?", "पौधे की देखभाल कैसे करें?"),
            arrayOf("चिड़िया को क्या मिला?", "उसने दुकानदार को क्यों बताया?", "ईमानदारी का उदाहरण दें।"),
            arrayOf("रास्ते में क्या हुआ?", "बच्चों ने बड़े व्यक्ति को क्यों बुलाया?", "सुरक्षित निर्णय का उदाहरण दें।")
        )
        AlertDialog.Builder(this).setTitle("कहानी चुनें").setItems(titles) { _, i ->
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(18, 12, 18, 12)
            }
            content.addView(TextView(this).apply {
                text = stories[i]
                textSize = 17f
                setTextColor(0xFFEAF4FF.toInt())
                setPadding(0, 0, 0, 14)
                contentDescription = "कहानी: ${titles[i]}"
            })
            content.addView(TextView(this).apply {
                text = "सोचें और अपने शब्दों में जवाब दें। बोलकर, लिखकर या इशारे से उत्तर देना ठीक है।"
                textSize = 13f
                setTextColor(0xFF77DDE8.toInt())
            })
            val responses = mutableListOf<EditText>()
            qs[i].forEachIndexed { index, question ->
                content.addView(TextView(this).apply {
                    text = "${index + 1}. $question"
                    textSize = 15f
                    setTextColor(0xFFEAF4FF.toInt())
                    setPadding(0, 12, 0, 4)
                })
                val answer = EditText(this).apply {
                    hint = "अपना उत्तर (वैकल्पिक)"
                    setTextColor(Color.WHITE)
                    setHintTextColor(0xFF9FB5C8.toInt())
                    minLines = 1
                    maxLines = 3
                }
                responses.add(answer)
                content.addView(answer)
            }
            val review = TextView(this).apply {
                textSize = 13f
                setTextColor(0xFFFFD38A.toInt())
                setPadding(0, 12, 0, 0)
            }
            content.addView(Button(this).apply {
                text = "अभिभावक समीक्षा"
                isAllCaps = false
                setOnClickListener {
                    val count = responses.count { it.text.toString().isNotBlank() }
                    review.text = if (count == 0) {
                        "पहले बच्चे को कहानी पर सोचने और जवाब देने का समय दें।"
                    } else {
                        "$count उत्तर लिखे गए। बच्चे को अपने शब्दों में समझाने दें; अलग और उचित उत्तर भी स्वीकार करें।"
                    }
                }
            })
            content.addView(review)
            AlertDialog.Builder(this).setTitle(titles[i])
                .setView(ScrollView(this).apply { addView(content) })
                .setPositiveButton("बंद", null).show()
        }.setNegativeButton("बंद", null).show()
    }

    private fun openAbacusBoard() {
        if (learningLocked) return showDailyLimitDialog()
        data class RodState(var heavenActive: Boolean = false, val earthActive: BooleanArray = BooleanArray(4))
        val rods = arrayOf(RodState(), RodState())
        val rodContainers = arrayOfNulls<LinearLayout>(2)
        val display = TextView(this).apply {
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(0xFF77DDE8.toInt())
            setPadding(12, 18, 12, 18)
        }
        val explanation = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFFEAF4FF.toInt())
            setPadding(8, 4, 8, 12)
        }
        fun rodValue(state: RodState): Int =
            (if (state.heavenActive) 5 else 0) + state.earthActive.count { it }
        fun refresh() {
            val tens = rodValue(rods[0])
            val ones = rodValue(rods[1])
            display.text = "संख्या: ${tens * 10 + ones}"
            explanation.text = "ऊपरी मोती = 5  •  निचले प्रत्येक मोती = 1\nकेवल सक्रिय मोती गिने जाते हैं।"
            rods.forEachIndexed { index, state ->
                val container = rodContainers[index] ?: return@forEachIndexed
                val buttons = (0 until container.childCount).map { container.getChildAt(it) }
                buttons.forEachIndexed { beadIndex, view ->
                    if (view is Button) {
                        val active = if (beadIndex == 0) state.heavenActive else state.earthActive[beadIndex - 1]
                        view.text = if (active) "●" else "○"
                        view.contentDescription = if (active) "सक्रिय मोती" else "निष्क्रिय मोती"
                    }
                }
            }
        }
        val board = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 8, 18, 8)
            addView(display)
            addView(explanation)
        }
        listOf("दहाई", "इकाई").forEachIndexed { index, label ->
            board.addView(TextView(this).apply {
                text = "$label का स्थान"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(0xFF77DDE8.toInt())
                setPadding(0, 10, 0, 4)
            })
            val beads = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                setBackgroundColor(0xFF142638.toInt())
                setPadding(6, 8, 6, 8)
            }
            rodContainers[index] = beads
            beads.addView(Button(this).apply {
                text = "○"
                textSize = 22f
                isAllCaps = false
                setOnClickListener {
                    rods[index].heavenActive = !rods[index].heavenActive
                    refresh()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            repeat(4) { bead ->
                beads.addView(Button(this).apply {
                    text = "○"
                    textSize = 22f
                    isAllCaps = false
                    setOnClickListener {
                        rods[index].earthActive[bead] = !rods[index].earthActive[bead]
                        refresh()
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            board.addView(beads)
        }
        board.addView(Button(this).apply {
            text = "सभी मोती रीसेट करें"
            isAllCaps = false
            setOnClickListener {
                rods.forEach { state ->
                    state.heavenActive = false
                    state.earthActive.fill(false)
                }
                refresh()
            }
        })
        refresh()
        AlertDialog.Builder(this)
            .setTitle("वर्चुअल सोरोबान • 0–99")
            .setView(ScrollView(this).apply { addView(board) })
            .setPositiveButton("बंद", null)
            .show()
    }

    private fun openDrawingTeacher() {
        if (learningLocked) return showDailyLimitDialog()
        val prompt = TextView(this).apply {
            text = "आज का चित्र: एक पौधा बनाएँ।\n1. मिट्टी की रेखा बनाएँ।\n2. तना और पत्तियाँ जोड़ें।\n3. फूल या फल अपनी कल्पना से बनाएँ।\n\nकोई एक सही चित्र नहीं।"
            textSize = 15f; setTextColor(0xFFEAF4FF.toInt()); setPadding(12, 12, 12, 12)
        }
        val pad = LearningDrawingPad()
        val colors = listOf(
            "नीला" to Color.CYAN, "हरा" to Color.GREEN, "पीला" to Color.YELLOW,
            "लाल" to Color.RED, "सफेद" to Color.WHITE
        )
        val palette = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            colors.forEach { (label, color) ->
                addView(Button(this@CurriculumLearningActivity).apply {
                    text = label
                    setOnClickListener { pad.setDrawingColor(color) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(prompt)
            addView(palette)
            addView(pad, LinearLayout.LayoutParams(-1, 340))
            val recognition = TextView(this@CurriculumLearningActivity).apply {
                text = "आकार पहचानने के लिए एक बंद आकृति को एक स्ट्रोक में बनाएँ।"
                textSize = 12f
                setTextColor(0xFF77DDE8.toInt())
                setPadding(10, 8, 10, 8)
            }
            addView(Button(this@CurriculumLearningActivity).apply {
                text = "बने हुए आकार पहचानें"
                isAllCaps = false
                setOnClickListener { recognition.text = pad.describeShapes() }
            })
            addView(recognition)
            addView(Button(this@CurriculumLearningActivity).apply {
                text = "चित्र साफ़ करें"
                setOnClickListener { pad.clearDrawing() }
            })
        }
        AlertDialog.Builder(this).setTitle("ड्रॉइंग टीचर")
            .setView(controls).setPositiveButton("पूरा", null).show()
    }

    private inner class LearningDrawingPad : View(this@CurriculumLearningActivity) {
        private val strokes = mutableListOf<Pair<Path, Int>>()
        private val strokePoints = mutableListOf<List<PointF>>()
        private val currentPoints = mutableListOf<PointF>()
        private var current = Path()
        private var currentColor = 0xFF38C8D4.toInt()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = currentColor; style = Paint.Style.STROKE; strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        init { setBackgroundColor(0xFF102131.toInt()) }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            strokes.forEach { (path, color) -> paint.color = color; canvas.drawPath(path, paint) }
            paint.color = currentColor
            canvas.drawPath(current, paint)
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    current = Path().apply { moveTo(event.x, event.y) }
                    currentPoints.clear()
                    currentPoints.add(PointF(event.x, event.y))
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    current.lineTo(event.x, event.y)
                    val last = currentPoints.lastOrNull()
                    if (last == null || kotlin.math.hypot(
                            (event.x - last.x).toDouble(), (event.y - last.y).toDouble()
                        ) >= 4.0
                    ) currentPoints.add(PointF(event.x, event.y))
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    current.lineTo(event.x, event.y)
                    currentPoints.add(PointF(event.x, event.y))
                    strokes.add(current to paint.color)
                    strokePoints.add(currentPoints.map { PointF(it.x, it.y) })
                    current = Path()
                    currentPoints.clear()
                    invalidate()
                    return true
                }
            }
            return true
        }
        fun setDrawingColor(color: Int) { currentColor = color; paint.color = color; invalidate() }
        fun clearDrawing() {
            strokes.clear()
            strokePoints.clear()
            currentPoints.clear()
            current.reset()
            invalidate()
        }

        /** Geometry heuristic only; this is not an ML model or image-understanding claim. */
        fun describeShapes(): String {
            if (strokePoints.isEmpty()) return "पहले कैनवास पर कोई आकृति बनाएँ।"
            val labels = strokePoints.mapNotNull { classifyClosedShape(it) }
            if (labels.isEmpty()) {
                return "अभी कोई स्पष्ट बंद आकृति नहीं मिली। एक वृत्त, त्रिकोण या आयत को एक ही स्ट्रोक में बनाकर देखें।"
            }
            val counts = labels.groupingBy { it }.eachCount()
            return buildString {
                append("ऑफलाइन ज्यामितीय अनुमान:\n")
                append("वृत्त: ${counts["वृत्त"] ?: 0}  •  त्रिकोण: ${counts["त्रिकोण"] ?: 0}  •  आयत: ${counts["आयत"] ?: 0}")
                append("\nयह सरल रेखा-ज्यामिति पर आधारित अनुमान है, AI/ML vision नहीं। हाथ से बने चित्र में गलती हो सकती है।")
            }
        }

        private fun classifyClosedShape(points: List<PointF>): String? {
            if (points.size < 12) return null
            val first = points.first()
            val last = points.last()
            val minX = points.minOf { it.x }
            val maxX = points.maxOf { it.x }
            val minY = points.minOf { it.y }
            val maxY = points.maxOf { it.y }
            val width = maxX - minX
            val height = maxY - minY
            if (width < 24f || height < 24f) return null
            val diagonal = kotlin.math.hypot(width.toDouble(), height.toDouble()).toFloat()
            val endDistance = kotlin.math.hypot(
                (last.x - first.x).toDouble(), (last.y - first.y).toDouble()
            ).toFloat()
            if (endDistance > diagonal * 0.24f) return null
            val aspect = width / height
            val centerX = (minX + maxX) / 2f
            val centerY = (minY + maxY) / 2f
            val radii = points.map {
                kotlin.math.hypot((it.x - centerX).toDouble(), (it.y - centerY).toDouble()).toFloat()
            }
            val meanRadius = radii.average().toFloat().coerceAtLeast(1f)
            val variance = radii.map { (it - meanRadius) * (it - meanRadius) }.average().toFloat()
            val radialVariation = kotlin.math.sqrt(variance) / meanRadius
            if (aspect in 0.65f..1.45f && radialVariation < 0.24f) return "वृत्त"

            var anchor = points.first()
            var previous = points[1]
            var corners = 0
            for (index in 2 until points.size) {
                val currentPoint = points[index]
                val ax = (previous.x - anchor.x).toDouble()
                val ay = (previous.y - anchor.y).toDouble()
                val bx = (currentPoint.x - previous.x).toDouble()
                val by = (currentPoint.y - previous.y).toDouble()
                val lengths = kotlin.math.hypot(ax, ay) * kotlin.math.hypot(bx, by)
                if (lengths > 0.0) {
                    val cosine = ((ax * bx + ay * by) / lengths).coerceIn(-1.0, 1.0)
                    val angle = Math.toDegrees(kotlin.math.acos(cosine))
                    val moved = kotlin.math.hypot(
                        (currentPoint.x - anchor.x).toDouble(),
                        (currentPoint.y - anchor.y).toDouble()
                    )
                    if (angle > 38.0 && moved > diagonal * 0.07) {
                        corners++
                        anchor = currentPoint
                    }
                }
                previous = currentPoint
            }
            return when {
                corners in 4..6 && aspect in 0.55f..1.8f -> "आयत"
                corners in 2..3 -> "त्रिकोण"
                else -> null
            }
        }
    }

    private fun openGuardianControls() {
        if (!progress.hasGuardianPin()) return setupGuardianPin()
        val pin = EditText(this).apply {
            hint = "अभिभावक PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("अभिभावक सत्यापन")
            .setMessage("Guardian controls बदलने के लिए PIN डालें।")
            .setView(pin)
            .setNegativeButton("रद्द", null)
            .setPositiveButton("जाँचें") { _, _ ->
                if (progress.verifyGuardianPin(pin.text.toString().toCharArray())) showGuardianSettings()
                else showMessage("गलत PIN", "अभिभावक PIN सही नहीं है।")
            }
            .show()
    }

    private fun setupGuardianPin() {
        val pin = EditText(this).apply {
            hint = "नया 4–12 अंकों का PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Guardian Mode सेट करें")
            .setMessage("PIN केवल इस फोन में salted hash के रूप में रहेगा। Learning progress Android Keystore से encrypt होगी।")
            .setView(pin)
            .setNegativeButton("अभी नहीं", null)
            .setPositiveButton("PIN सुरक्षित करें") { _, _ ->
                runCatching {
                    progress.setGuardianPin(pin.text.toString().toCharArray())
                    progress.setGuardianMode(true)
                }.onSuccess {
                    refreshDashboard()
                    showGuardianSettings()
                }.onFailure { showMessage("सेटअप नहीं हुआ", it.message ?: "कृपया दोबारा प्रयास करें।") }
            }
            .show()
    }

    private fun showGuardianSettings() {
        val current = progress.snapshot()
        val options = arrayOf("15 मिनट", "30 मिनट", "45 मिनट", "60 मिनट", "90 मिनट", "120 मिनट")
        val values = intArrayOf(15, 30, 45, 60, 90, 120)
        val selected = values.indexOf(current.dailyLimitMinutes).takeIf { it >= 0 } ?: 2
        AlertDialog.Builder(this)
            .setTitle("Guardian controls")
            .setMessage("दैनिक अध्ययन सीमा चुनें। Progress और समय इसी फोन में रहते हैं।")
            .setSingleChoiceItems(options, selected) { dialog, which ->
                progress.setDailyLimit(values[which])
                dialog.dismiss()
                showGuardianModeToggle()
            }
            .setNeutralButton("समय सीमा रखें") { _, _ -> showGuardianModeToggle() }
            .setNegativeButton("बंद", null)
            .show()
    }

    private fun showGuardianModeToggle() {
        val enabled = progress.snapshot().guardianMode
        AlertDialog.Builder(this)
            .setTitle("Guardian Mode")
            .setMessage("चालू होने पर दैनिक अध्ययन सीमा लागू होगी। इसे बंद करने के लिए अभिभावक PIN जरूरी है।")
            .setPositiveButton(if (enabled) "बंद करें" else "चालू करें") { _, _ ->
                progress.setGuardianMode(!enabled)
                refreshDashboard()
            }
            .setNegativeButton("रहने दें", null)
            .show()
    }

    private fun showDailyLimitDialog() {
        if (isFinishing || limitDialogVisible) return
        limitDialogVisible = true
        val pin = EditText(this).apply {
            hint = "अभिभावक PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("आज की अध्ययन सीमा पूरी")
            .setMessage("आगे पढ़ाई जारी रखने के लिए अभिभावक की अनुमति आवश्यक है।")
            .setView(pin)
            .setPositiveButton("अभिभावक अनुमति") { _, _ ->
                if (progress.verifyGuardianPin(pin.text.toString().toCharArray())) {
                    progress.grantGuardianOverride(15)
                    limitDialogVisible = false
                    learningLocked = false
                    startStudySession()
                    refreshDashboard()
                } else {
                    Toast.makeText(this, "अभिभावक PIN सही नहीं है।", Toast.LENGTH_SHORT).show()
                    uiHandler.postDelayed({
                        limitDialogVisible = false
                        showDailyLimitDialog()
                    }, 350L)
                }
            }
            .setNegativeButton("बाद में") { _, _ ->
                limitDialogVisible = false
                finish()
            }
            .setCancelable(false)
            .show()
    }

    private fun startStudySession() {
        if (!sessionStarted && !learningLocked) {
            progress.startSession()
            sessionStarted = true
        }
    }

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 15f
        setTextColor(0xFF77DDE8.toInt())
        setPadding(4, 18, 4, 8)
    }

    private fun actionButton(title: String, subtitle: String, click: () -> Unit) = Button(this).apply {
        text = "$title\n$subtitle"
        textSize = 12f
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextColor(0xFFEAF7FF.toInt())
        setBackgroundColor(0xFF183247.toInt())
        setPadding(16, 12, 16, 12)
        elevation = 3f
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 }
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 }

    private fun showMessage(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("ठीक है", null).show()
    }

    private fun showFatal(message: String) {
        AlertDialog.Builder(this).setTitle("Curriculum error").setMessage(message)
            .setPositiveButton("बंद करें") { _, _ -> finish() }.show()
    }
}
