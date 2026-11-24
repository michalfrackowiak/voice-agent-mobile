package com.voiceagent.mobile

import android.app.Activity
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import com.voiceagent.mobile.telecom.CallCommandController
import com.voiceagent.mobile.telecom.CallRegistry
import com.voiceagent.mobile.telecom.LocalCallAction
import com.voiceagent.mobile.telecom.LocalCallCommand
import com.voiceagent.mobile.telecom.LocalCallSessionManager

class InCallActivity : Activity(), CallRegistry.Listener {
    private lateinit var stateDot: View
    private lateinit var stateText: TextView
    private lateinit var numberText: TextView
    private lateinit var timerText: TextView
    private lateinit var routedText: TextView
    private lateinit var ringingRow: View
    private lateinit var activeRow: View
    private lateinit var holdButton: Button
    private lateinit var keypad: GridLayout
    private lateinit var controller: CallCommandController
    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            renderTimer()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = CallCommandController(this)
        setContentView(R.layout.activity_in_call)
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(dp(24) + bars.left, dp(40) + bars.top, dp(24) + bars.right, dp(28) + bars.bottom)
            insets
        }
        stateDot = findViewById(R.id.stateDot)
        stateText = findViewById(R.id.stateText)
        numberText = findViewById(R.id.numberText)
        timerText = findViewById(R.id.timerText)
        routedText = findViewById(R.id.routedText)
        ringingRow = findViewById(R.id.ringingRow)
        activeRow = findViewById(R.id.activeRow)
        holdButton = findViewById(R.id.holdButton)
        keypad = findViewById(R.id.keypad)

        findViewById<Button>(R.id.answerButton).setOnClickListener { execute(LocalCallAction.ANSWER) }
        findViewById<Button>(R.id.declineButton).setOnClickListener { execute(LocalCallAction.REJECT) }
        findViewById<Button>(R.id.endButton).setOnClickListener { execute(LocalCallAction.HANGUP) }
        holdButton.setOnClickListener {
            val held = currentCall()?.let(CallRegistry::androidState) == Call.STATE_HOLDING
            execute(if (held) LocalCallAction.UNHOLD else LocalCallAction.HOLD)
        }
        findViewById<Button>(R.id.keypadButton).setOnClickListener {
            keypad.isVisible = !keypad.isVisible
        }
        buildKeypad()
    }

    override fun onStart() {
        super.onStart()
        CallRegistry.addListener(this)
        render()
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        CallRegistry.removeListener(this)
        super.onStop()
    }

    override fun onCallsChanged() {
        runOnUiThread(::render)
    }

    private fun buildKeypad() {
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#").forEach { digit ->
            keypad.addView(
                Button(this, null, 0, R.style.Gw_Button).apply {
                    text = digit
                    textSize = 20f
                    setOnClickListener { execute(LocalCallAction.DTMF, digit) }
                },
                GridLayout.LayoutParams().apply {
                    width = dp(72)
                    height = dp(56)
                    setMargins(dp(6), dp(6), dp(6), dp(6))
                },
            )
        }
    }

    private fun currentEntry(): CallRegistry.Entry? = CallRegistry.selectCurrentCall(
        entries = CallRegistry.snapshot(),
        currentCallId = LocalCallSessionManager.current?.callId,
        callIdOf = { it.callId },
    )

    private fun currentCall(): Call? = currentEntry()?.call

    private fun render() {
        val call = currentCall() ?: return finish()
        val state = CallRegistry.androidState(call)
        val incoming = call.details.callDirection == Call.Details.DIRECTION_INCOMING
        val canHold = (call.details.callCapabilities and Call.Details.CAPABILITY_HOLD) != 0

        numberText.text = call.details.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() }
            ?: getString(R.string.in_call_unknown_number)
        val (color, label) = when (state) {
            Call.STATE_RINGING -> R.color.ring to getString(R.string.in_call_incoming)
            Call.STATE_DIALING, Call.STATE_CONNECTING -> R.color.ring to getString(R.string.in_call_calling)
            Call.STATE_ACTIVE, Call.STATE_AUDIO_PROCESSING -> R.color.live to getString(R.string.in_call_on_call)
            Call.STATE_HOLDING -> R.color.muted to getString(R.string.in_call_on_hold)
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> R.color.muted to getString(R.string.in_call_ended)
            else -> R.color.muted to getString(
                if (incoming) R.string.in_call_incoming else R.string.in_call_calling,
            )
        }
        stateDot.backgroundTintList = ColorStateList.valueOf(getColor(color))
        stateText.text = label

        val connected = state == Call.STATE_ACTIVE || state == Call.STATE_AUDIO_PROCESSING || state == Call.STATE_HOLDING
        routedText.visibility = if (state == Call.STATE_AUDIO_PROCESSING) View.VISIBLE else View.GONE
        ringingRow.visibility = if (state == Call.STATE_RINGING) View.VISIBLE else View.GONE
        activeRow.visibility = if (connected) View.VISIBLE else View.GONE
        holdButton.visibility = if (canHold || state == Call.STATE_HOLDING) View.VISIBLE else View.GONE
        holdButton.text = getString(
            if (state == Call.STATE_HOLDING) R.string.in_call_resume else R.string.in_call_hold,
        )
        if (!connected) keypad.visibility = View.GONE
        renderTimer()
    }

    private fun renderTimer() {
        val call = currentCall() ?: return
        val since = call.details.connectTimeMillis
        if (since <= 0) {
            timerText.text = ""
            return
        }
        val seconds = ((System.currentTimeMillis() - since) / 1000).coerceAtLeast(0)
        timerText.text = getString(R.string.in_call_timer, seconds / 60, seconds % 60)
    }

    private fun execute(action: LocalCallAction, digits: String? = null) {
        val entry = currentEntry() ?: return
        controller.handle(
            LocalCallCommand(
                callId = entry.callId,
                action = action,
                digits = digits,
            ),
        ) { result ->
            if (!result.ok) {
                runOnUiThread {
                    Toast.makeText(this, result.error ?: getString(R.string.in_call_error), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
