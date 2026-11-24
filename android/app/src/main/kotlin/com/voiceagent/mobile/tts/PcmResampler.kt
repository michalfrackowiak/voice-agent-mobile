package com.voiceagent.mobile.tts

import com.voiceagent.mobile.audio.AudioConstants
import kotlin.math.floor
import kotlin.math.round

/** Downmixes and linearly resamples engine output to the 16 kHz mono PCM16 call format. */
object PcmResampler {
    fun toCallAudio(source: AudioData): AudioData {
        if (source.sampleRate == AudioConstants.SAMPLE_RATE && source.channels == 1) return source
        require(source.sampleRate > 0 && source.channels > 0) { "invalid audio format" }

        val samples = toShorts(source.pcm)
        val frames = samples.size / source.channels
        if (frames == 0) return AudioData(ByteArray(0), AudioConstants.SAMPLE_RATE, 1)

        val mono = FloatArray(frames)
        for (frame in 0 until frames) {
            var sum = 0f
            val base = frame * source.channels
            for (channel in 0 until source.channels) sum += samples[base + channel].toFloat()
            mono[frame] = sum / source.channels
        }

        val targetFrames = maxOf(
            1,
            round(frames * AudioConstants.SAMPLE_RATE.toDouble() / source.sampleRate).toInt(),
        )
        val result = ShortArray(targetFrames)
        for (i in 0 until targetFrames) {
            val position = i.toDouble() * source.sampleRate / AudioConstants.SAMPLE_RATE
            val lower = minOf(floor(position).toInt(), frames - 1)
            val upper = minOf(lower + 1, frames - 1)
            val fraction = (position - lower).coerceIn(0.0, 1.0)
            result[i] = (mono[lower] * (1.0 - fraction) + mono[upper] * fraction)
                .toInt().coerceIn(-32_768, 32_767).toShort()
        }
        return AudioData(fromShorts(result), AudioConstants.SAMPLE_RATE, 1)
    }

    fun toShorts(bytes: ByteArray): ShortArray {
        val count = bytes.size / 2
        val result = ShortArray(count)
        for (i in 0 until count) {
            result[i] = ((bytes[i * 2].toInt() and 0xFF) or
                ((bytes[i * 2 + 1].toInt() and 0xFF) shl 8)).toShort()
        }
        return result
    }

    fun fromShorts(shorts: ShortArray): ByteArray {
        val result = ByteArray(shorts.size * 2)
        for (i in shorts.indices) {
            val value = shorts[i].toInt()
            result[i * 2] = (value and 0xFF).toByte()
            result[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return result
    }
}
