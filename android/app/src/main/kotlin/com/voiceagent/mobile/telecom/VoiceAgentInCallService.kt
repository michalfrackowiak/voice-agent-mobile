package com.voiceagent.mobile.telecom

import android.content.Intent
import android.telecom.Call
import android.telecom.InCallService
import android.util.Log
import com.voiceagent.mobile.InCallActivity
import com.voiceagent.mobile.VoiceAgentApplication
import com.voiceagent.mobile.audio.CallAudioBridge
import com.voiceagent.mobile.recovery.RecoveryCallMatcher
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.ConcurrentHashMap

class VoiceAgentInCallService : InCallService() {
    private companion object {
        const val TAG = "VoiceAgentInCallService"
    }

    private val callbacks = mutableMapOf<Call, Call.Callback>()
    private val recoveredCalls = ConcurrentHashMap.newKeySet<String>()

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        val app = application as VoiceAgentApplication
        val saved = app.callRecovery.load()
        val preferredCallId = RecoveryCallMatcher.preferredCallId(
            saved = saved,
            number = call.details.handle?.schemeSpecificPart,
            direction = directionOf(call),
        )
        val entry = CallRegistry.register(call, preferredCallId)
        val recovered = saved?.callId == entry.callId
        // Telecom may report RINGING first and ACTIVE later; every state change for this call must
        // remain a recovery, otherwise a fresh route resets the restored dialogue.
        if (recovered) recoveredCalls.add(entry.callId)
        LocalCallSessionManager.onCallAdded(entry.callId, call, recovered)
        // register() notified before the session switch; refresh the UI once the new call is current.
        CallRegistry.notifyChanged()
        if (recovered && saved?.session != null) {
            app.bookingAgent.restoreSession(saved.session)
            // First CallRecovered may have been observed after displacement CallEnded wiped state.
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallRecovered(entry.callId))
        }
        val callback = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) {
                LocalCallSessionManager.onStateChanged(entry.callId, state)
                syncCallAudio(entry.callId, call, entry.callId in recoveredCalls)
                CallRegistry.notifyChanged()
            }

            override fun onDetailsChanged(call: Call, details: Call.Details) {
                CallRegistry.notifyChanged()
            }
        }
        callbacks[call] = callback
        call.registerCallback(callback)

        syncCallAudio(entry.callId, call, recovered)
        showInCallUi()
    }

    override fun onCallRemoved(call: Call) {
        val callId = CallRegistry.callIdFor(call)
        callbacks.remove(call)?.let(call::unregisterCallback)
        if (callId != null) {
            recoveredCalls.remove(callId)
            CallAudioBridge.onCallEnded(callId)
            LocalCallSessionManager.onCallRemoved(callId)
        }
        CallRegistry.remove(call)
        super.onCallRemoved(call)
    }

    /**
     * Router mode: an active call is moved into background audio processing (call-screening mode,
     * default dialer only), so Telecom neither plays it on the phone nor uses the phone's mic.
     * Audio then flows only between the call and the on-device agent until the call disconnects.
     */
    private fun syncCallAudio(callId: String, call: Call, recovered: Boolean = false) {
        // onCallAdded() already installed this call as current; later state callbacks for a
        // displaced call must not steal the helper route or wipe the new call's buffered greeting.
        if (!shouldSyncAudioForCall(LocalCallSessionManager.current?.callId, callId)) return
        when (CallRegistry.androidState(call)) {
            Call.STATE_ACTIVE -> {
                val routed = runCatching { enterBackgroundAudioProcessing(call) }
                    .onFailure { Log.w(TAG, "background audio processing refused for $callId", it) }
                    .isSuccess
                if (!routed) routeCall(callId, recovered)
            }
            Call.STATE_AUDIO_PROCESSING -> routeCall(callId, recovered)
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> CallAudioBridge.onCallEnded(callId)
        }
    }

    private fun routeCall(callId: String, recovered: Boolean) {
        if (recovered) CallAudioBridge.onCallRecovered(callId) else CallAudioBridge.onCallActive(callId)
    }

    /** `Call.enterBackgroundAudioProcessing()` is @SystemApi; Telecom only requires the default dialer. */
    private fun enterBackgroundAudioProcessing(call: Call) {
        HiddenApiBypass.addHiddenApiExemptions("Landroid/telecom/Call;")
        Call::class.java.getMethod("enterBackgroundAudioProcessing").invoke(call)
    }

    private fun directionOf(call: Call): String = when (call.details.callDirection) {
        Call.Details.DIRECTION_INCOMING -> "incoming"
        Call.Details.DIRECTION_OUTGOING -> "outgoing"
        else -> "unknown"
    }

    private fun showInCallUi() {
        startActivity(
            Intent(this, InCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }
}
