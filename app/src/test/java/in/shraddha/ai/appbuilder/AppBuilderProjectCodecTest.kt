package `in`.shraddha.ai.appbuilder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppBuilderProjectCodecTest {
    private fun sample() = AppBuilderProject(
        id = "StarterScreen",
        name = "Starter",
        packageName = "in.shraddha.generated",
        screenTitle = "Welcome",
        components = listOf(
            AppComponent("intro", AppComponent.Type.TEXT, "Hello Shraddha"),
            AppComponent("nameInput", AppComponent.Type.TEXT_FIELD, "Your name", "Guest"),
            AppComponent("continueButton", AppComponent.Type.BUTTON, "Continue", action = "continueFlow"),
            AppComponent("separator", AppComponent.Type.DIVIDER, "")
        )
    )

    @Test fun projectRoundTripsThroughVersionedJson() {
        val encoded = AppBuilderProjectCodec.encode(sample()).getOrThrow()
        val decoded = AppBuilderProjectCodec.decode(encoded).getOrThrow()
        assertEquals(sample(), decoded)
    }

    @Test fun generatedComposeContainsOnlyDeclaredComponents() {
        val source = AppBuilderProjectCodec.generateCompose(sample()).getOrThrow()
        assertTrue(source.contains("package `in`.shraddha.generated"))
        assertTrue(source.contains("fun StarterScreen(onAction: (String) -> Unit = {})"))
        assertTrue(source.contains("OutlinedTextField"))
        assertTrue(source.contains("onAction: (String) -> Unit"))
        assertTrue(source.contains("""onAction("continueFlow")"""))
        assertTrue(source.contains("HorizontalDivider()"))
    }

    @Test fun rejectsUnsafePackageAndDuplicateIds() {
        assertFalse(AppBuilderProjectCodec.validate(sample().copy(packageName = "in.bad;package")).isSuccess)
        val duplicate = sample().copy(components = listOf(
            AppComponent("same", AppComponent.Type.TEXT, "A"),
            AppComponent("same", AppComponent.Type.BUTTON, "B")
        ))
        assertFalse(AppBuilderProjectCodec.validate(duplicate).isSuccess)
    }

    @Test fun rejectsActionsOnNonButtonComponents() {
        val invalid = sample().copy(components = listOf(
            AppComponent("label", AppComponent.Type.TEXT, "Label", action = "runAnything")
        ))
        assertFalse(AppBuilderProjectCodec.validate(invalid).isSuccess)
    }

    @Test fun createsAndroidStudioProjectFilesWithManifestAndLauncher() {
        val files = AppBuilderProjectCodec.generateAndroidProjectFiles(sample()).getOrThrow()
        assertTrue(files.containsKey("settings.gradle.kts"))
        assertTrue(files.containsKey("app/build.gradle.kts"))
        assertTrue(files.containsKey("app/src/main/AndroidManifest.xml"))
        assertTrue(files.containsKey("app/src/main/java/in/shraddha/generated/MainActivity.kt"))
        assertTrue(files["app/src/main/java/in/shraddha/generated/MainActivity.kt"]!!.contains("StarterScreen(onAction"))
        assertTrue(files["app/src/main/AndroidManifest.xml"]!!.contains("android.intent.action.MAIN"))
        assertTrue(files["README.md"]!!.contains("not a signed APK"))
    }

    @Test fun rejectsKotlinKeywordsAsGeneratedFunctionAndFieldNames() {
        assertFalse(AppBuilderProjectCodec.validate(sample().copy(id = "class")).isSuccess)
        val keywordField = sample().copy(components = listOf(
            AppComponent("when", AppComponent.Type.TEXT_FIELD, "Value")
        ))
        assertFalse(AppBuilderProjectCodec.validate(keywordField).isSuccess)
        val shadowedCallback = sample().copy(components = listOf(
            AppComponent("onAction", AppComponent.Type.TEXT_FIELD, "Action")
        ))
        assertFalse(AppBuilderProjectCodec.validate(shadowedCallback).isSuccess)
    }

    @Test fun rejectsUnsupportedSchemaVersions() {
        assertTrue(AppBuilderProjectCodec.decode("""{"schemaVersion":99}""").isFailure)
    }
}
