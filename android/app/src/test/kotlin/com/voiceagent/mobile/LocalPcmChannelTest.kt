package com.voiceagent.mobile

import com.voiceagent.mobile.audio.firstFailedWriteIndex
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalPcmChannelTest {
    @Test
    fun `first failed write index stops at failure and leaves the unwritten suffix`() {
        val frames = listOf("A1", "A2", "A3", "A4", "A5")
        val attempted = ArrayList<String>()

        val failedAt = firstFailedWriteIndex(frames.size) { index ->
            attempted += frames[index]
            frames[index] != "A3"
        }

        assertEquals(2, failedAt)
        // The failing frame was attempted but later frames were not: the loop short-circuits.
        assertEquals(listOf("A1", "A2", "A3"), attempted)
        assertEquals(listOf("A3", "A4", "A5"), frames.drop(failedAt))
    }

    @Test
    fun `first failed write index returns frame count when every write succeeds`() {
        assertEquals(3, firstFailedWriteIndex(3) { true })
        assertEquals(0, firstFailedWriteIndex(0) { error("no frames to write") })
    }
}
