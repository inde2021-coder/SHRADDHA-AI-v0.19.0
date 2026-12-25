package `in`.shraddha.ai.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.telecom.Call
import android.telecom.VideoProfile
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences

class InCallActivity : AppCompatActivity() {
    private lateinit var stateLabel: TextView
    private lateinit var callerLabel: TextView

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            renderState()
            if (ShraddhaInCallService.activeCall == null) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val assistantName = NovaPreferences.getString(
            this, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.NAME
        ).trim().ifBlank { AssistantBrand.NAME }
        window.decorView.setBackgroundColor(0xFF07131D.toInt())
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dpUi(32), dpUi(48), dpUi(32), dpUi(48))
            setBackgroundColor(0xFF07131D.toInt())
        }
        root.addView(TextView(this).apply {
            text = "$assistantName  •  PHONE"
            textSize = 13f
            setTextColor(0xFF73DDE7.toInt())
        })
        callerLabel = TextView(this).apply {
            textSize = 25f
            setTextColor(-1)
            gravity = Gravity.CENTER
            setPadding(0, dpUi(28), 0, dpUi(10))
        }
        root.addView(callerLabel)
        stateLabel = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFFB6CDD2.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dpUi(30))
        }
        root.addView(stateLabel)
        root.addView(action("Answer call") { ShraddhaInCallService.activeCall?.answer(VideoProfile.STATE_AUDIO_ONLY) })
        root.addView(action("Decline / End call") { ShraddhaInCallService.activeCall?.disconnect(); finish() })
        root.addView(action("Mute / Unmute") {
            if (ShraddhaInCallService.activeCall != null) {
                ShraddhaInCallService.toggleMute()
                stateLabel.text = if (ShraddhaInCallService.isMuted) "Microphone muted" else "Microphone on"
            }
        })
        root.addView(action("Speaker on / off") { ShraddhaInCallService.toggleSpeaker() })
        root.addView(TextView(this).apply {
            text = "AI voice conversation is not active for normal SIM calls. This screen provides call controls only; it will not pretend to hear or answer the caller."
            textSize = 12f
            setTextColor(0xFFFFC78A.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dpUi(26), 0, 0)
        })
        setContentView(root)
        val filter = IntentFilter(ShraddhaInCallService.ACTION_CALL_STATE)
        // This is an app-internal state broadcast; never expose the receiver to other apps.
        ContextCompat.registerReceiver(
            this, stateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )
        renderState()
    }

    private fun action(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        val isEnd = label.contains("Decline", true) || label.contains("End", true)
        setTextColor(if (isEnd) android.graphics.Color.WHITE else 0xFF04161C.toInt())
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(if (isEnd) 0xFFE45F70.toInt() else 0xFF38C7D2.toInt())
            cornerRadius = 22f
            setStroke(1, if (isEnd) 0xFFFFA3AD.toInt() else 0xFF8AF1F1.toInt())
        }
        elevation = 8f
        setPadding(dpUi(20), dpUi(14), dpUi(20), dpUi(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 }
        setOnClickListener { action() }
    }

    private fun renderState() {
        val call = ShraddhaInCallService.activeCall
        if (call == null) {
            callerLabel.text = "No active call"
            stateLabel.text = "Call ended"
            finish()
            return
        }
        val number = call.details?.handle?.schemeSpecificPart
        callerLabel.text = number?.takeLast(4)?.let { "Caller ••••$it" } ?: "Unknown caller"
        val callState = ShraddhaInCallService.currentCallState(call)
        stateLabel.text = when (callState) {
            Call.STATE_RINGING -> "Incoming call"
            Call.STATE_DIALING, Call.STATE_CONNECTING -> "Connecting"
            Call.STATE_ACTIVE -> "Call connected"
            Call.STATE_HOLDING -> "Call on hold"
            else -> "Call status: $callState"
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(stateReceiver) }
        super.onDestroy()
    }

    private fun dpUi(value: Int): Int = (value * resources.displayMetrics.density).toInt()

}
