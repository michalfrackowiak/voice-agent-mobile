package com.voiceagent.mobile.parser

/** Lowercases, folds Polish diacritics, expands spoken numbers and keeps date separators. */
object TextNormalizer {
    fun normalize(text: String, language: String): String {
        val folded = splitNonNumericHyphens(foldText(text))
        val withDigits = NumberParser.forLanguage(language).normalize(folded)
        return withDigits
            // splitNonNumericHyphens already turned non-digit-to-digit dashes into spaces, so the
            // remaining U+2010-U+2015 dashes are digit-to-digit date separators; keep them as "-".
            .replace(UNICODE_DATE_DASHES, "-")
            .replace(NON_ALNUM, " ")
            .replace(WHITESPACE, " ")
            .trim()
    }

    private val NON_ALNUM = Regex("[^a-z0-9./+-]+")
    private val UNICODE_DATE_DASHES = Regex("[\\u2010-\\u2015]")
    private val WHITESPACE = Regex("\\s+")
}
