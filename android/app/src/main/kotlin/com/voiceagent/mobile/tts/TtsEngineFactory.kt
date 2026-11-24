package com.voiceagent.mobile.tts

import android.content.Context
import com.voiceagent.mobile.config.AppPreferences

/** Builds the configured provider plus the local fallback chain used by [TtsOutputRouter]. */
class TtsEngineFactory(
    private val context: Context,
    private val preferences: AppPreferences,
) {
    fun create(): List<TtsEngine> {
        val recorded = PrerecordedTtsEngine(context)
        val android = AndroidTtsEngine(context, preferences.ttsTimeoutMs.toLong())
        val primary = when (preferences.ttsProvider) {
            "android" -> android
            "lan" -> LanTtsEngine(
                baseUrl = preferences.lanTtsEndpoint,
                readTimeoutMs = preferences.ttsTimeoutMs,
            )
            "sherpa" -> SherpaTtsEngine()
            "silent" -> SilentTtsEngine()
            else -> recorded
        }

        val chain = mutableListOf<TtsEngine>()
        fun add(engine: TtsEngine) {
            if (chain.none { it.id == engine.id }) chain += engine
        }

        add(primary)
        // Silent is an explicit opt-out: no fallback engines should be added after it.
        if (primary.id != "silent") {
            if (preferences.ttsFallback) {
                add(recorded) // fixed prompts
                add(android)  // dynamic readbacks (dates, numbers, names)
            }
            add(SilentTtsEngine())
        }
        return chain
    }
}
