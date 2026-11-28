package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.ConversationPrompts
import com.voiceagent.mobile.parser.ValidationCode
import com.voiceagent.mobile.parser.ValidationIssue
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ConversationPromptsTest {
    private val session = BookingSession.empty("pl", "call_1", "600100200").copy(
        checkIn = LocalDate.of(2027, 7, 12),
        checkOut = LocalDate.of(2027, 7, 13),
        nights = 1,
        adults = 1,
        children = 1,
        rooms = 1,
        guestName = "jan kowalski",
        phoneNumber = "600100200",
    )

    @Test
    fun `readback uses singular forms for one night and one guest`() {
        assertTrue(
            ConversationPrompts.readback(session).contains(
                "1 noc, 1 dorosły, 1 dziecko, 1 pokój",
            ),
        )
        assertTrue(
            ConversationPrompts.readback(session.copy(language = "en")).contains(
                "1 night, 1 adult, 1 child, 1 room",
            ),
        )
    }

    @Test
    fun `readback uses Polish paucal and genitive forms`() {
        assertTrue(
            ConversationPrompts.readback(
                session.copy(nights = 2, adults = 2, children = 2, rooms = 2),
            ).contains("2 noce, 2 dorośli, 2 dzieci, 2 pokoje"),
        )
        assertTrue(
            ConversationPrompts.readback(
                session.copy(nights = 5, adults = 5, children = 5, rooms = 5),
            ).contains("5 nocy, 5 dorosłych, 5 dzieci, 5 pokoi"),
        )
    }

    @Test
    fun `readback includes collected child ages`() {
        val withAges = session.copy(childAges = listOf(5, 9))

        assertTrue(
            ConversationPrompts.readback(withAges).contains("wiek dzieci: 5, 9"),
        )
        assertTrue(
            ConversationPrompts.readback(withAges.copy(language = "en"))
                .contains("children's ages: 5, 9"),
        )
    }

    @Test
    fun `nights mismatch prompt localizes the night count`() {
        val one = ValidationIssue(ValidationCode.NIGHTS_MISMATCH, "1")
        assertTrue(ConversationPrompts.issue("pl", one).contains("1 noc."))
        assertTrue(ConversationPrompts.issue("en", one).contains("1 night."))

        val two = ValidationIssue(ValidationCode.NIGHTS_MISMATCH, "2")
        assertTrue(ConversationPrompts.issue("pl", two).contains("2 noce."))
        assertTrue(ConversationPrompts.issue("en", two).contains("2 nights."))

        val five = ValidationIssue(ValidationCode.NIGHTS_MISMATCH, "5")
        assertTrue(ConversationPrompts.issue("pl", five).contains("5 nocy."))
    }

    @Test
    fun `minimum stay prompt is grammatical in Polish`() {
        assertTrue(
            ConversationPrompts.issue("pl", ValidationIssue(ValidationCode.INVALID_NIGHTS))
                .contains("jedna noc"),
        )
    }
}
