package com.voiceagent.mobile.parser

import java.text.Normalizer
import java.util.Locale

/**
 * Replaces spoken numbers with digits so date/count extraction can use simple rules.
 * Both cardinal and ordinal forms are accepted because Polish dates use ordinals
 * ("dwunastego lipca") while guest counts use cardinals ("dwóch osób").
 */
interface NumberParser {
    fun normalize(text: String): String

    companion object {
        fun forLanguage(language: String): NumberParser =
            if (language.lowercase(Locale.ROOT).startsWith("pl")) PolishNumberParser() else EnglishNumberParser()
    }
}

/**
 * Keeps digit-to-digit separators (`12-05-2027`) but still splits spoken compounds
 * (`twenty-one`, `dziesiec-dwa`) so the number maps can replace them.
 */
internal fun splitNonNumericHyphens(value: String): String = value.replace(NON_NUMERIC_HYPHENS, " ")

private val NON_NUMERIC_HYPHENS = Regex("(?<!\\d)[-\u2010-\u2015]+|[-\u2010-\u2015]+(?!\\d)")

/** Shared folding + longest-match replacement for the two concrete parsers. */
abstract class MapNumberParser : NumberParser {
    protected abstract val wordValues: Map<String, Int>

    private val replacementOrder: List<Pair<String, Int>> by lazy {
        wordValues.toList().sortedByDescending { (word, _) -> word.length }
    }

    override fun normalize(text: String): String {
        var result = " ${splitNonNumericHyphens(fold(text))} "
        for ((word, value) in replacementOrder) {
            val pattern = Regex("(?<!\\p{L})${Regex.escape(word)}(?!\\p{L})")
            result = result.replace(pattern, " $value ")
        }
        return result.replace(WHITESPACE, " ").trim()
    }

    protected fun fold(value: String): String = foldText(value)

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}

/** Shared by the language detector and text normalizer. */
internal fun foldText(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKD)
    .replace(Regex("\\p{M}+"), "")
    .lowercase(Locale.ROOT)
    // NFKD does not decompose Polish ł.
    .replace('ł', 'l')
