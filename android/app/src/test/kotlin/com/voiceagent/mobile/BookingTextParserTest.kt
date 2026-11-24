package com.voiceagent.mobile

import com.voiceagent.mobile.parser.BookingTextParser
import com.voiceagent.mobile.parser.LanguageDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BookingTextParserTest {
    private val today = LocalDate.of(2027, 6, 30)
    private val parser = BookingTextParser { today }

    @Test
    fun `english locale variants are honored as detection fallback`() {
        // No language markers in "two", so the fallback hint decides; en-GB must not become pl.
        assertEquals("en", LanguageDetector.detect("two", "en-GB"))
        assertEquals("en", LanguageDetector.detect("two", "en_US"))
        assertEquals("pl", LanguageDetector.detect("trzy", "en-GB")) // Polish marker wins over the hint

        val parsed = parser.parse("two", "en-GB")
        assertEquals("en", parsed.language)
        assertEquals("2", parsed.normalizedText)
    }

    @Test
    fun `extracts polish spoken dates and derives nights`() {
        val result = parser.parse(
            "Chciałbym zarezerwować pokój od dwunastego do piętnastego lipca.",
            "pl",
        )
        assertEquals(LocalDate.of(2027, 7, 12), result.slots.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), result.slots.checkOut)
        assertEquals(3, result.slots.nights)
    }

    @Test
    fun `extracts polish guests child age room type and relative arrival`() {
        val adults = parser.parse("Potrzebujemy pokoju dla dwóch dorosłych osób.", "pl").slots
        assertEquals(2, adults.adults)
        assertEquals(0, adults.children)
        assertEquals(1, adults.rooms)

        val child = parser.parse("Będziemy z dzieckiem w wieku pięciu lat.", "pl").slots
        assertEquals(1, child.children)
        assertEquals(listOf(5), child.childAges)

        val room = parser.parse("Interesuje nas pokój dwuosobowy.", "pl").slots
        assertEquals("double", room.roomType)
        assertEquals(1, room.rooms)

        val tomorrow = parser.parse("Przyjedziemy jutro.", "pl").slots
        assertEquals(today.plusDays(1), tomorrow.checkIn)
        assertNull(tomorrow.checkOut)
    }

    @Test
    fun `polish numbered instrumental child is not extracted as zero children`() {
        val slots = parser.parse("Dwoje dorosłych z jednym dzieckiem.", "pl").slots
        assertEquals(2, slots.adults)
        assertEquals(1, slots.children)

        val withAge = parser.parse("Dwoje dorosłych z jednym dzieckiem w wieku 5 lat.", "pl").slots
        assertEquals(1, withAge.children)
        assertEquals(listOf(5), withAge.childAges)

        val plural = parser.parse("Dwoje dorosłych z 2 dziećmi.", "pl").slots
        assertEquals(2, plural.children)

        // An uncounted "z dziećmi" must leave children unknown so the agent asks, not assume zero.
        assertNull(parser.parse("Dwoje dorosłych z dziećmi.", "pl").slots.children)
    }

    @Test
    fun `extracts duplicate child ages as separate entries`() {
        val slots = parser.parse(
            "We are two adults and two children, one aged 5 and another aged 5.",
            "en",
        ).slots

        assertEquals(2, slots.children)
        assertEquals(listOf(5, 5), slots.childAges)
    }

    @Test
    fun `extracts multiple child ages after one age marker`() {
        val en = parser.parse("We have two children aged 5 and 7.", "en").slots
        assertEquals(2, en.children)
        assertEquals(listOf(5, 7), en.childAges)

        val pl = parser.parse("Mamy dwoje dzieci w wieku 5 i 7 lat.", "pl").slots
        assertEquals(2, pl.children)
        assertEquals(listOf(5, 7), pl.childAges)
    }

    @Test
    fun `out of range child ages are retained for validation`() {
        val en = parser.parse("We have one child aged 18.", "en").slots
        assertEquals(1, en.children)
        assertEquals(listOf(18), en.childAges)

        val pl = parser.parse("Jedno dziecko w wieku 18 lat.", "pl").slots
        assertEquals(1, pl.children)
        assertEquals(listOf(18), pl.childAges)
    }

    @Test
    fun `age list does not swallow a following slot count`() {
        val en = parser.parse("One child aged five and two adults.", "en").slots
        assertEquals(1, en.children)
        assertEquals(2, en.adults)
        assertEquals(listOf(5), en.childAges)

        val silent = parser.parse("Two children aged five and two adults.", "en").slots
        assertEquals(2, silent.children)
        assertEquals(listOf(5), silent.childAges)

        val twoDigitAdults = parser.parse("One child aged five and twelve adults.", "en").slots
        assertEquals(12, twoDigitAdults.adults)
        assertEquals(listOf(5), twoDigitAdults.childAges)

        val nights = parser.parse("One child aged five and three nights.", "en").slots
        assertEquals(3, nights.nights)
        assertEquals(listOf(5), nights.childAges)

        val pl = parser.parse("Jedno dziecko w wieku pięciu lat i dwóch dorosłych.", "pl").slots
        assertEquals(1, pl.children)
        assertEquals(2, pl.adults)
        assertEquals(listOf(5), pl.childAges)
    }

    @Test
    fun `extracts english examples`() {
        val dates = parser.parse(
            "I would like to book a room from July twelfth to July fifteenth.",
            "en",
        ).slots
        assertEquals(LocalDate.of(2027, 7, 12), dates.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), dates.checkOut)
        assertEquals(3, dates.nights)

        val guests = parser.parse("We are two adults and one child.", "en").slots
        assertEquals(2, guests.adults)
        assertEquals(1, guests.children)

        val rooms = parser.parse("We need two double rooms.", "en").slots
        assertEquals(2, rooms.rooms)
        assertEquals("double", rooms.roomType)

        val nights = parser.parse("We would like to stay for four nights.", "en").slots
        assertEquals(4, nights.nights)
    }

    @Test
    fun `parses hyphenated numeric dates in both languages`() {
        val polish = parser.parse("Przyjazd 12-05-2027.", "pl").slots
        assertEquals(LocalDate.of(2027, 5, 12), polish.checkIn)

        val english = parser.parse("Arrival 03-04-2027.", "en").slots
        assertEquals(LocalDate.of(2027, 3, 4), english.checkIn)
    }

    @Test
    fun `digit sequences that look like dates are not mistaken for phone numbers`() {
        val polish = parser.parse("Przyjazd 12 05 2027.", "pl").slots
        assertNull(polish.phoneNumber)

        val english = parser.parse("Arrival 03 04 2027.", "en").slots
        assertNull(english.phoneNumber)
    }

    @Test
    fun `nine digit contact numbers are still extracted`() {
        val anchored = parser.parse("Telefon 600 100 200.", "pl").slots
        assertEquals("600100200", anchored.phoneNumber)

        val loose = parser.parse("Rezerwacja dla 600 100 200.", "pl").slots
        assertEquals("600100200", loose.phoneNumber)
    }

    @Test
    fun `phone does not absorb a following room count`() {
        val polish = parser.parse("Telefon 600 100 200, dwa pokoje.", "pl").slots
        assertEquals("600100200", polish.phoneNumber)
        assertEquals(2, polish.rooms)

        val english = parser.parse("Phone 600 100 200, two rooms.", "en").slots
        assertEquals("600100200", english.phoneNumber)
        assertEquals(2, english.rooms)

        val loose = parser.parse("Rezerwacja dla 600 100 200, dwa pokoje.", "pl").slots
        assertEquals("600100200", loose.phoneNumber)
        assertEquals(2, loose.rooms)
    }

    @Test
    fun `name extraction stops at a following phone field label`() {
        val polish = parser.parse("Nazywam się Anna Kowalska, telefon 600 100 200.", "pl").slots
        assertEquals("anna kowalska", polish.guestName)
        assertEquals("600100200", polish.phoneNumber)

        val english = parser.parse("My name is John Smith, phone 600 100 200.", "en").slots
        assertEquals("john smith", english.guestName)
        assertEquals("600100200", english.phoneNumber)
    }

    @Test
    fun `detects language from diacritics and markers`() {
        assertEquals("pl", parser.parse("Chcę zarezerwować pokój.", "en").language)
        assertEquals("en", parser.parse("I would like to book a room.", "pl").language)
    }
}
