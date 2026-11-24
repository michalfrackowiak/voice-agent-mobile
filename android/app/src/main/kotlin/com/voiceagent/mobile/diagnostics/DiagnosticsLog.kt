package com.voiceagent.mobile.diagnostics

import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import java.util.ArrayDeque

data class DiagnosticEntry(
    val seq: Long,
    val at: Long = System.currentTimeMillis(),
    val level: String,
    val tag: String,
    val message: String,
)

/** In-memory ring buffer of local events. Nothing is uploaded or written to a remote service. */
object DiagnosticsLog : VoiceAgentEventBus.Listener {
    private val entries = ArrayDeque<DiagnosticEntry>()
    private const val MAX_ENTRIES = 300
    private var nextSeq = 0L

    @Synchronized
    fun record(level: String, tag: String, message: String) {
        entries.addLast(
            DiagnosticEntry(
                seq = nextSeq++,
                level = level,
                tag = tag,
                message = message.take(300),
            ),
        )
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }

    @Synchronized
    fun recent(limit: Int = MAX_ENTRIES): List<DiagnosticEntry> {
        val n = limit.coerceIn(1, MAX_ENTRIES)
        val all = entries.toList()
        return if (all.size <= n) all else all.subList(all.size - n, all.size)
    }

    @Synchronized
    fun clear() = entries.clear()

    fun attach() = VoiceAgentEventBus.subscribe(this)

    fun detach() = VoiceAgentEventBus.unsubscribe(this)

    override fun onEvent(event: VoiceAgentEvent) {
        when (event) {
            VoiceAgentEvent.CallStarted -> record("INFO", "call", "call started")
            is VoiceAgentEvent.CallRecovered ->
                record("WARN", "call", "call ${event.callId} recovered after process restart")
            is VoiceAgentEvent.TranscriptReceived ->
                record("INFO", "stt", "${event.language}: ${event.text}")
            is VoiceAgentEvent.ResponseGenerated -> record("INFO", "agent", event.text)
            is VoiceAgentEvent.CallStateChanged ->
                record("INFO", "call", "${event.callId}: ${event.state}")
            is VoiceAgentEvent.AudioChannelDisconnected ->
                record("WARN", "audio", "channel disconnected: ${event.callId}")
            VoiceAgentEvent.CallEnded -> record("INFO", "call", "call ended")
            is VoiceAgentEvent.AudioReceived -> Unit // too frequent for the UI log
        }
    }
}
