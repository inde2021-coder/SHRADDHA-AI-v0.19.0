package `in`.shraddha.ai.operator

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import org.json.JSONArray
import `in`.shraddha.ai.operator.learning.AppProfileStore
import `in`.shraddha.ai.operator.learning.AppTrainingActivity
import `in`.shraddha.ai.operator.learning.AppTrainingProfile
import `in`.shraddha.ai.operator.learning.AdaptiveWorkflowRunner
import `in`.shraddha.ai.operator.learning.NaturalLanguageWorkflowRouter
import `in`.shraddha.ai.future.Risk
import `in`.shraddha.ai.future.LocalAuditTrail
import `in`.shraddha.ai.future.ShraddhaIntegrationHub
import `in`.shraddha.ai.future.WorkflowStatus
import `in`.shraddha.ai.future.toMainBrainRequest
import `in`.shraddha.ai.future.WellbeingCheckInStore
import `in`.shraddha.ai.future.WellbeingCheckInPolicy
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.link.DeviceCredentialStore
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.VoiceGatewaySettings

/** Operator console: exposes real Android accessibility actions and live observation feedback. */
class OperatorActivity : Activity() {
    private lateinit var log: TextView
    private lateinit var appName: EditText
    private lateinit var target: EditText
    private lateinit var typed: EditText
    private lateinit var typedTarget: EditText
    private lateinit var commandInput: EditText
    @Volatile private var activeUniversalEngine: OperatorEngine? = null
    @Volatile private var activeLearnedRunner: `in`.shraddha.ai.operator.learning.AdaptiveWorkflowRunner? = null
    private var wellbeingSettingsDialog: android.app.AlertDialog? = null

