package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import com.voiceagent.mobile.persistence.CallInfo
import com.voiceagent.mobile.recovery.CallRecoveryCodec
import com.voiceagent.mobile.recovery.CallRecoveryCoordinator
import com.voiceagent.mobile.recovery.CallRecoverySnapshotStore
import com.voiceagent.mobile.recovery.CallRecoveryState
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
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
    fun `stale recovery save is discarded after same call id reactivation`() {
        val gateStarted = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor { Thread(it, "blocked-recovery") }
        worker.execute {
            gateStarted.countDown()
            assertTrue(releaseGate.await(2, TimeUnit.SECONDS))
        }
        assertTrue(gateStarted.await(2, TimeUnit.SECONDS))

        var session = BookingSession.empty("en", "call-1", "600100200")
            .copy(
                state = com.voiceagent.mobile.conversation.BookingState.DATES,
                transcriptCount = 1,
                guestName = "Old Guest",
            )
        var call: CallInfo? = CallInfo("call-1", "600100200", "incoming", 1_000L)
        val store = FakeStore()
        val coordinator = CallRecoveryCoordinator(
            store = store,
            sessionProvider = { session },
            callProvider = { call },
            committedProvider = { "REF-STALE" },
            worker = worker,
        )

        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("old response"))

        // Replacement activation reuses the same call ID before BookingAgent restores its session.
        session = BookingSession.empty("en")
        call = CallInfo("call-1", "600100200", "incoming", 2_000L)
        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.onEvent(VoiceAgentEvent.CallRecovered("call-1"))

        releaseGate.countDown()
        coordinator.awaitIdle()

        assertEquals(1, store.clears)
        assertEquals(0, store.saved.size)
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

    @Test
    fun `recovery decode rejects non-finite stt confidence`() {
        val valid = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", "call-1", "600100200"),
            ),
        )
        val lines = valid.lines().toMutableList()
        val session = lines[7].split('\t').toMutableList()
        session[15] = Float.NaN.toRawBits().toString()
        lines[7] = session.joinToString("\t")

        assertTrue(
            runCatching { CallRecoveryCodec.decode(lines.joinToString("\n")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `recovery decode rejects out-of-range extraction confidence`() {
        val valid = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", "call-1", "600100200"),
            ),
        )
        val lines = valid.lines().toMutableList()
        val session = lines[7].split('\t').toMutableList()
        session[14] = 2.0f.toRawBits().toString()
        lines[7] = session.joinToString("\t")

        assertTrue(
            runCatching { CallRecoveryCodec.decode(lines.joinToString("\n")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `recovery decode rejects blank call identity`() {
        val valid = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", "call-1", "600100200"),
            ),
        )
        val lines = valid.lines().toMutableList()
        lines[1] = "S" // blank callId
        lines[3] = "S" // blank direction

        assertTrue(
            runCatching { CallRecoveryCodec.decode(lines.joinToString("\n")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `recovery decode rejects blank session language`() {
        val valid = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("pl", "call-1", "600100200"),
            ),
        )
        val lines = valid.lines().toMutableList()
        val session = lines[7].split('\t').toMutableList()
        session[0] = "S" // blank language
        lines[7] = session.joinToString("\t")

        assertTrue(
            runCatching { CallRecoveryCodec.decode(lines.joinToString("\n")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `recovery decode rejects inconsistent confirmation state`() {
        val valid = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", "call-1", "600100200"),
            ),
        )

        fun mutate(state: String, confirmed: String): String {
            val lines = valid.lines().toMutableList()
            val session = lines[7].split('\t').toMutableList()
            session[1] = state      // state
            session[16] = confirmed // confirmed
            lines[7] = session.joinToString("\t")
            return lines.joinToString("\n")
        }

        assertTrue(
            runCatching { CallRecoveryCodec.decode(mutate("DATES", "true")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { CallRecoveryCodec.decode(mutate("COMPLETED", "false")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `recovery decode rejects out-of-range attempts`() {
        val valid = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", "call-1", "600100200"),
            ),
        )
        val lines = valid.lines().toMutableList()
        val session = lines[7].split('\t').toMutableList()
        session[17] = Int.MAX_VALUE.toString() // attempts
        lines[7] = session.joinToString("\t")

        assertTrue(
            runCatching { CallRecoveryCodec.decode(lines.joinToString("\n")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `recovery decode rejects impossible booking counts`() {
        val valid = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", "call-1", "600100200"),
            ),
        )

        fun mutateSession(fieldIndex: Int, value: String): String {
            val lines = valid.lines().toMutableList()
            val session = lines[7].split('\t').toMutableList()
            session[fieldIndex] = value
            lines[7] = session.joinToString("\t")
            return lines.joinToString("\n")
        }

        assertTrue(
            runCatching { CallRecoveryCodec.decode(mutateSession(9, "0")) } // rooms
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { CallRecoveryCodec.decode(mutateSession(6, "0")) } // adults
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { CallRecoveryCodec.decode(mutateSession(5, "0")) } // nights
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { CallRecoveryCodec.decode(mutateSession(7, "-1")) } // children
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { CallRecoveryCodec.decode(mutateSession(8, "18")) } // childAges
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `recovery decode rejects invalid session date order`() {
        fun encoded(checkIn: LocalDate, checkOut: LocalDate): String = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", "call-1", "600100200").copy(
                    state = BookingState.CONFIRMATION,
                    checkIn = checkIn,
                    checkOut = checkOut,
                    nights = 1,
                    adults = 2,
                    rooms = 1,
                ),
            ),
        )

        assertTrue(
            runCatching {
                CallRecoveryCodec.decode(
                    encoded(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 1)),
                )
            }.exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching {
                CallRecoveryCodec.decode(
                    encoded(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1)),
                )
            }.exceptionOrNull() is IllegalArgumentException,
        )

        val valid = CallRecoveryCodec.decode(
            encoded(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2)),
        )
        assertEquals(LocalDate.of(2026, 1, 1), valid.session?.checkIn)
        assertEquals(LocalDate.of(2026, 1, 2), valid.session?.checkOut)
    }

    @Test
    fun `recovery decode rejects mismatched session call id`() {
        fun encoded(sessionCallId: String?): String = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", sessionCallId, "600100200"),
            ),
        )

        listOf("call-2", " ", null).forEach { badSessionCallId ->
            assertTrue(
                runCatching { CallRecoveryCodec.decode(encoded(badSessionCallId)) }
                    .exceptionOrNull() is IllegalArgumentException,
            )
        }
        assertEquals(
            "call-1",
            CallRecoveryCodec.decode(encoded("call-1")).session?.callId,
        )
        assertEquals(
            null,
            CallRecoveryCodec.decode(
                CallRecoveryCodec.encode(
                    CallRecoveryState(
                        callId = "call-1",
                        phoneNumber = "600100200",
                        direction = "incoming",
                        startedAt = 1_000L,
                        session = null,
                    ),
                ),
            ).session,
        )
    }

    @Test
    fun `recovery decode rejects more child ages than children`() {
        fun encoded(children: Int?, childAges: List<Int>): String = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = BookingSession.empty("en", "call-1", "600100200").copy(
                    children = children,
                    childAges = childAges,
                ),
            ),
        )

        assertTrue(
            runCatching { CallRecoveryCodec.decode(encoded(1, listOf(5, 7))) }
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertEquals(
            listOf(5, 7),
            CallRecoveryCodec.decode(encoded(2, listOf(5, 7))).session?.childAges,
        )
        assertEquals(
            listOf(5),
            CallRecoveryCodec.decode(encoded(null, listOf(5))).session?.childAges,
        )
        assertEquals(
            listOf(5),
            CallRecoveryCodec.decode(encoded(2, listOf(5))).session?.childAges,
        )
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

    @Test
    fun `recovery decode rejects invalid confirmed sessions`() {
        fun encoded(session: BookingSession): String = CallRecoveryCodec.encode(
            CallRecoveryState(
                callId = "call-1",
                phoneNumber = "600100200",
                direction = "incoming",
                startedAt = 1_000L,
                session = session,
            ),
        )
        fun confirmed(): BookingSession = BookingSession(
            language = "en",
            state = BookingState.COMPLETED,
            callId = "call-1",
            checkIn = LocalDate.of(2026, 12, 1),
            checkOut = LocalDate.of(2026, 12, 3),
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "double",
            guestName = "Anna Smith",
            phoneNumber = "+48123456789",
            confirmed = true,
        )

        listOf(
            confirmed().copy(nights = 5),
            confirmed().copy(guestName = "", phoneNumber = "12345"),
            confirmed().copy(adults = null),
            confirmed().copy(rooms = null),
        ).forEach { invalid ->
            assertTrue(
                runCatching { CallRecoveryCodec.decode(encoded(invalid)) }
                    .exceptionOrNull() is IllegalArgumentException,
            )
        }
        assertEquals("call-1", CallRecoveryCodec.decode(encoded(confirmed())).session?.callId)

        val inProgress = BookingSession.empty("en", "call-1", "600100200").copy(
            checkIn = LocalDate.of(2026, 12, 1),
            checkOut = LocalDate.of(2026, 12, 3),
            nights = 5,
        )
        assertEquals(5, CallRecoveryCodec.decode(encoded(inProgress)).session?.nights)
    }
}
