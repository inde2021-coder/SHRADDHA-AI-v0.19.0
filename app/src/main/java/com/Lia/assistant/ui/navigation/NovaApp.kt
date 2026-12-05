package com.Lia.assistant.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.forge.ForgeController
import com.Lia.assistant.agent.social.SocialShareHandoff
import com.Lia.assistant.ui.screens.about.AboutScreen
import com.Lia.assistant.ui.screens.agents.AgentCouncilScreen
import com.Lia.assistant.ui.screens.agents.OfflineTaskHandoffScreen
import com.Lia.assistant.ui.screens.chat.ChatScreen
import com.Lia.assistant.ui.screens.debug.DebugScreen
import com.Lia.assistant.ui.screens.devices.DeviceCenterScreen
import com.Lia.assistant.ui.screens.data.DataVaultScreen
import com.Lia.assistant.ui.screens.expert.ExpertStudioScreen
import com.Lia.assistant.ui.screens.expert.EngineeringWorkbenchScreen
import com.Lia.assistant.ui.screens.projects.ProjectLabScreen
import com.Lia.assistant.ui.screens.forge.ForgeScreen
import com.Lia.assistant.ui.screens.history.HistoryScreen
import com.Lia.assistant.ui.screens.home.HomeScreen
import com.Lia.assistant.ui.screens.onboarding.OnboardingScreen
import com.Lia.assistant.ui.screens.orb.OrbStyleScreen
import com.Lia.assistant.ui.screens.permissions.PermissionsScreen
import com.Lia.assistant.ui.screens.personality.PersonalityScreen
import com.Lia.assistant.ui.screens.privacy.PrivacyScreen
import com.Lia.assistant.ui.screens.profile.ProfileScreen
import com.Lia.assistant.ui.screens.plugins.PluginManagerScreen
import com.Lia.assistant.ui.screens.social.SocialPublishingScreen
import com.Lia.assistant.ui.screens.social.YouTubePublishScreen
import com.Lia.assistant.ui.screens.appbuilder.AppBuilderStudioScreen
import com.Lia.assistant.ui.screens.cad.CadExportScreen
import com.Lia.assistant.ui.screens.phone.PhoneCallAgentScreen
import com.Lia.assistant.ui.screens.phone.CommunicationHubScreen
import com.Lia.assistant.ui.screens.quickactions.QuickActionsScreen
import com.Lia.assistant.ui.screens.settings.SettingsScreen
import com.Lia.assistant.ui.screens.settings.ApiKeysScreen
import com.Lia.assistant.ui.screens.voice.VoiceScreen
import com.Lia.assistant.ui.screens.vision.VisualLensScreen
import com.Lia.assistant.ui.screens.vision.ArMappingScreen
import com.Lia.assistant.ui.screens.brain.OfflineModelScreen
import com.Lia.assistant.ui.screens.brain.PeopleMemoryScreen
import com.Lia.assistant.ui.screens.smarthome.SmartHomeScreen
import com.Lia.assistant.ui.screens.smarthome.MatterCommissioningScreen
import com.Lia.assistant.ui.theme.ShraddhaTheme
import com.Lia.assistant.ui.theme.LocalBottomBarInset
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.future.WellbeingSettingsProposalHandoff

