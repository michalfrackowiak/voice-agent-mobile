package com.voiceagent.mobile.tts

import java.nio.charset.StandardCharsets

/**
 * Minimal RIFF/WAVE reader for files produced by recordings, Android TextToSpeech and LAN TTS.
 * Supports PCM and 32-bit float, 8/16/24/32-bit samples and any channel count; the caller resamples
 * the result to the call-audio format.
 */
object WavDecoder {
    private const val PCM = 1
    private const val IEEE_FLOAT = 3
    private const val EXTENSIBLE = 0xFFFE

    fun decode(bytes: ByteArray): AudioData {
        require(bytes.size >= 12) { "WAV header too short" }
        require(ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WAVE") {
            "not a RIFF/WAVE file"
        }

        var offset = 12
        var encoding = PCM
        var channels = 0
        var sampleRate = 0
        var bits = 0
        var data: ByteArray? = null

        while (offset + 8 <= bytes.size) {
            val id = ascii(bytes, offset, 4)
            val size = u32(bytes, offset + 4)
            val start = offset + 8
            require(size >= 0 && size <= bytes.size - start) { "truncated WAV chunk $id" }
            when (id) {
                "fmt " -> {
                    require(size >= 16) { "invalid WAV fmt chunk" }
                    encoding = u16(bytes, start)
                    channels = u16(bytes, start + 2)
                    sampleRate = u32(bytes, start + 4)
                    bits = u16(bytes, start + 14)
                    if (encoding == EXTENSIBLE && size >= 40) {
                        // SubFormat GUID starts with the format tag in little-endian order.
                        encoding = u16(bytes, start + 24)
                    }
                }
                "data" -> data = bytes.copyOfRange(start, start + size)
            }
            offset = start + size + (size and 1) // chunks are word-aligned
        }

        val pcm = data ?: error("WAV data chunk missing")
        require(channels > 0 && sampleRate > 0) { "invalid WAV format" }
        require(bits == 8 || bits == 16 || bits == 24 || bits == 32) {
            "unsupported WAV bit depth: $bits"
        }
        require(encoding == PCM || encoding == IEEE_FLOAT) { "unsupported WAV encoding: $encoding" }
        require(encoding != IEEE_FLOAT || bits == 32) { "only 32-bit float WAV is supported" }
        return AudioData(decodeSamples(pcm, encoding, bits), sampleRate, channels)
    }

    private fun decodeSamples(source: ByteArray, encoding: Int, bits: Int): ByteArray {
        val bytesPerSample = bits / 8
        val count = source.size / bytesPerSample
        val output = ByteArray(count * 2)
        for (i in 0 until count) {
            val at = i * bytesPerSample
            val value = when {
                encoding == IEEE_FLOAT ->
                    (Float.fromBits(u32(source, at)).coerceIn(-1f, 1f) * 32_767f).toInt()
                bits == 8 -> ((source[at].toInt() and 0xFF) - 128) shl 8
                bits == 16 -> {
                    val unsigned = u16(source, at)
                    if (unsigned >= 0x8000) unsigned - 0x10000 else unsigned
                }
                bits == 24 -> {
                    var signed = (source[at].toInt() and 0xFF) or
                        ((source[at + 1].toInt() and 0xFF) shl 8) or
                        ((source[at + 2].toInt() and 0xFF) shl 16)
                    if ((signed and 0x0080_0000) != 0) signed = signed or 0xFF00_0000.toInt()
                    signed shr 8
                }
                else -> u32(source, at) shr 16 // 32-bit integer PCM
            }.coerceIn(-32_768, 32_767)

            output[i * 2] = (value and 0xFF).toByte()
            output[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return output
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String =
        String(bytes, offset, length, StandardCharsets.US_ASCII)

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun u32(bytes: ByteArray, offset: Int): Int =
        u16(bytes, offset) or (u16(bytes, offset + 2) shl 16)
}
