package com.voiceagent.mobile.parser

import java.util.Locale

/**
 * Lightweight fallback detector. The call normally uses an explicitly selected STT model, but
 * this lets the parser handle a transcript that arrives with a missing or wrong language tag.
 */
object LanguageDetector {
    fun detect(text: String, fallbackLanguage: String): String {
        val folded = foldText(text)
        var plScore = 0
        var enScore = 0

        if (POLISH_DIACRITICS.containsMatchIn(text)) plScore += 2

        for (marker in POLISH_MARKERS) if (containsWord(folded, marker)) plScore += 2
        for (marker in ENGLISH_MARKERS) if (containsWord(folded, marker)) enScore += 2

        return when {
            plScore > enScore -> "pl"
            enScore > plScore -> "en"
            // Match locale variants (en-GB, en_US, en-AU) the same way PreferenceValues and
            // ConversationPrompts do; an exact allow-list silently treated them as Polish.
            else -> if (fallbackLanguage.lowercase(Locale.ROOT).startsWith("en")) "en" else "pl"
        }
    }

    private fun containsWord(text: String, phrase: String): Boolean =
        Regex("(?<!\\p{L})${Regex.escape(phrase)}(?!\\p{L})").containsMatchIn(text)

    private val POLISH_DIACRITICS = Regex("[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]")

    private val POLISH_MARKERS = listOf(
        "chcialbym", "chcialabym", "chce", "rezerwowac", "rezerwacje", "pokoj", "pokoju",
        "prosze", "dla", "od", "do", "doroslych", "osob", "dziecka", "dzieci", "noc",
        "noce", "lipca", "jutra", "jutro", "dzisiaj", "dwoch", "dwoje", "trzy", "pietnastego",
    )

    private val ENGLISH_MARKERS = listOf(
        "would", "like", "book", "booking", "reservation", "room", "rooms", "from", "until",
        "adults", "adult", "child", "children", "nights", "night", "july", "double", "twin",
        "tomorrow", "today", "name", "phone", "parking", "breakfast",
    )
}
