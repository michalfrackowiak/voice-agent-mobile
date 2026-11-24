package com.voiceagent.mobile.telecom

import java.util.concurrent.CopyOnWriteArraySet

/** Process-local event bus; no socket, broker or external dependency. */
object VoiceAgentEventBus {
    fun interface Listener {
        fun onEvent(event: VoiceAgentEvent)
    }

    private val lock = Any()
    private val listeners = CopyOnWriteArraySet<Listener>()

    fun subscribe(listener: Listener) {
        synchronized(lock) { listeners.add(listener) }
    }

    fun unsubscribe(listener: Listener) {
        synchronized(lock) { listeners.remove(listener) }
    }

    /** Atomically moves an already-subscribed listener to the end of delivery order. */
    fun moveToEnd(listener: Listener) {
        synchronized(lock) {
            if (listeners.remove(listener)) listeners.add(listener)
        }
    }

    /**
     * Atomically swaps one listener for another while keeping [last] at the end. Used for TTS
     * reconfiguration: no emit can observe a missing TTS router or TTS after BookingAgent.
     */
    fun replaceAndOrder(old: Listener, new: Listener, last: Listener) {
        synchronized(lock) {
            listeners.remove(old)
            listeners.add(new)
            listeners.remove(last)
            listeners.add(last)
        }
    }

    fun emit(event: VoiceAgentEvent) {
        val snapshot = synchronized(lock) { listeners.toList() }
        snapshot.forEach { listener -> runCatching { listener.onEvent(event) } }
    }
}