    private fun postOperatorUi(block: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) block()
        }
    }

    @Synchronized
    private fun registerActiveEngine(engine: OperatorEngine): Boolean {
        if (isFinishing || isDestroyed) {
            engine.cancel()
            return false
        }
        val current = activeUniversalEngine
        if (current != null && !current.isCancelled()) {
            engine.cancel()
            return false
        }
        activeUniversalEngine = engine
        return true
    }

    @Synchronized
    private fun clearActiveEngine(engine: OperatorEngine) {
        if (activeUniversalEngine === engine) activeUniversalEngine = null
    }

    private fun openWellbeingCheckInSettings() {
        val store = WellbeingCheckInStore(applicationContext)
        val current = store.settings()
        val deviceId = runCatching {
            DeviceCredentialStore(applicationContext).loadResult().getOrNull()?.deviceId.orEmpty()
        }.getOrDefault("")
        val activitySync = Switch(this).apply {
            text = "Paired devices के साथ activity timestamps साझा करें (OFF by default)"
            isChecked = store.isActivitySyncEnabled()
            setTextColor(Color.WHITE)
            textSize = 13f
        }
        val enabled = Switch(this).apply {
            text = "मैं 48 घंटे की निष्क्रियता के बाद check-in reminder की अनुमति देता/देती हूँ"
            isChecked = current.enabled
            setTextColor(Color.WHITE)
            textSize = 14f
        }
        fun input(hint: String, value: String): EditText = EditText(this).apply {
            this.hint = hint
            setText(value)
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF8DB5C8.toInt())
        }
        val primary = input("प्राथमिक फोन नंबर (+91…)", current.primaryNumber)
        val alternate = input("वैकल्पिक नंबर (वैकल्पिक)", current.alternateNumber)
        val threshold = input("निष्क्रियता घंटे (24–720)", current.thresholdHours.toString()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val quietStart = input("शांत समय शुरू (HH:mm)", String.format(java.util.Locale.US, "%02d:%02d", current.quietStartMinutes / 60, current.quietStartMinutes % 60))
        val quietEnd = input("शांत समय समाप्त (HH:mm)", String.format(java.util.Locale.US, "%02d:%02d", current.quietEndMinutes / 60, current.quietEndMinutes % 60))
        val device = input("इस फोन की caller device ID", current.callerDeviceId.ifBlank { deviceId }).apply {
            isFocusable = false
            isClickable = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpWellbeing(20), dpWellbeing(8), dpWellbeing(20), dpWellbeing(8))
            addView(activitySync)
            addView(enabled)
            addView(primary)
            addView(alternate)
            addView(threshold)
            addView(quietStart)
            addView(quietEnd)
            addView(TextView(this@OperatorActivity).apply {
                text = "SIM कॉल केवल इस चुने हुए फोन पर notification से खुलेगी। कॉल अपने-आप नहीं लगेगी; notification दबाकर dialer में स्वयं पुष्टि करनी होगी। कोई call log, contact या microphone data नहीं पढ़ा जाता।"
                setTextColor(0xFFB7D0DC.toInt())
                textSize = 12f
                setPadding(0, dpWellbeing(8), 0, dpWellbeing(8))
            })
            addView(device)
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("श्रद्धा AI • Wellbeing Check-in")
            .setView(content)
            .setNegativeButton("रद्द करें", null)
            .setNeutralButton(if (current.enabled) "बंद करें" else null) { _, _ ->
                store.configure(false, current.primaryNumber, current.alternateNumber, "", current.thresholdHours,
                    current.quietStartMinutes, current.quietEndMinutes)
                Toast.makeText(this, "Wellbeing reminders बंद कर दिए गए।", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("सहमति के साथ Save", null)
            .create().also { dialog ->
                wellbeingSettingsDialog = dialog
                dialog.setOnDismissListener {
                    if (wellbeingSettingsDialog === dialog) wellbeingSettingsDialog = null
                }
                dialog.setOnShowListener {
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val hours = threshold.text.toString().toIntOrNull() ?: -1
                        val callerId = if (enabled.isChecked) deviceId else ""
                        val quietStartMinutes = WellbeingCheckInPolicy.parseQuietTime(quietStart.text.toString())
                        val quietEndMinutes = WellbeingCheckInPolicy.parseQuietTime(quietEnd.text.toString())
                        if (enabled.isChecked && android.os.Build.VERSION.SDK_INT >= 33 &&
                            androidx.core.content.ContextCompat.checkSelfPermission(
                                this, android.Manifest.permission.POST_NOTIFICATIONS
                            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4815)
                            Toast.makeText(this, "Reminder notification की अनुमति दें, फिर Save दबाएँ।", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        if (enabled.isChecked && deviceId.isBlank()) {
                            threshold.error = "पहले इस फोन को paired device बनाइए"
                            return@setOnClickListener
                        }
                        val ok = quietStartMinutes != null && quietEndMinutes != null && store.configure(
                            enabled = enabled.isChecked,
                            primaryNumber = primary.text.toString(),
                            alternateNumber = alternate.text.toString(),
                            callerDeviceId = callerId,
                            thresholdHours = hours,
                            quietStartMinutes = quietStartMinutes,
                            quietEndMinutes = quietEndMinutes
                        )
                        if (!ok) {
                            threshold.error = "24–720 घंटे और सही फोन नंबर दर्ज करें"
                            return@setOnClickListener
                        }
                        if (!store.setActivitySyncEnabled(activitySync.isChecked)) {
                            Toast.makeText(this, "Activity sharing consent save नहीं हुआ।", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        Toast.makeText(this, if (enabled.isChecked) "सहमति सुरक्षित; केवल इसी फोन पर reminder आएगा।" else "Settings सुरक्षित।", Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                    }
                }
                dialog.show()
            }
    }

    private fun dpWellbeing(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val assistantName = NovaPreferences.getString(
            this, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.NAME
        ).trim().ifBlank { AssistantBrand.NAME }

        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        fun card(title: String, subtitle: String = ""): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(15), dp(16), dp(15))
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.rgb(20, 38, 57), Color.rgb(11, 23, 38))
                ).apply { cornerRadius = dp(22).toFloat(); setStroke(dp(1), 0xFF294B62.toInt()) }
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(13) }
                addView(TextView(this@OperatorActivity).apply {
                    text = title; textSize = 15f; setTextColor(Color.WHITE); typeface = android.graphics.Typeface.DEFAULT_BOLD
                })
                if (subtitle.isNotBlank()) addView(TextView(this@OperatorActivity).apply {
                    text = subtitle; textSize = 11f; setTextColor(0xFF8DB5C8.toInt())
                    setPadding(0, dp(4), 0, dp(11))
                })
            }
        }
        fun chip(label: String, primary: Boolean = false, click: () -> Unit): Button =
            Button(this).apply {
                text = label; isAllCaps = false; textSize = 12f
                setTextColor(if (primary) 0xFF06141D.toInt() else 0xFFDDF8FF.toInt())
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    if (primary) intArrayOf(0xFF65E5E8.toInt(), 0xFF22AFC4.toInt())
                    else intArrayOf(0xFF1B354B.toInt(), 0xFF13283B.toInt())
                ).apply {
                    cornerRadius = dp(15).toFloat()
                    setStroke(dp(1), if (primary) 0xFF9AF8F3.toInt() else 0xFF345A70.toInt())
                }
                elevation = dp(3).toFloat()
                setPadding(dp(7), dp(7), dp(7), dp(7))
                setOnClickListener { click() }
            }
        fun row(parent: LinearLayout, first: Pair<String, () -> Unit>, second: Pair<String, () -> Unit>) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(chip(first.first, true, first.second), LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(6) })
            line.addView(chip(second.first, false, second.second), LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(6) })
            parent.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        if (intent.hasExtra("mobile_voice_command")) {
            showCompactMobileCommandMode(assistantName)
            return
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(22))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF050B14.toInt(), 0xFF0A1726.toInt(), 0xFF07111D.toInt())
            )
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(5), dp(4), dp(17))
        }
        val emblem = TextView(this).apply {
            text = "✦"; textSize = 27f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF39D4E0.toInt(), 0xFF315C9B.toInt())
            ).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { rightMargin = dp(12) }
        }
        header.addView(emblem)
        header.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@OperatorActivity).apply {
                text = "$assistantName Operator"; textSize = 19f; setTextColor(Color.WHITE)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            })
            addView(TextView(this@OperatorActivity).apply {
                text = "LIVE APP CONTROL CENTER"; textSize = 10f; setTextColor(0xFF62DCE7.toInt())
                letterSpacing = 0.12f
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(TextView(this).apply {
            text = "● READY"; textSize = 10f; setTextColor(0xFF70E6B2.toInt())
            setPadding(dp(9), dp(7), dp(9), dp(7))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x2226C88A); cornerRadius = dp(18).toFloat(); setStroke(dp(1), 0x6656D9A3)
            }
        })
        page.addView(header)

        val commandCard = card("COMMAND DECK", "बोलकर या लिखकर श्रद्धा को काम बताइए")
        commandInput = field("उदाहरण: Chrome खोलो और वेबसाइट खोजो")
        commandInput.setSingleLine(false); commandInput.maxLines = 3
        intent.getStringExtra("mobile_voice_command")?.takeIf { it.isNotBlank() }?.let { commandInput.setText(it) }
        commandCard.addView(commandInput)
        row(commandCard,
            "🎙 बोलकर बताएं" to { captureVoiceCommand() },
            "निर्देश समझें" to { routeNaturalCommand() })
        row(commandCard,
            "Task Planner चलाएँ" to { runPlannedOperator() },
            "स्क्रीन Refresh" to { runOperator { it.observe() } })
        row(commandCard,
            "⏸ काम रोकें" to {
                val engine = activeUniversalEngine
                if (engine == null) log.text = "अभी कोई Universal task चल नहीं रहा है।"
                else engine.pause()
            },
            "▶ फिर शुरू करें" to {
                val engine = activeUniversalEngine
                if (engine == null) log.text = "Resume करने के लिए कोई paused task नहीं है।"
                else engine.resume()
            })
        commandCard.addView(chip("■ काम Cancel / Stop", false) {
            val engine = activeUniversalEngine
            if (engine == null) log.text = "अभी कोई Universal task चल नहीं रहा है।"
            else {
                engine.cancel()
                activeUniversalEngine = null
            }
        }, LinearLayout.LayoutParams(-1, dp(46)))
        commandCard.addView(chip("⏸ सीखा Workflow सुरक्षित Pause", false) {
            val runner = activeLearnedRunner
            if (runner == null) log.text = "अभी कोई सीखा हुआ Workflow चल नहीं रहा है।"
            else runner.stop()
        }, LinearLayout.LayoutParams(-1, dp(46)))
        page.addView(commandCard)

        val controls = card("LIVE SCREEN CONTROLS", "सामान्य installed apps में live screen control • Accessibility चालू रखें; secure या custom screens सीमित हो सकती हैं")
        appName = field("ऐप का नाम — जैसे Chrome")
        target = field("स्क्रीन पर क्लिक करने वाले बटन का सटीक नाम")
        typedTarget = field("जिस टेक्स्ट फील्ड में लिखना है उसका label / hint")
        typed = field("वह टेक्स्ट जो फील्ड में भरना है")
        controls.addView(appName); controls.addView(target); controls.addView(typedTarget); controls.addView(typed)
        row(controls,
            "ऐप खोलें" to { runOperatorStep(OperatorStep(OperatorActionType.OPEN_APP, target = appName.text.toString())) },
            "दिख रहे बटन पर क्लिक" to { runOperatorStep(OperatorStep(OperatorActionType.CLICK_TEXT, target = target.text.toString(), requiresConfirmation = true)) })
        row(controls,
            "पहचाने गए फील्ड में लिखें" to {
                runOperatorStep(OperatorStep(
                    OperatorActionType.TYPE_TEXT,
                    target = typedTarget.text.toString(),
                    value = typed.text.toString(),
                    requiresConfirmation = true
                ))
            },
            "Back / Home / Scroll" to {
                val choices = arrayOf("Back", "Home", "Scroll forward", "Scroll backward")
                android.app.AlertDialog.Builder(this).setTitle("नेविगेशन कार्रवाई चुनें").setItems(choices) { _, which ->
                    val type = when (which) { 0 -> OperatorActionType.BACK; 1 -> OperatorActionType.HOME; 2 -> OperatorActionType.SCROLL_FORWARD; else -> OperatorActionType.SCROLL_BACKWARD }
                    runOperatorStep(OperatorStep(type))
                }.show()
            })
        controls.addView(chip("♿ Accessibility अनुमति सेट करें / जाँचें", true) {
            if (`in`.shraddha.ai.accessibility.CompanionPermissionGuide.isAccessibilityEnabled(this)) {
                Toast.makeText(this, "Accessibility पहले से चालू है।", Toast.LENGTH_SHORT).show()
                log.text = `in`.shraddha.ai.accessibility.CompanionPermissionGuide.statusMessage(this) + "\n" + log.text.take(4500)
            } else {
                startActivity(`in`.shraddha.ai.accessibility.CompanionPermissionGuide.accessibilitySettingsIntent())
            }
        }, LinearLayout.LayoutParams(-1, dp(46)))
        controls.addView(chip("🎙 Voice / Notification permissions माँगें", true) {
            val missing = `in`.shraddha.ai.accessibility.CompanionPermissionGuide
                .requestVoiceAndNotificationPermissions(this)
            Toast.makeText(
                this,
                if (missing.isEmpty()) "Voice और Notification permissions पहले से उपलब्ध हैं।"
                else "Android permission prompt में आवश्यक अनुमति चुनें।",
                Toast.LENGTH_LONG
            ).show()
        }, LinearLayout.LayoutParams(-1, dp(46)))
        controls.addView(chip("📷 Camera permission माँगें", true) {
            val granted = `in`.shraddha.ai.accessibility.CompanionPermissionGuide
                .requestCameraPermission(this)
            Toast.makeText(
                this,
                if (granted) "Camera permission पहले से उपलब्ध है।"
                else "Camera permission prompt Android पर दिखेगा।",
                Toast.LENGTH_LONG
            ).show()
        }, LinearLayout.LayoutParams(-1, dp(46)))
        row(controls,
            "PC Workflow Pause" to { sendWindowsWorkflowControl("pause") },
            "PC Workflow Resume" to { sendWindowsWorkflowControl("resume") })
        row(controls,
            "PC Workflow Cancel" to { sendWindowsWorkflowControl("cancel") },
            "PC Workflow Retry" to { sendWindowsWorkflowControl("retry") })
        controls.addView(chip("⏹ Stop active Android Operator / Macro", true) {
            val active = activeUniversalEngine
            if (active == null) {
                log.text = "कोई active Android Operator task नहीं है।"
            } else {
                active.cancel()
                log.text = "Stop request भेजा गया। मौजूदा सुरक्षित boundary के बाद आगे के macro steps नहीं चलेंगे।\\n" + log.text.take(4500)
            }
        }, LinearLayout.LayoutParams(-1, dp(46)))
        page.addView(controls)

        val toolsCard = card("AUTOMATION TOOLS", "सीखे हुए ऐप, फ़ॉर्म और फ़ाइल वर्कफ़्लो")
        row(toolsCard,
            "सीखा Workflow चलाएँ" to { chooseLearnedWorkflow() },
            "App Training Lab" to { startActivity(android.content.Intent(this, AppTrainingActivity::class.java)) })
        row(toolsCard,
            "AKKPS Runner Data Entry" to { startActivity(android.content.Intent(this, `in`.shraddha.ai.operator.website.AkkpsRunnerActivity::class.java)) },
            "AKKPS वेबसाइट पर Login" to { startActivity(android.content.Intent(this, `in`.shraddha.ai.operator.website.AkkpsRunnerActivity::class.java)) })
        row(toolsCard,
            "AI Form Autofill" to { startActivity(android.content.Intent(this, FormAutofillActivity::class.java)) },
            "File Access" to { startActivity(android.content.Intent(this, `in`.shraddha.ai.operator.files.FileAccessActivity::class.java)) })
        toolsCard.addView(chip("💚 48-hour Wellbeing Check-in • Consent settings", false) {
            openWellbeingCheckInSettings()
        }, LinearLayout.LayoutParams(-1, dp(48)))
        toolsCard.addView(chip("🔐 Password / OTP • One-time approved entry", false) {
            startActivity(android.content.Intent(this, SecureFieldEntryActivity::class.java))
        }, LinearLayout.LayoutParams(-1, dp(48)))
        toolsCard.addView(chip("SMS / WhatsApp • Voice Message", true) {
            startActivity(android.content.Intent(this, com.Lia.assistant.action.MessageComposeActivity::class.java))
        }, LinearLayout.LayoutParams(-1, dp(48)))
        page.addView(toolsCard)

        val recoveryCard = card("SAFETY & RECOVERY", "हर संवेदनशील कार्रवाई पर पुष्टि • कार्रवाई के बाद परिणाम जाँच")
        row(recoveryCard,
            "Interrupted Action जाँचें" to { reviewInterruptedOperatorActions() },
            "Voice Action Journal" to { reviewInterruptedVoiceAction() })
        log = TextView(this).apply {
            text = "स्थिति: Accessibility permission चालू करें।\nसंवेदनशील/पासवर्ड स्क्रीन पर कार्रवाई रोकी जाएगी।"
            textSize = 12f; setTextColor(0xFFD9EAF2.toInt()); setPadding(dp(12), dp(12), dp(12), dp(12))
            movementMethod = android.text.method.ScrollingMovementMethod()
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF091522.toInt()); cornerRadius = dp(14).toFloat(); setStroke(dp(1), 0xFF31566B.toInt())
            }
        }
        recoveryCard.addView(log, LinearLayout.LayoutParams(-1, dp(145)))
        recoveryCard.addView(chip("← वापस", false) { finish() }, LinearLayout.LayoutParams(-1, dp(46)))
        page.addView(recoveryCard)

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; setPadding(0, 0, 0, dp(8)); addView(page) }
        setContentView(scroll)
        handleMacroProtocolIntent(intent)
        handleCouncilOperatorPlan(intent)
    }



    /** Shows restart-recovery evidence and asks before scheduling any remaining steps. */
    private fun reviewInterruptedOperatorActions() {
        Thread {
            var reviewEngine: OperatorEngine? = null
            val reviewBundle = runCatching {
                val engine = OperatorEngine(
                    emit = { event -> postOperatorUi {
                        log.text = "${event.state}: ${event.message}\n" + log.text.take(4500)
                    } },
                    audit = { event, outcome, detail -> LocalAuditTrail(this@OperatorActivity).append(event, outcome, detail) }
                )
                if (!registerActiveEngine(engine)) {
                    throw IllegalStateException("दूसरा Operator task चल रहा है या Activity बंद हो रही है।")
                }
                reviewEngine = engine
                val serviceAdapters = UniversalServiceAdapterSet(
                    foregroundPackage = {
                        `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
                            .captureVisibleScreen()?.packageName
                    },
                    executeVerified = engine::execute,
                    executeGenericAndroid = engine::execute
                )
                val adapterRegistry = UniversalCommandAdapterRegistry().apply {
                    register(AndroidAccessibilityCommandAdapter { step, confirmed ->
                        serviceAdapters.execute(step, confirmed)
                    })
                    register(WindowsCompanionCommandAdapter())
                }
                val brain = `in`.shraddha.ai.future.MainBrain(
                    executeVerified = { step, confirmed -> adapterRegistry.execute(step, confirmed) },
                    audit = { event, outcome, detail -> LocalAuditTrail(this@OperatorActivity).append(event, outcome, detail) },
                    context = this@OperatorActivity
                )
                Triple(engine, brain, brain.reviewInterruptedWorkflows())
            }
            postOperatorUi {
                val (engine, brain, reviews) = reviewBundle.getOrElse { error ->
                    reviewEngine?.let(::clearActiveEngine)
                    log.text = "Encrypted Main Brain recovery state could not be opened. No action was replayed. ${error.localizedMessage ?: "Secure storage unavailable"}\n" + log.text.take(4500)
                    return@postOperatorUi
                }
                if (reviews.isEmpty()) {
                    clearActiveEngine(engine)
                    log.text = "कोई ऐसा interrupted Operator action नहीं मिला जिसके लिए journal उपलब्ध हो।\n" + log.text.take(4500)
                    return@postOperatorUi
                }
                val labels = reviews.map { review ->
                    val status = if (review.recovery in setOf(
                            `in`.shraddha.ai.operator.OperatorActionJournal.Recovery.VERIFIED_COMPLETE,
                            `in`.shraddha.ai.operator.OperatorActionJournal.Recovery.MANUALLY_VERIFIED
                        )) "परिणाम सत्यापित" else "मानवीय जाँच आवश्यक"
                    "${review.title} • ${review.action} • ${review.packageName} • ${status}"
                }.toTypedArray()
                android.app.AlertDialog.Builder(this@OperatorActivity)
                    .setTitle("Interrupted Operator actions")
                    .setItems(labels) { _, which ->
                        val selected = reviews[which]
                        val machineVerified = selected.recovery == `in`.shraddha.ai.operator.OperatorActionJournal.Recovery.VERIFIED_COMPLETE ||
                            selected.recovery == `in`.shraddha.ai.operator.OperatorActionJournal.Recovery.MANUALLY_VERIFIED
                        val journalUnreadable = selected.action == "journal_unreadable"
                        val windowsAction = selected.packageName == "windows.desktop" ||
                            selected.action.startsWith("WINDOWS_")
                        android.app.AlertDialog.Builder(this@OperatorActivity)
                            .setTitle(when {
                                journalUnreadable -> "Secure journal unavailable"
                                machineVerified -> "अगले चरण जारी करें?"
                                else -> "पहले action स्वयं जाँचें"
                            })
                            .setMessage(
                                when {
                                    journalUnreadable -> "Encrypted action journal नहीं पढ़ी जा सकी। पुराना action सुरक्षित रूप से verify नहीं हो सकता। कोई workflow resume या action replay नहीं होगा। App data reset करने से पहले recovery पर सहायता लें।"
                                    machineVerified -> "पिछला action स्क्रीन के प्रमाण से पूरा मिला। केवल उसके बाद के बाकी steps चलेंगे; पूरा workflow दोबारा नहीं चलेगा। संवेदनशील steps पर फिर अनुमति माँगी जाएगी।"
                                    windowsAction -> "Windows PC पर पिछली कार्रवाई स्वयं जाँचें। PC की स्क्रीन पर देखें कि अपेक्षित बदलाव हुआ है या नहीं। यदि हुआ है तभी 'PC जाँच लिया; जारी करें' दबाएँ। Shraddha AI action को दोबारा नहीं चलाएगी। अनिश्चित होने पर Cancel चुनें।"
                                    else -> "पहले ${selected.packageName} ऐप में पिछली कार्रवाई जाँचें। यदि कार्रवाई पूरी हो गई है तो 'मैंने जाँच लिया; जारी करें' चुनें। यदि कार्रवाई बिल्कुल नहीं हुई तो सुरक्षित retry चुनें। अनिश्चित होने पर Cancel करें।"
                                }
                            )
                            .setNegativeButton("रद्द करें") { _, _ -> clearActiveEngine(engine) }
                            .setNeutralButton(
                                if (machineVerified || journalUnreadable) null
                                else if (windowsAction) "PC पर कार्रवाई नहीं हुई; सुरक्षित retry"
                                else "ऐप पर कार्रवाई नहीं हुई; सुरक्षित retry"
                            ) { _, _ ->
                                clearActiveEngine(engine)
                                if (!machineVerified && !journalUnreadable) {
                                    Thread {
                                        try {
                                            val queued = brain.retryInterruptedWorkflow(
                                                selected.workflowId,
                                                manuallyConfirmedNotExecuted = true
                                            )
                                            val result = if (queued != null) brain.startNextWorkflow() else null
                                            postOperatorUi {
                                                if (result != null) showMainBrainResult(brain, result)
                                                else log.text = "सुरक्षित retry नहीं हुआ। कोई नया action execute नहीं किया गया.\\n" + log.text.take(4500)
                                            }
                                        } catch (error: Exception) {
                                            postOperatorUi {
                                                log.text = "सुरक्षित retry शुरू नहीं हुआ: ${error.localizedMessage ?: "Recovery error"}\\n" + log.text.take(4500)
                                            }
                                        }
                                    }.start()
                                }
                            }
                            .setPositiveButton(if (journalUnreadable) "ठीक है" else if (machineVerified) "जारी करें" else if (windowsAction) "PC action पूरा हुआ; आगे बढ़ें" else "मैंने जाँच लिया; जारी करें") { _, _ ->
                                if (journalUnreadable) {
                                    clearActiveEngine(engine)
                                    log.text = "Secure journal unreadable है। कोई action execute या resume नहीं किया गया।\n" + log.text.take(4500)
                                } else Thread {
                                    try {
                                        val queued = brain.resumeInterruptedWorkflow(
                                            selected.workflowId,
                                            manuallyVerified = !machineVerified
                                        )
                                        val alreadyCompleted = queued?.state == `in`.shraddha.ai.future.SharedTaskScheduler.State.SUCCEEDED
                                        val result = if (queued != null && !alreadyCompleted) brain.startNextWorkflow() else null
                                        postOperatorUi {
                                            when {
                                                alreadyCompleted -> {
                                                    clearActiveEngine(engine)
                                                    log.text = "Journal ने workflow के सभी चरण पूरे सत्यापित किए। कोई action दोबारा नहीं चलाया गया।\\n" + log.text.take(4500)
                                                }
                                                result != null -> showMainBrainResult(brain, result)
                                                else -> {
                                                    clearActiveEngine(engine)
                                                    log.text = "Recovery resume नहीं हुआ। कोई नया action execute नहीं किया गया।\\n" + log.text.take(4500)
                                                }
                                            }
                                        }
                                    } catch (error: Exception) {
                                        clearActiveEngine(engine)
                                        postOperatorUi { log.text = "Recovery सुरक्षित रूप से resume नहीं हुआ: ${error.localizedMessage ?: "Journal error"}\\n" + log.text.take(4500) }
                                    }
                                }.start()
                            }.show()
                    }
                    .setNegativeButton("बंद करें") { _, _ -> clearActiveEngine(engine) }
                    .show()
            }
        }.start()
    }

    /** Shows the latest voice-tool action journal after restart; never replays an interrupted tool. */
    private fun reviewInterruptedVoiceAction() {
        Thread {
            val journalResult = runCatching {
                VoiceToolActionJournal(this@OperatorActivity).latestResult()
            }.getOrElse { Result.failure(it) }
            postOperatorUi {
                val entry = journalResult.getOrElse { error ->
                    android.app.AlertDialog.Builder(this@OperatorActivity)
                        .setTitle("Voice Action Journal recovery error")
                        .setMessage("Encrypted journal नहीं पढ़ी जा सकी। Saved data सुरक्षित रखा गया है; कोई नया action शुरू न करें। ${error.localizedMessage ?: "Secure storage unavailable"}")
                        .setPositiveButton("ठीक है", null).show()
                    return@postOperatorUi
                }
                if (entry == null) {
                    android.app.AlertDialog.Builder(this@OperatorActivity)
                        .setTitle("Voice Action Journal")
                        .setMessage("कोई सुरक्षित Voice Action रिकॉर्ड उपलब्ध नहीं है।")
                        .setPositiveButton("ठीक है", null).show()
                    return@postOperatorUi
                }
                val interrupted = entry.state in setOf("EXECUTING", "FAILED", "UNCERTAIN")
                val details = "Tool: ${entry.tool}\nस्थिति: ${entry.state}\nResult: ${entry.resultStatus.ifBlank { "अभी उपलब्ध नहीं" }}\nAction: ${entry.action.ifBlank { "अभी सत्यापित नहीं" }}\nसमय: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(entry.updatedAt))}"
                android.app.AlertDialog.Builder(this@OperatorActivity)
                    .setTitle(if (interrupted) "अधूरा Voice Action — जाँच आवश्यक" else "Voice Action का रिकॉर्ड")
                    .setMessage(details + if (interrupted) "\n\nपिछले action का परिणाम सुरक्षित रूप से confirm नहीं हुआ। इसे दोबारा अपने-आप नहीं चलाया जाएगा। Target app खोलकर परिणाम स्वयं जाँचें।" else "\n\nयह केवल दर्ज किया गया परिणाम है; external delivery की गारंटी नहीं।")
                    .setPositiveButton(if (interrupted) "मैंने target app जाँच लिया" else "ठीक है") { _, _ ->
                        if (interrupted) {
                            val verified = runCatching {
                                VoiceToolActionJournal(this@OperatorActivity)
                                    .markManuallyVerified(entry.taskId)
                            }.getOrDefault(false)
                            Toast.makeText(
                                this@OperatorActivity,
                                if (verified) "Voice action को manually verified mark किया। कोई action दोबारा नहीं चलाया गया।" else "Verification save नहीं हुई।",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    .setNeutralButton(if (interrupted) "Action नहीं हुआ" else null) { _, _ ->
                        if (interrupted) {
                            val notExecuted = runCatching {
                                VoiceToolActionJournal(this@OperatorActivity)
                                    .markManuallyNotExecuted(entry.taskId)
                            }.getOrDefault(false)
                            Toast.makeText(
                                this@OperatorActivity,
                                if (notExecuted) "Action को blocked दर्ज किया। कोई retry शुरू नहीं किया गया।" else "Recovery decision save नहीं हुई।",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    .setNegativeButton("बंद करें", null)
                    .show()
            }
        }.start()
    }

    /** Receives only a strictly parsed typed macro and sends it through MainBrain's journals and per-step approval gate. */
    private fun handleMacroProtocolIntent(source: android.content.Intent?) {
        val raw = source?.getStringExtra("macro_protocol_json") ?: return
        val plan = runCatching { `in`.shraddha.ai.future.MacroProtocolCatalog.fromJson(raw) }.getOrElse { error ->
            log.text = "Macro JSON reject हुआ: ${error.localizedMessage ?: "Invalid typed plan"}. कोई action नहीं चला।"
            return
        }
        val summary = plan.steps.mapIndexed { index, step ->
            "${index + 1}. ${step.action.key} • ${step.title}\n   Target: ${step.command?.target?.ifBlank { "—" } ?: "—"} • Platform: ${step.command?.preferredPlatform?.name ?: "ANDROID_ACCESSIBILITY"}"
        }.joinToString("\n")
        android.app.AlertDialog.Builder(this)
            .setTitle("ULTRON Macro • अंतिम समीक्षा")
            .setMessage("$summary\n\nहर चरण से ठीक पहले अलग अनुमति माँगी जाएगी। मना करने या Cancel करने पर आगे के चरण रुकेंगे। Live screen resolution, encrypted journal और postcondition verification Main Brain संभालेगा।")
            .setNegativeButton("रद्द करें") { _, _ ->
                log.text = "Macro रद्द। कोई action execute नहीं हुआ।"
            }
            .setPositiveButton("Macro शुरू करें") { _, _ -> runMacroProtocol(plan) }
            .show()
    }

    private fun runMacroProtocol(plan: `in`.shraddha.ai.future.MacroProtocolPlan) {
        Thread {
            val engine = OperatorEngine(
                emit = { event -> postOperatorUi {
                    val detail = event.snapshot?.let { "\\nApp: ${it.packageName} • UI: ${it.elements.size}" }.orEmpty()
                    log.text = "Macro Operator • ${event.state}: ${event.message}$detail\\n\\n" + log.text.take(5000)
                } },
                audit = { event, outcome, detail ->
                    LocalAuditTrail(this@OperatorActivity).append("macro_$event", outcome, detail)
                }
            )
            if (!registerActiveEngine(engine)) {
                postOperatorUi { log.text = "पहले चल रहा Operator task पूरा या Cancel करें। Macro शुरू नहीं हुआ।" }
                return@Thread
            }
            try {
                val brain = `in`.shraddha.ai.future.MainBrain(
                    executeVerified = { step, confirmed -> engine.execute(step, confirmed) },
                    audit = { event, outcome, detail ->
                        LocalAuditTrail(this@OperatorActivity).append("macro_brain_$event", outcome, detail)
                    },
                    context = this@OperatorActivity,
                    isExecutionCancelled = { engine.isCancelled() }
                )
                val queued = brain.enqueueOperatorWorkflow(plan.toMainBrainRequest())
                val result = brain.startNextWorkflow()
                postOperatorUi {
                    log.text = "Macro queue: ${queued.state} • ${plan.steps.size} typed steps\\n" + log.text.take(4500)
                    showMainBrainResult(brain, result)
                }
            } catch (error: Exception) {
                clearActiveEngine(engine)
                postOperatorUi {
                    log.text = "Macro safely stopped: ${error.localizedMessage ?: "Execution could not start"}\\n" +
                        log.text.take(4500)
                }
            }
        }.start()
    }

    /** Accepts a validated Council proposal only after a human reviews the complete action list. */
    private fun handleCouncilOperatorPlan(source: android.content.Intent?) {
        val raw = source?.getStringExtra("council_operator_plan") ?: return
        val plan = runCatching { JSONObject(raw) }.getOrNull() ?: run {
            log.text = "Council plan JSON अमान्य है। कोई action नहीं चलाया गया।"; return
        }
        val array = plan.optJSONArray("steps") ?: JSONArray()
        if (array.length() !in 1..12 || plan.optString("mode") != "council_operator_plan_proposal") {
            log.text = "Council plan में सुरक्षित, supported steps नहीं हैं।"; return
        }
        val planned = mutableListOf<PlannedOperatorAction>()
        var previous: String? = null
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optString("id")
            val title = item.optString("title")
            val action = runCatching { OperatorActionType.valueOf(item.optString("action")) }.getOrNull() ?: continue
            val target = item.optString("target")
            val value = item.optString("value")
            val expected = item.optString("expectedVisibleText")
            if (!id.matches(Regex("[A-Za-z0-9_-]{1,48}")) || title.isBlank() || title.length > 100) continue
            if (target.length > 120 || value.length > 500 || expected.length > 120) continue
            if (action == OperatorActionType.OPEN_APP && target.isBlank()) continue
            if (action in setOf(OperatorActionType.CLICK_TEXT, OperatorActionType.LONG_CLICK) && target.isBlank()) continue
            if (action == OperatorActionType.SELECT_FILE && (target.isBlank() || value.isNotBlank())) continue
            if (action == OperatorActionType.TYPE_TEXT && (value.isBlank() || target.isBlank())) continue
            if (action in setOf(
                    OperatorActionType.LONG_CLICK, OperatorActionType.SWIPE_UP,
                    OperatorActionType.SWIPE_DOWN, OperatorActionType.SWIPE_LEFT,
                    OperatorActionType.SWIPE_RIGHT
                ) && expected.isBlank()) continue
            if (action !in setOf(OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT, OperatorActionType.LONG_CLICK, OperatorActionType.TYPE_TEXT, OperatorActionType.SELECT_FILE) && (target.isNotBlank() || value.isNotBlank())) continue
            val risk = if (action in setOf(OperatorActionType.OPEN_APP, OperatorActionType.BACK, OperatorActionType.HOME, OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD)) Risk.READ_ONLY else Risk.SENSITIVE
            planned += PlannedOperatorAction(
                id, title, OperatorStep(action, target, value, expected, requiresConfirmation = true),
                dependsOn = previous?.let { setOf(it) } ?: emptySet(),
                risk = risk, requiresApproval = true
            )
            previous = id
        }
        if (planned.size != array.length()) {
            log.text = "Council plan में unsupported या invalid step मिला। सुरक्षा के लिए पूरा plan reject किया गया।"; return
        }
        val summary = planned.mapIndexed { i, action -> "${i + 1}. ${action.title} [${action.step.action}]" }.joinToString("\n")
        android.app.AlertDialog.Builder(this)
            .setTitle("AI Council का प्रस्तावित Operator plan")
            .setMessage("Goal: ${plan.optString("goal")}\n\n$summary\n\nयह AI का प्रस्ताव है, verified instruction नहीं। हर step चलाने से पहले अलग अनुमति माँगी जाएगी। किसी step को अस्वीकार करने पर workflow रुक जाएगा।")
            .setNegativeButton("रद्द करें") { _, _ -> log.text = "Council plan रद्द। कोई action execute नहीं हुआ।" }
            .setPositiveButton("Plan स्वीकार करें") { _, _ -> runCouncilPlan(planned, plan.optString("goal")) }
            .show()
    }

    private fun runCouncilPlan(planned: List<PlannedOperatorAction>, goal: String) {
        Thread {
            val engine = OperatorEngine(
                emit = { event -> postOperatorUi {
                    val detail = event.snapshot?.let { "\\nApp: ${it.packageName} • UI: ${it.elements.size}" }.orEmpty()
                    log.text = "${event.state}: ${event.message}$detail\\n\\n" + log.text.take(5000)
                } },
                audit = { event, outcome, detail -> LocalAuditTrail(this@OperatorActivity).append(event, outcome, detail) }
            )
            if (!registerActiveEngine(engine)) {
                postOperatorUi { if (!isFinishing && !isDestroyed) log.text = "पहले चल रहा Operator task पूरा या Cancel करें।" }
                return@Thread
            }
            try {
                val brain = `in`.shraddha.ai.future.MainBrain(
                    executeVerified = { step, confirmed -> engine.execute(step, confirmed) },
                    audit = { event, outcome, detail -> LocalAuditTrail(this@OperatorActivity).append("council_${event}", outcome, detail) },
                    context = this@OperatorActivity
                )
                val workflowId = "council-" + java.util.UUID.randomUUID().toString().take(8)
                val queued = brain.enqueueOperatorWorkflow(
                    `in`.shraddha.ai.future.MainBrain.WorkflowRequest(
                        id = workflowId,
                        title = goal.take(120).ifBlank { "AI Council Operator plan" },
                        actions = planned
                    )
                )
                val result = brain.startNextWorkflow()
                postOperatorUi {
                    log.text = "Main Brain queue: ${queued.state} • priority ${queued.task.priority}\\n" + log.text
                    showMainBrainResult(brain, result)
                }
            } catch (error: Exception) {
                clearActiveEngine(engine)
                postOperatorUi { log.text = "Council Operator task failed safely: ${error.localizedMessage ?: "Task could not start"}\\n" + log.text.take(4500) }
            }
        }.start()
    }

    /** Builds an explicit plan from the operator fields; every mutating step is approved separately. */
    private fun runPlannedOperator() {
        val planned = mutableListOf<PlannedOperatorAction>()
        var previous: String? = null
        val app = appName.text.toString().trim()
        val label = target.text.toString().trim()
        val value = typed.text.toString()
        if (app.isNotBlank()) {
            val id = "open_app"
            planned += PlannedOperatorAction(id, "Open $app", OperatorStep(OperatorActionType.OPEN_APP, target = app),
                dependsOn = previous?.let { setOf(it) } ?: emptySet(), risk = Risk.READ_ONLY)
            previous = id
        }
        if (label.isNotBlank()) {
            val id = "click_target"
            planned += PlannedOperatorAction(id, "Click $label", OperatorStep(OperatorActionType.CLICK_TEXT, target = label, requiresConfirmation = true),
                dependsOn = previous?.let { setOf(it) } ?: emptySet(), risk = Risk.SENSITIVE, requiresApproval = true)
            previous = id
        }
        if (value.isNotBlank() && typedTarget.text.toString().isBlank()) { log.text = "टाइप करने के लिए पहले टेक्स्ट फील्ड का सटीक label / hint दें।"; return }
        if (value.isNotBlank()) {
            val id = "type_value"
            planned += PlannedOperatorAction(id, "Enter supplied text", OperatorStep(OperatorActionType.TYPE_TEXT, target = typedTarget.text.toString().trim(), value = value, requiresConfirmation = true),
                dependsOn = previous?.let { setOf(it) } ?: emptySet(), risk = Risk.SENSITIVE, requiresApproval = true)
        }
        if (planned.isEmpty()) { log.text = "पहले ऐप का नाम, target text या सामान्य text भरें।"; return }
        Thread {
            val engine = OperatorEngine(
                emit = { event -> postOperatorUi {
                    val detail = event.snapshot?.let { "\nApp: ${it.packageName} • UI: ${it.elements.size}" }.orEmpty()
                    log.text = "${event.state}: ${event.message}$detail\n\n" + log.text.take(5000)
                } },
                audit = { event, outcome, detail -> LocalAuditTrail(this@OperatorActivity).append(event, outcome, detail) }
            )
            if (!registerActiveEngine(engine)) {
                postOperatorUi { if (!isFinishing && !isDestroyed) log.text = "पहले चल रहा Operator task पूरा या Cancel करें।" }
                return@Thread
            }
            try {
                val brain = `in`.shraddha.ai.future.MainBrain(
                    executeVerified = { step, confirmed -> engine.execute(step, confirmed) },
                    audit = { event, outcome, detail -> LocalAuditTrail(this@OperatorActivity).append(event, outcome, detail) },
                    context = this@OperatorActivity
                )
                val id = "operator-" + java.util.UUID.randomUUID().toString().take(8)
                brain.enqueueOperatorWorkflow(
                    `in`.shraddha.ai.future.MainBrain.WorkflowRequest(id, "Manual Operator Task", planned)
                )
                val result = brain.startNextWorkflow()
                postOperatorUi { showMainBrainResult(brain, result) }
            } catch (error: Exception) {
                clearActiveEngine(engine)
                postOperatorUi { log.text = "Manual Operator task failed safely: ${error.localizedMessage ?: "Task could not start"}\\n" + log.text.take(4500) }
            }
        }.start()
    }

    private fun showMainBrainResult(
        brain: `in`.shraddha.ai.future.MainBrain,
        result: `in`.shraddha.ai.future.MainBrainExecutionResult
    ) {
        when (result) {
            is `in`.shraddha.ai.future.MainBrainExecutionResult.Started ->
                showMainBrainSession(brain, result.workflowId, result.session)
            is `in`.shraddha.ai.future.MainBrainExecutionResult.ApprovalUpdated ->
                showMainBrainSession(brain, result.workflowId, result.session)
            is `in`.shraddha.ai.future.MainBrainExecutionResult.NoReadyWorkflow -> {
                activeUniversalEngine = null
                log.text = "Main Brain: अभी कोई dependency-ready workflow नहीं है।\\n" + log.text.take(4500)
            }
            is `in`.shraddha.ai.future.MainBrainExecutionResult.Failed -> {
                activeUniversalEngine = null
                log.text = "Main Brain FAILED: ${result.reason}\\n" + log.text.take(4500)
            }
        }
    }

    private fun showMainBrainSession(
        brain: `in`.shraddha.ai.future.MainBrain,
        workflowId: String,
        session: ShraddhaIntegrationHub.Session
    ) {
        val step = session.workflow.steps.getOrNull(session.workflow.currentStep)
        log.text = "Main Brain • ${session.workflow.status}\\n${session.workflow.message}\\n" + log.text.take(4500)
        if (session.workflow.status.name in setOf("COMPLETED", "FAILED", "CANCELLED")) {
            activeUniversalEngine = null
        }
        if (session.workflow.status == WorkflowStatus.WAITING_FOR_APPROVAL && step != null) {
            android.app.AlertDialog.Builder(this).setTitle("इस Planner चरण की अनुमति")
                .setMessage("कार्य: ${step.title}\\n\\nयह अनुमति केवल इसी चरण के लिए है। मना करने पर workflow रुक जाएगा।")
                .setNegativeButton("मना करें") { _, _ ->
                    Thread { val result = brain.approveCurrentStep(false); postOperatorUi { showMainBrainResult(brain, result) } }.start()
                }
                .setPositiveButton("हाँ, यह चरण चलाएँ") { _, _ ->
                    Thread { val result = brain.approveCurrentStep(true); postOperatorUi { showMainBrainResult(brain, result) } }.start()
                }.show()
        }
    }

    private fun showPlannedSession(bridge: TaskPlannerOperatorBridge, session: ShraddhaIntegrationHub.Session) {
        val step = session.workflow.steps.getOrNull(session.workflow.currentStep)
        log.text = "Planner: ${session.workflow.status}\n${session.workflow.message}\n" + log.text.take(4500)
        if (session.workflow.status == WorkflowStatus.WAITING_FOR_APPROVAL && step != null) {
            android.app.AlertDialog.Builder(this).setTitle("इस Planner चरण की अनुमति")
                .setMessage("कार्य: ${step.title}\n\nयह अनुमति केवल इसी चरण के लिए है। मना करने पर अगला action नहीं चलेगा।")
                .setNegativeButton("मना करें") { _, _ -> Thread { val result = bridge.approveCurrentStep(false); postOperatorUi { showPlannedSession(bridge, result) } }.start() }
                .setPositiveButton("हाँ, यह चरण चलाएँ") { _, _ -> Thread { val result = bridge.approveCurrentStep(true); postOperatorUi { showPlannedSession(bridge, result) } }.start() }
                .show()
        }
    }
    /** Minimal command-only surface used when a request is handed off from the mobile AI home. */
    private fun showCompactMobileCommandMode(assistantName: String) {
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF050B14.toInt(), 0xFF0A1726.toInt())
            )
        }
        root.addView(TextView(this).apply {
            text = assistantName
            textSize = 24f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "कमांड को स्पष्ट करें या नई कमांड दें"
            textSize = 13f
            setTextColor(0xFF9BC8D5.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(20))
        })
        commandInput = field("Shraddha को क्या काम करना है?")
        commandInput.setSingleLine(false)
        commandInput.maxLines = 4
        commandInput.setText(intent.getStringExtra("mobile_voice_command").orEmpty())
        root.addView(commandInput)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(action("🎙") { captureVoiceCommand() },
            LinearLayout.LayoutParams(dp(58), dp(50)).apply { rightMargin = dp(8) })
        actions.addView(action("कमांड चलाएँ") { routeNaturalCommand() },
            LinearLayout.LayoutParams(0, dp(50), 1f))
        root.addView(actions)
        if (getSharedPreferences("universal_command_planner", MODE_PRIVATE)
                .getBoolean("cloud_screen_planning_consent", false)) {
            root.addView(action("Cloud planning अनुमति बंद करें") { revokeUniversalPlannerConsent() },
                LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(6) })
        }
        log = TextView(this).apply {
            text = "कमांड तैयार है। संवेदनशील काम से पहले अनुमति माँगी जाएगी।"
            textSize = 13f
            setTextColor(0xFFD9EAF2.toInt())
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF091522.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFF31566B.toInt())
            }
        }
        root.addView(log, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        setContentView(ScrollView(this).apply { isFillViewport = true; addView(root) })
        // Voice tool hand-offs enter the same live-screen planner automatically; the
        // consent dialog and step-specific approval gates remain in force.
        if (intent.getBooleanExtra("auto_plan_mobile_voice_command", false) &&
            commandInput.text.toString().isNotBlank()) {
            commandInput.post { routeNaturalCommand() }
        }
    }

    private fun captureVoiceCommand() {
        val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "श्रद्धा को काम बताइए")
        }
        runCatching { startActivityForResult(intent, 902) }.onFailure { log.text = "इस डिवाइस पर Speech Recognition उपलब्ध नहीं है।" }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 902 && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) { commandInput.setText(spoken); routeNaturalCommand() }
        }
    }

    /** Plans a new task from the live screen; no App Training profile is required. */
    private fun routeNaturalCommand() {
        val command = commandInput.text.toString().trim()
        if (command.isBlank()) {
            log.text = "Shraddha को करने वाला काम बताइए।"
            return
        }
        // Deterministic offline fast-path: an explicitly named app can be opened
        // without cloud consent, App Training, or an AI-generated plan.
        val offline = OfflineUniversalCommandParser.parse(command)
        if (offline.step != null) {
            log.text = offline.message
            runOperatorStep(offline.step)
            return
        }
        if (UnifiedCommandIntentRouter.hasConflictingDestinations(command)) {
            log.text = "एक से अधिक destination बताए गए हैं। कृपया केवल एक चुनें—जैसे WhatsApp या Email। कोई action execute नहीं हुआ।"
            return
        }
        val intent = UnifiedCommandIntentRouter.classify(command)
        if (intent.requiresHighImpactApproval && intent.needsClarification) {
            log.text = when {
                intent.domain == UnifiedCommandDomain.UNKNOWN ->
                    "यह बाहरी action किस app/service पर करना है—WhatsApp, Instagram, Email या कोई दूसरी जगह? स्पष्ट बताइए। अभी कोई action नहीं हुआ।"
                intent.action == UnifiedCommandAction.UNKNOWN ->
                    "इस app/service में क्या करना है—message भेजना, comment, share, like या कुछ और? स्पष्ट बताइए। अभी कोई action नहीं हुआ।"
                else -> "इस बाहरी action के लिए एक जरूरी जानकारी अस्पष्ट है। कृपया recipient और exact content स्पष्ट करें। अभी कोई action नहीं हुआ।"
            }
            return
        }
        val preferredPlatform = UniversalVisibleTaskPlanner.preferredPlatformForCommand(command)
        val isWindowsCommand = preferredPlatform == UniversalCommandPlatform.WINDOWS_COMPANION
        // A PC task must not depend on the phone's Accessibility service or accidentally
        // bind a PC command to whichever Android app happens to be in the foreground.
        // The paired Windows adapter resolves every named control against its own fresh UIA tree.
        val snapshot = UniversalVisibleTaskPlanner.planningSnapshotForCommand(command) {
            `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService.captureVisibleScreen()
        } ?: run {
            log.text = "Accessibility सेवा चालू करें और target Android app खोलें।"
            return
        }
        if (!isWindowsCommand && intent.domain == UnifiedCommandDomain.EMAIL &&
            !command.contains("gmail", ignoreCase = true) &&
            !command.contains("outlook", ignoreCase = true) &&
            snapshot.packageName !in setOf(
                "com.google.android.gm",
                "com.microsoft.office.outlook",
                "com.samsung.android.email.provider",
                "com.android.email"
            )) {
            log.text = "Email भेजने के लिए कौन सा app इस्तेमाल करना है—Gmail या Outlook? कृपया वही app खोलें या command में उसका नाम बताएं। कोई email नहीं भेजा गया।"
            return
        }
        // Learned Android workflows are scoped to the exact foreground Android package.
        // Windows commands go through the PC adapter and its independent UIA checks.
        if (!isWindowsCommand && tryRunLearnedWorkflow(command, snapshot.packageName)) return

        val preferences = getSharedPreferences("universal_command_planner", MODE_PRIVATE)
        if (!preferences.getBoolean("cloud_screen_planning_consent", false)) {
            android.app.AlertDialog.Builder(this)
                .setTitle("Universal AI Screen Planning")
                .setMessage("इस कमांड को समझने के लिए आपका निर्देश और वर्तमान स्क्रीन के दिखाई देने वाले non-password labels/text चुने हुए AI provider को सुरक्षित gateway से भेजे जाएँगे। Editable fields के मौजूदा values, password/OTP/PIN और पहचान-संबंधी labels नहीं भेजे जाएँगे। अनुमति देने पर यह विकल्प याद रहेगा; आप इसे Operator screen से revoke कर सकते हैं।")
                .setNegativeButton("नहीं") { _, _ -> log.text = "Cloud screen-planning अनुमति नहीं दी गई। कोई action execute नहीं हुआ।" }
                .setPositiveButton("अनुमति दें") { _, _ ->
                    preferences.edit().putBoolean("cloud_screen_planning_consent", true).apply()
                    planUniversalCommand(command, snapshot)
                }.show()
            return
        }
        planUniversalCommand(command, snapshot)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    /**
     * Reuse an exact app-scoped trained workflow without cloud planning. Missing values are
     * requested from the user instead of guessed. Returns true when this command was handled.
     */
    private fun tryRunLearnedWorkflow(command: String, currentPackage: String): Boolean {
        val profiles = runCatching { AppProfileStore(this).all() }.getOrElse { error ->
            log.text = "Encrypted learned workflows नहीं पढ़े जा सके। कोई action शुरू नहीं हुआ: ${error.message ?: "secure storage error"}"
            return true
        }
        val profile = profiles.firstOrNull { it.packageName == currentPackage } ?: return false
        val routed = NaturalLanguageWorkflowRouter.route(command, profile)
        val route = routed.route
        if (route == null) {
            if (routed.message.contains("एक से अधिक Workflow") ||
                routed.message.contains("कई अलग काम")) {
                log.text = routed.message
                return true
            }
            return false
        }

        val steps = route.profile.workflows[route.workflowName].orEmpty()
        val routeValues = route.values.toMutableMap()
        val previousFile = CommandFollowUpContextRuntime.resolve(command, CommandReferenceType.FILE)
        if (previousFile is CommandReferenceResolution.Resolved &&
            steps.any { it.action.equals("SELECT_FILE", true) }) {
            val fileKey = steps.first { it.action.equals("SELECT_FILE", true) }.inputTemplate.trim()
            if (fileKey.isNotBlank()) routeValues.putIfAbsent(fileKey, previousFile.reference.displayLabel)
        }
        val requiredKeys = steps.asSequence()
            .filter { it.action.equals("TYPE", true) || it.action.equals("SELECT_FILE", true) }
            .map { it.inputTemplate.trim() }
            .filter { it.isNotBlank() && it != "__file_folder" }
            .distinct()
            .filterNot { routeValues.containsKey(it) }
            .toList()
        if (requiredKeys.isEmpty()) {
            log.text = "सीखा हुआ Workflow मिला: ${route.workflowName} • स्थानीय रूप से चल रहा है।"
            runLearned(route.profile, route.workflowName, routeValues, resume = false)
            return true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val fields = linkedMapOf<String, EditText>()
        requiredKeys.forEach { key ->
            container.addView(TextView(this).apply {
                text = key
                setTextColor(0xFFD9EAF2.toInt())
                textSize = 13f
                setPadding(0, dp(8), 0, dp(4))
            })
            val valueField = field("$key का मान लिखें")
            valueField.setSingleLine(true)
            fields[key] = valueField
            container.addView(valueField)
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("सीखे हुए Workflow के लिए जानकारी")
            .setMessage("कुछ मान कमांड में नहीं मिले। कृपया स्वयं भरें; Shraddha अनुमान नहीं लगाएगी।")
            .setView(container)
            .setNegativeButton("रद्द", null)
            .setPositiveButton("Workflow चलाएँ", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val missing = fields.filterValues { it.text.toString().trim().isBlank() }.keys
                if (missing.isNotEmpty()) {
                    log.text = "इन मानों की आवश्यकता है: ${missing.joinToString()}"
                    return@setOnClickListener
                }
                val values = routeValues + fields.mapValues { it.value.text.toString().trim() }
                dialog.dismiss()
                log.text = "सीखा हुआ Workflow मिला: ${route.workflowName} • स्थानीय रूप से चल रहा है।"
                runLearned(route.profile, route.workflowName, values, resume = false)
            }
        }
        dialog.show()
        return true
    }

    private fun planUniversalCommand(command: String, snapshot: ScreenSnapshot) {
        log.text = "Shraddha वर्तमान स्क्रीन देखकर नया task plan बना रही है…"
        val sensitiveLabel = Regex(
            "(?i)(password|passcode|otp|pin|cvv|aadhaar|aadhar|account number|card number|upi|पासवर्ड|ओटीपी|पिन|आधार)"
        )
        val visible = JSONArray().apply {
            snapshot.elements.asSequence()
                .filterNot { it.password }
                .filterNot { sensitiveLabel.containsMatchIn(listOf(it.id, it.text, it.description, it.hintText).joinToString(" ")) }
                .take(100)
                .forEach { element ->
                    put(JSONObject()
                        .put("id", element.id.take(80))
                        .put("text", if (element.editable) "" else element.text.take(160))
                        .put("description", element.description.take(160))
                        .put("hint", element.hintText.take(120))
                        .put("class", element.className.take(80))
                        .put("clickable", element.clickable)
                        .put("editable", element.editable)
                        .put("scrollable", element.scrollable))
                }
        }
        val system = """You are Shraddha AI's Universal Command Planner. Convert one new Hindi/English/Hinglish user command into a short, ordered plan for the CURRENT target UI. Android commands use the observed Android screen. Explicitly named Windows commands may use only the paired PC companion's independently verified UI Automation actions: OPEN_APP, exact-label CLICK_TEXT, exact focused-field TYPE_TEXT, vertical SCROLL_FORWARD/SCROLL_BACKWARD, BACK, and HOME. Windows actions are resolved against a fresh PC UIA tree and require a new action-specific postcondition; the Android phone screen is never evidence for the PC.
Return JSON only: {"steps":[{"action":"OPEN_APP|CLICK_TEXT|LONG_CLICK|TYPE_TEXT|SELECT_FILE|BACK|HOME|SCROLL_FORWARD|SCROLL_BACKWARD|SWIPE_UP|SWIPE_DOWN|SWIPE_LEFT|SWIPE_RIGHT","target":"exact visible label, app name, or editable field label","value":"literal user-provided text only","expectedVisibleText":"observable postcondition text"}]}.
Rules:
- Use only the listed actions. Never invent an API, hidden endpoint, coordinate, shell command, password, OTP, PIN, or field value.
- For an explicitly named Windows PC/Desktop target, use only OPEN_APP, CLICK_TEXT, TYPE_TEXT, SCROLL_FORWARD, SCROLL_BACKWARD, BACK, or HOME. Never plan Windows SWIPE, LONG_CLICK, SELECT_FILE, Like/Unlike, comment, share, follow, publish, coordinates, shell commands, or arbitrary scripts. Windows Like is blocked until the PC can independently verify the exact Reel/Post context, not merely a unique Like label. Windows OPEN_APP must name an explicitly requested app in the adapter allowlist (Notepad, Calculator, Paint, Task Manager, Settings, Edge, Chrome, PowerShell, or Terminal). Windows CLICK_TEXT must name an exact control label and include expectedVisibleText that is absent before and appears in the same PC window after the click. Windows TYPE_TEXT must name the exact focused editable field, copy literal user-provided text only, stay within 500 characters, and never target Terminal, PowerShell, Command Prompt, a command line, the Run dialog, or an Open/Run command field. Opening a terminal app does not authorize typing or executing commands. Windows scroll/back/home must include expectedVisibleText absent before and present after; scroll is allowed only when the PC reports exactly one visible vertical UIA scroll area.
- OPEN_APP target must be the app explicitly named by the user.
- CLICK_TEXT targets must be exact visible labels now, or a label that will be re-observed after a prior app/navigation transition. For Windows, use only a control label explicitly stated in the user's command and let the PC UIA tree resolve it uniquely at dispatch. Never use coordinates.
- TYPE_TEXT target must be a visible editable field now, or one expected after a prior transition. Its value must be copied exactly from the user's command; do not infer personal data.
- SELECT_FILE target must be the exact file name explicitly mentioned by the user; the file picker adapter re-observes the live picker and never guesses another file.
- SCROLL_BACKWARD may be used for Android only when the visible page has exactly one verifiable scrollable area; it is re-observed after dispatch.
- Prefer a short sequence (maximum 16 steps). The executor re-observes the screen and re-resolves each target before dispatch.
- Every Android CLICK_TEXT, LONG_CLICK, BACK, HOME, SCROLL_FORWARD, SCROLL_BACKWARD and SWIPE_* step must include exact expectedVisibleText that is absent before the step and visible after it. Every Windows CLICK_TEXT, SCROLL_FORWARD, SCROLL_BACKWARD, BACK and HOME step also requires a new PC UIA postcondition; TYPE_TEXT requires exact text newly present in the planned focused edit field; OPEN_APP requires the requested app's fresh foreground identity. Android screen labels never verify Windows actions. OPEN_APP is verified by the requested app's foreground identity; SELECT_FILE by the exact attachment after returning to the caller app.
- For recipient selection use the newly shown composer/recipient context, not the recipient name already visible. For Like use the resulting Unlike/Liked state; follow use Following; comment use the exact comment; send use the exact message body.
- Never send, share, comment, follow/unfollow, publish, delete, pay, purchase, or submit unless the user explicitly requested that exact side effect. Share/comment/follow, destructive, payment and publish/submit actions must pass the runtime step-specific confirmation gate; a clear single-recipient Send may execute without a second confirmation only after exact recipient + exact message verification.
- A Send step is allowed only when the command explicitly says send, the exact recipient is explicitly named and selected in a prior CLICK_TEXT step, the exact message is typed in a prior TYPE_TEXT step, and the final target is the exact visible Send button. Set expectedVisibleText to the exact message body. No mass messaging.
- If the task cannot be performed with the listed actions or visible evidence, return {"steps":[]} rather than guessing."""
        val prompt = "User command:\n" + command.take(3000) +
            "\nCurrent app: " + snapshot.packageName.take(160) +
            "\nCurrent screen: " + snapshot.activityName.take(160) +
            "\nObserved UI elements (editable current values intentionally omitted):\n" + visible.toString().take(7000) +
            "\nReturn the JSON plan only."
        Thread {
            val result = runCatching {
                val provider = NovaPreferences.getString(this, NovaPreferences.Keys.AI_PROVIDER, "GEMINI")
                    .trim().uppercase().ifBlank { "GEMINI" }
                val reply = VoiceGatewaySettings.executeAgent(
                    this, provider, "Universal Command Planner", system, prompt
                ) ?: error("Secure AI gateway/provider configured नहीं है।")
                // Screen-planning consent is independent of global online-AI consent.
                // A response arriving after the user revokes this feature must be discarded.
                if (!getSharedPreferences("universal_command_planner", MODE_PRIVATE)
                        .getBoolean("cloud_screen_planning_consent", false)) {
                    error("Cloud screen-planning अनुमति request के दौरान बंद कर दी गई; AI response discard किया गया और कोई action execute नहीं हुआ।")
                }
                val plannerJson = reply.text.trim()
                if (!plannerJson.startsWith("{") || !plannerJson.endsWith("}")) {
                    error("AI ने केवल JSON task plan नहीं दिया; अतिरिक्त prose या अधूरा JSON मिला।")
                }
                val parsed = UniversalVisibleTaskPlanner.parseAndValidate(plannerJson, command, snapshot)
                if (parsed.error != null) error(parsed.error)
                if (parsed.steps.isEmpty()) error("इस कमांड के लिए कोई सुरक्षित supported action plan नहीं मिला।")
                // Keep the validated JSON proposal intact. Main Brain re-captures the
                // screen and validates it again immediately before creating the workflow.
                plannerJson
            }
            postOperatorUi {
                val plannerJson = result.getOrNull()
                if (plannerJson == null) {
                    val error = result.exceptionOrNull()?.localizedMessage ?: "अज्ञात त्रुटि"
                    val intent = UnifiedCommandIntentRouter.classify(command)
                    val clarification = when {
                        intent.action == UnifiedCommandAction.SEND &&
                            (error.contains("Send के लिए exact recipient") || error.contains("typed value user command में नहीं मिला")) ->
                            "किस recipient को भेजना है और message का exact text क्या होना चाहिए? कृपया दोनों स्पष्ट लिखें।"
                        intent.action == UnifiedCommandAction.COMMENT &&
                            (error.contains("typed value user command में नहीं मिला") || error.contains("comment", true)) ->
                            "Instagram comment का exact text क्या लिखना है? कृपया वही शब्द बताइए; Shraddha खुद से comment नहीं बनाएगी।"
                        intent.action == UnifiedCommandAction.SHARE &&
                            error.contains("exact intent", true) ->
                            "किस post/file को और किस व्यक्ति या destination पर share करना है? स्पष्ट बताइए।"
                        else -> null
                    }
                    log.text = (clarification ?: "Task plan रोका गया: $error") +
                        "\nकोई action execute नहीं हुआ।"
                } else if (!getSharedPreferences("universal_command_planner", MODE_PRIVATE)
                        .getBoolean("cloud_screen_planning_consent", false)) {
                    log.text = "Cloud screen-planning अनुमति बंद हो चुकी है। तैयार plan discard किया गया; कोई action execute नहीं हुआ।"
                } else {
                    log.text = "AI plan तैयार है। Main Brain fresh screen लेकर दोबारा validation करेगा…"
                    startUniversalWorkflow(command, plannerJson)
                }
            }
        }.start()
    }

    private fun startUniversalWorkflow(command: String, plannerJson: String) {
        Thread {
            try {
                val engine = OperatorEngine(
                    emit = { event -> postOperatorUi {
                        val detail = event.snapshot?.let { "\\nApp: ${it.packageName} • UI: ${it.elements.size}" }.orEmpty()
                        log.text = "${event.state}: ${event.message}$detail\\n\\n" + log.text.take(5000)
                    } },
                    audit = { event, outcome, detail ->
                        LocalAuditTrail(this@OperatorActivity).append("universal_$event", outcome, detail)
                    }
                )
                if (!registerActiveEngine(engine)) return@Thread
                // Route each action through the exact foreground service adapter before
                // reaching Accessibility. Unsupported or mismatched provider routes fail closed.
                val serviceAdapters = UniversalServiceAdapterSet(
                    foregroundPackage = {
                        `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
                            .captureVisibleScreen()?.packageName
                    },
                    executeVerified = engine::execute,
                    executeGenericAndroid = engine::execute
                )
                val adapterRegistry = UniversalCommandAdapterRegistry().apply {
                    register(AndroidAccessibilityCommandAdapter { step, confirmed ->
                        serviceAdapters.execute(step, confirmed)
                    })
                    val windowsDelegate = WindowsCompanionCommandAdapter()
                    register(object : UniversalCommandAdapter {
                        override val id = windowsDelegate.id
                        override val platform = windowsDelegate.platform
                        override val supportedActions = windowsDelegate.supportedActions
                        override fun execute(step: OperatorStep, confirmed: Boolean): Boolean {
                            // Pause takes effect between actions; an in-flight PC action is
                            // allowed to finish and must still return its own verification.
                            if (!engine.awaitResumeOrCancel()) return false
                            return windowsDelegate.execute(step, confirmed)
                        }
                    })
                }
                val brain = `in`.shraddha.ai.future.MainBrain(
                    executeVerified = { step, confirmed -> adapterRegistry.execute(step, confirmed) },
                    audit = { event, outcome, detail ->
                        LocalAuditTrail(this@OperatorActivity).append("universal_brain_$event", outcome, detail)
                    },
                    context = this@OperatorActivity,
                    isExecutionCancelled = { engine.isCancelled() }
                )
                val result = brain.executeUniversalVisibleCommand(command, plannerJson)
                postOperatorUi { showMainBrainResult(brain, result) }
            } catch (error: Exception) {
                activeUniversalEngine = null
                postOperatorUi {
                    log.text = "Universal command failed safely: ${error.localizedMessage ?: "Action could not be queued"}\\n" +
                        log.text.take(4500)
                }
            }
        }.start()
    }

    /** Revoke cloud screen-planning consent without changing other AI provider settings. */
    private fun revokeUniversalPlannerConsent() {
        getSharedPreferences("universal_command_planner", MODE_PRIVATE).edit()
            .putBoolean("cloud_screen_planning_consent", false).apply()
        log.text = "Cloud screen-planning अनुमति बंद कर दी गई। अगली बार अनुमति माँगी जाएगी।"
    }

    private fun chooseLearnedWorkflow() {
        val profiles = AppProfileStore(this).all()
        if (profiles.isEmpty()) { log.text = "पहले App Training में ऐप प्रोफ़ाइल और workflow सहेजें।"; return }
        val labels = profiles.flatMap { p -> p.workflows.keys.map { "${p.displayName} • $it" } }
        android.app.AlertDialog.Builder(this).setTitle("सीखा हुआ Workflow चुनें").setItems(labels.toTypedArray()) { _, which ->
            val profile = profiles.first { p -> p.workflows.keys.any { "${p.displayName} • $it" == labels[which] } }
            val name = labels[which].substringAfter(" • ")
            val steps = profile.workflows[name].orEmpty()
            val vars = field("Variable values: customer_name=Rahul, phone=...")
            val container = LinearLayout(this).apply { setPadding(24, 12, 24, 0); addView(vars) }
            val checkpointResult = AdaptiveWorkflowRunner(this) { }.resumableCheckpointResult(profile, name)
            val checkpoint = checkpointResult.getOrNull()
            val checkpointError = checkpointResult.exceptionOrNull()?.message
            val message = "ऐप: ${profile.displayName}\nचरण: ${steps.size}\nहर चरण पर स्क्रीन दोबारा पढ़ी जाएगी। संवेदनशील/पासवर्ड फ़ील्ड ब्लॉक रहेंगे।" +
                if (checkpointError != null) "\n\nसुरक्षित checkpoint पढ़ने में समस्या: ${checkpointError}\nकोई workflow शुरू नहीं होगा; saved data सुरक्षित रखा गया है।"
                else if (checkpoint?.state == "WAITING_AUTHENTICATION") "\n\nLogin/verification screen मिली थी। पहले ऐप में स्वयं sign in करें; फिर Checkpoint से Resume दबाएँ। Password/OTP Shraddha नहीं भरेगी।"
                else if (checkpoint != null) "\n\nसुरक्षित checkpoint: चरण ${checkpoint.nextStep + 1}/${checkpoint.totalSteps} से आगे बढ़ सकते हैं।"
                else ""
            val dialog = android.app.AlertDialog.Builder(this).setTitle("Workflow: $name")
                .setMessage(message)
                .setView(container)
                .setNegativeButton("रद्द", null)
                .setPositiveButton("शुरू से चलाएँ") { _, _ ->
                    val map = `in`.shraddha.ai.operator.learning.WorkflowVariableBinder.bind(vars.text.toString(), steps)
                    runLearned(profile, name, map, resume = false)
                }
                .setNeutralButton("Checkpoint से Resume") { _, _ ->
                    val map = `in`.shraddha.ai.operator.learning.WorkflowVariableBinder.bind(vars.text.toString(), steps)
                    runLearned(profile, name, map, resume = true)
                }.create()
            dialog.setOnShowListener {
                dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = checkpoint != null
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = checkpointResult.isSuccess
            }
            dialog.show()
        }.show()
    }

    private fun runLearned(profile: AppTrainingProfile, name: String, values: Map<String, String>, resume: Boolean = false) {
        lateinit var emit: (`in`.shraddha.ai.operator.OperatorEvent) -> Unit
        emit = { event -> postOperatorUi {
            val snapshot = event.snapshot?.let { "\nऐप: ${it.packageName} • UI: ${it.elements.size} तत्व" }.orEmpty()
            log.text = "${event.state}: ${event.message}$snapshot\n\n" + log.text.take(4000)
            if (event.state in setOf(
                    OperatorTaskState.WAITING_CONFIRMATION,
                    OperatorTaskState.WAITING_AUTHENTICATION,
                    OperatorTaskState.COMPLETED,
                    OperatorTaskState.CANCELLED,
                    OperatorTaskState.FAILED
                )) activeLearnedRunner = null
            if (event.state == OperatorTaskState.WAITING_CONFIRMATION) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("इस चरण की अनुमति")
                    .setMessage("${event.message}\n\nयह अनुमति केवल इसी एक चरण के लिए होगी। अगले जोखिम वाले चरण पर फिर पूछा जाएगा।")
                    .setNegativeButton("नहीं", null)
                    .setPositiveButton("हाँ, केवल यह चरण") { _, _ ->
                        Thread {
                            `in`.shraddha.ai.future.MainBrain.runLearnedWorkflow(
                                this@OperatorActivity, profile, name, values,
                                confirmed = true, resume = true, onEvent = emit,
                                onRunnerReady = { activeLearnedRunner = it }
                            )
                        }.start()
                    }.show()
            }
        } }
        Thread {
            `in`.shraddha.ai.future.MainBrain.runLearnedWorkflow(
                this, profile, name, values,
                confirmed = false, resume = resume, onEvent = emit,
                onRunnerReady = { activeLearnedRunner = it }
            )
        }.start()
    }
    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText; setHintTextColor(0xFF8BAFB8.toInt()); setTextColor(0xFFF0FBFC.toInt()); textSize = 14f
        setSingleLine(true); setPadding(16, 12, 16, 12)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF102A36.toInt()); cornerRadius = 18f; setStroke(1, 0xFF2D8490.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 }
    }
    private fun action(label: String, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(0xFF04161C.toInt())
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF38C7D2.toInt()); cornerRadius = 18f; setStroke(1, 0xFF8AF1F1.toInt())
        }
        elevation = 7f
        setPadding(18, 10, 18, 10)
        setOnClickListener { click() }; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
    }
    private fun sendWindowsWorkflowControl(command: String) {
        val peers = DeviceLinkManager.pairedDevices().filter { it.online }
        if (peers.isEmpty()) {
            Toast.makeText(this, "कोई online paired Companion उपलब्ध नहीं है।", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = peers.map { "${it.name} • ${it.platform} • ${it.id.take(8)}" }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("Windows Companion चुनें")
            .setItems(labels) { _, which ->
                val peer = peers.getOrNull(which) ?: return@setItems
                val requestId = DeviceLinkManager.sendRemoteWorkflowControl(peer.id, command)
                if (requestId != null) {
                    Toast.makeText(
                        this,
                        "Windows को $command request भेजी गई। Response आने तक action दोबारा न भेजें।",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(this, "Request नहीं भेजी गई। Secure pairing और connection जाँचें।", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("रद्द करें", null)
            .show()
    }

    /** Single-step UI actions use the same durable Main Brain queue as multi-step workflows. */
    private fun runOperatorStep(step: OperatorStep) {
        if (step.action == OperatorActionType.TYPE_TEXT && step.target.isBlank()) {
            log.text = "पहले उस टेक्स्ट फील्ड का सटीक label / hint लिखें जिसमें टेक्स्ट भरना है।"
            return
        }
        if (step.action in setOf(OperatorActionType.CLICK_TEXT, OperatorActionType.LONG_CLICK) && step.target.isBlank()) {
            log.text = "क्लिक करने वाले दृश्य बटन/टेक्स्ट का नाम लिखें।"
            return
        }
        val risk = if (step.action in setOf(OperatorActionType.CLICK_TEXT, OperatorActionType.LONG_CLICK, OperatorActionType.TYPE_TEXT, OperatorActionType.SELECT_FILE)) Risk.SENSITIVE else Risk.READ_ONLY
        val engine = OperatorEngine(
            emit = { event -> postOperatorUi {
                val detail = event.snapshot?.let { "\nApp: ${it.packageName} • UI: ${it.elements.size}" }.orEmpty()
                log.text = "${event.state}: ${event.message}$detail\n\n" + log.text.take(5000)
            } },
            audit = { event, outcome, detail -> LocalAuditTrail(this@OperatorActivity).append(event, outcome, detail) }
        )
        val brain = `in`.shraddha.ai.future.MainBrain(
            executeVerified = { action, confirmed -> engine.execute(action, confirmed) },
            audit = { event, outcome, detail -> LocalAuditTrail(this@OperatorActivity).append("manual_$event", outcome, detail) },
            context = this
        )
        Thread {
            try {
                if (!registerActiveEngine(engine)) {
                    postOperatorUi { if (!isFinishing && !isDestroyed) log.text = "पहले चल रहा Operator task पूरा या Cancel करें।" }
                    return@Thread
                }
                val id = "manual-" + java.util.UUID.randomUUID().toString().replace("-", "").take(20)
                brain.enqueueOperatorWorkflow(`in`.shraddha.ai.future.MainBrain.WorkflowRequest(
                    id = id,
                    title = "Manual ${step.action.name}",
                    actions = listOf(PlannedOperatorAction(
                        id = "step_1", title = step.action.name, step = step,
                        risk = risk, requiresApproval = risk == Risk.SENSITIVE || step.requiresConfirmation
                    ))
                ))
                val result = brain.startNextWorkflow()
                postOperatorUi { showMainBrainResult(brain, result) }
            } catch (error: Exception) {
                clearActiveEngine(engine)
                postOperatorUi { log.text = "Main Brain FAILED: ${error.localizedMessage ?: "Action could not be queued"}\n" + log.text.take(4500) }
            }
        }.start()
    }
    private fun recordWellbeingActivity() {
        runCatching {
            val now = System.currentTimeMillis()
            WellbeingCheckInStore(applicationContext).recordActivity(now)
            DeviceLinkManager.broadcastPresenceActivity(now)
        }
    }

    override fun onResume() {
        super.onResume()
        recordWellbeingActivity()
        if (::log.isInitialized) {
            val permissionStatus = `in`.shraddha.ai.accessibility.CompanionPermissionGuide.statusMessage(this)
            log.text = permissionStatus + "\n" + log.text.take(4500)
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        recordWellbeingActivity()
    }

    override fun onDestroy() {
        // Dialog windows belong to this Activity and must not outlive its window token.
        wellbeingSettingsDialog?.let { dialog ->
            wellbeingSettingsDialog = null
            dialog.setOnDismissListener(null)
            if (dialog.isShowing) dialog.dismiss()
        }
        // Activity teardown must not leave an accessibility operator acting on
        // another app after its controlling screen has disappeared.
        activeUniversalEngine?.cancel()
        activeUniversalEngine = null
        activeLearnedRunner?.stop()
        activeLearnedRunner = null
        super.onDestroy()
    }

    private fun runOperator(work: (OperatorEngine) -> Unit) {
        Thread {
            val engine = OperatorEngine(
                emit = { event -> postOperatorUi {
                val detail = event.snapshot?.let { "\nApp: ${it.packageName}\nElements: ${it.elements.size}\n" + it.elements.take(35).joinToString("\n") { e -> "• ${(e.text.ifBlank { e.description }).take(90)} ${if (e.clickable) "[click]" else ""}${if (e.editable && !e.password) "[input]" else ""}" } }.orEmpty()
                log.text = "${event.state}: ${event.message}$detail\n\n" + log.text.take(5000)
            } },
                audit = { event, outcome, detail ->
                    `in`.shraddha.ai.future.LocalAuditTrail(this@OperatorActivity).append(event, outcome, detail)
                }
            )
            if (!registerActiveEngine(engine)) return@Thread
            try {
                work(engine)
            } finally {
                clearActiveEngine(engine)
            }
        }.start()
    }
}
