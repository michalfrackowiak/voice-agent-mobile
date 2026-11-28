package com.voiceagent.mobile.recovery

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.persistence.CallInfo
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Mirrors the live dialogue into [CallRecoveryStore] so process death can be rejoined safely. */
class CallRecoveryCoordinator(
    private val store: CallRecoverySnapshotStore,
    private val sessionProvider: () -> BookingSession?,
    private val callProvider: () -> CallInfo?,
    private val committedProvider: () -> String?,
    private val worker: java.util.concurrent.ExecutorService =
        Executors.newSingleThreadExecutor { Thread(it, "call-recovery") },
) : VoiceAgentEventBus.Listener {
    private val lock = Any()
    /** Guarded by [lock]; distinguishes activations that reuse the same call ID. */
    private var activationGeneration = 0L

    fun attach() = VoiceAgentEventBus.subscribe(this)

    fun detach() = VoiceAgentEventBus.unsubscribe(this)

    fun awaitIdle() {
        worker.submit(Callable { Unit }).get()
    }

    fun shutdown() {
        worker.shutdown()
    }

    override fun onEvent(event: VoiceAgentEvent) {
        when (event) {
            is VoiceAgentEvent.CallRecovered -> {
                synchronized(lock) { activationGeneration++ }
                persist(allowEmptyInitial = false)
            }
            // CallStarted is deliberately not persisted here: BookingAgent resets the session
            // later in the same event dispatch and emits the greeting response, which persists
            // the fresh session instead. It still starts a new activation for queued saves.
            VoiceAgentEvent.CallStarted -> synchronized(lock) { activationGeneration++ }
            is VoiceAgentEvent.ResponseGenerated -> persist(allowEmptyInitial = true)
            // Must complete before CallEnded returns: a quick redial can call onCallAdded() and
            // read the snapshot before a queued clear would run, reusing this call's ID and session.
            VoiceAgentEvent.CallEnded -> synchronized(lock) { store.clear() }
            else -> Unit
        }
    }

    private fun persist(allowEmptyInitial: Boolean) {
        val call = callProvider() ?: return
        val session = sessionProvider()
        if (session != null && session.callId != call.callId) return
        // BookingAgent may reset to an empty same-call session before InCallService restores the
        // real recovered session; never overwrite a richer snapshot with that transient shell.
        if (!allowEmptyInitial && (session == null || session.isEmptyInitial())) return
        val committedReference = committedProvider()
        val generation = synchronized(lock) { activationGeneration }
        worker.execute {
            synchronized(lock) {
                if (generation != activationGeneration) return@execute
                if (callProvider()?.callId != call.callId) return@execute
                store.save(
                    CallRecoveryState(
                        callId = call.callId,
                        phoneNumber = call.number,
                        direction = call.direction,
                        startedAt = call.startedAt,
                        session = session,
                        committedReference = committedReference,
                    ),
                )
            }
        }
    }

    private fun BookingSession.isEmptyInitial(): Boolean =
        state == com.voiceagent.mobile.conversation.BookingState.GREETING &&
            transcriptCount == 0 &&
            !confirmed &&
            checkIn == null &&
            checkOut == null &&
            nights == null &&
            adults == null &&
            children == null &&
            childAges.isEmpty() &&
            rooms == null &&
            roomType == null &&
            guestName == null &&
            specialRequests.isEmpty() &&
            attempts == 0 &&
            lastError == null &&
            fallbackReason == null
}
