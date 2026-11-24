package com.voiceagent.mobile

import com.voiceagent.mobile.audio.AudioConstants
import com.voiceagent.mobile.audio.PendingPcmBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingPcmBufferTest {
    @Test
    fun `drains buffered agent pcm in order`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        val first = byteArrayOf(1, 2)
        val second = byteArrayOf(3, 4)

        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, first)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, second)

        val drained = buffer.drain("call-1")
        assertEquals(2, drained.size)
        assertEquals(AudioConstants.TYPE_AGENT_PCM, drained[0].type)
        assertArrayEquals(first, drained[0].payload)
        assertArrayEquals(second, drained[1].payload)
        assertTrue(buffer.drain("call-1").isEmpty())
    }

    @Test
    fun `clear replaces buffered pcm`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(1))
        buffer.enqueue("call-1", AudioConstants.TYPE_CLEAR, ByteArray(0))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(2))

        val drained = buffer.drain("call-1")
        assertEquals(2, drained.size)
        assertEquals(AudioConstants.TYPE_CLEAR, drained[0].type)
        assertEquals(AudioConstants.TYPE_AGENT_PCM, drained[1].type)
        assertArrayEquals(byteArrayOf(2), drained[1].payload)
    }

    @Test
    fun `drops newest pcm when saturated`() {
        val buffer = PendingPcmBuffer(maxFrames = 2)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(1))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(2))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(3))

        val drained = buffer.drain("call-1")
        assertEquals(2, drained.size)
        assertArrayEquals(byteArrayOf(1), drained[0].payload)
        assertArrayEquals(byteArrayOf(2), drained[1].payload)
    }

    @Test
    fun `keeps same-call greeting across a channel restart`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(7))

        // LocalPcmChannel.start() retains the starting call's frames when it resets the channel.
        buffer.retain("call-1")

        val drained = buffer.drain("call-1")
        assertEquals(1, drained.size)
        assertArrayEquals(byteArrayOf(7), drained[0].payload)
    }

    @Test
    fun `new call discards frames queued for a displaced call`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(1))
        buffer.enqueue("call-2", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(2))

        assertTrue(buffer.drain("call-1").isEmpty())
        val drained = buffer.drain("call-2")
        assertEquals(1, drained.size)
        assertArrayEquals(byteArrayOf(2), drained[0].payload)
    }

    @Test
    fun `stale call stop and clear do not wipe a newer call greeting`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        buffer.enqueue("call-2", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(9))

        buffer.clear("call-1") // queued stop() from the displaced call
        buffer.retain("call-2") // start() for the new call

        val drained = buffer.drain("call-2")
        assertEquals(1, drained.size)
        assertArrayEquals(byteArrayOf(9), drained[0].payload)
    }

    @Test
    fun `default capacity retains a full first prompt`() {
        val buffer = PendingPcmBuffer()
        val payloads = (0 until 600).map { byteArrayOf(it.toByte()) } // ~12 s at 20 ms/frame

        payloads.forEach { buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, it) }

        val drained = buffer.drain("call-1")
        assertEquals(600, drained.size)
        assertArrayEquals(payloads.first(), drained.first().payload)
        assertArrayEquals(payloads.last(), drained.last().payload)
    }

    @Test
    fun `recovery detach preserves greeting and later frames for the same call`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(1))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(2))

        // detachForRecovery() retains instead of clearing and does not tombstone the call.
        buffer.retain("call-1")
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(3))

        // The next successful handshake flushes everything in order, not just post-recovery audio.
        val drained = buffer.drain("call-1")
        assertEquals(3, drained.size)
        assertArrayEquals(byteArrayOf(1), drained[0].payload)
        assertArrayEquals(byteArrayOf(2), drained[1].payload)
        assertArrayEquals(byteArrayOf(3), drained[2].payload)
    }

    @Test
    fun `start failure cleanup retains buffered greeting for recoverable call`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(1))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(2))

        // LocalPcmChannel.start() failure must not tombstone/clear: route() schedules recovery
        // and the greeting queued before handshake must survive like detachForRecovery().
        buffer.retain("call-1")
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(3))

        val drained = buffer.drain("call-1")
        assertEquals(3, drained.size)
        assertArrayEquals(byteArrayOf(1), drained[0].payload)
        assertArrayEquals(byteArrayOf(2), drained[1].payload)
        assertArrayEquals(byteArrayOf(3), drained[2].payload)
    }

    @Test
    fun `restoreFront requeues drained frames in original order`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(1))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(2))
        val drained = buffer.drain("call-1")

        buffer.restoreFront("call-1", drained)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(3))

        val redrained = buffer.drain("call-1")
        assertEquals(3, redrained.size)
        assertArrayEquals(byteArrayOf(1), redrained[0].payload)
        assertArrayEquals(byteArrayOf(2), redrained[1].payload)
        assertArrayEquals(byteArrayOf(3), redrained[2].payload)
    }

    @Test
    fun `restoreFront of unwritten suffix replays only frames after a partial flush`() {
        val buffer = PendingPcmBuffer(maxFrames = 8)
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(1))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(2))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(3))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(4))
        val drained = buffer.drain("call-1")

        // Frame 1 and 2 were already delivered before the write failed; retain only 3 and 4.
        buffer.restoreFront("call-1", drained.drop(2))
        buffer.enqueue("call-1", AudioConstants.TYPE_AGENT_PCM, byteArrayOf(5))

        val redrained = buffer.drain("call-1")
        assertEquals(3, redrained.size)
        assertArrayEquals(byteArrayOf(3), redrained[0].payload)
        assertArrayEquals(byteArrayOf(4), redrained[1].payload)
        assertArrayEquals(byteArrayOf(5), redrained[2].payload)
    }
}
