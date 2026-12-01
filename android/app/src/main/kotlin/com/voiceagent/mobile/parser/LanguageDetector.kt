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
        // "do" is omitted deliberately: it is also a common English auxiliary, so "yes I do"
        // scored as Polish when the language tag was missing. Polish date phrases keep their
        // signal from "od", "lipca", "jutra", etc.
        "prosze", "dla", "od", "doroslych", "osob", "dziecka", "dzieci", "noc",
        "noce", "lipca", "jutra", "jutro", "dzisiaj", "dwoch", "dwoje", "trzy", "pietnastego",
        // Bare answers at the confirmation step carry no other markers. Without these, "tak" or
        // "nie" under an English tag (or "yes" or "nope" under a Polish tag) fell back to the
        // wrong language.
        "tak", "nie", "potwierdzam", "dobrze", "zgoda", "zgadzam", "oczywiscie",
    )

    private val ENGLISH_MARKERS = listOf(
        "would", "like", "book", "booking", "reservation", "room", "rooms", "from", "until",
        "adults", "adult", "child", "children", "nights", "night", "july", "double", "twin",
        "tomorrow", "today", "name", "phone", "parking", "breakfast", "yes", "nope", "confirm",
        // Bare answers shared with the confirmation detector. "no" is deliberately absent: it is
        // also a Polish word ("no, dobrze") and is scored as Polish by POLISH_MARKERS.
        "okay", "ok", "yeah", "yep", "sure",
    )
}
