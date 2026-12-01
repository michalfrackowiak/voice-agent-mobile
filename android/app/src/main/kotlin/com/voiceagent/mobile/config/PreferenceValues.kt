package com.voiceagent.mobile.config

import java.util.Locale

/**
 * Validation rules for locally persisted settings. Reading and writing both use these helpers so
 * stale or hand-edited values cannot reach the speech engines.
 */
object PreferenceValues {
    const val DEFAULT_LANGUAGE = "pl"
    const val DEFAULT_STT_ENGINE = "vosk"
    const val DEFAULT_TTS_PROVIDER = "recorded"
    const val DEFAULT_TTS_TIMEOUT_MS = 8_000
    const val MIN_TTS_TIMEOUT_MS = 1_000
    const val MAX_TTS_TIMEOUT_MS = 30_000
    const val MIN_CONVERSATION_ATTEMPTS = 1
    const val MAX_CONVERSATION_ATTEMPTS = 6

    private val languages = setOf("pl", "en")
    private val sttEngines = setOf("vosk", "disabled")
    private val ttsProviders = setOf("recorded", "android", "lan", "sherpa", "silent")

    fun language(value: String?): String {
        val code = normalized(value)
        return when {
            code.startsWith("pl") -> "pl"
            code.startsWith("en") -> "en"
            else -> DEFAULT_LANGUAGE
        }
    }

    fun sttEngine(value: String?): String = normalized(value)
        .takeIf { it in sttEngines } ?: DEFAULT_STT_ENGINE

    fun ttsProvider(value: String?): String = normalized(value)
        .takeIf { it in ttsProviders } ?: DEFAULT_TTS_PROVIDER

    fun ttsTimeoutMs(value: Int): Int = value.coerceIn(MIN_TTS_TIMEOUT_MS, MAX_TTS_TIMEOUT_MS)

    fun conversationAttempts(value: Int): Int = value.coerceIn(
        MIN_CONVERSATION_ATTEMPTS,
        MAX_CONVERSATION_ATTEMPTS,
    )

    private fun normalized(value: String?): String = value?.trim()?.lowercase(Locale.ROOT).orEmpty()
}
