package com.voiceagent.mobile

import com.voiceagent.mobile.speech.VoskSttEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoskSttEngineTest {
    @Test
    fun `mergeTranscripts keeps both endpoint and post-reset speech`() {
        assertEquals(
            "hello world",
            VoskSttEngine.mergeTranscripts("hello", "world"),
        )
    }

    @Test
    fun `mergeTranscripts ignores blank segments`() {
        assertEquals("hello", VoskSttEngine.mergeTranscripts("hello", null))
        assertEquals("hello", VoskSttEngine.mergeTranscripts("hello", " "))
        assertEquals("world", VoskSttEngine.mergeTranscripts(null, "world"))
        assertNull(VoskSttEngine.mergeTranscripts(null, " "))
    }

    @Test
    fun `mergeTranscripts accumulates multiple endpoint finals`() {
        val firstEndpoint = VoskSttEngine.mergeTranscripts(null, "hello")
        val secondEndpoint = VoskSttEngine.mergeTranscripts(firstEndpoint, "there")
        val utteranceFinal = VoskSttEngine.mergeTranscripts(secondEndpoint, "friend")

        assertEquals("hello there friend", utteranceFinal)
    }

    @Test
    fun `transcriptTextOf reads vosk partial key`() {
        assertEquals("hello", VoskSttEngine.transcriptTextOf("""{"partial":"hello"}"""))
    }

    @Test
    fun `transcriptTextOf prefers text key`() {
        assertEquals("final", VoskSttEngine.transcriptTextOf("""{"text":"final"}"""))
        assertEquals("final", VoskSttEngine.transcriptTextOf("""{"text":"final","partial":"part"}"""))
    }

    @Test
    fun `transcriptTextOf ignores blank payloads`() {
        assertNull(VoskSttEngine.transcriptTextOf("""{"partial":" "}"""))
        assertNull(VoskSttEngine.transcriptTextOf("{}"))
        assertNull(VoskSttEngine.transcriptTextOf(null))
    }
}
