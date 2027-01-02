package com.Lia.assistant.ui.screens.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.compose.rememberNavController
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
class CommandRecoveryScreenInstrumentedTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun recoveryScreenExplainsNoReplayAndExposesOperatorRecovery() {
        composeRule.setContent {
            val navController = rememberNavController()
            CommandRecoveryScreen(navController)
        }

        composeRule.waitForIdle()
        val isEnglishUi = composeRule.activity.resources.configuration.locales[0].language == "en"
        composeRule.onNodeWithText(
            if (isEnglishUi) "Universal Task Recovery" else "यूनिवर्सल टास्क रिकवरी"
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            if (isEnglishUi) "Open Operator Recovery" else "Operator Recovery खोलें"
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            if (isEnglishUi)
                "This screen never runs an action again. Open the relevant app and check it yourself first. Record a result only after you have verified the actual state in the target app."
            else
                "यह स्क्रीन किसी action को दोबारा नहीं चलाती। पहले संबंधित app खोलकर खुद जाँचें। केवल तभी result दर्ज करें जब आपने target app में वास्तविक स्थिति देख ली हो।"
        ).assertIsDisplayed()
    }
}
