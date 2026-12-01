package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import com.voiceagent.mobile.conversation.BookingStateMachine
import com.voiceagent.mobile.conversation.ConversationPrompts
import com.voiceagent.mobile.parser.BookingTextParser
import com.voiceagent.mobile.parser.SlotValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BookingStateMachineTest {
    private val today = LocalDate.of(2027, 6, 30)
    private val machine = BookingStateMachine(
        parser = BookingTextParser { today },
        validator = SlotValidator { today },
    )

    @Test
    fun `full polish booking requires explicit confirmation`() {
        var session = BookingSession.empty("pl", "call_1", "600100200")
        val greeting = machine.begin(session)
        session = greeting.session
        assertEquals(BookingState.DATES, session.state)

        val details = machine.handle(
            session,
            "Chciałbym zarezerwować pokój od dwunastego do piętnastego lipca dla dwóch dorosłych osób.",
            "pl",
            0.9f,
        )
        session = details.session
        assertEquals(BookingState.GUEST_DETAILS, session.state)
        assertFalse(session.confirmed)

        val name = machine.handle(session, "Nazywam się Jan Kowalski.", "pl", 0.9f)
        session = name.session
        assertEquals(BookingState.CONFIRMATION, session.state)
        assertEquals("jan kowalski", session.guestName)
        assertFalse(session.confirmed)
        assertTrue(name.response.contains("potwierdz"))

        val correction = machine.handle(session, "Nie.", "pl", 0.9f)
        session = correction.session
        assertEquals(BookingState.DATES, session.state)
        assertFalse(session.confirmed)

        val changed = machine.handle(
            session,
            "Zmień daty na od dwudziestego do dwudziestego trzeciego lipca.",
            "pl",
            0.9f,
        )
        session = changed.session
        assertEquals(LocalDate.of(2027, 7, 20), session.checkIn)
        assertEquals(LocalDate.of(2027, 7, 23), session.checkOut)
        assertEquals(BookingState.CONFIRMATION, session.state)

        val confirmed = machine.handle(session, "Tak, potwierdzam.", "pl", 0.95f)
        session = confirmed.session
        assertEquals(BookingState.COMPLETED, session.state)
        assertTrue(session.confirmed)
        assertTrue(confirmed.ended)
    }

    @Test
    fun `affirmative confirmation filler is not treated as a name correction`() {
        val session = BookingSession.empty("en", "call_yes", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "john smith",
            phoneNumber = "600100200",
            extractionConfidence = 0.9f,
        )

        val english = machine.handle(session, "Yes, this is correct.", "en", 0.95f)
        assertEquals(BookingState.COMPLETED, english.session.state)
        assertTrue(english.session.confirmed)
        assertTrue(english.ended)
        assertEquals("john smith", english.session.guestName)

        val polish = machine.handle(session.copy(language = "pl"), "Tak, jestem pewien.", "pl", 0.95f)
        assertEquals(BookingState.COMPLETED, polish.session.state)
        assertTrue(polish.session.confirmed)
        assertTrue(polish.ended)
        assertEquals("john smith", polish.session.guestName)
    }

    @Test
    fun `out of range child age blocks progression to confirmation`() {
        val reply = machine.handle(
            BookingSession.empty("en", "call_age", "600100200"),
            "from July twelfth to July fifteenth, two adults, one child aged 18, name is Anna Smith, phone 600100200",
            "en",
            0.9f,
        )

        assertEquals(listOf(18), reply.session.childAges)
        assertEquals(BookingState.GUESTS_AND_ROOMS, reply.session.state)
        assertEquals("INVALID_CHILD_AGE", reply.session.lastError)
        assertFalse(reply.session.confirmed)
    }

    @Test
    fun `negated confirmation does not complete a valid booking`() {
        val session = BookingSession.empty("en", "call_2", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "jan kowalski",
            phoneNumber = "600100200",
        )

        val reply = machine.handle(session, "Not confirmed.", "en", 0.9f)

        assertEquals(BookingState.DATES, reply.session.state)
        assertFalse(reply.session.confirmed)
        assertFalse(reply.ended)
    }

    @Test
    fun `won't confirm does not complete a valid booking`() {
        val session = BookingSession.empty("en", "call_wont", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "jan kowalski",
            phoneNumber = "600100200",
        )

        val reply = machine.handle(session, "I won't confirm.", "en", 0.9f)

        assertEquals(BookingState.DATES, reply.session.state)
        assertFalse(reply.session.confirmed)
        assertFalse(reply.ended)
    }

    @Test
    fun `far future dates are not confirmed silently`() {
        val session = BookingSession.empty("en", "call_far", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(366),
            checkOut = today.plusDays(368),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "jan kowalski",
            extractionConfidence = 1f,
            sttConfidence = 0.9f,
        )

        val reply = machine.handle(session, "Yes", "en", 0.95f)

        assertFalse(reply.session.confirmed)
        assertFalse(reply.ended)
        assertEquals(BookingState.DATES, reply.session.state)
        assertEquals("TOO_FAR_IN_FUTURE", reply.session.lastError)
        assertTrue(reply.response.contains("far ahead"))
    }

    @Test
    fun `refusal phrased as cancel that stays in the booking flow`() {
        val session = BookingSession.empty("en", "call_5", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "anna smith",
            phoneNumber = "600100200",
        )

        val reply = machine.handle(session, "No, cancel that.", "en", 0.9f)

        assertEquals(BookingState.DATES, reply.session.state)
        assertFalse(reply.session.confirmed)
        assertFalse(reply.ended)
    }

    @Test
    fun `refusal with a correction marker returns to date collection`() {
        val session = BookingSession.empty("en", "call_6", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "anna smith",
            phoneNumber = "600100200",
        )

        val reply = machine.handle(session, "No, but I want to change the dates.", "en", 0.9f)

        assertEquals(BookingState.DATES, reply.session.state)
        assertFalse(reply.session.confirmed)
        assertFalse(reply.ended)
        assertTrue(reply.response.contains("which detail"))
    }

    @Test
    fun `not sure refusal does not become a name correction`() {
        val session = BookingSession.empty("en", "call_refusal", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "john smith",
            phoneNumber = "600100200",
        )

        val reply = machine.handle(session, "No, I am not sure.", "en", 0.95f)
        assertEquals(BookingState.DATES, reply.session.state)
        assertFalse(reply.session.confirmed)
        assertFalse(reply.ended)
        assertEquals("john smith", reply.session.guestName)
    }

    @Test
    fun `blank transcripts do not reopen a terminal session`() {
        val completed = BookingSession.empty("pl", "call_4", "600100200").copy(
            state = BookingState.COMPLETED,
            confirmed = true,
            attempts = 2,
        )
        val afterBlank = machine.handle(completed, "   ", "pl", 0.9f)
        assertEquals(BookingState.COMPLETED, afterBlank.session.state)
        assertTrue(afterBlank.session.confirmed)
        assertEquals(2, afterBlank.session.attempts)

        val takenOver = completed.copy(
            state = BookingState.HUMAN_TAKEOVER,
            confirmed = false,
            fallbackReason = "test",
        )
        val afterTakeoverBlank = machine.handle(takenOver, "", "pl")
        assertEquals(BookingState.HUMAN_TAKEOVER, afterTakeoverBlank.session.state)
        assertFalse(afterTakeoverBlank.session.confirmed)
    }

    @Test
    fun `progressive slot collection does not consume retry attempts`() {
        // Phone is deliberately absent: each turn fills different slots but validation still
        // reports a MISSING_* code. These are normal progress, not failed attempts.
        var session = machine.begin(BookingSession.empty("en", "call_progress")).session
        listOf(
            "from July twelfth to July fifteenth",
            "two adults",
            "my name is John Smith",
        ).forEach { text ->
            val reply = machine.handle(session, text, "en", 0.9f)
            session = reply.session
            assertFalse(reply.ended)
            assertEquals(0, session.attempts)
        }
        assertEquals(BookingState.GUEST_DETAILS, session.state)

        val phone = machine.handle(session, "phone 600 100 200", "en", 0.9f)
        session = phone.session
        assertFalse(phone.ended)
        assertEquals(BookingState.CONFIRMATION, session.state)
        assertEquals("600100200", session.phoneNumber)

        val confirmed = machine.handle(session, "yes", "en", 0.9f)
        assertEquals(BookingState.COMPLETED, confirmed.session.state)
        assertTrue(confirmed.session.confirmed)
    }

    @Test
    fun `repeated unrecognized utterances fall back to a human`() {
        var session = machine.begin(BookingSession.empty("en", "call_2", "600100200")).session
        repeat(2) {
            session = machine.handle(session, "blah blah", "en", 0.8f).session
            assertEquals(BookingState.DATES, session.state)
        }
        val fallback = machine.handle(session, "still nothing", "en", 0.8f)
        assertEquals(BookingState.HUMAN_TAKEOVER, fallback.session.state)
        assertTrue(fallback.ended)
        assertFalse(fallback.session.confirmed)
    }

    @Test
    fun `repeated invalid adult counts fall back to a human`() {
        val base = BookingSession.empty("en", "call_invalid", "600100200").copy(
            state = BookingState.GUESTS_AND_ROOMS,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            children = 0,
            rooms = 1,
            guestName = "anna smith",
            phoneNumber = "600100200",
            adults = 0,
        )
        var session = base
        repeat(2) {
            val reply = machine.handle(session, "0 adults", "en", 0.9f)
            session = reply.session
            assertEquals(BookingState.GUESTS_AND_ROOMS, session.state)
            assertFalse(session.confirmed)
        }
        val fallback = machine.handle(session, "0 adults", "en", 0.9f)
        assertEquals(BookingState.HUMAN_TAKEOVER, fallback.session.state)
        assertTrue(fallback.ended)
        assertFalse(fallback.session.confirmed)
    }

    @Test
    fun `valid correction after an invalid detail resets attempts`() {
        val base = BookingSession.empty("en", "call_correct", "600100200").copy(
            state = BookingState.GUESTS_AND_ROOMS,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            children = 0,
            rooms = 1,
            guestName = "anna smith",
            phoneNumber = "600100200",
            adults = 0,
        )
        val invalid = machine.handle(base, "0 adults", "en", 0.9f)
        assertEquals(1, invalid.session.attempts)

        val corrected = machine.handle(invalid.session, "2 adults", "en", 0.9f)
        assertEquals(BookingState.CONFIRMATION, corrected.session.state)
        assertEquals(0, corrected.session.attempts)

        val confirmed = machine.handle(corrected.session, "Yes", "en", 0.95f)
        assertEquals(BookingState.COMPLETED, confirmed.session.state)
        assertTrue(confirmed.session.confirmed)
    }

    @Test
    fun `unsupported intent takes over safely`() {
        val session = machine.begin(BookingSession.empty("pl", "call_3", "600100200")).session
        val result = machine.handle(session, "Anuluj rezerwację.", "pl", 0.9f)
        assertEquals(BookingState.HUMAN_TAKEOVER, result.session.state)
        assertTrue(result.ended)
    }

    @Test
    fun `stt and extraction confidence stay separate`() {
        val session = BookingSession.empty("pl").copy(
            extractionConfidence = 0.9f,
            sttConfidence = 0.3f,
        )
        assertEquals(0.3f, session.confidence, 0.0001f)
    }

    @Test
    fun `conflicting adult counts route to guests and rooms`() {
        var session = BookingSession.empty("en", "call_4", "600100200")
        session = machine.begin(session).session
        session = machine.handle(session, "check in tomorrow for 2 nights", "en", 0.9f).session
        session = session.copy(
            guestName = "jan kowalski",
            phoneNumber = "600100200",
        )
        session = machine.handle(session, "2 adults 3 adults, 1 room, double", "en", 0.9f).session

        assertEquals(BookingState.GUESTS_AND_ROOMS, session.state)
        assertEquals("CONTRADICTORY_INFORMATION", session.lastError)
    }

    @Test
    fun `repeated low confidence slot updates escalate to human takeover`() {
        var session = BookingSession.empty("en", "call_lc", "600100200").copy(
            state = BookingState.GUEST_DETAILS,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "double",
            guestName = "john smith",
            phoneNumber = "600100200",
            extractionConfidence = 0.9f,
            sttConfidence = 0.9f,
        )

        repeat(2) { index ->
            val reply = machine.handle(session, "2 adults 1 room", "en", 0.3f)
            session = reply.session
            assertEquals("attempt ${index + 1} should not take over", BookingState.GUEST_DETAILS, session.state)
            assertFalse(reply.ended)
        }

        val takeover = machine.handle(session, "2 adults 1 room", "en", 0.3f)
        assertEquals(BookingState.HUMAN_TAKEOVER, takeover.session.state)
        assertTrue(takeover.ended)
        assertFalse(takeover.session.confirmed)
    }

    @Test
    fun `guest details retry asks only for the missing field`() {
        val base = BookingSession.empty("en", "call_prompt").copy(
            state = BookingState.GUEST_DETAILS,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "double",
            guestName = "john smith",
            phoneNumber = null,
        )

        val phoneOnly = machine.handle(base, "hmm", "en", 0.9f)
        assertEquals(listOf(ConversationPrompts.askPhone("en")), phoneOnly.prompts)

        val nameOnly = machine.handle(
            base.copy(guestName = null, phoneNumber = "600100200"),
            "hmm",
            "en",
            0.9f,
        )
        assertEquals(listOf(ConversationPrompts.askGuestName("en")), nameOnly.prompts)
    }

    @Test
    fun `blank transcript in guest details asks only for the missing field`() {
        val session = BookingSession.empty("en", "call_blank_prompt").copy(
            state = BookingState.GUEST_DETAILS,
            guestName = "john smith",
            phoneNumber = null,
        )

        val reply = machine.handle(session, "   ", "en", 0.9f)

        assertEquals(listOf(ConversationPrompts.askPhone("en")), reply.prompts)
    }

    @Test
    fun `invalid caller id phone is re-asked after invalid phone retry`() {
        var session = BookingSession.empty("en", "call_bad_phone", "12345")

        val details = machine.handle(
            session,
            "from July 12 to July 15, two adults, name is John Smith",
            "en",
            0.9f,
        )
        session = details.session
        assertEquals(BookingState.GUEST_DETAILS, session.state)
        assertEquals("INVALID_PHONE", session.lastError)
        assertEquals("john smith", session.guestName)

        val retry = machine.handle(session, "hmm", "en", 0.9f)

        assertEquals(listOf(ConversationPrompts.askPhone("en")), retry.prompts)
    }

    @Test
    fun `composite replies list individually catalogued prompts`() {
        val begin = machine.begin(BookingSession.empty("en", "call_1", "600100200"))
        assertEquals(2, begin.prompts.size)
        assertEquals(begin.prompts.joinToString(" "), begin.response)

        val guestDetails = BookingSession.empty("en", "call_1")
            .copy(state = BookingState.GUEST_DETAILS)
        val reply = machine.handle(guestDetails, "hmm", "en", 0.9f)
        assertEquals(2, reply.prompts.size)
        assertEquals(reply.prompts.joinToString(" "), reply.response)
    }

    @Test
    fun `affirmative with a cancelled detail does not end the call`() {
        val session = BookingSession.empty("en", "call_cancel_detail", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "jan kowalski",
            phoneNumber = "600100200",
            specialRequests = listOf("breakfast"),
        )

        val reply = machine.handle(session, "Yes, but cancel the breakfast.", "en", 0.9f)

        assertFalse(reply.ended)
        assertFalse(reply.session.state == BookingState.HUMAN_TAKEOVER)
        assertFalse(reply.session.confirmed)
    }

    @Test
    fun `low confidence confirmation does not finalize booking`() {
        var session = BookingSession.empty("en", "call_lc_confirm", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "double",
            guestName = "john smith",
            phoneNumber = "600100200",
            extractionConfidence = 0.9f,
            sttConfidence = 0.9f,
        )

        repeat(2) { index ->
            val reply = machine.handle(session, "Yes", "en", 0.1f)
            session = reply.session
            assertEquals("attempt ${index + 1} should not finalize", BookingState.CONFIRMATION, session.state)
            assertFalse(session.confirmed)
            assertFalse(reply.ended)
        }

        val takeover = machine.handle(session, "Yes", "en", 0.1f)
        assertEquals(BookingState.HUMAN_TAKEOVER, takeover.session.state)
        assertFalse(takeover.session.confirmed)
        assertTrue(takeover.ended)
    }

    @Test
    fun `zero confidence confirmation does not finalize booking`() {
        var session = BookingSession.empty("en", "call_zero_conf", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            guestName = "john smith",
            phoneNumber = "600100200",
            extractionConfidence = 0.9f,
            sttConfidence = 0.9f,
        )

        repeat(2) {
            val reply = machine.handle(session, "Yes", "en", 0.0f)
            session = reply.session
            assertEquals(BookingState.CONFIRMATION, session.state)
            assertFalse(session.confirmed)
            assertFalse(reply.ended)
        }

        val takeover = machine.handle(session, "Yes", "en", 0.0f)
        assertEquals(BookingState.HUMAN_TAKEOVER, takeover.session.state)
        assertFalse(takeover.session.confirmed)
        assertTrue(takeover.ended)
    }
}
