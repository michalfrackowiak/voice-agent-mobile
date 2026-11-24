package com.voiceagent.mobile

import com.voiceagent.mobile.parser.BookingIntentDetector
import com.voiceagent.mobile.parser.ConfirmationAnswer
import org.junit.Assert.assertEquals
import org.junit.Test

class BookingIntentDetectorTest {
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
}
