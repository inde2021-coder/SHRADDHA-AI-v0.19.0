package `in`.shraddha.ai.operator.learning

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.operator.OperatorEvent
import `in`.shraddha.ai.operator.OperatorTaskState
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences

/** User-driven per-app training: teach semantic anchors and reusable, verifiable action recipes. */
class AppTrainingActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var appLabel: EditText
    private lateinit var role: Spinner
    private lateinit var target: EditText
    private lateinit var workflow: EditText
    private lateinit var action: Spinner
    private lateinit var scrollDirection: Spinner
    private lateinit var swipeDirection: Spinner
    private lateinit var inputKey: EditText
    private lateinit var expected: EditText
    private val pending = mutableListOf<LearnedStep>()
    private var voiceDrafts: List<TrainingStepDraft> = emptyList()
    private var voiceDraftIndex = 0
    private var currentPackage = ""
    private val store by lazy { AppProfileStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val assistantName = NovaPreferences.getString(
            this, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.NAME
        ).trim().ifBlank { AssistantBrand.NAME }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpUi(24), dpUi(24), dpUi(24), dpUi(24)); setBackgroundColor(0xFF07131D.toInt()) }
        root.addView(TextView(this).apply { text = "$assistantName • APP LEARNING LAB"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE) })
        root.addView(TextView(this).apply { text = "हर ऐप का अलग प्रोफ़ाइल • Hindi/English voice steps • सुरक्षित Workflow"; gravity = Gravity.CENTER; setTextColor(0xFF73DDE7.toInt()); setPadding(0, dpUi(8), 0, dpUi(16)) })
        appLabel = field("ऐप का नाम (पहले स्क्रीन देखें)"); root.addView(appLabel)
        root.addView(button("वर्तमान ऐप/स्क्रीन पहचानें") { captureApp() })
        target = field("स्क्रीन पर दिखने वाला सटीक बटन/फ़ील्ड नाम"); root.addView(target)
        role = spinner(listOf("button", "field", "label", "menu", "tab", "upload")); root.addView(role)
        root.addView(button("इस UI लक्ष्य को सीखकर सहेजें") { saveAnchor() })
        root.addView(TextView(this).apply { text = "वर्कफ़्लो ट्रेनिंग"; setTextColor(Color.WHITE); textSize = 17f; setPadding(0, dpUi(18), 0, dpUi(6)) })
        workflow = field("वर्कफ़्लो नाम (जैसे नया ग्राहक जोड़ना)"); root.addView(workflow)
        action = spinner(listOf("CLICK", "LONG_CLICK", "TYPE", "SELECT_FILE", "BACK", "SCROLL", "SWIPE")); root.addView(action)
        scrollDirection = spinner(listOf("DOWN", "UP")); root.addView(scrollDirection)
        swipeDirection = spinner(listOf("UP", "DOWN", "LEFT", "RIGHT")); root.addView(swipeDirection)
        inputKey = field("TYPE के लिए Variable key / value (जैसे customer_name)"); root.addView(inputKey)
        expected = field("अनिवार्य: चरण के बाद स्क्रीन पर दिखने वाला नया टेक्स्ट"); root.addView(expected)
        root.addView(button("🎙 आवाज़ से Workflow Step भरें") { startVoiceStepInput() })
        root.addView(button("बाकी Voice Drafts हटाएँ") { voiceDrafts = emptyList(); voiceDraftIndex = 0; report("बाकी voice drafts हटा दिए गए। पहले से जोड़े गए steps सुरक्षित हैं।") })
        root.addView(button("वर्तमान लक्ष्य के लिए Workflow Step जोड़ें") { addStep() })
        root.addView(button("पूरा Workflow इस ऐप में सहेजें") { saveWorkflow() })
        root.addView(button("सहेजे गए ऐप प्रोफ़ाइल देखें") { showProfiles() })
        status = TextView(this).apply { setTextColor(0xFFE6F5F7.toInt()); textSize = 13f; setPadding(dpUi(12), dpUi(18), dpUi(12), dpUi(18)); text = "पहले ऐप खोलें और Accessibility अनुमति चालू करें।" }
        root.addView(status)
        root.addView(button("वापस") { finish() })
        intent.getStringExtra("training_app_name")?.trim()?.takeIf { it.isNotBlank() }?.let { appLabel.setText(it) }
        intent.getStringExtra("training_workflow_name")?.trim()?.takeIf { it.isNotBlank() }?.let { workflow.setText(it) }
        val outer = ScrollView(this); outer.addView(root); setContentView(outer)
        restoreTrainingDraft(savedInstanceState)
    }

    /**
     * Android may recreate this Activity while the user is training an app. Keep the
     * reviewed-but-unsaved recipe and remaining voice drafts in saved instance state;
     * these fields contain labels and variable names, never runtime values or secrets.
     */
    private fun restoreTrainingDraft(state: Bundle?) {
        if (state == null) return
        runCatching {
            currentPackage = state.getString(STATE_PACKAGE).orEmpty().take(255)
            appLabel.setText(state.getString(STATE_APP_LABEL).orEmpty().take(160))
            workflow.setText(state.getString(STATE_WORKFLOW).orEmpty().take(120))
            target.setText(state.getString(STATE_TARGET).orEmpty().take(200))
            inputKey.setText(state.getString(STATE_INPUT_KEY).orEmpty().take(100))
            expected.setText(state.getString(STATE_EXPECTED).orEmpty().take(500))
            role.setSelection(state.getInt(STATE_ROLE, 0).coerceIn(0, role.count - 1))
            action.setSelection(state.getInt(STATE_ACTION, 0).coerceIn(0, action.count - 1))
            scrollDirection.setSelection(state.getInt(STATE_SCROLL_DIRECTION, 0).coerceIn(0, scrollDirection.count - 1))
            swipeDirection.setSelection(state.getInt(STATE_SWIPE_DIRECTION, 0).coerceIn(0, swipeDirection.count - 1))
            val steps = JSONArray(state.getString(STATE_PENDING_STEPS).orEmpty())
            require(steps.length() <= 100) { "Training draft contains too many steps." }
            repeat(steps.length()) { index ->
                val item = steps.getJSONObject(index)
                val step = LearnedStep.fromJson(item)
                require(step.action in setOf("CLICK", "LONG_CLICK", "TYPE", "SELECT_FILE", "BACK", "SCROLL", "SWIPE"))
                require(step.id.length in 1..80 && step.targetRole.length <= 80 &&
                    step.targetLabel.length <= 200 && step.inputTemplate.length <= 2_000 &&
                    step.expectedText.length <= 500)
                require(step.scrollDirection in setOf("UP", "DOWN") &&
                    step.swipeDirection in setOf("UP", "DOWN", "LEFT", "RIGHT"))
                pending += step
            }
            val drafts = JSONArray(state.getString(STATE_VOICE_DRAFTS).orEmpty())
            require(drafts.length() <= 8) { "Voice draft contains too many steps." }
            voiceDrafts = (0 until drafts.length()).map { index ->
                val item = drafts.getJSONObject(index)
                val draft = TrainingStepDraft(
                    action = item.optString("action"),
                    targetLabel = item.optString("targetLabel"),
                    inputKey = item.optString("inputKey"),
                    targetRole = item.optString("targetRole", "button"),
                    scrollDirection = item.optString("scrollDirection", "DOWN"),
                    swipeDirection = item.optString("swipeDirection", "UP"),
                    expectedText = item.optString("expectedText")
                )
                require(draft.action in setOf("CLICK", "LONG_CLICK", "TYPE", "SELECT_FILE", "BACK", "SCROLL", "SWIPE"))
                require(draft.targetLabel.length <= 100 && draft.inputKey.length <= 100 &&
                    draft.targetRole.length <= 80 && draft.expectedText.length <= 100)
                require(draft.scrollDirection in setOf("UP", "DOWN") &&
                    draft.swipeDirection in setOf("UP", "DOWN", "LEFT", "RIGHT"))
                draft
            }
            voiceDraftIndex = state.getInt(STATE_VOICE_DRAFT_INDEX, 0)
                .coerceIn(0, voiceDrafts.size)
            if (voiceDraftIndex < voiceDrafts.size) populateVoiceDraft(voiceDrafts[voiceDraftIndex])
            if (pending.isNotEmpty() || voiceDrafts.isNotEmpty()) {
                report("Training draft restore हुआ • ${pending.size} reviewed step(s) • ${(voiceDrafts.size - voiceDraftIndex).coerceAtLeast(0)} voice draft(s) बाकी। पहले वर्तमान ऐप/स्क्रीन से फिर verify करें; कोई action execute नहीं हुआ।")
            }
        }.onFailure {
            pending.clear()
            voiceDrafts = emptyList()
            voiceDraftIndex = 0
            report("पुराना training draft सुरक्षित रूप से restore नहीं हुआ। कोई action execute नहीं हुआ; कृपया दोबारा review करें।")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_PACKAGE, currentPackage.take(255))
        outState.putString(STATE_APP_LABEL, appLabel.text.toString().take(160))
        outState.putString(STATE_WORKFLOW, workflow.text.toString().take(120))
        outState.putString(STATE_TARGET, target.text.toString().take(200))
        outState.putString(STATE_INPUT_KEY, inputKey.text.toString().take(100))
        outState.putString(STATE_EXPECTED, expected.text.toString().take(500))
        outState.putInt(STATE_ROLE, role.selectedItemPosition)
        outState.putInt(STATE_ACTION, action.selectedItemPosition)
        outState.putInt(STATE_SCROLL_DIRECTION, scrollDirection.selectedItemPosition)
        outState.putInt(STATE_SWIPE_DIRECTION, swipeDirection.selectedItemPosition)
        outState.putString(STATE_PENDING_STEPS, JSONArray().apply {
            pending.take(100).forEach { put(it.toJson()) }
        }.toString())
        outState.putString(STATE_VOICE_DRAFTS, JSONArray().apply {
            voiceDrafts.take(8).forEach { draft ->
                put(JSONObject()
                    .put("action", draft.action)
                    .put("targetLabel", draft.targetLabel.take(100))
                    .put("inputKey", draft.inputKey.take(100))
                    .put("targetRole", draft.targetRole.take(80))
                    .put("scrollDirection", draft.scrollDirection)
                    .put("swipeDirection", draft.swipeDirection)
                    .put("expectedText", draft.expectedText.take(100)))
            }
        }.toString())
        outState.putInt(STATE_VOICE_DRAFT_INDEX, voiceDraftIndex.coerceIn(0, 8))
        super.onSaveInstanceState(outState)
    }

    private fun startVoiceStepInput() {
        val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, NovaPreferences.getString(
                this@AppTrainingActivity, NovaPreferences.Keys.LANGUAGE, "hi-IN"
            ))
            putExtra(RecognizerIntent.EXTRA_PROMPT, "उदाहरण: click Search until Results then type customer_name into Name until Customer profile; या हिंदी में बटन दबाओ फिर नीचे स्क्रॉल जब तक परिणाम दिखें")
        }
        runCatching { startActivityForResult(speech, REQUEST_TRAINING_STEP_VOICE) }
            .onFailure { report("Voice input उपलब्ध नहीं है। आप fields manually भर सकते हैं।") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_TRAINING_STEP_VOICE) return
        if (resultCode != RESULT_OK) {
            report("Voice step input रद्द हुआ। कोई step नहीं जोड़ा गया।")
            return
        }
        val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        val drafts = TrainingStepVoiceParser.parseSequence(spoken)
        if (drafts == null) {
            report("Voice plan समझ नहीं आया। अधिकतम 8 steps को 'then' या 'फिर' से अलग बोलें; हर step में target और नया postcondition दें। कोई action execute नहीं हुआ।")
            return
        }
        voiceDrafts = drafts
        voiceDraftIndex = 0
        populateVoiceDraft(drafts.first())
        val overview = drafts.mapIndexed { index, draft ->
            (index + 1).toString() + ". " + draft.action + " → " +
                draft.targetLabel.ifBlank { draft.swipeDirection.takeIf { draft.action == "SWIPE" } ?: draft.action } +
                " • अपेक्षित: " + draft.expectedText
        }.joinToString("\n")
        report("Voice से " + drafts.size + " reviewable draft(s) बने:\n" + overview +
            "\n\nएक-एक करके वर्तमान स्क्रीन पर target/postcondition जाँचें और Add Step दबाएँ। हर अगला draft तभी खुलेगा; कोई action execute या workflow save नहीं हुआ।")
    }

    private fun populateVoiceDraft(draft: TrainingStepDraft) {
        val actionIndex = listOf("CLICK", "LONG_CLICK", "TYPE", "SELECT_FILE", "BACK", "SCROLL", "SWIPE").indexOf(draft.action)
        if (actionIndex >= 0) action.setSelection(actionIndex)
        target.setText(draft.targetLabel)
        inputKey.setText(draft.inputKey)
        val roleIndex = listOf("button", "field", "label", "menu", "tab", "upload").indexOf(draft.targetRole)
        if (roleIndex >= 0) role.setSelection(roleIndex)
        scrollDirection.setSelection(if (draft.scrollDirection == "UP") 1 else 0)
        swipeDirection.setSelection(listOf("UP", "DOWN", "LEFT", "RIGHT").indexOf(draft.swipeDirection).coerceAtLeast(0))
        expected.setText(draft.expectedText)
    }

    private fun captureApp() {
        val snapshot = ShraddhaAccessibilityService.captureVisibleScreen()
        if (snapshot == null) { report("स्क्रीन उपलब्ध नहीं। Accessibility सेवा चालू करें।"); return }
        currentPackage = snapshot.packageName
        if (appLabel.text.isNullOrBlank()) appLabel.setText(currentPackage)
        report("ऐप: $currentPackage\nस्क्रीन तत्व: ${snapshot.elements.size}\n\n" + snapshot.elements.take(45).joinToString("\n") { e -> "${if (e.clickable) "[BUTTON]" else if (e.editable) "[FIELD]" else "[TEXT]"} ${e.text.ifBlank { e.description.ifBlank { e.hintText } }.take(100)} • ${e.id}" })
    }

    private fun saveAnchor() {
        val snapshot = ShraddhaAccessibilityService.captureVisibleScreen() ?: return report("पहले वर्तमान स्क्रीन पहचानें।")
        currentPackage = snapshot.packageName
        val label = target.text.toString().trim(); if (label.isBlank()) return report("UI लक्ष्य का नाम लिखें।")
        val item = snapshot.elements.filter { it.text.equals(label, true) || it.description.equals(label, true) || it.hintText.equals(label, true) }.maxByOrNull { e -> (if (e.clickable) 2 else 0) + (if (e.editable) 2 else 0) } ?: return report("यह नाम वर्तमान स्क्रीन पर नहीं मिला।")
        val selectedRole = role.selectedItem.toString()
        val stableResourceId = item.id.takeIf { it.contains(":id/") }.orEmpty()
        val anchor = SemanticAnchor(selectedRole, label, stableResourceId, item.description, item.className, packageName = snapshot.packageName, confidence = 1f)
        val saved = runCatching { store.upsertAnchor(snapshot.packageName, appLabel.text.toString().ifBlank { snapshot.packageName }, anchor); true }.getOrDefault(false)
        report(if (saved) "सीखा गया: $selectedRole • $label\nResource ID: ${stableResourceId.ifBlank { "semantic text/hint" }}" else "प्रोफ़ाइल सेव नहीं हो सकी।")
    }

    private fun addStep() {
        val snapshot = ShraddhaAccessibilityService.captureVisibleScreen()
            ?: return report("चरण जोड़ने से पहले प्रशिक्षित ऐप की वर्तमान स्क्रीन पढ़ना आवश्यक है।")
        if (currentPackage.isNotBlank() && currentPackage != snapshot.packageName && pending.isNotEmpty()) {
            return report("ऐप बदल गया है। पहले इसी ऐप का Workflow पूरा करें; अलग ऐप के चरण एक Workflow में नहीं जोड़े जा सकते।")
        }
        currentPackage = snapshot.packageName
        val type = action.selectedItem.toString(); val label = target.text.toString().trim()
        val key = inputKey.text.toString().trim()
        val expectedText = expected.text.toString().trim()
        if (type in listOf("CLICK", "LONG_CLICK", "TYPE") && label.isBlank()) return report("पहले target label लिखें और उसे anchor के रूप में सहेजें।")
        if (type == "CLICK" && snapshot.elements.count { element ->
                element.clickable && !element.password &&
                    (element.text.equals(label, true) || element.description.equals(label, true))
            } != 1) return report("CLICK चरण के लिए वर्तमान स्क्रीन पर इसी नाम का एक unique clickable target होना चाहिए।")
        if (type == "LONG_CLICK" && snapshot.elements.count { element ->
                !element.password &&
                    (element.text.equals(label, true) || element.description.equals(label, true))
            } != 1) return report("LONG_CLICK चरण के लिए वर्तमान स्क्रीन पर इसी नाम का एक unique visible target होना चाहिए।")
        if (type == "TYPE" && snapshot.elements.count { element ->
                element.editable && !element.password &&
                    listOf(element.id, element.text, element.description, element.hintText).any { it.equals(label, true) }
            } != 1) return report("TYPE चरण के लिए वर्तमान स्क्रीन पर इसी नाम का एक unique editable field होना चाहिए।")
        if (expectedText.isBlank()) return report("हर चरण के बाद दिखने वाला स्पष्ट नया टेक्स्ट अनिवार्य है। केवल टैप या स्क्रीन बदलना सफलता का प्रमाण नहीं है।")
        if (type == "SELECT_FILE" && key.isBlank()) return report("फ़ाइल का सटीक नाम/variable key दें, जैसे Rahul.jpg।")
        if (type == "TYPE" && key.isBlank()) return report("TYPE चरण के लिए variable key आवश्यक है; वास्तविक संवेदनशील डेटा सेव न करें।")
        val safety = OperatorSafetyPolicy.assess(type, label, key)
        if (safety.risk == OperatorSafetyPolicy.Risk.BLOCK) return report(safety.reason)
        val targetRole = if (type == "TYPE") "field" else role.selectedItem.toString()
        pending.add(LearnedStep(action = type, targetRole = targetRole, targetLabel = label, inputTemplate = key, expectedText = expectedText, destructive = safety.risk == OperatorSafetyPolicy.Risk.CONFIRM, scrollDirection = if (type == "SCROLL") scrollDirection.selectedItem.toString() else "DOWN", swipeDirection = if (type == "SWIPE") swipeDirection.selectedItem.toString() else "UP"))
        val summary = "Step जोड़ा गया: " + pending.size + "\n" +
            pending.joinToString("\n") { it.action + " → " + it.targetLabel.ifBlank { "(none)" } }
        if (voiceDraftIndex < voiceDrafts.size) {
            voiceDraftIndex++
            if (voiceDraftIndex < voiceDrafts.size) {
                populateVoiceDraft(voiceDrafts[voiceDraftIndex])
                report(summary + "\n\nअगला voice draft " + (voiceDraftIndex + 1) + "/" + voiceDrafts.size +
                    " भरा गया। पहले प्रशिक्षित ऐप में अगली स्क्रीन पर जाएँ, फिर target और postcondition verify करके Add Step दबाएँ।")
            } else {
                val total = voiceDrafts.size
                voiceDrafts = emptyList()
                voiceDraftIndex = 0
                report(summary + "\n\nसभी " + total + " voice drafts अलग-अलग जाँचकर जोड़े गए। अब पूरा Workflow review करके Save करें।")
            }
        } else report(summary)
    }

    private fun saveWorkflow() {
        if (voiceDraftIndex < voiceDrafts.size) return report("अभी " + (voiceDrafts.size - voiceDraftIndex) + " voice draft(s) बाकी हैं। उन्हें एक-एक करके verify करके जोड़ें या पहले बाकी Voice Drafts हटाएँ दबाएँ।")
        val snapshot = ShraddhaAccessibilityService.captureVisibleScreen() ?: return report("पहले प्रशिक्षित ऐप खोलें।")
        if (currentPackage.isNotBlank() && currentPackage != snapshot.packageName && pending.isNotEmpty()) {
            return report("प्रशिक्षण के दौरान ऐप बदल गया है। Workflow को पुराने ऐप में सहेजने के लिए उसी ऐप पर वापस जाएँ।")
        }
        currentPackage = snapshot.packageName
        val name = workflow.text.toString().trim(); if (name.isBlank() || pending.isEmpty()) return report("Workflow नाम और कम से कम एक step आवश्यक है।")
        val validation = WorkflowPlanValidator.validate(currentPackage, name, pending.toList(), emptyMap())
        if (!validation.valid) return report("Workflow सहेजा नहीं गया: ${validation.message}")
        val ok = runCatching { store.saveWorkflow(currentPackage, appLabel.text.toString().ifBlank { currentPackage }, name, pending.toList()); true }.getOrDefault(false)
        if (ok) { val count = pending.size; pending.clear(); voiceDrafts = emptyList(); voiceDraftIndex = 0; report("'$name' सेव हुआ। $count चरण।\nअब रन करते समय हर स्क्रीन पर लक्ष्य दोबारा खोजा जाएगा।") } else report("Workflow सेव नहीं हुआ।")
    }

    private fun showProfiles() { report(store.all().joinToString("\n\n") { "${it.displayName} (${it.packageName})\nAnchors: ${it.anchors.size}\nWorkflows: ${it.workflows.keys.joinToString()}" }.ifBlank { "अभी कोई ऐप प्रोफ़ाइल नहीं है।" }) }
    private fun report(text: String) { status.text = text }
    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText; setHintTextColor(0xFF8BAFB8.toInt()); setTextColor(Color.WHITE); textSize = 14f
        setPadding(dpUi(16), dpUi(12), dpUi(16), dpUi(12))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF102A36.toInt()); cornerRadius = 18f; setStroke(1, 0xFF2D8490.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
    }
    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(this@AppTrainingActivity, android.R.layout.simple_spinner_dropdown_item, items)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF102A36.toInt()); cornerRadius = 16f; setStroke(1, 0xFF2D8490.toInt())
        }
        setPadding(dpUi(14), dpUi(8), dpUi(14), dpUi(8))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
    }
    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(0xFF04161C.toInt())
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF38C7D2.toInt()); cornerRadius = 18f; setStroke(1, 0xFF8AF1F1.toInt())
        }
        elevation = 7f; setPadding(dpUi(18), dpUi(12), dpUi(18), dpUi(12))
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
    }

    companion object {
        private const val REQUEST_TRAINING_STEP_VOICE = 7421
        private const val STATE_PACKAGE = "training_package"
        private const val STATE_APP_LABEL = "training_app_label"
        private const val STATE_WORKFLOW = "training_workflow"
        private const val STATE_TARGET = "training_target"
        private const val STATE_INPUT_KEY = "training_input_key"
        private const val STATE_EXPECTED = "training_expected"
        private const val STATE_ROLE = "training_role"
        private const val STATE_ACTION = "training_action"
        private const val STATE_SCROLL_DIRECTION = "training_scroll_direction"
        private const val STATE_SWIPE_DIRECTION = "training_swipe_direction"
        private const val STATE_PENDING_STEPS = "training_pending_steps"
        private const val STATE_VOICE_DRAFTS = "training_voice_drafts"
        private const val STATE_VOICE_DRAFT_INDEX = "training_voice_draft_index"
    }

    private fun dpUi(value: Int): Int = (value * resources.displayMetrics.density).toInt()

}
