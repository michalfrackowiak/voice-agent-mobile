package com.voiceagent.mobile

import com.voiceagent.mobile.telecom.LocalCallSessionManager
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import com.voiceagent.mobile.telecom.shouldSyncAudioForCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalCallSessionManagerTest {
    @Test
    fun `duplicate add for current call does not emit another CallStarted`() {
        LocalCallSessionManager.current?.callId?.let { LocalCallSessionManager.onCallRemoved(it) }
        val received = mutableListOf<VoiceAgentEvent>()
        val listener = VoiceAgentEventBus.Listener { received += it }
        VoiceAgentEventBus.subscribe(listener)
        try {
            LocalCallSessionManager.onCallAdded("call-1", "+48123456789", "incoming", recovered = false)
            val session = LocalCallSessionManager.current
            LocalCallSessionManager.onCallAdded("call-1", "+48123456789", "incoming", recovered = false)

            assertEquals(1, received.count { it == VoiceAgentEvent.CallStarted })
            assertSame(session, LocalCallSessionManager.current)
        } finally {
            VoiceAgentEventBus.unsubscribe(listener)
            LocalCallSessionManager.onCallRemoved("call-1")
        }
    }

    @Test
    fun `only the current call may sync audio from a telecom state callback`() {
        assertTrue(shouldSyncAudioForCall("call-B", "call-B"))
    }

    @Test
    fun `a displaced call state callback must not steal the current call audio route`() {
        assertFalse(shouldSyncAudioForCall("call-B", "call-A"))
    }

    @Test
    fun `a state callback with no current session must not route audio`() {
        assertFalse(shouldSyncAudioForCall(null, "call-A"))
    }
}
