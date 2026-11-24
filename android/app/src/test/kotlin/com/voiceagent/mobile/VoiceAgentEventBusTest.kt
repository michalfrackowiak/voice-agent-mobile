package com.voiceagent.mobile

import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceAgentEventBusTest {
    @Test
    fun `events reach subscribers and unsubscribe stops delivery`() {
        val received = mutableListOf<VoiceAgentEvent>()
        val listener = VoiceAgentEventBus.Listener { received.add(it) }

        VoiceAgentEventBus.subscribe(listener)
        VoiceAgentEventBus.emit(VoiceAgentEvent.CallStarted)
        VoiceAgentEventBus.emit(VoiceAgentEvent.TranscriptReceived(" twelve July ", "en"))
        VoiceAgentEventBus.unsubscribe(listener)
        VoiceAgentEventBus.emit(VoiceAgentEvent.CallEnded)

        assertEquals(2, received.size)
        assertEquals(VoiceAgentEvent.CallStarted, received[0])
        assertEquals("en", (received[1] as VoiceAgentEvent.TranscriptReceived).language)
    }

    @Test
    fun `moveToEnd keeps listener subscribed and moves it last`() {
        val seen = mutableListOf<String>()
        val a = VoiceAgentEventBus.Listener { seen += "a" }
        val b = VoiceAgentEventBus.Listener { seen += "b" }
        try {
            VoiceAgentEventBus.subscribe(a)
            VoiceAgentEventBus.subscribe(b)

            VoiceAgentEventBus.moveToEnd(a)
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallEnded)

            assertEquals(listOf("b", "a"), seen)
        } finally {
            VoiceAgentEventBus.unsubscribe(a)
            VoiceAgentEventBus.unsubscribe(b)
        }
    }

    @Test
    fun `moveToEnd does not subscribe missing listener`() {
        val seen = mutableListOf<String>()
        val missing = VoiceAgentEventBus.Listener { seen += "missing" }
        try {
            VoiceAgentEventBus.moveToEnd(missing)
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallEnded)
            assertEquals(emptyList<String>(), seen)
        } finally {
            VoiceAgentEventBus.unsubscribe(missing)
        }
    }

    @Test
    fun `replaceAndOrder swaps tts and keeps it before booking agent for nested replies`() {
        val seen = mutableListOf<String>()
        val oldTts = VoiceAgentEventBus.Listener { seen += "old" }
        val newTts = VoiceAgentEventBus.Listener { seen += "new" }
        val agent = VoiceAgentEventBus.Listener { event ->
            seen += "agent"
            if (event == VoiceAgentEvent.CallStarted) {
                VoiceAgentEventBus.emit(VoiceAgentEvent.ResponseGenerated("hello"))
            }
        }
        try {
            VoiceAgentEventBus.subscribe(oldTts)
            VoiceAgentEventBus.subscribe(agent)

            VoiceAgentEventBus.replaceAndOrder(oldTts, newTts, agent)
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallStarted)

            assertEquals(listOf("new", "agent", "new", "agent"), seen)
        } finally {
            VoiceAgentEventBus.unsubscribe(oldTts)
            VoiceAgentEventBus.unsubscribe(newTts)
            VoiceAgentEventBus.unsubscribe(agent)
        }
    }
}
