package com.voiceagent.mobile.tts

import com.voiceagent.mobile.audio.AudioConstants
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Optional LAN adapter. The remote service is never required: it must be explicitly selected in
 * settings, and the router falls back to local recordings when it is unavailable.
 *
 * Contract: GET /health -> 2xx; POST /synthesize with {"text":..., "language":...} -> WAV or raw
 * 16 kHz mono PCM16.
 */
class LanTtsEngine(
    private val baseUrl: String,
    private val connectTimeoutMs: Int = 1_500,
    private val readTimeoutMs: Int = 5_000,
) : TtsEngine {
    override val id: String = "lan"

    @Volatile
    var lastError: String? = null
        private set

    override fun initialize(language: String): Boolean {
        lastError = null
        if (baseUrl.isBlank()) {
            lastError = "LAN TTS endpoint is not configured"
            return false
        }
        return try {
            val connection = URL(endpoint("health")).openConnection() as HttpURLConnection
            connection.connectTimeout = connectTimeoutMs
            // The health request must honor the configured read timeout just like synthesize();
            // a server warming up on its first request is otherwise reported as unavailable.
            connection.readTimeout = readTimeoutMs
            connection.requestMethod = "GET"
            try {
                val healthy = connection.responseCode in 200..299
                if (!healthy) lastError = "LAN TTS health check returned ${connection.responseCode}"
                healthy
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            lastError = "LAN TTS health check failed: ${e.message ?: "unknown error"}"
            false
        }
    }

    override fun synthesize(text: String, language: String): TtsResult {
        if (baseUrl.isBlank()) return TtsResult.failure("LAN TTS endpoint is not configured")
        val body = "{\"text\": ${json(text)}, \"language\": ${json(language)}}"
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(endpoint("synthesize")).openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty(
                "Accept",
                "audio/wav, audio/x-wav, audio/pcm, audio/L16, application/octet-stream",
            )
            connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }

            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream?.use {
                    String(it.readBytes(), StandardCharsets.UTF_8).take(200)
                }
                TtsResult.failure("LAN TTS HTTP $code: ${detail.orEmpty()}")
            } else {
                val contentType = connection.contentType.orEmpty()
                val bytes = connection.inputStream.use { it.readBytes() }
                val audio = if (contentType.contains("wav", ignoreCase = true) || isRiff(bytes)) {
                    WavDecoder.decode(bytes)
                } else {
                    AudioData(bytes, AudioConstants.SAMPLE_RATE, 1)
                }
                // A 200 response with an empty body is a failed render, not successful silence.
                TtsResult.success(audio)
            }
        } catch (e: Exception) {
            TtsResult.failure("LAN TTS request failed: ${e.message ?: "unknown error"}")
        } finally {
            connection?.disconnect()
        }
    }

    override fun stop() = Unit

    override fun release() = Unit

    private fun endpoint(path: String): String {
        var base = baseUrl.trim().trimEnd('/')
        if (base.endsWith("/synthesize")) base = base.removeSuffix("/synthesize")
        return "$base/$path"
    }

    private fun isRiff(bytes: ByteArray): Boolean = bytes.size >= 4 &&
        String(bytes, 0, 4, StandardCharsets.US_ASCII) == "RIFF"

    private fun json(value: String): String = buildString {
        append('"')
        for (char in value) {
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char < ' ') append("\\u%04x".format(char.code)) else append(char)
            }
        }
        append('"')
    }
}
