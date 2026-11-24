package com.voiceagent.mobile.parser

import java.time.LocalDate

data class ParsedUtterance(
    val language: String,
    val normalizedText: String,
    val slots: BookingSlots,
    val intent: BookingIntent,
    val confirmation: ConfirmationAnswer,
)

/** Orchestrates detection, normalization and slot extraction for a single transcript. */
class BookingTextParser(
    private val clock: () -> LocalDate = LocalDate::now,
) {
    private val dateParser = DateParser()
    private val entityExtractor = BookingEntityExtractor()

    fun parse(text: String, languageHint: String): ParsedUtterance {
        val language = LanguageDetector.detect(text, languageHint)
        val normalized = TextNormalizer.normalize(text, language)
        val dates = dateParser.parse(normalized, language, clock())
        val slots = entityExtractor.extract(normalized, dates)
        return ParsedUtterance(
            language = language,
            normalizedText = normalized,
            slots = slots,
            intent = BookingIntentDetector.intent(normalized),
            confirmation = BookingIntentDetector.confirmation(normalized),
        )
    }
}
