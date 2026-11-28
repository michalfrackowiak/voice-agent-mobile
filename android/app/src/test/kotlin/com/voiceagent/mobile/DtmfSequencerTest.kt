package com.voiceagent.mobile

import com.voiceagent.mobile.telecom.DtmfSequencer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DtmfSequencerTest {
    /** Deterministic virtual clock; every scheduled action fires at (now + delay). */
    private class FakeScheduler {
        private var now = 0L
        private val pending = mutableListOf<Pair<Long, () -> Unit>>()

        val schedule: (Long, () -> Unit) -> Unit = { delay, action -> pending += (now + delay) to action }

        fun advanceTo(time: Long) {
            while (true) {
                val next = pending.filter { it.first <= time }.minByOrNull { it.first } ?: break
                pending.remove(next)
                now = next.first
                next.second()
            }
            now = time
        }
    }

    private class FakeTarget {
        var tone: Char? = null
            private set
        val played = mutableListOf<Char>()
        val stopped = mutableListOf<Char>()

        fun asTarget(current: () -> Boolean = { true }) = DtmfSequencer.Target(
            play = { digit ->
                tone = digit
                played += digit
                true
            },
            stop = {
                tone?.let { stopped += it }
                tone = null
                true
            },
            isCurrent = current,
        )
    }

    @Test
    fun `multi digit sequence plays every digit in order`() {
        val scheduler = FakeScheduler()
        val sequencer = DtmfSequencer(schedule = scheduler.schedule)
        val target = FakeTarget()

        sequencer.start("123", target.asTarget())
        scheduler.advanceTo(0)
        scheduler.advanceTo(190)
        scheduler.advanceTo(380)

        assertEquals(listOf('1', '2', '3'), target.played)
        assertEquals('3', target.tone)

        scheduler.advanceTo(570)
        assertEquals(listOf('1', '2', '3'), target.stopped)
        assertNull(target.tone)
    }

    @Test
    fun `new command cancels stale stop so it cannot cut off the newer tone`() {
        val scheduler = FakeScheduler()
        val sequencer = DtmfSequencer(schedule = scheduler.schedule)
        val target = FakeTarget()

        sequencer.start("1", target.asTarget())
        scheduler.advanceTo(50)
        assertEquals('1', target.tone)

        // A second tap arrives before the first tone's 120 ms stop callback.
        sequencer.start("2", target.asTarget())
        assertEquals('2', target.tone)

        scheduler.advanceTo(120) // the first sequence's stop must be ignored
        assertEquals('2', target.tone)

        scheduler.advanceTo(170) // only the newer sequence stops its own tone
        assertNull(target.tone)
        assertEquals(listOf('1', '2'), target.played)
        assertEquals(listOf('1', '2'), target.stopped)
    }

    @Test
    fun `new sequence on another call stops the previous call's tone`() {
        val scheduler = FakeScheduler()
        val sequencer = DtmfSequencer(schedule = scheduler.schedule)
        val firstCall = FakeTarget()
        val secondCall = FakeTarget()

        sequencer.start("1", firstCall.asTarget())
        scheduler.advanceTo(50) // '1' is still sounding on call A
        sequencer.start("2", secondCall.asTarget()) // call waiting: new tap targets B

        assertEquals(listOf('1'), firstCall.stopped)
        assertEquals(listOf('2'), secondCall.played)

        scheduler.advanceTo(1_000) // the stale stop from A must not be the only stop
        assertEquals(listOf('1'), firstCall.stopped)
        assertEquals(listOf('2'), secondCall.stopped)
    }

    @Test
    fun `cancel does not leave a stale target for the next sequence`() {
        val scheduler = FakeScheduler()
        val sequencer = DtmfSequencer(schedule = scheduler.schedule)
        val oldCall = FakeTarget()
        val nextCall = FakeTarget()

        sequencer.start("1", oldCall.asTarget())
        sequencer.cancel() // hangup/reject tears down the old call's tone
        sequencer.start("2", nextCall.asTarget())

        assertEquals(emptyList<Char>(), oldCall.stopped)
        assertEquals(listOf('2'), nextCall.played)
    }

    @Test
    fun `cancel on hangup aborts all pending callbacks`() {
        val scheduler = FakeScheduler()
        val sequencer = DtmfSequencer(schedule = scheduler.schedule)
        val target = FakeTarget()

        sequencer.start("12", target.asTarget())
        sequencer.cancel()
        scheduler.advanceTo(1_000)

        assertEquals(listOf('1'), target.played)
        assertEquals(emptyList<Char>(), target.stopped)
    }

    @Test
    fun `call that is no longer current stops the sequence`() {
        val scheduler = FakeScheduler()
        val sequencer = DtmfSequencer(schedule = scheduler.schedule)
        val target = FakeTarget()
        var current = true

        sequencer.start("12", target.asTarget { current })
        current = false
        scheduler.advanceTo(1_000)

        assertEquals(listOf('1'), target.played)
        assertEquals(emptyList<Char>(), target.stopped)
    }
}
