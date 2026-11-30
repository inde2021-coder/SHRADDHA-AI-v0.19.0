package `in`.shraddha.ai.operator

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Vercel project/deployment screen. Credentials remain in memory only. */
class VercelManagementActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var token: EditText
    private lateinit var projectId: EditText
    private lateinit var projectName: EditText
    private lateinit var repositoryId: EditText
    private lateinit var gitBranch: EditText
    private lateinit var deploymentId: EditText
    private lateinit var output: TextView
    private val api by lazy { VercelProjectOperator() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun field(hintText: String, secret: Boolean = false) = EditText(this).apply {
            hint = hintText
            setSingleLine(true)
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
            setPadding(18, 12, 18, 12)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
        }
        fun button(label: String, click: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; setOnClickListener { click() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 }
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 20, 20, 24) }
        root.addView(TextView(this).apply { text = "Shraddha AI • Vercel Manager"; textSize = 21f })
        root.addView(TextView(this).apply {
            text = "Token केवल इस स्क्रीन की memory में रहेगा। स्क्रीन बंद होने पर साफ होगा। Production deployment के लिए अलग अंतिम पुष्टि जरूरी है।"
            textSize = 13f
        })
        token = field("Vercel access token", true)
        projectId = field("Project ID (deployments देखने के लिए)")
        projectName = field("Vercel project name")
        repositoryId = field("Connected GitHub repository numeric ID")
        gitBranch = field("Git branch")
        deploymentId = field("Deployment ID (विस्तृत status देखने के लिए)")
        root.addView(token); root.addView(projectId)
        root.addView(button("Projects सूची देखें", ::loadProjects))
        root.addView(button("इस Project के Deployments देखें", ::loadDeployments))
        root.addView(deploymentId)
        root.addView(button("Deployment का पूरा विवरण देखें", ::inspectDeployment))
        root.addView(projectName); root.addView(repositoryId); root.addView(gitBranch)
        root.addView(button("Preview Deployment बनाएँ", ::confirmPreview))
        root.addView(button("Production Deployment बनाएँ", ::confirmProduction))
        output = TextView(this).apply { text = "Vercel token दर्ज करें।"; textSize = 13f; setTextIsSelectable(true) }
        root.addView(ScrollView(this).apply { addView(output) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(button("वापस", ::finish))
        setContentView(root)
    }

    private fun currentToken(): String = token.text.toString().trim().also {
        require(it.isNotBlank()) { "पहले Vercel token दर्ज करें।" }
    }

    private fun runApi(
        label: String,
        block: (String) -> Result<VercelProjectOperator.ApiResult>,
        onSuccess: (JSONObject) -> Unit = {}
    ) {
        val credential = runCatching { currentToken() }.getOrElse {
            output.text = it.message ?: "Token आवश्यक है."; return
        }
        output.text = label + ": अनुरोध चल रहा है…"
        io.execute {
            val result = runCatching { block(credential) }.getOrElse { Result.failure(it) }
            runOnUiThread {
                output.text = result.fold(
                    onSuccess = { response ->
                        if (response.successful) {
                            onSuccess(response.body)
                            response.body.toString(2)
                        } else label + " विफल • HTTP " + response.statusCode + "\n" + response.body
                    },
                    onFailure = { label + " विफल: " + (it.message ?: it.javaClass.simpleName) }
                )
            }
        }
    }

    private fun loadProjects() = runApi(
        "Projects",
        block = { credential -> api.listProjects(credential) },
        onSuccess = { body ->
            val projects = body.optJSONArray("projects") ?: JSONArray()
            val choices = (0 until projects.length()).mapNotNull { index ->
                val item = projects.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = item.optString("name").ifBlank { id }
                Triple(name, id, item.optString("framework"))
            }
            if (choices.isEmpty()) {
                output.text = "कोई project सूची में नहीं मिला। API response में projects array उपलब्ध नहीं है।"
            } else {
                val labels = choices.map { (name, id, framework) ->
                    if (framework.isBlank()) "$"+"name  •  $"+"id" else "$"+"name  •  $"+"framework  •  $"+"id"
                }.toTypedArray()
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("Vercel Project चुनें ($"+"{choices.size})")
                        .setItems(labels) { _, which ->
                            val selected = choices[which]
                            projectName.setText(selected.first)
                            projectId.setText(selected.second)
                            output.text = "चुना गया project: $"+"{selected.first}\nID: $"+"{selected.second}\nअब deployments देखें या deployment configuration पूरी करें।"
                        }
                        .setNegativeButton("बंद", null)
                        .show()
                }
            }
        }
    )

    private fun loadDeployments() {
        val id = projectId.text.toString().trim()
        if (id.isBlank()) { output.text = "Project ID आवश्यक है।"; return }
        runApi("Deployments", block = { credential -> api.listDeployments(credential, id) })
    }

    private fun inspectDeployment() {
        val id = deploymentId.text.toString().trim()
        if (id.isBlank()) { output.text = "Deployment ID आवश्यक है।"; return }
        runApi("Deployment details", block = { credential -> api.inspectDeployment(credential, id) })
    }

    private fun confirmPreview() = confirmDeployment("preview", false)
    private fun confirmProduction() = confirmDeployment("production", true)

    private fun confirmDeployment(target: String, production: Boolean) {
        val id = projectId.text.toString().trim()
        val name = projectName.text.toString().trim()
        val repo = repositoryId.text.toString().trim()
        val branch = gitBranch.text.toString().trim()
        if (id.isBlank() || name.isBlank() || repo.isBlank() || branch.isBlank()) {
            output.text = "Vercel Project ID, project name, numeric GitHub repository ID और branch भरें."; return
        }
        val message = "Project ID: " + id + "\nProject: " + name + "\nRepository ID: " + repo + "\nBranch: " + branch +
            "\nTarget: " + target + "\n\nयह Vercel पर वास्तविक deployment बनाएगा।"
        AlertDialog.Builder(this).setTitle(if (production) "Production deployment की पुष्टि" else "Preview deployment की पुष्टि")
            .setMessage(message).setNegativeButton("रद्द", null)
            .setPositiveButton(if (production) "हाँ, Production deploy करें" else "हाँ, Preview deploy करें") { _, _ ->
                if (production) {
                    AlertDialog.Builder(this).setTitle("अंतिम Production अनुमति")
                        .setMessage("Production website बदल सकती है। क्या आप इसी project और branch को अभी production में deploy करने की स्पष्ट अनुमति देते हैं?")
                        .setNegativeButton("रद्द", null)
                        .setPositiveButton("Production की अंतिम अनुमति") { _, _ ->
                            deploy(id, name, repo, branch, target, true, true)
                        }.show()
                } else deploy(id, name, repo, branch, target, true)
            }.show()
    }

    private fun deploy(project: String, name: String, repo: String, branch: String, target: String, approved: Boolean, productionApproved: Boolean = false) {
        runApi("Deployment", block = { credential ->
            api.createGitDeployment(credential, project, name, repo, branch, null, target, approved, productionApproved)
        })
    }

    override fun onDestroy() {
        token.setText("")
        io.shutdownNow()
        super.onDestroy()
    }
}
