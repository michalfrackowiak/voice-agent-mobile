package com.voiceagent.mobile

import com.voiceagent.mobile.audio.PlaybackAction
import com.voiceagent.mobile.audio.PlaybackItem
import com.voiceagent.mobile.audio.planPlaybackActions
import com.voiceagent.mobile.audio.playbackWriteFailed
import com.voiceagent.mobile.audio.writeEntireChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAudioEngineTest {
    @Test
    fun `successful playback writes are not fatal`() {
        assertFalse(playbackWriteFailed(0))
        assertFalse(playbackWriteFailed(640)) // one 20 ms PCM16 frame at 16 kHz
    }

    @Test
    fun `clear marker flushes a frame already dequeued before the clear`() {
        // playbackLoop dequeued "stale" before pumpLoop enqueued the CLEAR marker; the marker
        // must still flush that write before any later audio is played.
        val stale = PlaybackItem.Pcm("stale".toByteArray())
        val tone = PlaybackItem.Pcm("tone".toByteArray())
        assertEquals(
            listOf(PlaybackAction.WRITE, PlaybackAction.FLUSH, PlaybackAction.WRITE),
            planPlaybackActions(listOf(stale, PlaybackItem.Clear, tone)),
        )
    }

    @Test
    fun `clear marker drops queued pcm before later frames`() {
        // pumpLoop's queue.clear() removes pending PCM; the marker is the only surviving item.
        val items = listOf(PlaybackItem.Clear, PlaybackItem.Pcm("fresh".toByteArray()))
        assertEquals(
            listOf(PlaybackAction.FLUSH, PlaybackAction.WRITE),
            planPlaybackActions(items),
        )
    }

    @Test
    fun `negative AudioTrack error codes are fatal playback failures`() {
        assertTrue(playbackWriteFailed(-1)) // ERROR
        assertTrue(playbackWriteFailed(-2)) // ERROR_BAD_VALUE
        assertTrue(playbackWriteFailed(-3)) // ERROR_INVALID_OPERATION
        assertTrue(playbackWriteFailed(-6)) // ERROR_DEAD_OBJECT
    }

    @Test
    fun `a short write is completed before the next frame`() {
        val attempts = mutableListOf<Pair<Int, Int>>()
        var firstWrite = true
        val completed = writeEntireChunk(ByteArray(640)) { offset, remaining ->
            attempts += offset to remaining
            if (firstWrite) {
                firstWrite = false
                320 // documented short transfer, e.g. just after flush()
            } else {
                remaining
            }
        }

        assertTrue(completed)
        assertEquals(listOf(0 to 640, 320 to 320), attempts)
    }

    @Test
    fun `a full write is not split`() {
        val attempts = mutableListOf<Pair<Int, Int>>()
        val completed = writeEntireChunk(ByteArray(640)) { offset, remaining ->
            attempts += offset to remaining
            remaining
        }

        assertTrue(completed)
        assertEquals(listOf(0 to 640), attempts)
    }

    @Test
    fun `zero progress and a later error are fatal without spinning`() {
        val zeroAttempts = mutableListOf<Int>()
        assertFalse(
            writeEntireChunk(ByteArray(640)) { offset, _ ->
                zeroAttempts += offset
                0
            },
        )
        assertEquals(listOf(0), zeroAttempts)

        val attempts = mutableListOf<Pair<Int, Int>>()
        var firstWrite = true
        assertFalse(
            writeEntireChunk(ByteArray(640)) { offset, remaining ->
                attempts += offset to remaining
                if (firstWrite) {
                    firstWrite = false
                    320
                } else {
                    -6 // ERROR_DEAD_OBJECT after a partial transfer
                }
            },
        )
        assertEquals(listOf(0 to 640, 320 to 320), attempts)
    }
}
