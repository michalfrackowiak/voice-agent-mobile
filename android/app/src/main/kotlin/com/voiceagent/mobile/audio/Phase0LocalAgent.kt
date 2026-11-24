package com.voiceagent.mobile.audio

import com.voiceagent.mobile.telecom.LocalCallSessionManager
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import kotlin.math.sin

/**
 * Frame types written for the manual test tone, in wire order. Stale agent audio must be cleared
 * before the tone: a CLEAR after the frames would flush them from the shell's playback queue.
 */
internal fun testToneWritePlan(frameCount: Int): List<Int> =
    listOf(AudioConstants.TYPE_CLEAR) + List(frameCount) { AudioConstants.TYPE_AGENT_PCM }

internal const val TEST_TONE_HZ = 440.0
internal const val TEST_TONE_AMPLITUDE = 4_000

/**
 * Renders one frame of a continuous tone using an absolute sample index. Restarting at index 0 for
 * every frame would reset the sine phase at each 20 ms boundary and produce an audible click.
 */
internal fun testToneFrameAt(startSample: Int): ByteArray {
    val samples = AudioConstants.FRAME_BYTES / 2
    val frame = ByteArray(AudioConstants.FRAME_BYTES)
    for (i in 0 until samples) {
        val value = (sin(2.0 * Math.PI * TEST_TONE_HZ * (startSample + i) / AudioConstants.SAMPLE_RATE) *
            TEST_TONE_AMPLITUDE).toInt()
        frame[i * 2] = (value and 0xFF).toByte()
        frame[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
    }
    return frame
}

/**
 * Manual debug agent. It listens to caller PCM only for counters; it never responds automatically.
 * The test-tone button verifies the app -> shell -> call injection path during a live call.
 */
class Phase0LocalAgent : VoiceAgentEventBus.Listener {
    @Volatile var framesReceived = 0
        private set

    @Volatile var framesSent = 0
        private set

    @Volatile var lastEvent = "idle"
        private set

    override fun onEvent(event: VoiceAgentEvent) {
        when (event) {
            is VoiceAgentEvent.AudioReceived -> {
                framesReceived++
                if (lastEvent == "idle") lastEvent = "debug audio received"
            }
            is VoiceAgentEvent.AudioChannelDisconnected ->
                lastEvent = "PCM channel disconnected for ${event.callId}"
            else -> Unit
        }
    }

    /** Debug UI hook: verifies the app -> shell -> call injection path during a live call. */
    fun playTestTone() {
        lastEvent = "test tone queued"
        val callId = LocalCallSessionManager.current?.callId.orEmpty()
        var startSample = 0
        testToneWritePlan(RESPONSE_FRAMES).forEach { type ->
            if (type == AudioConstants.TYPE_CLEAR) {
                LocalPcmChannel.clearPlayback(callId)
            } else {
                LocalPcmChannel.sendAgentPcm(callId, testToneFrameAt(startSample))
                startSample += AudioConstants.FRAME_BYTES / 2
                framesSent++
            }
        }
        VoiceAgentEventBus.emit(VoiceAgentEvent.ResponseGenerated("[manual test tone]"))
    }

    fun reset() {
        framesReceived = 0
        framesSent = 0
        lastEvent = "idle"
    }

    private companion object {
        const val RESPONSE_FRAMES = 25 // ~0.5 s of generated audio
    }
}
