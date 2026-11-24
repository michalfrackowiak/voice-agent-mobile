package com.voiceagent.mobile.tts

import com.voiceagent.mobile.audio.AudioConstants

/**
 * Splits call-format PCM into the transport's 20 ms frames and streams them in real time.
 * The pacing also gives barge-in detection a chance to cancel playback between frames.
 */
class PcmPlayback(
    private val frameBytes: Int = AudioConstants.FRAME_BYTES,
    private val frameMs: Long = AudioConstants.FRAME_MS.toLong(),
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) {
    init {
        require(frameBytes > 0 && frameBytes % 2 == 0) { "frameBytes must be a positive even number" }
    }

    /** Last frame is padded with silence so the call bridge always receives whole frames. */
    fun frames(pcm: ByteArray): List<ByteArray> {
        if (pcm.isEmpty()) return emptyList()
        val result = ArrayList<ByteArray>((pcm.size + frameBytes - 1) / frameBytes)
        var offset = 0
        while (offset < pcm.size) {
            val copied = minOf(frameBytes, pcm.size - offset)
            val frame = ByteArray(frameBytes)
            System.arraycopy(pcm, offset, frame, 0, copied)
            result += frame
            offset += copied
        }
        return result
    }

    /** Returns true when all frames were emitted, false when [cancelled] stopped playback. */
    fun stream(
        pcm: ByteArray,
        onFrame: (ByteArray) -> Unit,
        cancelled: () -> Boolean = { false },
    ): Boolean {
        val frames = frames(pcm)
        for ((index, frame) in frames.withIndex()) {
            if (cancelled()) return false
            onFrame(frame)
            if (index < frames.lastIndex && !cancelled()) sleeper(frameMs)
        }
        return !cancelled()
    }
}
