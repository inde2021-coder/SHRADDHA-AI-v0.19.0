package `in`.shraddha.ai.appbuilder

import org.json.JSONArray
import org.json.JSONObject

data class AppBuilderProject(val id: String, val name: String, val packageName: String, val screenTitle: String, val components: List<AppComponent>)
data class AppComponent(val id: String, val type: Type, val label: String, val value: String = "", val action: String = "") {
    enum class Type { TEXT, BUTTON, TEXT_FIELD, SPACER, DIVIDER }
}

/** Safe, versioned project format and deterministic Jetpack Compose source generator. */
object AppBuilderProjectCodec {
    private val safeId = Regex("[A-Za-z][A-Za-z0-9_]{0,39}")
    private val safePackage = Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*){1,5}")
    private val kotlinKeywords = setOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if",
        "in", "interface", "is", "null", "object", "package", "return", "super", "this",
        "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
        "abstract", "annotation", "by", "catch", "companion", "constructor", "const", "crossinline",
        "data", "delegate", "dynamic", "enum", "expect", "external", "field", "file", "final",
        "finally", "get", "import", "infix", "init", "inline", "inner", "internal", "lateinit",
        "noinline", "open", "operator", "out", "override", "param", "private", "property",
        "protected", "public", "receiver", "reified", "sealed", "set", "setparam", "suspend",
        "tailrec", "vararg", "where"
    )

    fun validate(project: AppBuilderProject): Result<AppBuilderProject> = runCatching {
        require(safeId.matches(project.id) && project.id !in kotlinKeywords) { "Project ID must be a safe Kotlin function name." }
        require(project.name.isNotBlank() && project.name.length <= 80 && project.name.none { it.isISOControl() }) {
            "Project name must contain 1–80 printable characters."
        }
        require(safePackage.matches(project.packageName)) { "Enter a valid lowercase Android package name." }
        require(project.screenTitle.isNotBlank() && project.screenTitle.length <= 80 && project.screenTitle.none { it.isISOControl() }) {
            "Screen title must contain 1–80 printable characters."
        }
        require(project.components.size in 1..100) { "A screen must contain 1–100 components." }
        require(project.components.map { it.id }.distinct().size == project.components.size) { "Component IDs must be unique." }
        project.components.forEach { item ->
            require(safeId.matches(item.id) && item.id !in kotlinKeywords && item.id != "onAction") {
                "Component ID must be a safe Kotlin identifier and cannot shadow the generated callback."
            }
            require(item.label.length <= 120 && item.value.length <= 500 && item.action.length <= 80) { "Component text exceeds the safe limit." }
            if (item.type == AppComponent.Type.BUTTON) require(item.action.isBlank() || safeId.matches(item.action)) { "Button action is invalid." }
            else require(item.action.isBlank()) { "Only buttons may declare actions." }
        }
        project
    }

    fun encode(project: AppBuilderProject): Result<String> = validate(project).map { p ->
        JSONObject().put("schemaVersion", 1).put("id", p.id).put("name", p.name)
            .put("packageName", p.packageName).put("screenTitle", p.screenTitle)
            .put("components", JSONArray().apply {
                p.components.forEach { item ->
                    put(JSONObject().put("id", item.id).put("type", item.type.name).put("label", item.label)
                        .put("value", item.value).put("action", item.action))
                }
            }).toString(2)
    }

    fun decode(source: String): Result<AppBuilderProject> = runCatching {
        require(source.length <= 256_000) { "Project document exceeds 256 KB." }
        val json = JSONObject(source)
        require(json.optInt("schemaVersion") == 1) { "Unsupported App Builder project version." }
        val rows = json.getJSONArray("components")
        require(rows.length() in 1..100) { "Project must contain 1–100 components." }
        val components = (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            AppComponent(row.getString("id"), AppComponent.Type.valueOf(row.getString("type")),
                row.optString("label"), row.optString("value"), row.optString("action"))
        }
        validate(AppBuilderProject(json.getString("id"), json.getString("name"), json.getString("packageName"),
            json.getString("screenTitle"), components)).getOrThrow()
    }

    fun generateCompose(project: AppBuilderProject): Result<String> = validate(project).map { p ->
        val body = p.components.joinToString("\n") { item ->
            when (item.type) {
                AppComponent.Type.TEXT -> "        Text(text = \"" + escape(item.label) + "\")"
                AppComponent.Type.BUTTON -> "        Button(onClick = { onAction(\"" + escape(item.action.ifBlank { item.id }) + "\") }) { Text(\"" + escape(item.label) + "\") }"
                AppComponent.Type.TEXT_FIELD -> "        var " + item.id + " by remember { mutableStateOf(\"" + escape(item.value) + "\") }\n" +
                    "        OutlinedTextField(value = " + item.id + ", onValueChange = { " + item.id + " = it }, label = { Text(\"" + escape(item.label) + "\") })"
                AppComponent.Type.SPACER -> "        Spacer(modifier = Modifier.height(12.dp))"
                AppComponent.Type.DIVIDER -> "        HorizontalDivider()"
            }
        }
        "package " + p.packageName.split('.').joinToString(".") { segment -> if (segment in kotlinKeywords) "`" + segment + "`" else segment } + "\n\n" +
            "import androidx.compose.foundation.layout.*\nimport androidx.compose.material3.*\n" +
            "import androidx.compose.runtime.*\nimport androidx.compose.ui.Modifier\nimport androidx.compose.ui.unit.dp\n\n" +
            "@Composable\nfun " + p.id + "Screen(onAction: (String) -> Unit = {}) {\n" +
            "    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {\n" +
            "        Text(text = \"" + escape(p.screenTitle) + "\", style = MaterialTheme.typography.headlineSmall)\n" +
            body + "\n    }\n}\n"
    }

    /** Creates an Android Studio starter project around the generated Compose screen. */
    fun generateAndroidProjectFiles(project: AppBuilderProject): Result<Map<String, String>> = validate(project).map { p ->
        val tick = 96.toChar().toString()
        val packagePath = p.packageName.split('.').joinToString("/") { it }
        val packageDeclaration = p.packageName.split('.').joinToString(".") { segment ->
            if (segment in kotlinKeywords) tick + segment + tick else segment
        }
        val screenSource = generateCompose(p).getOrThrow()
        val activitySource = "package " + packageDeclaration + "\n\n" +
            "import android.os.Bundle\nimport android.widget.Toast\n" +
            "import androidx.activity.ComponentActivity\nimport androidx.activity.compose.setContent\n" +
            "import androidx.compose.material3.MaterialTheme\n\n" +
            "class MainActivity : ComponentActivity() {\n" +
            "    override fun onCreate(savedInstanceState: Bundle?) {\n" +
            "        super.onCreate(savedInstanceState)\n        setContent {\n" +
            "            MaterialTheme {\n" +
            "                " + p.id + "Screen(onAction = { action ->\n" +
            "                    Toast.makeText(this, \"Action: \" + action, Toast.LENGTH_SHORT).show()\n" +
            "                })\n            }\n        }\n    }\n}\n"
        val xmlLabel = p.name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")
        val gradleRootName = p.name.replace(Regex("[^A-Za-z0-9 _-]"), "_").take(80).ifBlank { "GeneratedApp" }
        mapOf(
            "settings.gradle.kts" to "pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }\n" +
                "dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }\n" +
                "rootProject.name = \"" + gradleRootName + "\"\ninclude(\":app\")\n",
            "build.gradle.kts" to "plugins {\n" +
                "    id(\"com.android.application\") version \"8.9.1\" apply false\n" +
                "    id(\"org.jetbrains.kotlin.android\") version \"2.4.0\" apply false\n" +
                "    id(\"org.jetbrains.kotlin.plugin.compose\") version \"2.4.0\" apply false\n}\n",
            "gradle.properties" to "org.gradle.jvmargs=-Xmx3g -Dfile.encoding=UTF-8\nandroid.useAndroidX=true\nkotlin.code.style=official\n",
            "app/build.gradle.kts" to "plugins { id(\"com.android.application\"); id(\"org.jetbrains.kotlin.android\"); id(\"org.jetbrains.kotlin.plugin.compose\") }\n" +
                "android { namespace = \"" + p.packageName + "\"; compileSdk = 35; defaultConfig { applicationId = \"" +
                p.packageName + "\"; minSdk = 24; targetSdk = 35; versionCode = 1; versionName = \"1.0\" }; buildFeatures { compose = true } }\n" +
                "dependencies { implementation(platform(\"androidx.compose:compose-bom:2025.01.00\")); " +
                "implementation(\"androidx.activity:activity-compose:1.10.0\"); implementation(\"androidx.compose.material3:material3\") }\n",
            "app/src/main/AndroidManifest.xml" to "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
                "    <application android:allowBackup=\"false\" android:label=\"" + xmlLabel +
                "\" android:theme=\"@android:style/Theme.Material.Light.NoActionBar\">\n" +
                "        <activity android:name=\".MainActivity\" android:exported=\"true\">\n" +
                "            <intent-filter><action android:name=\"android.intent.action.MAIN\" /><category android:name=\"android.intent.category.LAUNCHER\" /></intent-filter>\n" +
                "        </activity>\n    </application>\n</manifest>\n",
            "app/src/main/java/" + packagePath + "/MainActivity.kt" to activitySource,
            "app/src/main/java/" + packagePath + "/" + p.id + "Screen.kt" to screenSource,
            "README.md" to "# " + p.name + "\n\nGenerated with Shraddha AI Visual App Builder.\n\n" +
                "1. Extract this ZIP.\n2. Open the folder in Android Studio (Ladybug or newer).\n" +
                "3. Allow Gradle sync, then build and run on a device or emulator.\n\n" +
                "Button callbacks currently show their action key in a Toast. Connect each action to real app logic before publishing.\n" +
                "This is an Android Studio starter project, not a signed APK; signing credentials are not included.\n"
        )
    }

    private fun escape(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("$", "\\$").replace("\n", "\\n").replace("\r", "\\r")
}
