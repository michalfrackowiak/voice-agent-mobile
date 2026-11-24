package com.voiceagent.mobile

import com.voiceagent.mobile.audio.AudioConstants
import com.voiceagent.mobile.audio.VoiceActivityDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch

class VoiceActivityDetectorTest {
    private fun frame(amplitude: Int): ByteArray = ByteArray(AudioConstants.FRAME_BYTES).also {
        for (i in it.indices step 2) {
            it[i] = (amplitude and 0xFF).toByte()
            it[i + 1] = ((amplitude shr 8) and 0xFF).toByte()
        }
    }

    @Test
    fun `detects speech start and end with hangover`() {
        val vad = VoiceActivityDetector(thresholdDb = -40f, minSpeechFrames = 2, hangoverFrames = 3)
        val quiet = frame(10)
        val loud = frame(8_000)

        assertEquals(emptyList<VoiceActivityDetector.Event>(), vad.accept(quiet))
        assertEquals(emptyList<VoiceActivityDetector.Event>(), vad.accept(loud)) // debounce: 1 of 2
        assertEquals(listOf(VoiceActivityDetector.Event.SpeechStarted), vad.accept(loud))
        assertEquals(emptyList<VoiceActivityDetector.Event>(), vad.accept(quiet))
        assertEquals(emptyList<VoiceActivityDetector.Event>(), vad.accept(quiet))
        assertEquals(listOf(VoiceActivityDetector.Event.SpeechEnded), vad.accept(quiet))
    }

    @Test
    fun `rms decodes little endian pcm16`() {
        assertEquals(1_000.0, VoiceActivityDetector.rms(frame(1_000)), 0.001)
    }

    @Test
    fun `accept and reset are thread safe`() {
        val vad = VoiceActivityDetector(thresholdDb = -30f, minSpeechFrames = 1, hangoverFrames = 1)
        val loud = frame(8_000)
        val quiet = frame(10)
        val errors = ConcurrentLinkedQueue<Throwable>()
        val start = CountDownLatch(1)
        val threads = listOf(
            Thread {
                start.await()
                repeat(10_000) { i ->
                    runCatching { vad.accept(if (i % 2 == 0) loud else quiet) }
                        .onFailure(errors::add)
                }
            },
            Thread {
                start.await()
                repeat(10_000) {
                    runCatching { vad.reset() }.onFailure(errors::add)
                }
            },
        )
        threads.forEach(Thread::start)
        start.countDown()
        threads.forEach { it.join(5_000) }
        assertTrue("VAD concurrent access failed: ${errors.firstOrNull()}", errors.isEmpty())
        vad.reset()
        assertTrue(vad.accept(quiet).isEmpty())
    }
}
