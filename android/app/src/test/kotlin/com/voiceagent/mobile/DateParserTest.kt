package com.voiceagent.mobile

import com.voiceagent.mobile.parser.DateParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DateParserTest {
    private val today = LocalDate.of(2027, 6, 30)
    private val parser = DateParser()

    @Test
    fun `ambiguous numeric dates follow the utterance language`() {
        val english = parser.parse("03/04/2027", "en", today)
        val polish = parser.parse("03/04/2027", "pl", today)
        assertEquals(LocalDate.of(2027, 3, 4), english.checkIn)
        assertEquals(LocalDate.of(2027, 4, 3), polish.checkIn)
    }

    @Test
    fun `unambiguous numeric dates survive a wrong language hint`() {
        val english = parser.parse("03/25/2027", "en", today)
        val polish = parser.parse("25/03/2027", "pl", today)
        assertEquals(LocalDate.of(2027, 3, 25), english.checkIn)
        assertEquals(LocalDate.of(2027, 3, 25), polish.checkIn)
    }

    @Test
    fun `numeric dates without a year roll forward when already past`() {
        assertEquals(LocalDate.of(2027, 8, 15), parser.parse("15/08", "pl", today).checkIn)
        assertEquals(LocalDate.of(2028, 1, 2), parser.parse("02/01", "pl", today).checkIn)
    }

    @Test
    fun `adjacent short numeric dates are both parsed`() {
        val result = parser.parse("12/07-15/07", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 12), result.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), result.checkOut)
        assertEquals(3, result.nights)
    }

    @Test
    fun `bare days in a range reuse the named month`() {
        val result = parser.parse("od 12 do 15 lipca", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 12), result.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), result.checkOut)
        assertEquals(3, result.nights)
    }

    @Test
    fun `bare ranges without a leading od or from still resolve both endpoints`() {
        val english = parser.parse("12 to 15 july", "en", today)
        assertEquals(LocalDate.of(2027, 7, 12), english.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), english.checkOut)
        assertEquals(3, english.nights)
        assertTrue(english.warnings.isEmpty())

        val polish = parser.parse("12 do 15 lipca", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 12), polish.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), polish.checkOut)
        assertEquals(3, polish.nights)
        assertTrue(polish.warnings.isEmpty())
    }

    @Test
    fun `a night count after a date is not consumed as a year`() {
        val english = parser.parse("july 12 30 nights", "en", today)
        assertEquals(LocalDate.of(2027, 7, 12), english.checkIn)
        assertEquals(LocalDate.of(2027, 8, 11), english.checkOut)
        assertEquals(30, english.nights)
        assertTrue(english.warnings.isEmpty())

        val polish = parser.parse("12 lipca 30 nocy", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 12), polish.checkIn)
        assertEquals(LocalDate.of(2027, 8, 11), polish.checkOut)
        assertEquals(30, polish.nights)
        assertTrue(polish.warnings.isEmpty())

        // A genuine explicit year still wins over a following night count.
        val explicit = parser.parse("july 12 2028 3 nights", "en", today)
        assertEquals(LocalDate.of(2028, 7, 12), explicit.checkIn)
        assertEquals(3, explicit.nights)
    }

    @Test
    fun `polish genitive tomorrow is recognized as a relative date`() {
        val polish = parser.parse("od jutra na 3 noce", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 1), polish.checkIn)
        assertEquals(3, polish.nights)
        assertEquals(LocalDate.of(2027, 7, 4), polish.checkOut)

        val english = parser.parse("from tomorrow for 3 nights", "en", today)
        assertEquals(LocalDate.of(2027, 7, 1), english.checkIn)
        assertEquals(3, english.nights)
    }

    @Test
    fun `an unrelated to or do does not create a bare range`() {
        val result = parser.parse("i want to stay 15 july", "en", today)
        assertEquals(LocalDate.of(2027, 7, 15), result.checkIn)
        assertNull(result.checkOut)

        val counts = parser.parse("2 adults to 4 children", "en", today)
        assertNull(counts.checkIn)
        assertNull(counts.checkOut)
    }

    @Test
    fun `a bare range keeps a month named on its left side`() {
        val result = parser.parse("15 july to 20 august", "en", today)
        assertEquals(LocalDate.of(2027, 7, 15), result.checkIn)
        assertEquals(LocalDate.of(2027, 8, 20), result.checkOut)
        assertEquals(36, result.nights)
    }

    @Test
    fun `a prefixed range still wins when an earlier to appears`() {
        val result = parser.parse("i want to go from 12 to 15 july", "en", today)
        assertEquals(LocalDate.of(2027, 7, 12), result.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), result.checkOut)
        assertEquals(3, result.nights)
    }

    @Test
    fun `bare checkout day crosses the year boundary`() {
        val result = parser.parse("od 30 grudnia do 2", "pl", today)
        assertEquals(LocalDate.of(2027, 12, 30), result.checkIn)
        assertEquals(LocalDate.of(2028, 1, 2), result.checkOut)
        assertEquals(3, result.nights)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `equal endpoints are warned about instead of rolling checkout a year`() {
        val referenceToday = LocalDate.of(2027, 7, 4)
        val result = parser.parse("from tomorrow to 5 july", "en", referenceToday)

        assertEquals(referenceToday.plusDays(1), result.checkIn)
        assertEquals(referenceToday.plusDays(1), result.checkOut)
        assertNull(result.nights)
        assertTrue(result.warnings.any { it.contains("not after arrival") })
    }

    @Test
    fun `bare range side inherits the other side explicit year`() {
        val result = parser.parse("od 12 do 15 lipca 2028", "pl", today)
        assertEquals(LocalDate.of(2028, 7, 12), result.checkIn)
        assertEquals(LocalDate.of(2028, 7, 15), result.checkOut)
        assertEquals(3, result.nights)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `relative date in a range keeps its own month`() {
        // 29 June: "tomorrow" is 30 June; forcing it into July (the checkout's month) would push
        // the real checkout to July 2028 and drop the night count with no warning.
        val referenceToday = LocalDate.of(2027, 6, 29)
        val result = parser.parse("from tomorrow to 5 july", "en", referenceToday)
        assertEquals(referenceToday.plusDays(1), result.checkIn)
        assertEquals(LocalDate.of(2027, 7, 5), result.checkOut)
        assertEquals(5, result.nights)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `numeric range sides keep their own months`() {
        val result = parser.parse("od 12/07 do 15/08", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 12), result.checkIn)
        assertEquals(LocalDate.of(2027, 8, 15), result.checkOut)
        assertEquals(34, result.nights)
    }

    @Test
    fun `conflicting night count warns but keeps the explicit dates`() {
        val result = parser.parse("od 12 do 15 lipca, 4 noce", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 12), result.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), result.checkOut)
        assertEquals(4, result.nights)
        assertTrue(result.warnings.any { it.contains("disagrees") })
    }

    @Test
    fun `departure before arrival with implicit year rolls to next year`() {
        val result = parser.parse("od 15 do 12 lipca", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 15), result.checkIn)
        assertEquals(LocalDate.of(2028, 7, 12), result.checkOut)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `derives departure from arrival and nights`() {
        val result = parser.parse("od 12 lipca na 3 noce", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 12), result.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), result.checkOut)
        assertEquals(3, result.nights)
    }

    @Test
    fun `invalid day is clamped to the month length and loses confidence`() {
        val result = parser.parse("31 lutego 2027", "pl", today)
        assertEquals(LocalDate.of(2027, 2, 28), result.checkIn)
        assertEquals(0.72f, result.checkInConfidence, 0.0001f)
    }

    @Test
    fun `negated standalone dates are not used as check in`() {
        val english = parser.parse("not 12 july 15 july", "en", today)
        assertEquals(LocalDate.of(2027, 7, 15), english.checkIn)
        assertNull(english.checkOut)
        assertNull(english.nights)

        val polish = parser.parse("nie 12 lipca 15 lipca", "pl", today)
        assertEquals(LocalDate.of(2027, 7, 15), polish.checkIn)
        assertNull(polish.checkOut)
        assertNull(polish.nights)
    }
}
