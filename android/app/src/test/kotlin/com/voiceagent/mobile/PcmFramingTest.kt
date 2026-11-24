package com.voiceagent.mobile

import com.voiceagent.mobile.audio.AudioConstants
import com.voiceagent.mobile.audio.PcmFraming
import com.voiceagent.mobile.audio.encodeHandshake
import com.voiceagent.mobile.audio.handshakeAccepted
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class PcmFramingTest {
    @Test
    fun `round trips audio frames`() {
        val payload = ByteArray(AudioConstants.FRAME_BYTES) { (it % 251).toByte() }
        val buffer = ByteArrayOutputStream()
        PcmFraming.write(buffer, AudioConstants.TYPE_CALLER_PCM, payload)
        PcmFraming.write(buffer, AudioConstants.TYPE_HANDSHAKE, "token".toByteArray())

        val input = ByteArrayInputStream(buffer.toByteArray())
        val first = PcmFraming.read(input)!!
        assertEquals(AudioConstants.TYPE_CALLER_PCM, first.type)
        assertArrayEquals(payload, first.payload)
        val second = PcmFraming.read(input)!!
        assertEquals(AudioConstants.TYPE_HANDSHAKE, second.type)
        assertEquals("token", String(second.payload, Charsets.UTF_8))
        assertNull(PcmFraming.read(input))
    }

    @Test
    fun `handshake accepts only the matching token and call`() {
        val handshake = encodeHandshake("shared-token", "call-B")
        assertTrue(handshakeAccepted("shared-token", "call-B", handshake))
        // Call A's stale session must not authenticate against the channel installed for B.
        assertFalse(handshakeAccepted("shared-token", "call-A", handshake))
        assertFalse(handshakeAccepted("other-token", "call-B", handshake))
    }

    @Test
    fun `handshake rejects truncated and corrupt payloads`() {
        assertFalse(handshakeAccepted("token", "call", ByteArray(0)))
        assertFalse(handshakeAccepted("token", "call", ByteArray(3)))
        // A length field larger than the remaining payload must not read out of bounds.
        val corrupt = byteArrayOf(0x7F, -1, -1, -1, 1)
        assertFalse(handshakeAccepted("token", "call", corrupt))
        // The old token-only format is no longer a valid route-bound handshake.
        assertFalse(handshakeAccepted("token", "call", "token".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `handshake round trips through the frame framing`() {
        val payload = encodeHandshake("tok\nwith-newline", "call/with/slash")
        val buffer = ByteArrayOutputStream()
        PcmFraming.write(buffer, AudioConstants.TYPE_HANDSHAKE, payload)
        val frame = PcmFraming.read(ByteArrayInputStream(buffer.toByteArray()))!!
        assertEquals(AudioConstants.TYPE_HANDSHAKE, frame.type)
        assertTrue(handshakeAccepted("tok\nwith-newline", "call/with/slash", frame.payload))
    }

    @Test
    fun `frame constants match 16khz mono pcm 20ms`() {
        assertEquals(16_000, AudioConstants.SAMPLE_RATE)
        assertEquals(640, AudioConstants.FRAME_BYTES)
    }
}
