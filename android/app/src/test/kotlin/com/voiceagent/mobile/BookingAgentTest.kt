package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingAgent
import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import com.voiceagent.mobile.conversation.ConversationPrompts
import com.voiceagent.mobile.telecom.LocalCallSessionManager
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BookingAgentTest {
    @Test
    fun `runtime retry limit change keeps the active call`() {
        val inFlight = BookingSession.empty("en", "call_1", "600100200").copy(
            state = BookingState.DATES,
            attempts = 1,
        )
        val agent = BookingAgent({ "en" }, { "600100200" })
        agent.restoreSession(inFlight)

        agent.setMaxAttempts(2)
        agent.onEvent(VoiceAgentEvent.TranscriptReceived("   ", "en"))

        assertEquals("call_1", agent.session.callId)
        assertEquals(BookingState.HUMAN_TAKEOVER, agent.session.state)
    }

    @Test
    fun `call can still be confirmed after runtime retry limit change`() {
        val today = LocalDate.now()
        val inFlight = BookingSession.empty("en", "call_1", "600100200").copy(
            state = BookingState.CONFIRMATION,
            checkIn = today.plusDays(7),
            checkOut = today.plusDays(9),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "double",
            guestName = "Anna Smith",
            phoneNumber = "600100200",
        )
        val agent = BookingAgent({ "en" }, { "600100200" })
        agent.restoreSession(inFlight)

        agent.setMaxAttempts(5)
        agent.onEvent(VoiceAgentEvent.TranscriptReceived("yes", "en"))

        assertEquals("call_1", agent.session.callId)
        assertEquals(BookingState.COMPLETED, agent.session.state)
        assertTrue(agent.session.confirmed)
    }

    @Test
    fun `late transcript after call ended is ignored`() {
        val agent = BookingAgent({ "en" }, { "600100200" })

        agent.onEvent(VoiceAgentEvent.CallStarted)
        agent.onEvent(VoiceAgentEvent.CallEnded)
        agent.onEvent(VoiceAgentEvent.TranscriptReceived("I want to book a room", "en"))

        assertEquals(null, agent.lastResponse)
        assertEquals(BookingState.GREETING, agent.session.state)
    }

    @Test
    fun `call started emits greeting and date question as separate prompts`() {
        LocalCallSessionManager.current?.callId?.let { LocalCallSessionManager.onCallRemoved(it) }
        val received = mutableListOf<VoiceAgentEvent>()
        val listener = VoiceAgentEventBus.Listener { received += it }
        VoiceAgentEventBus.subscribe(listener)
        val agent = BookingAgent({ "en" }, { "600100200" })
        try {
            LocalCallSessionManager.onCallAdded(
                "call-split", "+48111111111", "incoming", recovered = false,
            )
            agent.onEvent(VoiceAgentEvent.CallStarted)

            val spoken = received.filterIsInstance<VoiceAgentEvent.ResponseGenerated>().map { it.text }
            assertEquals(
                listOf(ConversationPrompts.greeting("en"), ConversationPrompts.askDates("en")),
                spoken,
            )
            // Persistence and recovery still see the combined turn text.
            assertEquals(spoken.joinToString(" "), agent.lastResponse)
            assertEquals(BookingState.DATES, agent.session.state)
        } finally {
            VoiceAgentEventBus.unsubscribe(listener)
            LocalCallSessionManager.onCallRemoved("call-split")
        }
    }

    @Test
    fun `recovered call keeps restored session when displacing previous call`() {
        LocalCallSessionManager.current?.callId?.let { LocalCallSessionManager.onCallRemoved(it) }
        val agent = BookingAgent(languageProvider = { "en" }, callerNumberProvider = { "600100200" })
        agent.attach()
        try {
            LocalCallSessionManager.onCallAdded("A", "+48111111111", "incoming", recovered = false)
            val restored = BookingSession.empty("en", callId = "B", phoneNumber = "+48222222222")
                .copy(state = BookingState.GUEST_DETAILS, guestName = "Jan")

            LocalCallSessionManager.onCallAdded("B", "+48222222222", "incoming", recovered = true)
            agent.restoreSession(restored)
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallRecovered("B"))

            assertEquals("Jan", agent.session.guestName)
            assertEquals(BookingState.GUEST_DETAILS, agent.session.state)
            assertEquals("B", agent.session.callId)
        } finally {
            agent.detach()
            LocalCallSessionManager.onCallRemoved("B")
        }
    }
}
