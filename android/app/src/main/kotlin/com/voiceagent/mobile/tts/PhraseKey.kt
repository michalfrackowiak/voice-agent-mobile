package com.voiceagent.mobile.tts

/** Stable identifier for a prerecorded utterance; also determines its WAV file name. */
data class PhraseKey(val language: String, val name: String) {
    val fileName: String get() = "${language}_${name}.wav"

    init {
        require(language.matches(LANGUAGE)) { "invalid language code: $language" }
        require(name.matches(NAME)) { "invalid phrase name: $name" }
    }

    companion object {
        private val LANGUAGE = Regex("[a-z]{2}")
        private val NAME = Regex("[a-z0-9_]+")

        fun of(language: String, name: String): PhraseKey =
            PhraseKey(TtsLanguages.code(language), name)
    }
}

/** Shared PL/EN normalizer for TTS, independent of the STT model directory helper. */
object TtsLanguages {
    fun code(language: String): String = when (val lower = language.lowercase()) {
        "pl", "pl-pl", "polish" -> "pl"
        "en", "en-us", "en-gb", "english" -> "en"
        else -> lower.replace('_', '-').substringBefore('-').takeIf { it.length == 2 } ?: lower
    }
}
