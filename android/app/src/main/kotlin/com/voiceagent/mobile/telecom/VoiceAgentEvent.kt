package com.voiceagent.mobile.telecom

/**
 * Internal events replacing remote gateway messages. All processing now happens in this process.
 * PCM payloads stay as ByteArray because that is the wire format of the local audio channel
 * (16 kHz, mono, PCM16 little-endian, 20 ms frames).
 */
sealed interface VoiceAgentEvent {
    data object CallStarted : VoiceAgentEvent

    /** Same call after the Android process was recreated; listeners must not re-greet. */
    data class CallRecovered(val callId: String) : VoiceAgentEvent

    data class AudioReceived(val pcm: ByteArray) : VoiceAgentEvent

    /** [sttConfidence] is optional: Vosk does not expose it, but extraction confidence is independent. */
    data class TranscriptReceived(
        val text: String,
        val language: String,
        val sttConfidence: Float? = null,
    ) : VoiceAgentEvent

    /** [language] is the prompt's language when it can differ from the configured call language. */
    data class ResponseGenerated(val text: String, val language: String? = null) : VoiceAgentEvent {
        /** Captured when the reply is created, before the bus snapshots listeners for dispatch. */
        val emittedAtNanos: Long = System.nanoTime()
    }

    data object CallEnded : VoiceAgentEvent

    data class CallStateChanged(val callId: String, val state: String) : VoiceAgentEvent

    data class AudioChannelDisconnected(val callId: String) : VoiceAgentEvent
}
