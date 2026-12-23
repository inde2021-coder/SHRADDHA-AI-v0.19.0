package com.Lia.assistant

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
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
import androidx.lifecycle.lifecycleScope
import com.Lia.assistant.action.MessageComposeActivity
import com.Lia.assistant.action.WhatsAppMobileHandoff
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.forge.ForgeController
import com.Lia.assistant.license.AccessKeyManager
import com.Lia.assistant.ui.fx.ListeningEdgeGlow
import com.Lia.assistant.ui.navigation.NovaApp
import com.Lia.assistant.ui.screens.splash.LiaSplash3D
import com.Lia.assistant.ui.screens.splash.SplashSession
import com.Lia.assistant.ui.theme.NovaTheme
import com.Lia.assistant.voice.VoiceForegroundService
import `in`.shraddha.ai.future.WellbeingCheckInStore
import `in`.shraddha.ai.future.ProactiveConversationHandoff
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private lateinit var appState: NovaAppState
    private var translationResponseConsumer: ((JSONObject) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        appState = NovaAppState(this)
        `in`.shraddha.ai.link.DeviceLinkManager.onProactiveReturn = { _, prompt ->
            runOnUiThread { showProactiveReturnNotification(this, prompt) }
        }
        // The Compose launcher is the primary app entry point. Register the encrypted
        // translation response consumer here as well as in the legacy device screen,
        // so requests launched from the Language Lab always have a live receiver.
        translationResponseConsumer = { message ->
            if (message.optString("type") == "translation_response") {
                val peerId = message.optString("fromDeviceId")
                val requestId = message.optString("requestId")
                val ok = message.optBoolean("ok", false)
                val translated = message.optString("translation")
                val error = message.optString("error")
                val source = message.optString("sourceLanguage")
                val target = message.optString("targetLanguage")
                val accepted = `in`.shraddha.ai.link.DeviceLinkManager.consumePcTranslationResponse(
                    peerId, requestId, source, target, ok, translated, error
                )
                if (accepted) runOnUiThread {
                    android.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle(if (ok) "Offline translation received" else "Offline translation unavailable")
                        .setMessage(if (ok) translated else error.ifBlank { "Windows PC translation पूरी नहीं कर सका।" })
                        .setPositiveButton("Close", null)
                        .setNeutralButton(if (ok) "Copy" else "OK") { _, _ ->
                            if (ok && translated.isNotBlank()) {
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Shraddha AI translation", translated))
                            }
                        }
                        .show()
                }
            }
        }
        `in`.shraddha.ai.link.DeviceLinkManager.onTranslationResponse = translationResponseConsumer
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

    override fun onDestroy() {
        // Avoid retaining a destroyed Activity through the process-wide device-link callback.
        if (`in`.shraddha.ai.link.DeviceLinkManager.onTranslationResponse === translationResponseConsumer) {
            `in`.shraddha.ai.link.DeviceLinkManager.onTranslationResponse = null
        }
        translationResponseConsumer = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("EXTRA_OPEN_FORGE", false) == true) {
            ForgeController.requestOpen()
        }
        if (WhatsAppMobileHandoff.isComposeDeepLink(intent?.dataString)) {
            intent?.data = null
            startActivity(Intent(this, MessageComposeActivity::class.java))
        }
        val suggestion = intent?.getStringExtra(EXTRA_PROACTIVE_PROMPT)
        if (!suggestion.isNullOrBlank()) {
            ProactiveConversationHandoff.offer(suggestion)
            intent.removeExtra(EXTRA_PROACTIVE_PROMPT)
            ProactiveConversationHandoff.requestChatOpen()
        }
    }

    companion object {
        const val EXTRA_PROACTIVE_PROMPT = "com.Lia.assistant.EXTRA_PROACTIVE_PROMPT"
        private const val PROACTIVE_CHANNEL = "proactive_return_suggestions"

        fun showProactiveReturnNotification(context: Context, prompt: String) {
            val safePrompt = prompt.trim().take(1_200)
            if (safePrompt.isBlank()) return
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(PROACTIVE_CHANNEL, "Proactive return suggestions", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "Optional suggestions from your paired Windows device"
                    }
                )
            }
            val openChat = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_PROACTIVE_PROMPT, safePrompt)
            }
            val pendingIntent = android.app.PendingIntent.getActivity(
                context, 7402, openChat,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0)
            )
            val notification = NotificationCompat.Builder(context, PROACTIVE_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Shraddha AI • Windows वापस सक्रिय")
                .setContentText("आपका task जारी रखना चाहेंगे?")
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            NotificationManagerCompat.from(context).notify(7402, notification)
        }
    }

    private fun recordWellbeingActivity() {
        runCatching {
            val now = System.currentTimeMillis()
            val store = WellbeingCheckInStore(applicationContext)
            store.recordActivity(now)
            if (store.isActivitySyncEnabled()) {
                `in`.shraddha.ai.link.DeviceLinkManager.broadcastPresenceActivity(now)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        recordWellbeingActivity()
        lifecycleScope.launch {
            val isAllowed = AccessKeyManager.liveCheck(this@MainActivity)
            if (!isAllowed) {
                VoiceForegroundService.stop(this@MainActivity)
            }
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        recordWellbeingActivity()
    }
}
