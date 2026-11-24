package com.voiceagent.mobile.telecom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CurrentCallSelectionTest {
    private data class FakeEntry(val callId: String, val label: String)

    private val entries = listOf(FakeEntry("call-A", "A"), FakeEntry("call-B", "B"))

    @Test
    fun `selects the current session call rather than the oldest registered call`() {
        val selected = CallRegistry.selectCurrentCall(
            entries = entries,
            currentCallId = "call-B",
            callIdOf = { it.callId },
        )

        assertEquals("B", selected?.label)
    }

    @Test
    fun `null current session selects nothing`() {
        assertNull(
            CallRegistry.selectCurrentCall(
                entries = entries,
                currentCallId = null,
                callIdOf = { it.callId },
            ),
        )
    }

    @Test
    fun `unknown current session selects nothing`() {
        assertNull(
            CallRegistry.selectCurrentCall(
                entries = entries,
                currentCallId = "call-missing",
                callIdOf = { it.callId },
            ),
        )
    }
}
