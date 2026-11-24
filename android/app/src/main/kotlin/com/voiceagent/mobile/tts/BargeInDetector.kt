package com.voiceagent.mobile.tts

import com.voiceagent.mobile.audio.VoiceActivityDetector

/**
 * Detects a caller speaking over agent audio. The first few frames are ignored because that is when
 * the injected audio itself starts; after that, several consecutive loud frames are required so
 * line noise or a single echo does not cut the response off.
 */
class BargeInDetector(
    private val rmsThreshold: Double = 700.0,
    private val requiredFrames: Int = 4,
    private val skipFrames: Int = 3,
) {
    private var seenFrames = 0
    private var loudFrames = 0
    private var fired = false

    @Synchronized
    fun arm() {
        seenFrames = 0
        loudFrames = 0
        fired = false
    }

    @Synchronized
    fun accept(frame: ByteArray): Boolean {
        if (fired) return false
        if (frame.size < 2) return false
        if (seenFrames++ < skipFrames) return false
        if (VoiceActivityDetector.rms(frame) >= rmsThreshold) loudFrames++ else loudFrames = 0
        if (loudFrames >= requiredFrames) {
            fired = true
            return true
        }
        return false
    }
}
