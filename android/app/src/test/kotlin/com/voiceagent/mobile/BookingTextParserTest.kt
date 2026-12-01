package com.voiceagent.mobile

import com.voiceagent.mobile.parser.BookingTextParser
import com.voiceagent.mobile.parser.ConfirmationAnswer
import com.voiceagent.mobile.parser.LanguageDetector
import com.voiceagent.mobile.parser.PolishNumberParser
import com.voiceagent.mobile.parser.TextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `english do auxiliary is not a polish language marker`() {
        assertEquals("en", LanguageDetector.detect("yes I do", "en"))
        assertEquals("en", LanguageDetector.detect("I do confirm", "en"))
        assertEquals("pl", LanguageDetector.detect("od 12 do 15 lipca", "en"))
        assertEquals("pl", LanguageDetector.detect("do jutra", "en"))
    }

    @Test
    fun `bare confirmations resolve language without relying on the tag`() {
        assertEquals("pl", LanguageDetector.detect("tak", "en"))
        assertEquals("pl", LanguageDetector.detect("potwierdzam", "en"))
        assertEquals("en", LanguageDetector.detect("yes", "pl"))
        assertEquals("en", LanguageDetector.detect("confirm", "pl"))
        assertEquals("pl", parser.parse("tak", "en").language)
        assertEquals("en", parser.parse("yes", "pl").language)
    }

    @Test
    fun `bare refusals resolve language without relying on the tag`() {
        assertEquals("pl", LanguageDetector.detect("nie", "en"))
        assertEquals("en", LanguageDetector.detect("nope", "pl"))
        assertEquals("pl", parser.parse("nie", "en").language)
        assertEquals("en", parser.parse("nope", "pl").language)
    }

    @Test
    fun `bare common answers resolve language without relying on the tag`() {
        // Bare answers carry no other marker, so their own language markers must decide.
        assertEquals("pl", LanguageDetector.detect("dobrze", "en"))
        assertEquals("en", LanguageDetector.detect("okay", "pl"))
        assertEquals("en", LanguageDetector.detect("yeah", "pl"))
        assertEquals("en", LanguageDetector.detect("yep", "pl"))
        assertEquals("pl", parser.parse("dobrze", "en").language)
        assertEquals("en", parser.parse("okay", "pl").language)
    }

    @Test
    fun `a couple of counts extract as two`() {
        assertEquals(2, parser.parse("a couple of nights", "en").slots.nights)
        assertEquals(2, parser.parse("a couple of adults", "en").slots.adults)
        assertEquals(2, parser.parse("a couple of rooms", "en").slots.rooms)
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
    fun `english ordinal day with of connector is parsed`() {
        val result = parser.parse("The twelfth of July", "en")
        assertEquals("the 12 of july", result.normalizedText)
        assertEquals(LocalDate.of(2027, 7, 12), result.slots.checkIn)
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
    fun `standard polish single room alias is extracted`() {
        val slots = parser.parse("Chciałbym pokój jednoosobowy.", "pl").slots
        assertEquals("single", slots.roomType)
        assertEquals(1, slots.rooms)
    }

    @Test
    fun `negated room type does not override a later correction`() {
        val corrected = parser.parse("No, not a twin room, a double room please.", "en").slots
        assertEquals("double", corrected.roomType)

        val reversed = parser.parse("A twin room, not a double room.", "en").slots
        assertEquals("twin", reversed.roomType)

        val polish = parser.parse("Nie, nie blizniaczy, tylko dwuosobowy.", "pl").slots
        assertEquals("double", polish.roomType)
    }

    @Test
    fun `negated typed room count does not override a later correction`() {
        val slots = parser.parse("No, not two twin rooms, make it one double room.", "en").slots
        assertEquals("double", slots.roomType)
        assertEquals(1, slots.rooms)
    }

    @Test
    fun `negated plain room count does not override a later correction`() {
        val corrected = parser.parse("No, not two rooms, make it one room please.", "en").slots
        assertEquals(1, corrected.rooms)

        val polish = parser.parse("Nie, nie dwa pokoje, tylko jeden pokoj.", "pl").slots
        assertEquals(1, polish.rooms)

        val reversed = parser.parse("Two rooms, not one room.", "en").slots
        assertEquals(2, reversed.rooms)
    }

    @Test
    fun `negated guest counts do not override a later correction`() {
        val adults = parser.parse("No, not two adults, three adults please.", "en").slots
        assertEquals(3, adults.adults)

        val polish = parser.parse("Nie, nie dwojga dorosłych, tylko trzech dorosłych.", "pl").slots
        assertEquals(3, polish.adults)

        val children = parser.parse("Not two children, one child please.", "en").slots
        assertEquals(1, children.children)
    }

    @Test
    fun `negated generic guest counts do not override a correction`() {
        assertEquals(3, parser.parse("No, not for 2 people, for 3 people please.", "en").slots.adults)
        assertEquals(3, parser.parse("Nie, nie dla 2 osób, dla 3 osób.", "pl").slots.adults)
    }

    @Test
    fun `negated night count does not override a later correction`() {
        val english = parser.parse("No, not three nights, make it four nights please.", "en").slots
        assertEquals(4, english.nights)

        val polish = parser.parse("Nie, nie trzy noce, tylko cztery noce prosze.", "pl").slots
        assertEquals(4, polish.nights)

        val reversed = parser.parse("Three nights, not four nights.", "en").slots
        assertEquals(3, reversed.nights)
    }

    @Test
    fun `negated date ranges do not override a later correction`() {
        val polish = parser.parse("Nie, nie od 12 do 15 lipca, tylko od 20 do 22 lipca.", "pl").slots
        assertEquals(LocalDate.of(2027, 7, 20), polish.checkIn)
        assertEquals(LocalDate.of(2027, 7, 22), polish.checkOut)
        assertEquals(2, polish.nights)

        val english = parser.parse("No, not from 12 to 15 July, from 20 to 22 July.", "en").slots
        assertEquals(LocalDate.of(2027, 7, 20), english.checkIn)
        assertEquals(LocalDate.of(2027, 7, 22), english.checkOut)
        assertEquals(2, english.nights)

        val reversed = parser.parse("From 12 to 15 July, not from 20 to 22 July.", "en").slots
        assertEquals(LocalDate.of(2027, 7, 12), reversed.checkIn)
        assertEquals(LocalDate.of(2027, 7, 15), reversed.checkOut)
        assertEquals(3, reversed.nights)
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
    fun `hyphen separated contact numbers are extracted`() {
        assertEquals("600100200", parser.parse("Telefon 600-100-200.", "pl").slots.phoneNumber)
        assertEquals("600100200", parser.parse("Phone 600-100-200.", "en").slots.phoneNumber)
        assertEquals("+48123456789", parser.parse("Phone +48-123-456-789.", "en").slots.phoneNumber)
        val withRooms = parser.parse("Phone 600-100-200, two rooms.", "en").slots
        assertEquals("600100200", withRooms.phoneNumber)
        assertEquals(2, withRooms.rooms)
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
    fun `polish instrumental collective numerals fill guest slots`() {
        val slots = parser.parse("Dwoje dorosłych z dwojgiem dzieci.", "pl").slots
        assertEquals(2, slots.adults)
        assertEquals(2, slots.children)
    }

    @Test
    fun `no kids is an explicit zero children answer`() {
        val noKids = parser.parse("Two adults, no kids.", "en").slots
        assertEquals(2, noKids.adults)
        assertEquals(0, noKids.children)

        val withoutKids = parser.parse("Two adults without kids.", "en").slots
        assertEquals(0, withoutKids.children)

        val polish = parser.parse("Dwoje dorosłych bez dziecka.", "pl").slots
        assertEquals(0, polish.children)
    }

    @Test
    fun `affirmative filler is not extracted as a guest name`() {
        assertNull(parser.parse("Yes, this is correct.", "en").slots.guestName)
        assertNull(parser.parse("Tak, jestem pewien.", "pl").slots.guestName)
        // Genuine name answers must still be captured.
        assertEquals("john smith", parser.parse("My name is John Smith.", "en").slots.guestName)
        assertEquals("jan kowalski", parser.parse("Nazywam się Jan Kowalski.", "pl").slots.guestName)
    }

    @Test
    fun `refusal filler is not treated as a guest name`() {
        val parsed = parser.parse("No, I am not sure.", "en")
        assertEquals(ConfirmationAnswer.NO, parsed.confirmation)
        assertNull(parsed.slots.guestName)
        assertFalse(parsed.slots.hasSlots())
    }

    @Test
    fun `want filler is not captured as a guest name`() {
        assertEquals(
            "jan",
            parser.parse("Nazywam się Jan, chcę pokój dwuosobowy.", "pl").slots.guestName,
        )
        assertEquals(
            "john",
            parser.parse("My name is John, I want a double room.", "en").slots.guestName,
        )
    }

    @Test
    fun `polish genitive twelve fills guest count and child age slots`() {
        assertEquals(12, parser.parse("Dla dwunastu osób.", "pl").slots.adults)
        assertEquals(
            listOf(12),
            parser.parse("Jedno dziecko w wieku dwunastu lat.", "pl").slots.childAges,
        )
    }

    @Test
    fun `polish inflected special requests are extracted`() {
        assertEquals(
            listOf("quiet room"),
            parser.parse("Potrzebuję cichego pokoju.", "pl").slots.specialRequests,
        )
        assertEquals(
            listOf("late check-in"),
            parser.parse("Chciałbym poźnego zameldowania.", "pl").slots.specialRequests,
        )
        assertEquals(
            listOf("quiet room"),
            parser.parse("I need a quiet room.", "en").slots.specialRequests,
        )
    }

    @Test
    fun `declined requests are captured for removal instead of addition`() {
        val english = parser.parse("No breakfast, please.", "en").slots
        assertEquals(emptyList<String>(), english.specialRequests)
        assertEquals(listOf("breakfast"), english.declinedSpecialRequests)

        val polish = parser.parse("Nie chce sniadania.", "pl").slots
        assertEquals(emptyList<String>(), polish.specialRequests)
        assertEquals(listOf("breakfast"), polish.declinedSpecialRequests)

        val mixed = parser.parse("No breakfast but parking please.", "en").slots
        assertEquals(listOf("parking"), mixed.specialRequests)
        assertEquals(listOf("breakfast"), mixed.declinedSpecialRequests)
    }

    @Test
    fun `a request after a declined request is still affirmed`() {
        val english = parser.parse("No breakfast, parking please.", "en").slots
        assertEquals(listOf("parking"), english.specialRequests)
        assertEquals(listOf("breakfast"), english.declinedSpecialRequests)

        val polish = parser.parse("Nie chce sniadania, parking prosze.", "pl").slots
        assertEquals(listOf("parking"), polish.specialRequests)
        assertEquals(listOf("breakfast"), polish.declinedSpecialRequests)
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
    fun `name capture does not absorb a following room type or request`() {
        val english = parser.parse("My name is John Smith, twin room please.", "en").slots
        assertEquals("john smith", english.guestName)
        assertEquals("twin", english.roomType)

        val polish = parser.parse("Nazywam się Anna Kowalska, apartament proszę.", "pl").slots
        assertEquals("anna kowalska", polish.guestName)
        assertEquals("suite", polish.roomType)

        val request = parser.parse("My name is John Smith, breakfast included.", "en").slots
        assertEquals("john smith", request.guestName)
        assertEquals(listOf("breakfast"), request.specialRequests)
    }

    @Test
    fun `name capture does not absorb a trailing thank you`() {
        assertEquals(
            "john smith",
            parser.parse("My name is John Smith, thank you.", "en").slots.guestName,
        )
        assertEquals(
            "anna kowalska",
            parser.parse("Nazywam się Anna Kowalska, dziękuję.", "pl").slots.guestName,
        )
    }

    @Test
    fun `detects language from diacritics and markers`() {
        assertEquals("pl", parser.parse("Chcę zarezerwować pokój.", "en").language)
        assertEquals("en", parser.parse("I would like to book a room.", "pl").language)
    }

    @Test
    fun `contracted negation is honored in guest count correction`() {
        val slots = parser.parse("No, I wouldn't want two adults, three adults please.", "en").slots
        assertEquals(3, slots.adults)
    }

    @Test
    fun `contracted negation is honored in night count correction`() {
        val slots = parser.parse("I wouldn't want three nights, four nights please.", "en").slots
        assertEquals(4, slots.nights)
    }

    @Test
    fun `room type correction without punctuation keeps corrected type`() {
        val slots = parser.parse("not twin double", "en").slots
        assertEquals("double", slots.roomType)
    }

    @Test
    fun `unicode digit dashes remain date separators`() {
        assertEquals(
            "przyjazd 12-05-2027.",
            TextNormalizer.normalize("Przyjazd 12\u201305\u20132027.", "pl"),
        )
        val slots = parser.parse("Przyjazd 12\u201305\u20132027.", "pl").slots
        assertEquals(LocalDate.of(2027, 5, 12), slots.checkIn)
    }

    @Test
    fun `polish instrumental collective numerals are parsed`() {
        assertEquals("z 3 dzieci", PolishNumberParser().normalize("z trojgiem dzieci"))
        assertEquals("z 4 dzieci", PolishNumberParser().normalize("z czworgiem dzieci"))
        assertEquals(3, parser.parse("Dwoje dorosłych z trojgiem dzieci.", "pl").slots.children)
    }

    @Test
    fun `english apartment is recognized as a suite`() {
        val slots = parser.parse("I would like an apartment.", "en").slots
        assertEquals("suite", slots.roomType)
        assertEquals(1, slots.rooms)
    }

    @Test
    fun `polish generic guest noun is recognized`() {
        assertEquals(2, parser.parse("Dla dwóch gości.", "pl").slots.adults)
    }

    @Test
    fun `polish dog noun is recognized as a pet request`() {
        assertEquals(
            listOf("pet-friendly room"),
            parser.parse("Mam psa.", "pl").slots.specialRequests,
        )
    }

    @Test
    fun `zamiast corrections are not treated as negations`() {
        assertEquals(3, parser.parse("Nie, nie dwojga dorosłych, zamiast trzech dorosłych.", "pl").slots.adults)
        assertEquals("double", parser.parse("Nie, nie blizniaczy, zamiast dwuosobowy.", "pl").slots.roomType)
        assertEquals(3, parser.parse("No, not two adults, instead of three adults please.", "en").slots.adults)
    }

    @Test
    fun `zamiast night count correction is kept`() {
        assertEquals(4, parser.parse("Nie, nie trzy noce, zamiast cztery noce.", "pl").slots.nights)
    }

    @Test
    fun `negated guest name is not kept`() {
        assertEquals("anna", parser.parse("My name is not John, it's Anna.", "en").slots.guestName)
    }

    @Test
    fun `negated phone number is not kept`() {
        assertEquals(
            "700100300",
            parser.parse("No, not 600 100 200, it's 700 100 300.", "en").slots.phoneNumber,
        )
    }

    @Test
    fun `negated child age is not kept`() {
        assertEquals(listOf(7), parser.parse("No, not aged five, aged seven.", "en").slots.childAges)
    }
}
