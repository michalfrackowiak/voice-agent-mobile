package com.voiceagent.mobile.telecom

import android.telecom.Call
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Telecom keeps delivering callbacks for every registered call, including one that has been
 * displaced by a newer call. Only the call owned by the single-session manager may drive audio:
 * a late callback from the old call would otherwise retarget the shell helper and discard the
 * current call's queued greeting.
 */
internal fun shouldSyncAudioForCall(currentCallId: String?, callId: String): Boolean =
    currentCallId == callId

/** Tracks the single active call and emits lifecycle events inside the app process. */
object LocalCallSessionManager {
    data class Session(
        val callId: String,
        val number: String?,
        val direction: String,
        val startedAt: Long = System.currentTimeMillis(),
    )

    fun interface Listener {
        fun onSessionChanged(session: Session?)
    }

    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    var current: Session? = null
        private set

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun onCallAdded(callId: String, call: Call, recovered: Boolean = false) {
        val details = call.details
        onCallAdded(
            callId = callId,
            number = details.handle?.schemeSpecificPart,
            direction = when (details.callDirection) {
                Call.Details.DIRECTION_INCOMING -> "incoming"
                Call.Details.DIRECTION_OUTGOING -> "outgoing"
                else -> "unknown"
            },
            recovered = recovered,
        )
    }

    internal fun onCallAdded(callId: String, number: String?, direction: String, recovered: Boolean = false) {
        val previous = current
        if (previous?.callId == callId) return
        if (previous != null) {
            // Single-session manager: finalize the displaced call before switching, otherwise its
            // CallEnded can be lost when the old telecom call is removed later.
            current = null
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallEnded)
            publish()
        }
        current = Session(
            callId = callId,
            number = number,
            direction = direction,
        )
        VoiceAgentEventBus.emit(
            if (recovered) VoiceAgentEvent.CallRecovered(callId) else VoiceAgentEvent.CallStarted,
        )
        publish()
    }

    fun onStateChanged(callId: String, state: Int) {
        if (current?.callId != callId) return
        val label = when (state) {
            Call.STATE_RINGING -> "ringing"
            Call.STATE_ACTIVE -> "active"
            Call.STATE_AUDIO_PROCESSING -> "audio_processing"
            Call.STATE_HOLDING -> "holding"
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> "disconnected"
            else -> "state_$state"
        }
        VoiceAgentEventBus.emit(VoiceAgentEvent.CallStateChanged(callId, label))
    }

    fun onCallRemoved(callId: String) {
        if (current?.callId != callId) return
        current = null
        VoiceAgentEventBus.emit(VoiceAgentEvent.CallEnded)
        publish()
    }

    private fun publish() {
        val snapshot = current
        listeners.forEach { it.onSessionChanged(snapshot) }
    }
}
