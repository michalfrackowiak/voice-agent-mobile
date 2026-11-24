package com.voiceagent.mobile.parser

/** Lowercases, folds Polish diacritics, expands spoken numbers and keeps date separators. */
object TextNormalizer {
    fun normalize(text: String, language: String): String {
        val folded = splitNonNumericHyphens(foldText(text))
        val withDigits = NumberParser.forLanguage(language).normalize(folded)
        return withDigits
            .replace(NON_ALNUM, " ")
            .replace(WHITESPACE, " ")
            .trim()
    }

    private val NON_ALNUM = Regex("[^a-z0-9./+-]+")
    private val WHITESPACE = Regex("\\s+")
}
