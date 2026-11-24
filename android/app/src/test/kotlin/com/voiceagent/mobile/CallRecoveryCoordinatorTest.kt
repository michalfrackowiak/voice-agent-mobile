package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.persistence.CallInfo
import com.voiceagent.mobile.recovery.CallRecoveryCoordinator
import com.voiceagent.mobile.recovery.CallRecoverySnapshotStore
import com.voiceagent.mobile.recovery.CallRecoveryState
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CallRecoveryCoordinatorTest {
    @Test
    fun `new call snapshot uses the session created by the greeting response`() {
        var session = BookingSession.empty("pl", "call-old", "600100200")
            .copy(guestName = "Previous Guest")
        val call = CallInfo("call-new", "600100300", "incoming", 1_000L)
        val store = FakeStore()
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { session },
            callProvider = { call },
            committedProvider = { null },
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.awaitIdle()
        assertTrue(store.saved.isEmpty())

        // BookingAgent resets the session later in the same CallStarted event dispatch.
        session = BookingSession.empty("pl", call.callId, call.number)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("greeting"))
        coordinator.awaitIdle()

        assertEquals(1, store.saved.size)
        val snapshot = store.saved.single()
        assertEquals(call.callId, snapshot.callId)
        assertEquals(call.number, snapshot.phoneNumber)
        assertNull(snapshot.session?.guestName)
        coordinator.shutdown()
    }

    @Test
    fun `recovered call is persisted and ended call is cleared`() {
        val session = BookingSession.empty("en", "call-1", "600100200")
            .copy(state = com.voiceagent.mobile.conversation.BookingState.DATES, transcriptCount = 1)
        val call = CallInfo("call-1", "600100200", "incoming", 1_000L)
        val store = FakeStore()
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { session },
            callProvider = { call },
            committedProvider = { null },
        )

        coordinator.onEvent(VoiceAgentEvent.CallRecovered("call-1"))
        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.awaitIdle()

        assertEquals(1, store.saved.size)
        assertEquals(1, store.clears)
        coordinator.shutdown()
    }

    @Test
    fun `recovered call does not overwrite rich snapshot with transient empty reset`() {
        var session = BookingSession.empty("en", "call-1", "600100200")
            .copy(state = com.voiceagent.mobile.conversation.BookingState.DATES, transcriptCount = 2)
        val call = CallInfo("call-1", "600100200", "incoming", 1_000L)
        val store = FakeStore()
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { session },
            callProvider = { call },
            committedProvider = { null },
        )

        // BookingAgent may emit/reset an empty same-call shell before InCallService restores session.
        session = BookingSession.empty("en", "call-1", "600100200")
        coordinator.onEvent(VoiceAgentEvent.CallRecovered("call-1"))
        coordinator.awaitIdle()
        assertTrue(store.saved.isEmpty())

        session = BookingSession.empty("en", "call-1", "600100200")
            .copy(state = com.voiceagent.mobile.conversation.BookingState.DATES, transcriptCount = 2)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("restored"))
        coordinator.awaitIdle()
        assertEquals(1, store.saved.size)
        assertEquals(2, store.saved.single().session?.transcriptCount)
        coordinator.shutdown()
    }

    @Test
    fun `recovered call does not overwrite snapshot with mismatched session`() {
        val staleSession = BookingSession.empty("pl")
        val call = CallInfo("call-recovered", "600100200", "incoming", 1_000L)
        val store = FakeStore()
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { staleSession },
            callProvider = { call },
            committedProvider = { null },
        )

        coordinator.onEvent(VoiceAgentEvent.CallRecovered(call.callId))
        coordinator.awaitIdle()

        assertTrue(store.saved.isEmpty())
        coordinator.shutdown()
    }

    @Test
    fun `stale worker save does not resurrect ended call snapshot`() {
        var call: CallInfo? = CallInfo("call-1", "600100200", "incoming", 1_000L)
        val session = BookingSession.empty("en", "call-1", "600100200")
            .copy(state = com.voiceagent.mobile.conversation.BookingState.DATES, transcriptCount = 1)
        val store = FakeStore()
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { session },
            callProvider = { call },
            committedProvider = { "REF-STALE" },
        )

        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("hi"))
        call = null
        coordinator.awaitIdle()

        assertTrue(store.saved.isEmpty())
        coordinator.shutdown()
    }

    @Test
    fun `call ended clear wins over an in-flight recovery save`() {
        val call = CallInfo("call-1", "600100200", "incoming", 1_000L)
        val session = BookingSession.empty("en", "call-1", "600100200")
            .copy(state = com.voiceagent.mobile.conversation.BookingState.DATES, transcriptCount = 1)
        val saveEntered = CountDownLatch(1)
        val releaseSave = CountDownLatch(1)
        var snapshot: CallRecoveryState? = null
        val store = object : CallRecoverySnapshotStore {
            override fun save(state: CallRecoveryState) {
                saveEntered.countDown()
                assertTrue(releaseSave.await(2, TimeUnit.SECONDS))
                snapshot = state
            }

            override fun clear() {
                snapshot = null
            }
        }
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { session },
            callProvider = { call },
            committedProvider = { null },
        )

        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("hi"))
        assertTrue(saveEntered.await(2, TimeUnit.SECONDS))

        val ended = Thread {
            coordinator.onEvent(VoiceAgentEvent.CallEnded)
        }
        ended.start()
        Thread.sleep(100)
        releaseSave.countDown()
        ended.join(2_000)
        coordinator.awaitIdle()

        assertNull(snapshot)
        coordinator.shutdown()
    }

    @Test
    fun `ended call snapshot is cleared before a new call can read it`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor { Thread(it, "blocked-recovery") }
        worker.execute {
            entered.countDown()
            release.await()
        }
        assertTrue(entered.await(1, TimeUnit.SECONDS))

        var state: CallRecoveryState? = CallRecoveryState(
            callId = "call-a",
            phoneNumber = "48123456789",
            direction = "incoming",
            startedAt = 1_000L,
            session = BookingSession.empty("en", "call-a", "48123456789"),
        )
        val store = object : CallRecoverySnapshotStore {
            override fun save(snapshot: CallRecoveryState) {
                state = snapshot
            }

            override fun clear() {
                state = null
            }
        }
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { null },
            callProvider = { null },
            committedProvider = { null },
            worker = worker,
        )

        coordinator.onEvent(VoiceAgentEvent.CallEnded)

        assertNull(state)

        release.countDown()
        coordinator.shutdown()
    }

    @Test
    fun `committed reference is captured at event time`() {
        val call = CallInfo("call-1", "600100200", "incoming", 1_000L)
        val session = BookingSession.empty("en", "call-1", "600100200")
            .copy(state = com.voiceagent.mobile.conversation.BookingState.DATES, transcriptCount = 1)
        val store = FakeStore()
        var committed: String? = "REF-1"
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { session },
            callProvider = { call },
            committedProvider = { committed },
        )

        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("hi"))
        committed = "REF-2"
        coordinator.awaitIdle()

        assertEquals(1, store.saved.size)
        assertEquals("REF-1", store.saved.single().committedReference)
        coordinator.shutdown()
    }

    private class FakeStore : CallRecoverySnapshotStore {
        val saved = ArrayList<CallRecoveryState>()
        var clears = 0
            private set

        override fun save(state: CallRecoveryState) {
            saved += state
        }

        override fun clear() {
            clears++
        }
    }
}
