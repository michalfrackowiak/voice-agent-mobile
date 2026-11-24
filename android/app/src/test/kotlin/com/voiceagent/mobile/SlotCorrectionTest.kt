package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.ConversationPrompts
import com.voiceagent.mobile.parser.BookingIntent
import com.voiceagent.mobile.parser.BookingSessionUpdater
import com.voiceagent.mobile.parser.BookingSlots
import com.voiceagent.mobile.parser.ConfirmationAnswer
import com.voiceagent.mobile.parser.ParsedUtterance
import com.voiceagent.mobile.parser.SlotValidator
import com.voiceagent.mobile.parser.ValidationCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `reducing the child count clears ages from the previous count`() {
        val session = BookingSession.empty("pl").copy(children = 2, childAges = listOf(5, 7))
        val result = updater.apply(session, utterance(BookingSlots(children = 0)), 0.9f)
        assertEquals(0, result.children)
        assertTrue(result.childAges.isEmpty())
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
