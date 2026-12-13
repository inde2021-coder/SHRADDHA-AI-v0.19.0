package com.Lia.assistant.ui.screens.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.compose.rememberNavController
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.ComposeContentTestRule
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
        composeRule.onNodeWithText("Universal Task Recovery").assertIsDisplayed()
        composeRule.onNodeWithText("Open Operator Recovery").assertIsDisplayed()
        composeRule.onNodeWithText(
            "यह स्क्रीन किसी action को दोबारा नहीं चलाती। पहले संबंधित app खोलकर खुद जाँचें। केवल तभी result दर्ज करें जब आपने target app में वास्तविक स्थिति देख ली हो।"
        ).assertIsDisplayed()
    }
}
