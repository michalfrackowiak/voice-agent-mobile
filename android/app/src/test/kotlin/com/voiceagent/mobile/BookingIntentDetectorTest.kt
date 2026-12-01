package com.voiceagent.mobile

import com.voiceagent.mobile.parser.BookingIntent
import com.voiceagent.mobile.parser.BookingIntentDetector
import com.voiceagent.mobile.parser.ConfirmationAnswer
import org.junit.Assert.assertEquals
import org.junit.Test

class BookingIntentDetectorTest {
    @Test
    fun `room availability questions are booking intents not information requests`() {
        assertEquals(
            BookingIntent.NEW_BOOKING,
            BookingIntentDetector.intent("do you have a room for two nights"),
        )
        assertEquals(
            BookingIntent.NEW_BOOKING,
            BookingIntentDetector.intent("czy macie pokoj na 2 noce"),
        )
        assertEquals(
            BookingIntent.NEW_BOOKING,
            BookingIntentDetector.intent("do you have a double room for 2 nights"),
        )
        assertEquals(
            BookingIntent.NEW_BOOKING,
            BookingIntentDetector.intent("czy macie dwuosobowy pokoj na 2 noce"),
        )
        // Genuine information requests must still be recognized.
        assertEquals(BookingIntent.INFORMATION, BookingIntentDetector.intent("do you have parking"))
        assertEquals(BookingIntent.INFORMATION, BookingIntentDetector.intent("what time is check in"))
    }

    @Test
    fun `availability questions with any determiner stay booking intents`() {
        assertEquals(
            BookingIntent.NEW_BOOKING,
            BookingIntentDetector.intent("do you have any rooms for two nights"),
        )
        assertEquals(
            BookingIntent.NEW_BOOKING,
            BookingIntentDetector.intent("czy macie jakies pokoje na 2 noce"),
        )
        // A generic question with the same determiner must remain an information request.
        assertEquals(BookingIntent.INFORMATION, BookingIntentDetector.intent("do you have any parking"))
    }

    @Test
    fun `negated cancellation is not a cancellation intent`() {
        assertEquals(
            BookingIntent.NEW_BOOKING,
            BookingIntentDetector.intent("no i don t want to cancel i want to book a room"),
        )
        // An unnegated cancellation must still be recognized.
        assertEquals(BookingIntent.CANCELLATION, BookingIntentDetector.intent("cancel my booking"))
    }

    @Test
    fun `negated confirmations are not treated as ambiguous`() {
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("not correct"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("nie potwierdzam"))
    }

    @Test
    fun `positive confirmations still win when no negation is present`() {
        assertEquals(ConfirmationAnswer.YES, BookingIntentDetector.confirmation("yes, that s correct"))
        assertEquals(ConfirmationAnswer.YES, BookingIntentDetector.confirmation("tak, potwierdzam"))
    }

    @Test
    fun `negated positive confirmations are refusals`() {
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("not confirmed"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("not okay"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("do not confirm"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("don t confirm"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("nie zgadzam sie"))
    }

    @Test
    fun `refusals with separated or unlisted negation are not confirmations`() {
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("won t confirm"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("i won t confirm"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("i don t want to confirm"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("i don t think that s correct"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("i would not confirm"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("never confirm that"))
    }

    @Test
    fun `other contracted negations remain refusals`() {
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("i wouldn t confirm"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("that isn t correct"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("i couldn t confirm"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("i didn t say yes"))
    }

    @Test
    fun `affirmatives with non negation fillers remain confirmations`() {
        assertEquals(ConfirmationAnswer.YES, BookingIntentDetector.confirmation("yes, we can confirm"))
        assertEquals(ConfirmationAnswer.YES, BookingIntentDetector.confirmation("yes, i do confirm"))
    }

    @Test
    fun `contradictions and corrections remain unknown`() {
        assertEquals(ConfirmationAnswer.UNKNOWN, BookingIntentDetector.confirmation("yes no"))
        assertEquals(ConfirmationAnswer.UNKNOWN, BookingIntentDetector.confirmation("yes but no"))
        assertEquals(ConfirmationAnswer.UNKNOWN, BookingIntentDetector.confirmation("tak ale zmien hotel"))
    }

    @Test
    fun `explicit refusal with a correction marker stays a refusal`() {
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("no but i want to change the dates"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("nie ale zmien daty"))
        assertEquals(ConfirmationAnswer.NO, BookingIntentDetector.confirmation("actually no"))
    }

    @Test
    fun `polish dobrze is a confirmation`() {
        assertEquals(
            ConfirmationAnswer.YES,
            BookingIntentDetector.confirmation("dobrze"),
        )
    }
}
