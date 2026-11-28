package com.voiceagent.mobile.parser

enum class BookingIntent {
    NEW_BOOKING,
    CHANGE,
    CANCELLATION,
    INFORMATION,
    UNKNOWN,
}

enum class ConfirmationAnswer {
    YES,
    NO,
    UNKNOWN,
}

/** Runs on normalized text. Explicit yes/no is required before a booking is finalized. */
object BookingIntentDetector {
    fun intent(text: String): BookingIntent = when {
        matches(CANCELLATION_MARKERS, text) -> BookingIntent.CANCELLATION
        matches(CHANGE_MARKERS, text) -> BookingIntent.CHANGE
        // "Do you have a room?" / "Czy macie pokoj?" are booking openers that use the same
        // question form as generic information requests. One article or room-type adjective may
        // sit between the opener and the room noun; broad questions such as "do you have parking"
        // stay INFORMATION. Check these before the broad INFORMATION openers.
        AVAILABILITY_PATTERN.containsMatchIn(text) -> BookingIntent.NEW_BOOKING
        matches(INFORMATION_MARKERS, text) -> BookingIntent.INFORMATION
        matches(BOOKING_MARKERS, text) -> BookingIntent.NEW_BOOKING
        else -> BookingIntent.UNKNOWN
    }

    fun confirmation(text: String): ConfirmationAnswer {
        val yes = matchingPhrases(YES_MARKERS, text)
        // "not confirmed" / "nie zgadzam sie" contain a positive marker, but the preceding
        // negation must be treated as a refusal rather than a confirmation.
        val no = (matchingPhrases(NO_MARKERS, text) + negatedPositivePhrases(yes, text)).distinct()
        // A negation that contains a positive marker ("not correct", "nie potwierdzam") wins.
        // Separate positive and negative phrases ("yes no") stay ambiguous.
        val nested = yes.any { positive -> no.any { negative ->
            positive.contains(negative) || negative.contains(positive)
        } }
        return when {
            // A correction marker ("but"/"ale") makes an affirmative reply ambiguous, but it must
            // not erase an explicit refusal such as "no, but I want to change the dates".
            no.isEmpty() && matches(CORRECTION_MARKERS, text) -> ConfirmationAnswer.UNKNOWN
            yes.isEmpty() && no.isEmpty() -> ConfirmationAnswer.UNKNOWN
            yes.isEmpty() -> ConfirmationAnswer.NO
            no.isEmpty() -> ConfirmationAnswer.YES
            !nested -> ConfirmationAnswer.UNKNOWN
            yes.maxOf { it.length } > no.maxOf { it.length } -> ConfirmationAnswer.YES
            no.maxOf { it.length } >= yes.maxOf { it.length } -> ConfirmationAnswer.NO
            else -> ConfirmationAnswer.UNKNOWN
        }
    }

    private fun matches(phrases: List<String>, text: String): Boolean = phrases.any { phrase ->
        containsPhrase(phrase, text)
    }

    private fun matchingPhrases(phrases: List<String>, text: String): List<String> =
        phrases.filter { containsPhrase(it, text) }

    private fun containsPhrase(phrase: String, text: String): Boolean =
        phraseRegex(phrase).containsMatchIn(text)

    private fun phraseRegex(phrase: String): Regex =
        Regex("(?<!\\p{L})${Regex.escape(phrase)}(?!\\p{L})")

    private fun negatedPositivePhrases(positives: List<String>, text: String): List<String> =
        positives.filter { positive ->
            phraseRegex(positive).findAll(text).any { match ->
                NEGATED_POSITIVE_PREFIX.containsMatchIn(text.substring(0, match.range.first))
            }
        }

    private val BOOKING_MARKERS = listOf(
        "zarezerwowac", "rezerwacja", "rezerwowac", "rezerwacje", "chce pokoj", "chcialbym pokoj",
        "potrzebuje pokoju", "book", "booking", "reservation", "need a room", "make a reservation",
    )
    private val CHANGE_MARKERS = listOf(
        "zmienic", "zmiane", "zmien", "korekta", "modify", "change", "update my booking",
    )
    private val CANCELLATION_MARKERS = listOf(
        "anulowac", "anuluj", "rezygnowac", "rezygnuje", "odwolac", "cancel", "cancellation",
    )
    private val AVAILABILITY_PATTERN = Regex(
        "(?<!\\p{L})(?:do you have|czy macie)" +
            "(?:\\s+(?:a|the|some))?" +
            "(?:\\s+(?:single|double|twin|family|suite|apartament|jednosobowy|jednoosobowy|" +
            "dwuosobowy|podwojny|blizniaczy|rodzinny))?" +
            "\\s+(?:rooms?|pokoje?)(?!\\p{L})",
    )
    private val INFORMATION_MARKERS = listOf(
        "informacja", "informacje", "informacji", "information", "what time", "godziny otwarcia",
        "czy macie", "do you have",
    )
    private val YES_MARKERS = listOf(
        "tak", "dobrze", "potwierdzam", "zgadzam sie", "zgoda", "oczywiscie", "yes", "yeah", "yep",
        "confirm", "confirmed", "correct", "that s correct", "sure", "ok", "okay",
    )
    private val NO_MARKERS = listOf(
        "nie", "nie potwierdzam", "cos nie tak", "no", "nope", "not correct", "wrong", "cancel that",
    )
    private val CORRECTION_MARKERS = listOf("ale", "but", "actually", "wlasciwie", "instead")

    /**
     * A refusal may place the negation several words before the affirmative ("I don't want to
     * confirm", "I won't confirm"). Matching only an immediately adjacent, hard-coded negation
     * misclassified those as YES and could commit a booking against an explicit refusal. Bounded
     * filler words keep unrelated earlier clauses from swallowing a clear "yes".
     */
    private val NEGATED_POSITIVE_PREFIX = Regex(
        "(?<!\\p{L})(?:cannot|do not|don t|won t|would not|can t|never|not|nie" +
            // TextNormalizer turns apostrophes into spaces, so "wouldn't" arrives as "wouldn t".
            // Omitting these common contractions let "I wouldn't confirm" classify as YES and
            // commit a booking against an explicit refusal.
            "|wouldn t|couldn t|shouldn t|isn t|aren t|wasn t|weren t" +
            "|doesn t|didn t|hasn t|haven t|hadn t|mustn t)" +
            "(?:[\\s,;:-]+[a-z]+){0,5}[\\s,;:-]*$",
    )
}
