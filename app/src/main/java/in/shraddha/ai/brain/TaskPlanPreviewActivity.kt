package `in`.shraddha.ai.brain

import android.app.Activity
import android.os.Bundle
import android.widget.*
import `in`.shraddha.ai.future.Risk
import `in`.shraddha.ai.future.ShraddhaIntegrationHub

/** Human-readable plan preview. This screen does not execute external actions. */
class TaskPlanPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 20, 20, 20) }
        root.addView(TextView(this).apply { text = "Shraddha AI • Task Planner"; textSize = 21f })
        val instruction = EditText(this).apply { hint = "हिंदी या English में पूरा काम बताएं"; minLines = 2; maxLines = 5 }
        root.addView(instruction)
        val preview = TextView(this).apply { text = "यहाँ task के चरण, जोखिम और approvals दिखेंगे।"; textSize = 14f; setTextIsSelectable(true) }
        root.addView(ScrollView(this).apply { addView(preview) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            text = "योजना बनाएँ"; isAllCaps = false
            setOnClickListener {
                val plan = runCatching { AutonomousTaskPlanner.createPlan(instruction.text.toString()) }.getOrElse {
                    preview.text = it.message ?: "निर्देश समझा नहीं जा सका."; return@setOnClickListener
                }
                val persisted = runCatching {
                    val hub = ShraddhaIntegrationHub(context = this@TaskPlanPreviewActivity)
                    hub.createPlan(
                        workflowId = plan.id.take(64),
                        title = plan.originalInstruction.take(120),
                        actions = plan.steps.map { step ->
                            ShraddhaIntegrationHub.Action(
                                id = step.id,
                                title = step.instruction.take(120),
                                dependsOn = step.dependsOn.toSet(),
                                priority = if (step.requiresApproval) 1 else 2,
                                risk = if (step.requiresApproval) Risk.SENSITIVE else Risk.READ_ONLY,
                                requiresApproval = step.requiresApproval
                            )
                        }
                    )
                }
                preview.text = buildString {
                    append("Plan ID: ").append(plan.id).append("\nकुल चरण: ").append(plan.steps.size).append("\n")
                    persisted.onSuccess { session ->
                        append("Encrypted checkpoint: SAVED\nWorkflow: ").append(session.workflow.status).append("\n")
                    }.onFailure { error ->
                        append("Encrypted checkpoint: NOT SAVED\nकारण: ").append(error.message).append("\n")
                    }
                    append("\n")
                    plan.steps.forEach { step ->
                        append(step.index + 1).append(". ").append(step.instruction).append("\n")
                        append("   Capability: ").append(step.capability).append("\n")
                        append("   State: ").append(step.state).append("\n")
                        if (step.requiresApproval) append("   इस चरण से पहले अनुमति जरूरी\n")
                        append("\n")
                    }
                    append("योजना सेव हुई हो तब भी कोई संदेश, पोस्ट, deployment या device action execute नहीं हुआ।")
                }
            }
        })
        root.addView(Button(this).apply {
            text = "Saved workflow checkpoint देखें"; isAllCaps = false
            setOnClickListener {
                val session = runCatching { ShraddhaIntegrationHub(context = this@TaskPlanPreviewActivity).current() }.getOrNull()
                preview.text = if (session == null) {
                    "कोई encrypted workflow checkpoint उपलब्ध नहीं है।"
                } else buildString {
                    append("Workflow: ").append(session.workflow.title).append("\n")
                    append("Status: ").append(session.workflow.status).append("\n")
                    append("Current step: ").append(session.workflow.currentStep + 1).append("/")
                        .append(session.workflow.steps.size).append("\n\n")
                    session.workflow.steps.forEachIndexed { index, step ->
                        append(index + 1).append(". ").append(step.title).append(" • ")
                            .append(step.risk).append(if (step.requiresApproval) " • approval required" else "").append("\n")
                    }
                    append("\nCheckpoint केवल review किया गया है; कोई action execute या resume नहीं हुआ।")
                }
            }
        })
        root.addView(Button(this).apply { text = "वापस"; isAllCaps = false; setOnClickListener { finish() } })
        setContentView(root)
    }
}
