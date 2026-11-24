package com.voiceagent.mobile.tts

import com.voiceagent.mobile.conversation.ConversationPrompts
import com.voiceagent.mobile.parser.ValidationCode
import com.voiceagent.mobile.parser.ValidationIssue

/**
 * Fixed utterances that can be served from recordings instead of synthesis. Dynamic readbacks are
 * deliberately absent: those go through the local/system TTS engines.
 */
object TtsPhraseCatalog {
    data class Entry(val key: PhraseKey, val text: String) {
        val fileName: String get() = key.fileName
    }

    private val whitespace = Regex("\\s+")
    private const val POLISH = "pl"
    private const val ENGLISH = "en"

    private val entries: List<Entry> = mutableListOf<Entry>().apply {
        for (language in listOf(POLISH, ENGLISH)) {
            fun phrase(name: String, text: String) {
                add(Entry(PhraseKey.of(language, name), text))
            }

            phrase("greeting", ConversationPrompts.greeting(language))
            phrase("ask_dates", ConversationPrompts.askDates(language))
            phrase("ask_guests", ConversationPrompts.askGuests(language))
            phrase("ask_guest_name", ConversationPrompts.askGuestName(language))
            phrase("ask_phone", ConversationPrompts.askPhone(language))
            phrase("ask_what_to_change", ConversationPrompts.askWhatToChange(language))
            phrase("repeat", ConversationPrompts.repeat(language))
            phrase("human_takeover", ConversationPrompts.humanTakeover(language))
            phrase("confirmed", ConversationPrompts.confirmed(language))
            phrase(
                "past_check_in",
                ConversationPrompts.issue(language, ValidationIssue(ValidationCode.PAST_CHECK_IN)),
            )
            phrase(
                "invalid_date_order",
                ConversationPrompts.issue(language, ValidationIssue(ValidationCode.INVALID_DATE_ORDER)),
            )
            phrase(
                "low_confidence",
                ConversationPrompts.issue(language, ValidationIssue(ValidationCode.LOW_CONFIDENCE)),
            )
        }

        add(Entry(PhraseKey.of(POLISH, "greeting_short"), "Dzień dobry, w czym mogę pomóc?"))
        add(Entry(PhraseKey.of(POLISH, "please_wait"), "Proszę chwilę poczekać."))
        add(Entry(PhraseKey.of(POLISH, "confirm_details"), "Czy mogę potwierdzić szczegóły rezerwacji?"))
        add(Entry(PhraseKey.of(POLISH, "thank_you"), "Dziękujemy za telefon."))
        add(Entry(PhraseKey.of(ENGLISH, "greeting_short"), "Good morning, how may I help you?"))
        add(Entry(PhraseKey.of(ENGLISH, "please_wait"), "Please wait a moment."))
        add(Entry(PhraseKey.of(ENGLISH, "confirm_details"), "May I confirm your booking details?"))
        add(Entry(PhraseKey.of(ENGLISH, "thank_you"), "Thank you for calling."))
    }.toList()

    fun entries(language: String): List<Entry> {
        val code = TtsLanguages.code(language)
        return entries.filter { it.key.language == code }
    }

    /** Exact prompt matching (whitespace/punctuation tolerant); dynamic text returns null. */
    fun forText(text: String, language: String): Entry? {
        val code = TtsLanguages.code(language)
        val normalized = normalize(text)
        return entries.firstOrNull {
            it.key.language == code && normalize(it.text) == normalized
        }
    }

    private fun normalize(text: String): String = text.lowercase()
        .replace(whitespace, " ")
        .trim()
        .trimEnd('.', '!', '?', ':')
}
