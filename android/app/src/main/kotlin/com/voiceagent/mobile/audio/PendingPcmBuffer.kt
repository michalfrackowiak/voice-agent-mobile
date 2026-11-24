package com.voiceagent.mobile.audio

/**
 * Buffers agent-side PCM frames while the shell helper has not completed the local handshake.
 * Bounded to avoid unbounded memory growth when the helper is slow or unavailable.
 *
 * Frames are tagged with the call that produced them. A displaced call's frames are discarded as
 * soon as a new call enqueues, so a queued greeting can never be played into the wrong call.
 */
internal class PendingPcmBuffer(
    // The greeting and first question are spoken while the helper may still be starting; at
    // 20 ms/frame this holds ~20 s of prompt audio while remaining bounded (~640 KB of payload).
    private val maxFrames: Int = 1_000,
) {
    data class Frame(val callId: String, val type: Int, val payload: ByteArray)

    private val frames = ArrayDeque<Frame>()

    fun enqueue(callId: String, type: Int, payload: ByteArray) {
        when (type) {
            AudioConstants.TYPE_CLEAR -> {
                retain(callId)
                frames.clear()
                frames.addLast(Frame(callId, type, payload.copyOf()))
            }
            AudioConstants.TYPE_AGENT_PCM -> {
                retain(callId)
                if (frames.size >= maxFrames) return // drop newest when saturated
                frames.addLast(Frame(callId, type, payload.copyOf()))
            }
        }
    }

    /** Drops frames belonging to any call other than [callId]. */
    fun retain(callId: String) {
        if (frames.isNotEmpty() && frames.first().callId != callId) frames.clear()
    }

    /** Drains only frames belonging to [callId]; a stale drain for another call is a no-op. */
    fun drain(callId: String): List<Frame> {
        if (frames.isEmpty() || frames.first().callId != callId) return emptyList()
        val drained = frames.toList()
        frames.clear()
        return drained
    }

    /** Requeues drained frames after a failed flush so recovery can replay them. */
    fun restoreFront(callId: String, drained: List<Frame>) {
        if (drained.isEmpty()) return
        if (frames.isNotEmpty() && frames.first().callId != callId) frames.clear()
        for (index in drained.indices.reversed()) {
            frames.addFirst(drained[index])
        }
    }

    /** Clears frames for [callId] only; a queued stop must not wipe a newer call's greeting. */
    fun clear(callId: String) {
        if (frames.isEmpty() || frames.first().callId == callId) frames.clear()
    }

    fun clearAll() {
        frames.clear()
    }

    fun size(): Int = frames.size
}
