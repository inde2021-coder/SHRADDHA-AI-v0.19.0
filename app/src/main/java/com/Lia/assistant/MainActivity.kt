package com.Lia.assistant

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.forge.ForgeController
import com.Lia.assistant.license.AccessKeyManager
import com.Lia.assistant.ui.fx.ListeningEdgeGlow
import com.Lia.assistant.ui.navigation.NovaApp
import com.Lia.assistant.ui.screens.splash.LiaSplash3D
import com.Lia.assistant.ui.screens.splash.SplashSession
import com.Lia.assistant.ui.theme.NovaTheme
import com.Lia.assistant.voice.VoiceForegroundService
import `in`.shraddha.ai.future.WellbeingSettingsProposalHandoff
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_PROACTIVE_PROMPT = "com.Lia.assistant.extra.PROACTIVE_PROMPT"
        private const val PROACTIVE_CHANNEL_ID = "shraddha_proactive_companion"
        private const val EXTRA_OPEN_WELLBEING_SETTINGS = "com.Lia.assistant.extra.OPEN_WELLBEING_SETTINGS"
    }

    private fun showProactiveConversationNotification(peerId: String, prompt: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(PROACTIVE_CHANNEL_ID, "Shraddha companion", NotificationManager.IMPORTANCE_DEFAULT)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val safePrompt = prompt.trim().take(1200)
        if (safePrompt.isBlank()) return
        val openChat = Intent(this, MainActivity::class.java)
            .putExtra(EXTRA_PROACTIVE_PROMPT, safePrompt)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingIntent = PendingIntent.getActivity(
            this, ("proactive:" + peerId).hashCode(), openChat,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, PROACTIVE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Shraddha is ready to continue")
            .setContentText("Tap to open your conversation")
            .setStyle(NotificationCompat.BigTextStyle().bigText(safePrompt))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(this).notify(("proactive:" + peerId).hashCode(), notification)
    }


    private fun showWellbeingSettingsProposalNotification(peerId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val channelId = "shraddha_wellbeing_settings"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channelId, "Paired phone settings requests", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(EXTRA_OPEN_WELLBEING_SETTINGS, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            this, ("wellbeing-settings:" + peerId).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Shraddha — settings approval")
            .setContentText("A paired phone wants to share SIM check-in settings. Review before applying.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(this).notify(("wellbeing-settings:" + peerId).hashCode(), notification)
    }

    private lateinit var appState: NovaAppState

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        appState = NovaAppState(this)
        `in`.shraddha.ai.link.DeviceLinkManager.onPresenceActivity = { _, observedAt ->
            `in`.shraddha.ai.future.WellbeingCheckInStore(applicationContext).recordActivity(observedAt)
        }
        `in`.shraddha.ai.link.DeviceLinkManager.onProactiveConversation = { peerId, prompt ->
            runOnUiThread { showProactiveConversationNotification(peerId, prompt) }
        }
        `in`.shraddha.ai.link.DeviceLinkManager.onWellbeingSettingsProposal = { peerId, payload ->
            runOnUiThread {
                val proposal = WellbeingSettingsProposalHandoff.Proposal(
                    sourceDeviceId = peerId,
                    primaryNumber = payload.optString("primaryNumber"),
                    alternateNumber = payload.optString("alternateNumber"),
                    thresholdHours = payload.optInt("thresholdHours", -1),
                    quietStartMinutes = payload.optInt("quietStartMinutes", -1),
                    quietEndMinutes = payload.optInt("quietEndMinutes", -1),
                    createdAt = payload.optLong("createdAt", 0L)
                )
                if (WellbeingSettingsProposalHandoff.offer(proposal)) {
                    showWellbeingSettingsProposalNotification(peerId)
                }
            }
        }
        title = appState.assistantName
        handleIntent(intent)

        setContent {
            var showSplash by remember { mutableStateOf(!SplashSession.played) }

            NovaTheme(
                mode = appState.themeMode,
                reducedMotion = appState.reducedMotion
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    NovaApp(appState = appState)

                    if (showSplash) {
                        LiaSplash3D(assistantName = appState.assistantName, onDismiss = { showSplash = false })
                    }

                    ListeningEdgeGlow()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        `in`.shraddha.ai.future.WellbeingCheckInStore(applicationContext).recordActivity()
        `in`.shraddha.ai.link.DeviceLinkManager.sendPresenceActivity()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("EXTRA_OPEN_FORGE", false) == true) {
            ForgeController.requestOpen()
        }
        intent?.getStringExtra(EXTRA_PROACTIVE_PROMPT)?.let { prompt ->
            com.Lia.assistant.ui.navigation.ProactiveConversationHandoff.offer(prompt)
            intent.removeExtra(EXTRA_PROACTIVE_PROMPT)
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_WELLBEING_SETTINGS, false) == true) {
            WellbeingSettingsProposalHandoff.openSettings.value = true
            intent.removeExtra(EXTRA_OPEN_WELLBEING_SETTINGS)
        }
    }

    override fun onResume() {
        super.onResume()
        `in`.shraddha.ai.future.WellbeingCheckInStore(applicationContext).recordActivity()
        `in`.shraddha.ai.link.DeviceLinkManager.sendPresenceActivity()
        lifecycleScope.launch {
            val isAllowed = AccessKeyManager.liveCheck(this@MainActivity)
            if (!isAllowed) {
                VoiceForegroundService.stop(this@MainActivity)
            }
        }
    }
}
