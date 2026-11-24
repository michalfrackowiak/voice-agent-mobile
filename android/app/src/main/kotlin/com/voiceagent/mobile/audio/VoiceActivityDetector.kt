package com.voiceagent.mobile.audio

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Lightweight energy-based VAD for 16 kHz mono PCM16 frames. Silero VAD can replace this behind
 * the same interface in a later phase; the pipeline only depends on [Event].
 */
class VoiceActivityDetector(
    private val thresholdDb: Float = -45f,
    private val minSpeechFrames: Int = 3,
    private val hangoverFrames: Int = 10,
) {
    sealed interface Event {
        data object SpeechStarted : Event
        data object SpeechEnded : Event
    }

    private var inSpeech = false
    private var speechFrames = 0
    private var silenceFrames = 0

    /** Returns zero or more endpoint events for this 20 ms frame. */
    @Synchronized
    fun accept(frame: ByteArray): List<Event> {
        if (frame.size < 2) return emptyList()
        val rms = rms(frame)
        val db = if (rms <= 0.0) Float.NEGATIVE_INFINITY else (20.0 * log10(rms / 32768.0)).toFloat()
        val events = mutableListOf<Event>()

        if (db >= thresholdDb) {
            speechFrames++
            silenceFrames = 0
            if (!inSpeech && speechFrames >= minSpeechFrames) {
                inSpeech = true
                events += Event.SpeechStarted
            }
        } else {
            silenceFrames++
            speechFrames = 0
            if (inSpeech && silenceFrames >= hangoverFrames) {
                inSpeech = false
                silenceFrames = 0
                events += Event.SpeechEnded
            }
        }
        return events
    }

    @Synchronized
    fun reset() {
        inSpeech = false
        speechFrames = 0
        silenceFrames = 0
    }

    companion object {
        fun rms(frame: ByteArray): Double {
            var sum = 0.0
            var samples = 0
            var i = 0
            while (i + 1 < frame.size) {
                val sample = (frame[i].toInt() and 0xFF) or ((frame[i + 1].toInt() and 0xFF) shl 8)
                val signed = if (sample > 32767) sample - 65536 else sample
                sum += signed.toDouble() * signed
                samples++
                i += 2
            }
            return if (samples == 0) 0.0 else sqrt(sum / samples)
        }
    }
}
