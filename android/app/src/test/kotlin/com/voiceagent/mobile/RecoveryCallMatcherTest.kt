package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.recovery.CallRecoveryState
import com.voiceagent.mobile.recovery.RecoveryCallMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecoveryCallMatcherTest {
    private val now = 1_800_000_000_000L

    private fun saved(
        callId: String = "call_old",
        phoneNumber: String? = "+48123456789",
        direction: String = "incoming",
        updatedAt: Long = now - 1_000L,
    ) = CallRecoveryState(
        callId = callId,
        phoneNumber = phoneNumber,
        direction = direction,
        startedAt = now - 60_000L,
        session = BookingSession.empty("pl", callId, phoneNumber),
        updatedAt = updatedAt,
    )

    @Test
    fun `matching redelivered call reuses the saved call id`() {
        assertEquals(
            "call_old",
            RecoveryCallMatcher.preferredCallId(saved(), "48123456789", "incoming", now),
        )
    }

    @Test
    fun `different number or direction does not reuse the saved call id`() {
        assertNull(RecoveryCallMatcher.preferredCallId(saved(), "600100200", "incoming", now))
        assertNull(RecoveryCallMatcher.preferredCallId(saved(), "48123456789", "outgoing", now))
    }

    @Test
    fun `stale snapshot does not reuse the saved call id`() {
        val stale = saved(updatedAt = now - 31 * 60 * 1_000L)
        assertNull(RecoveryCallMatcher.preferredCallId(stale, "48123456789", "incoming", now))
    }

    @Test
    fun `overflowing or non-positive snapshot timestamp cannot be reused`() {
        // abs(Long.MIN_VALUE) is still Long.MIN_VALUE, so the raw age check would pass.
        assertNull(
            RecoveryCallMatcher.preferredCallId(
                saved(updatedAt = Long.MIN_VALUE),
                "48123456789",
                "incoming",
                now,
            ),
        )
        assertNull(
            RecoveryCallMatcher.preferredCallId(saved(updatedAt = -1L), "48123456789", "incoming", now),
        )
        assertNull(
            RecoveryCallMatcher.preferredCallId(saved(updatedAt = 0L), "48123456789", "incoming", now),
        )
    }

    @Test
    fun `snapshot without a call id cannot be reused`() {
        assertNull(
            RecoveryCallMatcher.preferredCallId(
                saved(callId = " "),
                "48123456789",
                "incoming",
                now,
            ),
        )
    }
}
