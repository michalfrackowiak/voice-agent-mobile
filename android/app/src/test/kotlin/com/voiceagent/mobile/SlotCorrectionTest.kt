package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.ConversationPrompts
import com.voiceagent.mobile.parser.BookingIntent
import com.voiceagent.mobile.parser.BookingSessionUpdater
import com.voiceagent.mobile.parser.BookingTextParser
import com.voiceagent.mobile.parser.BookingSlots
import com.voiceagent.mobile.parser.ConfirmationAnswer
import com.voiceagent.mobile.parser.ParsedUtterance
import com.voiceagent.mobile.parser.SlotValidator
import com.voiceagent.mobile.parser.ValidationCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SlotCorrectionTest {
    private val updater = BookingSessionUpdater()

    private fun utterance(slots: BookingSlots) = ParsedUtterance(
        language = "pl",
        normalizedText = "",
        slots = slots,
        intent = BookingIntent.CHANGE,
        confirmation = ConfirmationAnswer.UNKNOWN,
    )

    @Test
    fun `corrected child ages replace the old ones`() {
        val session = BookingSession.empty("pl").copy(children = 1, childAges = listOf(5))
        val result = updater.apply(session, utterance(BookingSlots(childAges = listOf(7))), 0.9f)
        assertEquals(listOf(7), result.childAges)
    }

    @Test
    fun `corrected requests replace the old ones without touching other fields`() {
        val session = BookingSession.empty("pl").copy(
            children = 1,
            childAges = listOf(5),
            specialRequests = listOf("late check-in"),
        )
        val result = updater.apply(
            session,
            utterance(BookingSlots(specialRequests = listOf("quiet room"))),
            0.9f,
        )
        assertEquals(listOf("quiet room"), result.specialRequests)
        assertEquals(listOf(5), result.childAges)
    }

    @Test
    fun `declined special requests are removed without touching other fields`() {
        val session = BookingSession.empty("pl").copy(
            children = 1,
            childAges = listOf(5),
            specialRequests = listOf("breakfast", "parking"),
        )
        val result = updater.apply(
            session,
            utterance(BookingSlots(declinedSpecialRequests = listOf("breakfast"))),
            0.9f,
        )
        assertEquals(listOf("parking"), result.specialRequests)
        assertEquals(listOf(5), result.childAges)
    }

    @Test
    fun `mixed declined and affirmed requests keep unrelated saved requests`() {
        val parser = BookingTextParser { LocalDate.of(2027, 6, 30) }
        val utterance = parser.parse("No breakfast, quiet room please", "en")
        assertEquals(listOf("quiet room"), utterance.slots.specialRequests)
        assertEquals(listOf("breakfast"), utterance.slots.declinedSpecialRequests)

        val session = BookingSession.empty("en").copy(
            specialRequests = listOf("breakfast", "parking"),
        )
        val result = updater.apply(session, utterance, 0.9f)
        assertEquals(listOf("parking", "quiet room"), result.specialRequests)
    }

    @Test
    fun `adult-only correction keeps previously confirmed children and ages`() {
        val parser = BookingTextParser { LocalDate.of(2027, 6, 30) }
        val session = BookingSession.empty("en").copy(
            adults = 2,
            children = 1,
            childAges = listOf(5),
            rooms = 1,
        )

        val implicitZero = parser.parse("three adults", "en")
        val corrected = updater.apply(session, implicitZero, 0.9f)
        assertEquals(3, corrected.adults)
        assertEquals(1, corrected.children)
        assertEquals(listOf(5), corrected.childAges)

        // The implicit zero still fills a fresh session's missing child slot.
        val fresh = updater.apply(BookingSession.empty("en"), implicitZero, 0.9f)
        assertEquals(0, fresh.children)

        // An explicit "no children" remains a real correction.
        val explicit = updater.apply(session, parser.parse("three adults, no children", "en"), 0.9f)
        assertEquals(0, explicit.children)
        assertTrue(explicit.childAges.isEmpty())
    }

    @Test
    fun `room type only correction keeps previously confirmed room count`() {
        val parser = BookingTextParser { LocalDate.of(2027, 6, 30) }
        val session = BookingSession.empty("en").copy(
            adults = 2,
            children = 0,
            rooms = 2,
            roomType = "double",
        )

        val typeOnly = parser.parse("actually, make it a twin room", "en")
        val corrected = updater.apply(session, typeOnly, 0.9f)
        assertEquals("twin", corrected.roomType)
        assertEquals(2, corrected.rooms)

        // An explicit count remains a real correction.
        val explicit = updater.apply(session, parser.parse("make it two twin rooms", "en"), 0.9f)
        assertEquals("twin", explicit.roomType)
        assertEquals(2, explicit.rooms)

        // The implicit single-room default still fills a fresh session's missing count.
        val fresh = updater.apply(BookingSession.empty("en"), typeOnly, 0.9f)
        assertEquals(1, fresh.rooms)
    }

    @Test
    fun `reducing the child count clears ages from the previous count`() {
        val session = BookingSession.empty("pl").copy(children = 2, childAges = listOf(5, 7))
        val result = updater.apply(session, utterance(BookingSlots(children = 0)), 0.9f)
        assertEquals(0, result.children)
        assertTrue(result.childAges.isEmpty())
    }

    @Test
    fun `partial date corrections keep the stay length consistent`() {
        val parser = BookingTextParser { LocalDate.of(2027, 6, 30) }
        val session = BookingSession.empty("en").copy(
            checkIn = LocalDate.of(2027, 7, 12),
            checkOut = LocalDate.of(2027, 7, 15),
            nights = 3,
        )

        val nights = updater.apply(session, parser.parse("make it four nights", "en"), 0.9f)
        assertEquals(4, nights.nights)
        assertEquals(LocalDate.of(2027, 7, 16), nights.checkOut)

        val checkout = updater.apply(
            session,
            utterance(BookingSlots(checkOut = LocalDate.of(2027, 7, 20))),
            0.9f,
        )
        assertEquals(LocalDate.of(2027, 7, 20), checkout.checkOut)
        assertEquals(8, checkout.nights)
    }

    @Test
    fun `more ages than children fails validation`() {
        val session = BookingSession.empty("pl").copy(children = 1, childAges = listOf(5, 7))
        val errors = SlotValidator().validate(session).errors
        val issue = errors.first { it.code == ValidationCode.INVALID_CHILD_AGE }
        assertTrue(ConversationPrompts.issue("en", issue).contains("does not match"))
        assertTrue(ConversationPrompts.issue("pl", issue).contains("nie zgadza"))
    }
}
