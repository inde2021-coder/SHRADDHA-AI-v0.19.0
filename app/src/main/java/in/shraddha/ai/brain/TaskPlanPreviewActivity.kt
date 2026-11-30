package \`in\`.shraddha.ai.brain

import android.app.Activity
import android.os.Bundle
import android.widget.*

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
                preview.text = buildString {
                    append("Plan ID: ").append(plan.id).append("\nकुल चरण: ").append(plan.steps.size).append("\n\n")
                    plan.steps.forEach { step ->
                        append(step.index + 1).append(". ").append(step.instruction).append("\n")
                        append("   Capability: ").append(step.capability).append("\n")
                        append("   State: ").append(step.state).append("\n")
                        if (step.requiresApproval) append("   इस चरण से पहले अनुमति जरूरी\n")
                        append("\n")
                    }
                    append("यह केवल preview है। कोई संदेश, पोस्ट, deployment या device action execute नहीं हुआ।")
                }
            }
        })
        root.addView(Button(this).apply { text = "वापस"; isAllCaps = false; setOnClickListener { finish() } })
        setContentView(root)
    }
}
