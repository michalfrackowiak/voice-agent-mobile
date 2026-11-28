package com.voiceagent.mobile.persistence

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Persists call snapshots and commits a booking exactly once when the state machine reaches an
 * explicitly confirmed COMPLETED state. All database work runs on a private worker, never on the
 * Telecom/event-bus thread.
 */
class BookingPersistenceCoordinator(
    private val store: BookingStore,
    private val bookingProvider: () -> BookingSession?,
    private val callProvider: () -> CallInfo?,
    private val worker: ExecutorService =
        Executors.newSingleThreadExecutor { Thread(it, "booking-persistence") },
) : VoiceAgentEventBus.Listener {
    @Volatile
    var status: String = "idle"
        private set

    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    var committedReference: String? = null
        private set

    fun committedReferenceForCall(callId: String): String? =
        committedReference.takeIf { terminalCommitCallId == callId }

    @Volatile
    var storedBookingCount: Int = 0
        private set

    fun refreshBookingCount() {
        enqueue { storedBookingCount = store.bookingCount() }
    }

    /**
     * Restores backup on the persistence worker so it cannot race with queued call/commit writes.
     * Recomputes coordinator state from the restored database.
     */
    fun restoreBackup(text: String, passphrase: String?) {
        // Capture the activation identity before queueing: Telecom can end and restart the same
        // callId while this synchronous restore waits on the worker.
        val restoreCallId = activeCallId
        val restoreGeneration = activeActivationGeneration
        worker.submit(Callable {
            store.restoreBackup(text, passphrase)

            fun isCurrentActivation(): Boolean =
                activeCallId == restoreCallId && activeActivationGeneration == restoreGeneration

            fun readBookingCount(): Int = store.bookingCount()

            if (!isCurrentActivation()) {
                storedBookingCount = readBookingCount()
                return@Callable
            }
            val activeSession = restoreCallId?.let { id ->
                bookingProvider()?.takeIf { it.callId == id }
            }
            if (!isCurrentActivation()) {
                storedBookingCount = readBookingCount()
                return@Callable
            }
            restoreCallId?.let { id ->
                callProvider()?.takeIf { it.callId == id }?.let { call ->
                    if (isCurrentActivation()) store.startCall(call)
                }
                activeSession?.let { session ->
                    if (isCurrentActivation()) store.updateCall(id, session, "backup restored")
                }
            }
            if (!isCurrentActivation()) {
                storedBookingCount = readBookingCount()
                return@Callable
            }

            val needsRecommit = restoreCallId != null && activeSession != null &&
                activeSession.state == BookingState.COMPLETED && activeSession.confirmed &&
                !store.hasCommittedCall(restoreCallId)
            var commitResult: CommitResult? = null
            if (needsRecommit && isCurrentActivation()) {
                commitResult = store.commit(activeSession!!)
            }
            val refreshedCount = readBookingCount()
            val committedNow = restoreCallId != null && store.hasCommittedCall(restoreCallId)
            val restoredReference = restoreCallId?.let { store.committedReference(it) }
            if (!isCurrentActivation()) {
                storedBookingCount = refreshedCount
                return@Callable
            }
            storedBookingCount = refreshedCount

            when (commitResult) {
                is CommitResult.Stored -> {
                    terminalCommitCallId = restoreCallId
                    committedReference = commitResult.reference
                    status = "booking ${commitResult.reference} stored"
                    lastError = null
                }
                is CommitResult.Rejected -> {
                    terminalCommitCallId = restoreCallId
                    committedReference = restoredReference
                    lastError = commitResult.reason
                    status = "booking rejected: ${commitResult.reason}"
                }
                is CommitResult.Failed -> {
                    terminalCommitCallId = if (committedNow) restoreCallId else null
                    committedReference = restoredReference
                    lastError = commitResult.reason
                    status = "booking not stored: ${commitResult.reason}"
                }
                null -> {
                    terminalCommitCallId = if (committedNow) restoreCallId else null
                    committedReference = restoredReference
                    lastError = null
                    status = "backup restored"
                }
            }
        }).get()
    }

    @Volatile
    private var activeCallId: String? = null

    @Volatile
    private var terminalCommitCallId: String? = null

    private val activationGeneration = AtomicLong(0L)

    @Volatile
    private var activeActivationGeneration = 0L

    fun attach() {
        VoiceAgentEventBus.subscribe(this)
        refreshBookingCount()
    }

    fun detach() {
        VoiceAgentEventBus.unsubscribe(this)
    }

    fun awaitIdle() {
        worker.submit(Callable { Unit }).get()
    }

    override fun onEvent(event: VoiceAgentEvent) {
        when (event) {
            VoiceAgentEvent.CallStarted -> {
                val call = callProvider() ?: return
                val isNewActivation = activeCallId != call.callId
                activeCallId = call.callId
                if (isNewActivation) {
                    activeActivationGeneration = activationGeneration.incrementAndGet()
                }
                val generation = activeActivationGeneration
                committedReference = null
                terminalCommitCallId = null
                lastError = null
                enqueue(call.callId, generation) {
                    store.startCall(call)
                    if (activeCallId == null || activeCallId == call.callId) {
                        status = "call ${call.callId} persisted"
                    }
                }
            }
            is VoiceAgentEvent.CallRecovered -> {
                val call = callProvider() ?: return
                val isNewActivation = activeCallId != call.callId
                activeCallId = call.callId
                if (isNewActivation) {
                    activeActivationGeneration = activationGeneration.incrementAndGet()
                }
                val generation = activeActivationGeneration
                if (terminalCommitCallId != call.callId) {
                    terminalCommitCallId = null
                    committedReference = null
                }
                lastError = null
                enqueue(call.callId, generation) {
                    // Database reads and the store's lazy initialisation stay on this worker.
                    val committedNow = store.hasCommittedCall(call.callId)
                    val restoredReference = store.committedReference(call.callId)
                    if (activeCallId != call.callId) return@enqueue
                    terminalCommitCallId = if (committedNow) call.callId else null
                    committedReference = restoredReference
                    store.startCall(call)
                    if (activeCallId == null || activeCallId == call.callId) {
                        status = "call ${call.callId} recovered"
                    }
                }
            }
            is VoiceAgentEvent.TranscriptReceived -> {
                val callId = activeCallId ?: return
                val generation = activeActivationGeneration
                enqueue(callId, generation) { store.recordEvent(callId, "transcript", event.text.take(160)) }
            }
            is VoiceAgentEvent.CallStateChanged -> {
                val generation = activeActivationGeneration
                enqueue(event.callId, generation) { store.recordEvent(event.callId, "state", event.state) }
            }
            is VoiceAgentEvent.ResponseGenerated -> {
                val session = bookingProvider() ?: return
                val callId = activeCallId ?: session.callId ?: return
                val generation = activeActivationGeneration
                enqueue(callId, generation) { persistResponse(callId, session, event.text, generation) }
            }
            VoiceAgentEvent.CallEnded -> {
                val callId = activeCallId ?: return
                val session = bookingProvider()
                val retrySession = session?.takeIf {
                    it.state == BookingState.COMPLETED &&
                        it.confirmed &&
                        terminalCommitCallId != callId
                }
                val generation = activeActivationGeneration
                activeCallId = null
                enqueue(callId) {
                    if (activeCallId == callId) {
                        // Same callId reactivated: row belongs to the new activation. Do not finish it,
                        // but never drop an explicitly confirmed booking from the old activation.
                        if (retrySession != null && !store.hasCommittedCall(callId)) {
                            runCatching { store.commit(retrySession) }.onSuccess { result ->
                                if (result is CommitResult.Stored) {
                                    storedBookingCount = store.bookingCount()
                                }
                            }
                        }
                        return@enqueue
                    }
                    // A caller may hang up immediately after a transient commit failure; this is
                    // the last chance to store an explicitly confirmed booking.
                    if (retrySession != null) {
                        runCatching { persistResponse(callId, retrySession, "call ended", generation) }
                            .onFailure {
                                if (activeCallId == null || activeCallId == callId) {
                                    lastError = it.message ?: it.javaClass.simpleName
                                    status = "persistence error"
                                }
                            }
                    }
                    store.finishCall(callId, session)
                    if (retrySession == null && (activeCallId == null || activeCallId == callId)) {
                        status = "call $callId closed"
                    }
                }
            }
            else -> Unit
        }
    }

    private fun persistResponse(callId: String, session: BookingSession, response: String, generation: Long) {
        fun isCurrentCall() = activeCallId == null || activeCallId == callId
        if (generation != activeActivationGeneration && activeCallId == callId) return
        if (
            !isCurrentCall() &&
            (session.state != BookingState.COMPLETED || !session.confirmed || terminalCommitCallId == callId)
        ) {
            return
        }
        store.updateCall(callId, session, response.take(160))
        if (session.state != BookingState.COMPLETED || !session.confirmed || terminalCommitCallId == callId) return
        // A stale worker task from a previous call must not double-commit it after the in-memory
        // marker was cleared for a new call. The DB is the durability guard.
        if (store.hasCommittedCall(callId)) {
            if (isCurrentCall()) {
                terminalCommitCallId = callId
                committedReference = store.committedReference(callId) ?: committedReference
            }
            return
        }
        if (
            !isCurrentCall() &&
            (session.state != BookingState.COMPLETED || !session.confirmed || terminalCommitCallId == callId)
        ) {
            return
        }
        when (val result = store.commit(session)) {
            is CommitResult.Stored -> {
                storedBookingCount = store.bookingCount()
                if (isCurrentCall()) {
                    terminalCommitCallId = callId
                    committedReference = result.reference
                    lastError = null
                    status = "booking ${result.reference} stored"
                }
            }
            is CommitResult.Rejected -> {
                // Capacity rejection is terminal for this call; retrying cannot help.
                if (isCurrentCall()) {
                    terminalCommitCallId = callId
                    lastError = result.reason
                    status = "booking rejected: ${result.reason}"
                }
            }
            is CommitResult.Failed -> {
                // A transient database failure must not permanently drop a confirmed booking.
                // The next terminal response can retry; the Room transaction rolls back safely.
                if (isCurrentCall()) {
                    lastError = result.reason
                    status = "booking not stored: ${result.reason}"
                }
            }
        }
    }

    private fun enqueue(callId: String? = null, generation: Long? = null, block: () -> Unit) {
        worker.execute {
            if (generation != null && generation != activeActivationGeneration && callId == activeCallId) {
                return@execute
            }
            runCatching(block).onFailure {
                if (callId == null || activeCallId == null || activeCallId == callId) {
                    lastError = it.message ?: it.javaClass.simpleName
                    status = "persistence error"
                }
            }
        }
    }

    fun shutdown() {
        worker.shutdown()
    }
}
