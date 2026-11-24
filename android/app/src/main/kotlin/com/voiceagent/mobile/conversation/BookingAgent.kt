package com.voiceagent.mobile.conversation

import com.voiceagent.mobile.telecom.LocalCallSessionManager
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus

/** Event-bus adapter around the pure [BookingStateMachine]. */
class BookingAgent(
    private val languageProvider: () -> String,
    private val callerNumberProvider: () -> String? = { LocalCallSessionManager.current?.number },
    private val maxAttempts: Int = 3,
    private val machine: BookingStateMachine = BookingStateMachine(maxAttempts = maxAttempts),
) : VoiceAgentEventBus.Listener {
    @Volatile
    var session: BookingSession = BookingSession.empty(languageProvider())
        private set

    @Volatile
    var lastResponse: String? = null
        private set

    @Volatile
    private var callActive = false

    fun attach() {
        VoiceAgentEventBus.subscribe(this)
    }

    fun detach() {
        VoiceAgentEventBus.unsubscribe(this)
    }

    /** Called by the app before emitting [VoiceAgentEvent.CallRecovered] after process death. */
    @Synchronized
    fun restoreSession(restored: BookingSession) {
        session = restored
        lastResponse = null
        callActive = true
    }

    /** Applies an admin retry-limit change to the live machine; the current call is preserved. */
    @Synchronized
    fun setMaxAttempts(attempts: Int) {
        machine.setMaxAttempts(attempts)
    }

    @Synchronized
    override fun onEvent(event: VoiceAgentEvent) {
        when (event) {
            VoiceAgentEvent.CallStarted -> {
                callActive = true
                val call = LocalCallSessionManager.current
                val fresh = BookingSession.empty(
                    language = languageProvider(),
                    callId = call?.callId,
                    phoneNumber = callerNumberProvider(),
                )
                publish(machine.begin(fresh))
            }
            is VoiceAgentEvent.CallRecovered -> {
                callActive = true
                if (session.callId != event.callId) {
                    restoreSession(
                        BookingSession.empty(
                            language = languageProvider(),
                            callId = event.callId,
                            phoneNumber = callerNumberProvider(),
                        ),
                    )
                }
            }
            is VoiceAgentEvent.TranscriptReceived -> {
                if (!callActive) return
                publish(machine.handle(session, event.text, event.language, event.sttConfidence))
            }
            VoiceAgentEvent.CallEnded -> {
                callActive = false
                session = BookingSession.empty(languageProvider())
                lastResponse = null
            }
            else -> Unit
        }
    }

    private fun publish(reply: AgentReply) {
        session = reply.session
        lastResponse = reply.response
        // Composite replies are spoken as their individual catalogued prompts: the recorded-TTS
        // provider matches whole strings, so a combined greeting+question would fall through to
        // dynamic synthesis (or silence on an offline device with no Android voice).
        reply.prompts.forEach {
            VoiceAgentEventBus.emit(VoiceAgentEvent.ResponseGenerated(it, reply.session.language))
        }
    }
}