@Composable
fun NovaApp(appState: NovaAppState) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val hasOnboarded = NovaPreferences.getBoolean(context, NovaPreferences.Keys.HAS_ONBOARDED, false)
    val startDestination = if (hasOnboarded) "home" else "onboarding"

    val bottomBarRoutes = setOf("home", "chat", "device_center", "project_lab", "history", "settings")
    val showBottomBar = currentRoute in bottomBarRoutes

    // Android share-sheet media is imported privately before this route opens.
    LaunchedEffect(SocialShareHandoff.openPublisher) {
        if (SocialShareHandoff.openPublisher) {
            navController.navigate("social_publisher") { launchSingleTop = true }
            SocialShareHandoff.consumePublisherRequest()
        }
    }

    // A verified paired Windows companion can hand off a short return prompt.
    // The user must tap the Android notification before the chat is opened.
    LaunchedEffect(ProactiveConversationHandoff.pendingPrompt.value) {
        if (ProactiveConversationHandoff.pendingPrompt.value != null && currentRoute != "chat") {
            navController.navigate("chat") { launchSingleTop = true }
        }
    }

    // A paired-phone settings proposal is reviewed only on the receiving phone.
    LaunchedEffect(WellbeingSettingsProposalHandoff.openSettings.value) {
        if (WellbeingSettingsProposalHandoff.openSettings.value) {
            navController.navigate("settings") { launchSingleTop = true }
            WellbeingSettingsProposalHandoff.openSettings.value = false
        }
    }

    // Reactively observe ForgeController.pendingOpen
    LaunchedEffect(ForgeController.pendingOpen) {
        if (ForgeController.consumePendingOpen()) {
            navController.navigate("forge") {
                launchSingleTop = true
            }
        }
    }

    ShraddhaTheme {
    CompositionLocalProvider(LocalBottomBarInset provides if (showBottomBar) 80.dp else 0.dp) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nightSky(),
            bottomBar = {
                if (showBottomBar) {
                    ShraddhaBottomNavigation(
                        navController = navController,
                        currentRoute = currentRoute
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                NavHost(
                    navController = navController,
                    startDestination = startDestination,
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable("onboarding") { OnboardingScreen(navController) }
                    composable("home") { HomeScreen(navController, appState) }
                    composable("chat") { ChatScreen(navController, appState) }
                    composable("history") { HistoryScreen(navController, appState) }
                    composable("settings") { SettingsScreen(navController, appState) }
                    composable("api_keys") { ApiKeysScreen(navController) }
                    composable("voice") { VoiceScreen(navController, appState) }
                    composable("visual_lens") { VisualLensScreen(navController) }
                    composable("ar_mapping") { ArMappingScreen(navController) }
                    composable("offline_model") { OfflineModelScreen(navController) }
                    composable("people_memory") { PeopleMemoryScreen(navController) }
                    composable("smart_home") { SmartHomeScreen(navController) }
                    composable("matter_commissioning") { MatterCommissioningScreen(navController) }
                    composable("quick_actions") { QuickActionsScreen(navController) }
                    composable("profile") { ProfileScreen(navController, appState) }
                    composable("personality") { PersonalityScreen(navController, appState) }
                    composable("orb_style") { OrbStyleScreen(navController, appState) }
                    composable("privacy") { PrivacyScreen(navController) }
                    composable("permissions") { PermissionsScreen(navController) }
                    composable("about") { AboutScreen(navController) }
                    composable("debug") { DebugScreen(navController) }
                    composable("forge") { ForgeScreen(navController) }
                    composable("offline_task_handoff") { OfflineTaskHandoffScreen(navController) }
                    composable("agent_council") {
                        AgentCouncilScreen(
                            onBack = { navController.popBackStack() },
                            onOpenApiKeys = { navController.navigate("api_keys") }
                        )
                    }
                    composable("phone_call_agent") { PhoneCallAgentScreen(navController) }
                    composable("communication_hub") { CommunicationHubScreen(navController) }
                    composable("device_center") { DeviceCenterScreen(navController) }
                    composable("expert_studio") { ExpertStudioScreen(navController) }
                    composable("engineering_workbench") { EngineeringWorkbenchScreen(navController) }
                    composable("project_lab") { ProjectLabScreen(navController) }
                    composable("data_vault") { DataVaultScreen(navController) }
                    composable("plugins") { PluginManagerScreen(navController) }
                    composable("social_publisher") { SocialPublishingScreen(navController) }
                    composable("youtube_publisher") { YouTubePublishScreen(navController) }
                    composable("cad_export") { CadExportScreen(navController) }
                    composable("app_builder") { AppBuilderStudioScreen() }

                    // Flavor-specific routes (e.g. accessibility disclosure in direct)
                    registerAccessibilityDisclosureRoute(navController)
                }
            }
        }
    }
    }
}
