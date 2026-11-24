package com.voiceagent.mobile

import com.voiceagent.mobile.audio.AudioConstants
import com.voiceagent.mobile.audio.TEST_TONE_AMPLITUDE
import com.voiceagent.mobile.audio.TEST_TONE_HZ
import com.voiceagent.mobile.audio.testToneFrameAt
import com.voiceagent.mobile.audio.testToneWritePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class Phase0LocalAgentTest {
    private fun ByteArray.sampleAt(index: Int): Int =
        ((this[index * 2].toInt() and 0xFF) or ((this[index * 2 + 1].toInt() and 0xFF) shl 8))
            .toShort().toInt()

    @Test
    fun `test tone clears stale playback before sending frames`() {
        val plan = testToneWritePlan(3)

        assertEquals(
            listOf(
                AudioConstants.TYPE_CLEAR,
                AudioConstants.TYPE_AGENT_PCM,
                AudioConstants.TYPE_AGENT_PCM,
                AudioConstants.TYPE_AGENT_PCM,
            ),
            plan,
        )
    }

    @Test
    fun `test tone frames are phase continuous across every boundary`() {
        val samplesPerFrame = AudioConstants.FRAME_BYTES / 2
        val pcm = (0 until 25).flatMap { frame ->
            val bytes = testToneFrameAt(frame * samplesPerFrame)
            (0 until samplesPerFrame).map { bytes.sampleAt(it) }
        }

        assertEquals(25 * samplesPerFrame, pcm.size)
        pcm.forEachIndexed { index, actual ->
            val expected = (
                sin(2.0 * Math.PI * TEST_TONE_HZ * index / AudioConstants.SAMPLE_RATE) *
                    TEST_TONE_AMPLITUDE
                ).toInt()
            assertEquals("sample $index", expected, actual)
        }
    }

    @Test
    fun `adjacent frame boundary sample does not jump back to zero`() {
        val samplesPerFrame = AudioConstants.FRAME_BYTES / 2
        val lastOfFirst = testToneFrameAt(0).sampleAt(samplesPerFrame - 1)
        val firstOfSecond = testToneFrameAt(samplesPerFrame).sampleAt(0)

        // Restarting the sine at 0 for each frame caused a ~3960-unit jump (an audible click).
        assertTrue(abs(lastOfFirst - firstOfSecond) < 800)
    }
}
