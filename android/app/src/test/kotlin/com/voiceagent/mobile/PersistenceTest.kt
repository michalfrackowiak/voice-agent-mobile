package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import com.voiceagent.mobile.persistence.BookingDao
import com.voiceagent.mobile.persistence.BookingEntity
import com.voiceagent.mobile.persistence.BookingPersistenceCoordinator
import com.voiceagent.mobile.persistence.BookingRecord
import com.voiceagent.mobile.persistence.BookingRepository
import com.voiceagent.mobile.persistence.BookingStatus
import com.voiceagent.mobile.persistence.BookingStatusChange
import com.voiceagent.mobile.persistence.BookingStatusHistoryEntity
import com.voiceagent.mobile.persistence.BookingStore
import com.voiceagent.mobile.persistence.CallInfo
import com.voiceagent.mobile.persistence.CallSessionDao
import com.voiceagent.mobile.persistence.CallSessionEntity
import com.voiceagent.mobile.persistence.CallSessionRecord
import com.voiceagent.mobile.persistence.CommitResult
import com.voiceagent.mobile.persistence.PersistenceSnapshot
import com.voiceagent.mobile.persistence.RoomInventoryDao
import com.voiceagent.mobile.persistence.RoomInventoryEntity
import com.voiceagent.mobile.persistence.RoomInventoryRecord
import com.voiceagent.mobile.persistence.StatusChangeResult
import com.voiceagent.mobile.persistence.core.BookingBackupCodec
import com.voiceagent.mobile.persistence.core.BookingCsvExporter
import com.voiceagent.mobile.persistence.core.BookingReferenceGenerator
import com.voiceagent.mobile.persistence.core.BookingStatusMachine
import com.voiceagent.mobile.persistence.core.RoomInventoryAllocator
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PersistenceTest {
    @Test
    fun `references use the local format and do not repeat`() {
        val generator = BookingReferenceGenerator(clock = { 1_762_000_000_000L }, salt = { 7 })
        val references = List(200) { generator.next() }

        assertTrue(references.all { it.matches(Regex("VA-\\d{8}-[0-9A-F]{8}")) })
        assertEquals(references.size, references.toSet().size)
    }

    @Test
    fun `status transitions enforce explicit lifecycle`() {
        assertTrue(BookingStatusMachine.allowed(BookingStatus.PENDING, BookingStatus.CONFIRMED))
        assertTrue(BookingStatusMachine.allowed(BookingStatus.PENDING, BookingStatus.HUMAN_REVIEW))
        assertTrue(BookingStatusMachine.allowed(BookingStatus.HUMAN_REVIEW, BookingStatus.CONFIRMED))
        assertTrue(BookingStatusMachine.allowed(BookingStatus.CONFIRMED, BookingStatus.CANCELLED))
        assertFalse(BookingStatusMachine.allowed(BookingStatus.HUMAN_REVIEW, BookingStatus.HUMAN_REVIEW))
        assertFalse(BookingStatusMachine.allowed(BookingStatus.CONFIRMED, BookingStatus.PENDING))
        assertFalse(BookingStatusMachine.allowed(BookingStatus.CANCELLED, BookingStatus.CONFIRMED))
    }

    @Test
    fun `inventory check rejects unknown types overbooking and invalid counts`() {
        val inventory = mapOf(
            "standard" to RoomInventoryRecord("standard", 20, 19, 0L),
            "suite" to RoomInventoryRecord("suite", 4, 0, 0L),
        )
        val standard = RoomInventoryAllocator.check(inventory, "STANDARD", 1)
        assertTrue(standard.ok)
        assertEquals(0, standard.remainingAfter)

        val overbooked = RoomInventoryAllocator.check(inventory, "standard", 2)
        assertFalse(overbooked.ok)
        assertEquals(1, overbooked.remainingAfter)
        assertFalse(RoomInventoryAllocator.check(inventory, "family", 1).ok)
        assertFalse(RoomInventoryAllocator.check(inventory, "standard", 0).ok)
        assertEquals("standard", RoomInventoryAllocator.effectiveType("  Standard "))
        assertEquals("standard", RoomInventoryAllocator.effectiveType(null))
        assertFalse(RoomInventoryAllocator.canRemove("standard"))
        assertFalse(RoomInventoryAllocator.canRemove("  STANDARD "))
        assertFalse(RoomInventoryAllocator.canRemove(null))
        assertTrue(RoomInventoryAllocator.canRemove("suite"))
        assertEquals(5, RoomInventoryAllocator.effectiveCapacity(5, 2))
        assertEquals(2, RoomInventoryAllocator.effectiveCapacity(1, 2))
    }

    @Test
    fun `room type normalization is locale independent`() {
        val previous = Locale.getDefault()
        try {
            // Turkish lowercases uppercase I to dotless i (U+0131), which would turn "SUITE"
            // into a key that matches no inventory row and create duplicate admin room types.
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("suite", RoomInventoryAllocator.effectiveType("SUITE"))
            val inventory = mapOf("suite" to RoomInventoryRecord("suite", 4, 0, 0L))
            val check = RoomInventoryAllocator.check(inventory, "SUITE", 1)
            assertTrue(check.ok)
            assertEquals(3, check.remainingAfter)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `csv export escapes separators quotes and newlines`() {
        val booking = sampleBooking().copy(
            reference = "VA-20261122-00000001",
            guestName = "Smith, Anna \"Ania\"",
            specialRequests = listOf("quiet room", "late check-in"),
        )
        val csv = BookingCsvExporter.export(listOf(booking))
        val rows = csv.lines().dropLastWhile { it.isEmpty() } // export ends with a trailing newline

        assertEquals(2, rows.size)
        assertTrue(rows[0].startsWith("reference,call_id,language"))
        assertTrue(rows[1].contains("\"Smith, Anna \"\"Ania\"\"\""))
        assertTrue(rows[1].contains("quiet room; late check-in"))
        assertTrue(rows[1].contains(",CONFIRMED,"))

        val withNewline = BookingCsvExporter.export(
            listOf(sampleBooking().copy(guestName = "first\nsecond")),
        )
        assertTrue(withNewline.contains("\"first\nsecond\""))
    }

    @Test
    fun `csv export neutralizes spreadsheet formulas in caller text`() {
        val csv = BookingCsvExporter.export(
            listOf(
                sampleBooking().copy(
                    guestName = "=HYPERLINK(\"http://example\")",
                    specialRequests = listOf("@SUM(1+1)", "+cmd"),
                ),
            ),
        )
        assertTrue(csv.contains("\"'=HYPERLINK(\"\"http://example\"\")\""))
        assertTrue(csv.contains("'@SUM(1+1); +cmd"))
    }

    @Test
    fun `backup round trips the full snapshot`() {
        val snapshot = PersistenceSnapshot(
            bookings = listOf(
                sampleBooking(),
                sampleBooking().copy(
                    reference = "VA-20261122-00000002",
                    status = BookingStatus.CANCELLED,
                    confirmedAt = null,
                    phoneNumber = null,
                    specialRequests = emptyList(),
                    sttConfidence = null,
                ),
            ),
            calls = listOf(
                CallSessionRecord(
                    callId = "call_1",
                    phoneNumber = "+48123456789",
                    direction = "incoming",
                    startedAt = 1_700L,
                    endedAt = 9_000L,
                    language = "pl",
                    finalState = "COMPLETED",
                    bookingReference = "VA-20261122-00000001",
                    transcriptCount = 7,
                    lastEvent = "done",
                ),
            ),
            inventory = listOf(RoomInventoryRecord("suite", 4, 1, 123L)),
            history = listOf(
                BookingStatusChange(
                    bookingReference = "VA-20261122-00000001",
                    fromStatus = null,
                    toStatus = BookingStatus.CONFIRMED,
                    reason = "confirmed by caller",
                    changedAt = 500L,
                ),
                BookingStatusChange(
                    "VA-20261122-00000001",
                    BookingStatus.CONFIRMED,
                    BookingStatus.CANCELLED,
                    "staff cancellation",
                    600L,
                ),
            ),
        )
        val encoded = BookingBackupCodec.encode(snapshot)

        assertEquals("VBACKUP1", encoded.lines().first())
        assertEquals("END", encoded.lines().last { it.isNotBlank() })
        assertEquals(snapshot, BookingBackupCodec.decode(encoded))
    }

    @Test
    fun `coordinator commits only an explicitly completed booking once`() {
        val store = FakeStore()
        val session = completedSession(confirmed = true)
        val coordinator = coordinator(store, session)

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmation"))
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmation repeated"))
        coordinator.awaitIdle()

        assertEquals(1, store.commitCalls)
        assertEquals("VA-test", coordinator.committedReference)
        assertEquals(1, coordinator.storedBookingCount)
        assertTrue(store.startedCalls == 1)
        assertTrue(store.updatedCalls == 2)
        coordinator.shutdown()
    }

    @Test
    fun `coordinator retries a transiently failed commit on a later terminal response`() {
        val store = FakeStore(
            results = listOf(
                CommitResult.Failed("database busy"),
                CommitResult.Stored("VA-retry"),
            ),
        )
        val session = completedSession(confirmed = true)
        val coordinator = coordinator(store, session)

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmation"))
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmation repeated"))
        coordinator.awaitIdle()

        assertEquals(2, store.commitCalls)
        assertTrue(store.commitResults.isEmpty())
        assertEquals(CommitResult.Stored("VA-retry"), store.lastCommitResult)
        assertEquals("VA-retry", coordinator.committedReference)
        assertNull(coordinator.lastError)
        assertEquals("booking VA-retry stored", coordinator.status)
        assertEquals(1, coordinator.storedBookingCount)
        coordinator.shutdown()
    }

    @Test
    fun `call end retries a transiently failed commit`() {
        val store = FakeStore(
            results = listOf(
                CommitResult.Failed("database busy"),
                CommitResult.Stored("VA-hangup"),
            ),
        )
        val coordinator = coordinator(store, completedSession(confirmed = true))

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmation"))
        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.awaitIdle()

        assertEquals(2, store.commitCalls)
        assertEquals("VA-hangup", coordinator.committedReference)
        assertEquals(1, coordinator.storedBookingCount)
        assertEquals(1, store.finishedCalls)
        coordinator.shutdown()
    }

    @Test
    fun `call end does not duplicate an already committed booking`() {
        val store = FakeStore()
        val coordinator = coordinator(store, completedSession(confirmed = true))

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmation"))
        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.awaitIdle()

        assertEquals(1, store.commitCalls)
        assertEquals("VA-test", coordinator.committedReference)
        assertEquals(1, store.finishedCalls)
        coordinator.shutdown()
    }

    @Test
    fun `stale commit from previous call does not block next confirmed call`() {
        val commitStarted = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val store = object : BookingStore {
            var commits = 0
            val committedCallIds = mutableSetOf<String>()
            override fun startCall(call: CallInfo) = Unit
            override fun recordEvent(callId: String, type: String, detail: String?) = Unit
            override fun updateCall(callId: String, session: BookingSession, lastEvent: String?) = Unit
            override fun finishCall(callId: String, session: BookingSession?) = Unit
            override fun commit(session: BookingSession): CommitResult {
                commits++
                if (commits == 1) {
                    commitStarted.countDown()
                    assertTrue(releaseCommit.await(5, TimeUnit.SECONDS))
                    committedCallIds += session.callId.orEmpty()
                    return CommitResult.Stored("VA-A")
                }
                committedCallIds += session.callId.orEmpty()
                return CommitResult.Stored("VA-B")
            }
            override fun hasCommittedCall(callId: String): Boolean = callId in committedCallIds
            override fun committedReference(callId: String): String? =
                when (callId) {
                    "call_a" -> "VA-A".takeIf { "call_a" in committedCallIds }
                    "call_b" -> "VA-B".takeIf { "call_b" in committedCallIds }
                    else -> null
                }
            override fun changeStatus(
                reference: String,
                to: BookingStatus,
                reason: String?,
            ): StatusChangeResult = StatusChangeResult.Stored
            override fun snapshot(): PersistenceSnapshot = PersistenceSnapshot()
            override fun bookingCount(): Int = commits
        }

        var call = CallInfo("call_a", "+48111", "incoming", 1_000L)
        var session = completedSession(confirmed = true).copy(callId = "call_a")
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { session },
            callProvider = { call },
            worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") },
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted) // call A
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirm A"))
        assertTrue(commitStarted.await(5, TimeUnit.SECONDS)) // worker blocked in A commit

        coordinator.onEvent(VoiceAgentEvent.CallEnded) // A ended; retry decision taken on event thread
        call = CallInfo("call_b", "+48222", "incoming", 2_000L)
        session = completedSession(confirmed = true).copy(callId = "call_b", phoneNumber = "+48222")
        coordinator.onEvent(VoiceAgentEvent.CallStarted) // B starts while A commit still in flight
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirm B"))

        releaseCommit.countDown()
        coordinator.awaitIdle()

        assertEquals(2, store.commits) // A committed, B must also commit
        assertEquals("VA-B", coordinator.committedReference)
        coordinator.shutdown()
    }

    @Test
    fun `stale persist response does not clobber new call state`() {
        val commitStarted = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val store = object : BookingStore {
            var commits = 0
            val committedCallIds = mutableSetOf<String>()
            override fun startCall(call: CallInfo) = Unit
            override fun recordEvent(callId: String, type: String, detail: String?) = Unit
            override fun updateCall(callId: String, session: BookingSession, lastEvent: String?) = Unit
            override fun finishCall(callId: String, session: BookingSession?) = Unit
            override fun commit(session: BookingSession): CommitResult {
                commits++
                if (commits == 1) {
                    commitStarted.countDown()
                    assertTrue(releaseCommit.await(5, TimeUnit.SECONDS))
                    committedCallIds += session.callId.orEmpty()
                    return CommitResult.Stored("VA-A")
                }
                committedCallIds += session.callId.orEmpty()
                return CommitResult.Stored("VA-B")
            }
            override fun hasCommittedCall(callId: String): Boolean = callId in committedCallIds
            override fun committedReference(callId: String): String? =
                if (callId in committedCallIds) "VA-A" else null
            override fun changeStatus(
                reference: String,
                to: BookingStatus,
                reason: String?,
            ): StatusChangeResult = StatusChangeResult.Stored
            override fun snapshot(): PersistenceSnapshot = PersistenceSnapshot()
            override fun bookingCount(): Int = commits
        }

        var call = CallInfo("call_a", "+48111", "incoming", 1_000L)
        var session = completedSession(confirmed = true).copy(callId = "call_a")
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { session },
            callProvider = { call },
            worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") },
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirm A"))
        assertTrue(commitStarted.await(5, TimeUnit.SECONDS))

        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        call = CallInfo("call_b", "+48222", "incoming", 2_000L)
        session = completedSession(confirmed = false).copy(callId = "call_b", state = BookingState.DATES)
        coordinator.onEvent(VoiceAgentEvent.CallStarted)

        releaseCommit.countDown()
        coordinator.awaitIdle()

        assertEquals(1, store.commits)
        assertNull(coordinator.committedReference)
        assertEquals("call call_b persisted", coordinator.status)
        coordinator.shutdown()
    }

    @Test
    fun `stale worker failure does not clobber new call status`() {
        val finishStarted = CountDownLatch(1)
        val releaseFinish = CountDownLatch(1)
        val store = object : BookingStore {
            override fun startCall(call: CallInfo) = Unit
            override fun recordEvent(callId: String, type: String, detail: String?) = Unit
            override fun updateCall(callId: String, session: BookingSession, lastEvent: String?) = Unit
            override fun finishCall(callId: String, session: BookingSession?) {
                if (callId == "call_a") {
                    finishStarted.countDown()
                    assertTrue(releaseFinish.await(5, TimeUnit.SECONDS))
                    error("finish failed")
                }
            }
            override fun commit(session: BookingSession): CommitResult = CommitResult.Rejected("unused")
            override fun changeStatus(
                reference: String,
                to: BookingStatus,
                reason: String?,
            ): StatusChangeResult = StatusChangeResult.Stored
            override fun snapshot(): PersistenceSnapshot = PersistenceSnapshot()
            override fun hasCommittedCall(callId: String): Boolean = false
            override fun committedReference(callId: String): String? = null
        }

        var call = CallInfo("call_a", "+48111", "incoming", 1_000L)
        var session = completedSession(confirmed = false).copy(callId = "call_a", state = BookingState.DATES)
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { session },
            callProvider = { call },
            worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") },
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.awaitIdle()
        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        assertTrue(finishStarted.await(5, TimeUnit.SECONDS))

        call = CallInfo("call_b", "+48222", "incoming", 2_000L)
        session = completedSession(confirmed = false).copy(callId = "call_b", state = BookingState.DATES)
        coordinator.onEvent(VoiceAgentEvent.CallStarted)

        releaseFinish.countDown()
        coordinator.awaitIdle()

        assertEquals("call call_b persisted", coordinator.status)
        assertNull(coordinator.lastError)
        coordinator.shutdown()
    }

    @Test
    fun `coordinator ignores unconfirmed sessions and reports rejected commits`() {
        val unconfirmedStore = FakeStore()
        val unconfirmed = coordinator(unconfirmedStore, completedSession(confirmed = false))
        unconfirmed.onEvent(VoiceAgentEvent.CallStarted)
        unconfirmed.onEvent(VoiceAgentEvent.ResponseGenerated("readback"))
        unconfirmed.awaitIdle()
        assertEquals(0, unconfirmedStore.commitCalls)
        assertEquals(1, unconfirmedStore.updatedCalls)
        unconfirmed.shutdown()

        val rejectingStore = FakeStore(results = listOf(CommitResult.Rejected("no capacity for suite")))
        val rejecting = coordinator(rejectingStore, completedSession(confirmed = true))
        rejecting.onEvent(VoiceAgentEvent.CallStarted)
        rejecting.onEvent(VoiceAgentEvent.ResponseGenerated("confirmation"))
        rejecting.awaitIdle()
        assertEquals("no capacity for suite", rejecting.lastError)
        assertTrue(rejecting.status.contains("rejected"))
        assertNull(rejecting.committedReference)
        rejecting.shutdown()
    }

    @Test
    fun `restore backup runs on persistence worker and refreshes state`() {
        val restoreThreads = mutableListOf<String>()
        val store = object : BookingStore {
            override fun startCall(call: CallInfo) = Unit
            override fun recordEvent(callId: String, type: String, detail: String?) = Unit
            override fun updateCall(callId: String, session: BookingSession, lastEvent: String?) = Unit
            override fun finishCall(callId: String, session: BookingSession?) = Unit
            override fun commit(session: BookingSession): CommitResult = CommitResult.Rejected("unused")
            override fun changeStatus(
                reference: String,
                to: BookingStatus,
                reason: String?,
            ): StatusChangeResult = StatusChangeResult.Failed("unused")
            override fun restoreBackup(text: String, passphrase: String?) {
                restoreThreads += Thread.currentThread().name
            }
            override fun snapshot(): PersistenceSnapshot = PersistenceSnapshot()
            override fun bookingCount(): Int = 7
            override fun hasCommittedCall(callId: String): Boolean = false
            override fun committedReference(callId: String): String? = null
        }
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { null },
            callProvider = { null },
            worker = Executors.newSingleThreadExecutor { Thread(it, "booking-persistence") },
        )

        coordinator.restoreBackup("VBACKUP1:...", null)

        assertEquals(listOf("booking-persistence"), restoreThreads)
        assertEquals(7, coordinator.storedBookingCount)
        assertEquals("backup restored", coordinator.status)
        coordinator.shutdown()
    }

    @Test
    fun `restore backup re-persists active call`() {
        val store = FakeStore()
        val session = completedSession(confirmed = false).copy(state = BookingState.DATES)
        val coordinator = coordinator(store, session)

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.awaitIdle()
        val startedBeforeRestore = store.startedCalls
        val updatedBeforeRestore = store.updatedCalls

        coordinator.restoreBackup("VBACKUP1:...", null)

        assertTrue(store.startedCalls > startedBeforeRestore)
        assertTrue(store.updatedCalls > updatedBeforeRestore)
        coordinator.shutdown()
    }

    @Test
    fun `snapshot uses one transactional DAO read`() {
        val expected = PersistenceSnapshot(
            bookings = listOf(sampleBooking()),
            inventory = listOf(RoomInventoryRecord("double", 20, 1, 0L)),
        )
        var atomicReads = 0
        val bookings = object : StubBookingDao() {
            override fun snapshot(
                calls: CallSessionDao,
                inventory: RoomInventoryDao,
            ): PersistenceSnapshot {
                atomicReads++
                return expected
            }

            override fun allBookings(): List<BookingEntity> = error("bookings read outside transaction")
            override fun allHistory(): List<BookingStatusHistoryEntity> = error("history read outside transaction")
        }
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 1, 0L)),
        )

        assertEquals(expected, repository.snapshot())
        assertEquals(1, atomicReads)
    }

    @Test
    fun `admin inventory update does not clobber concurrent reservations`() {
        val inventory = FakeRoomInventoryDao(
            RoomInventoryEntity(roomType = "standard", capacity = 5, reserved = 3, updatedAt = 0L),
        ).apply {
            // Simulate admin read seeing stale reserved before a concurrent commit incremented it.
            staleFind = RoomInventoryEntity(roomType = "standard", capacity = 5, reserved = 2, updatedAt = 0L)
        }
        val repository = BookingRepository(
            bookings = StubBookingDao(),
            calls = StubCallSessionDao(),
            inventory = inventory,
        )

        assertTrue(repository.updateRoomInventory("standard", 5))

        val row = inventory.row
        assertEquals(3, row.reserved)
        assertEquals(5, row.capacity)
    }

    @Test
    fun `admin inventory update clamps capacity below reserved without touching reserved`() {
        val inventory = FakeRoomInventoryDao(
            RoomInventoryEntity(roomType = "standard", capacity = 5, reserved = 3, updatedAt = 0L),
        )
        val repository = BookingRepository(
            bookings = StubBookingDao(),
            calls = StubCallSessionDao(),
            inventory = inventory,
        )

        assertTrue(repository.updateRoomInventory("standard", 1))

        val row = inventory.row
        assertEquals(3, row.reserved)
        assertEquals(3, row.capacity)
    }

    @Test
    fun `removeRoomType does not delete when reservation appears concurrently`() {
        val inventory = FakeRoomInventoryDao(
            RoomInventoryEntity(roomType = "suite", capacity = 2, reserved = 1, updatedAt = 0L),
        ).apply {
            // Simulate admin read seeing no reservations before a concurrent commit reserved.
            staleFind = RoomInventoryEntity(roomType = "suite", capacity = 2, reserved = 0, updatedAt = 0L)
        }
        val repository = BookingRepository(
            bookings = StubBookingDao(),
            calls = StubCallSessionDao(),
            inventory = inventory,
        )

        assertFalse(repository.removeRoomType("suite"))
        assertEquals(1, inventory.row.reserved)
        assertEquals(2, inventory.row.capacity)
    }

    @Test
    fun `addRoomType does not overwrite existing inventory row`() {
        val inventory = FakeRoomInventoryDao(
            RoomInventoryEntity(roomType = "suite", capacity = 2, reserved = 1, updatedAt = 0L),
        )
        val repository = BookingRepository(
            bookings = StubBookingDao(),
            calls = StubCallSessionDao(),
            inventory = inventory,
        )

        assertFalse(repository.addRoomType("suite", 9))
        assertEquals(2, inventory.row.capacity)
        assertEquals(1, inventory.row.reserved)
    }

    @Test
    fun `repository rejects commits for unconfirmed or non-completed sessions`() {
        val bookings = RecordingBookingDao(reserveResult = 1)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )
        val verified = completedSession(confirmed = true)

        assertTrue(repository.commit(verified.copy(confirmed = false)) is CommitResult.Rejected)
        assertTrue(repository.commit(verified.copy(state = BookingState.DATES)) is CommitResult.Rejected)
        assertEquals(0, bookings.count())

        assertTrue(repository.commit(verified) is CommitResult.Stored)
        assertEquals(1, bookings.count())
    }

    @Test
    fun `finishCall restores durable booking reference after process restart`() {
        val calls = RecordingCallSessionDao()
        val bookings = RecordingBookingDao()
        val inventory = RoomInventoryEntity("standard", 1, 0, 0L)
        val repository = BookingRepository(bookings, calls, FakeRoomInventoryDao(inventory))

        calls.upsert(CallSessionEntity(callId = "call_1", startedAt = 1_000L))
        bookings.insertBooking(
            BookingEntity(
                reference = "VA-20261122-00000001",
                callId = "call_1",
                language = "en",
                checkIn = "2026-12-01",
                checkOut = "2026-12-03",
                nights = 2,
                adults = 2,
                children = 0,
                rooms = 1,
                roomType = "standard",
                guestName = "Test Guest",
                phoneNumber = "+48123123123",
                specialRequests = "",
                status = BookingStatus.CONFIRMED.name,
                createdAt = 1_000L,
                confirmedAt = 1_000L,
                updatedAt = 1_000L,
                extractionConfidence = 1f,
                sttConfidence = 1f,
                inventoryChecked = true,
            ),
        )

        val restartedRepository = BookingRepository(bookings, calls, FakeRoomInventoryDao(inventory))
        restartedRepository.finishCall("call_1", completedSession(confirmed = true))

        assertEquals("VA-20261122-00000001", calls.find("call_1")?.bookingReference)
        assertEquals("COMPLETED", calls.find("call_1")?.finalState)
    }

    @Test
    fun `restore backup recommits active confirmed session lost from backup`() {
        val store = FakeStore(
            results = listOf(
                CommitResult.Stored("VA-first"),
                CommitResult.Stored("VA-recommit"),
            ),
        )
        val session = completedSession(confirmed = true)
        val coordinator = coordinator(store, session)

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("done"))
        coordinator.awaitIdle()
        assertEquals(1, store.commitCalls)
        assertEquals("VA-first", coordinator.committedReference)

        coordinator.restoreBackup("VBACKUP1:...", null)

        assertEquals(2, store.commitCalls)
        assertEquals("VA-recommit", coordinator.committedReference)
        coordinator.shutdown()
    }

    @Test
    fun `restore backup does not clobber state after call changes`() {
        val restoreStarted = CountDownLatch(1)
        val allowRestore = CountDownLatch(1)
        val store = object : FakeStore() {
            override fun restoreBackup(text: String, passphrase: String?) {
                restoreStarted.countDown()
                assertTrue(allowRestore.await(5, TimeUnit.SECONDS))
            }
        }
        var activeCall = CallInfo("call_1", "+48111111111", "incoming", 1_000L)
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { completedSession(confirmed = false).copy(state = BookingState.DATES, callId = activeCall.callId) },
            callProvider = { activeCall },
            worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") },
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.awaitIdle()

        val restoreThread = Thread { coordinator.restoreBackup("VBACKUP1:...", null) }
        restoreThread.start()
        assertTrue(restoreStarted.await(5, TimeUnit.SECONDS))

        activeCall = CallInfo("call_2", "+48222222222", "incoming", 2_000L)
        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        allowRestore.countDown()
        restoreThread.join(5_000)
        coordinator.awaitIdle()

        assertNull(coordinator.committedReference)
        assertTrue(coordinator.status != "backup restored")
        coordinator.shutdown()
    }

    @Test
    fun `recovered call does not clobber state after call changes`() {
        val recoveredStarted = CountDownLatch(1)
        val allowRecovered = CountDownLatch(1)
        val store = object : FakeStore(
            committedCallIds = setOf("call_A"),
            committedReferences = mapOf("call_A" to "VA-A"),
        ) {
            override fun hasCommittedCall(callId: String): Boolean {
                if (callId == "call_A") {
                    recoveredStarted.countDown()
                    assertTrue(allowRecovered.await(5, TimeUnit.SECONDS))
                }
                return super.hasCommittedCall(callId)
            }
        }
        var activeCall = CallInfo("call_A", "+48111111111", "incoming", 1_000L)
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { completedSession(confirmed = true).copy(callId = activeCall.callId) },
            callProvider = { activeCall },
            worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") },
        )

        coordinator.onEvent(VoiceAgentEvent.CallRecovered("call_A"))
        assertTrue(recoveredStarted.await(5, TimeUnit.SECONDS))

        activeCall = CallInfo("call_B", "+48222222222", "incoming", 2_000L)
        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        allowRecovered.countDown()
        coordinator.awaitIdle()

        assertNull(coordinator.committedReference)
        assertEquals("call call_B persisted", coordinator.status)
        coordinator.shutdown()
    }

    @Test
    fun `recovery does not recommit call whose booking was admin-cancelled`() {
        val store = FakeStore(
            committedCallIds = setOf("call_1"),
            committedReferences = mapOf("call_1" to "VA-cancelled"),
        )
        val session = completedSession(confirmed = true)
        val coordinator = coordinator(store, session)

        coordinator.onEvent(VoiceAgentEvent.CallRecovered("call_1"))
        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.awaitIdle()

        assertEquals(0, store.commitCalls)
        assertEquals("VA-cancelled", coordinator.committedReference)
        coordinator.shutdown()
    }

    @Test
    fun `call recovered for different call does not expose previous committed reference`() {
        val store = FakeStore(
            committedCallIds = setOf("call_A"),
            committedReferences = mapOf("call_A" to "VA-A"),
        )
        var activeCall = CallInfo("call_A", "+48111111111", "incoming", 1_000L)
        var session = completedSession(confirmed = true).copy(callId = "call_A")
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { session },
            callProvider = { activeCall },
            worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") },
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmed"))
        coordinator.awaitIdle()
        assertEquals("VA-A", coordinator.committedReference)

        activeCall = CallInfo("call_B", "+48222222222", "incoming", 2_000L)
        session = BookingSession.empty("en", "call_B", "+48222222222")
        coordinator.onEvent(VoiceAgentEvent.CallRecovered("call_B"))

        assertNull(coordinator.committedReferenceForCall("call_B"))
        assertNull(coordinator.committedReference)
        coordinator.awaitIdle()
        assertNull(coordinator.committedReference)
        coordinator.shutdown()
    }

    @Test
    fun `stale call ended does not finish reactivated same call`() {
        val finishStarted = CountDownLatch(1)
        val releaseFinish = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") }
        val store = FakeStore()
        var activeCall = CallInfo("call_1", "+48123456789", "incoming", 1_000L)
        val session = completedSession(confirmed = false).copy(state = BookingState.DATES)
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { session },
            callProvider = { activeCall },
            worker = worker,
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.awaitIdle()
        val finishedBefore = store.finishedCalls

        worker.execute {
            finishStarted.countDown()
            assertTrue(releaseFinish.await(5, TimeUnit.SECONDS))
        }
        assertTrue(finishStarted.await(5, TimeUnit.SECONDS))

        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.onEvent(VoiceAgentEvent.CallRecovered("call_1"))
        releaseFinish.countDown()
        coordinator.awaitIdle()

        assertEquals(finishedBefore, store.finishedCalls)
        assertEquals("call call_1 recovered", coordinator.status)
        coordinator.shutdown()
    }

    @Test
    fun `stale response generated does not persist or commit after same-call reactivation`() {
        val gateStarted = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") }
        val store = FakeStore()
        val call = CallInfo("call_1", "+48123456789", "incoming", 1_000L)
        val staleSession = completedSession(confirmed = true)
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { staleSession },
            callProvider = { call },
            worker = worker,
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.awaitIdle()
        val startedCalls = store.startedCalls

        worker.execute {
            gateStarted.countDown()
            assertTrue(releaseGate.await(5, TimeUnit.SECONDS))
        }
        assertTrue(gateStarted.await(5, TimeUnit.SECONDS))

        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmed"))
        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        releaseGate.countDown()
        coordinator.awaitIdle()

        assertEquals(0, store.commitCalls)
        assertEquals(0, store.updatedCalls)
        assertNull(coordinator.committedReferenceForCall("call_1"))
        assertEquals(startedCalls + 1, store.startedCalls)
        coordinator.shutdown()
    }

    @Test
    fun `call ended retries confirmed commit even after another call becomes active`() {
        val gateStarted = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") }
        val store = FakeStore(
            results = listOf(
                CommitResult.Failed("transient"),
                CommitResult.Stored("VA-1"),
            ),
        )
        var activeCall = CallInfo("call_A", "+48111111111", "incoming", 1_000L)
        var session = completedSession(confirmed = true).copy(callId = "call_A")
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { session },
            callProvider = { activeCall },
            worker = worker,
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("confirmed"))
        coordinator.awaitIdle()
        assertEquals(1, store.commitCalls)
        assertTrue(store.lastCommitResult is CommitResult.Failed)

        worker.execute {
            gateStarted.countDown()
            assertTrue(releaseGate.await(5, TimeUnit.SECONDS))
        }
        assertTrue(gateStarted.await(5, TimeUnit.SECONDS))

        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        activeCall = CallInfo("call_B", "+48222222222", "incoming", 2_000L)
        session = BookingSession.empty("en", "call_B", "+48222222222")
        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        releaseGate.countDown()
        coordinator.awaitIdle()

        assertEquals(2, store.commitCalls)
        assertTrue(store.lastCommitResult is CommitResult.Stored)
        assertNull(coordinator.committedReferenceForCall("call_B"))
        assertEquals("call call_B persisted", coordinator.status)
        coordinator.shutdown()
    }

    private fun coordinator(
        store: FakeStore,
        session: BookingSession,
    ): BookingPersistenceCoordinator = BookingPersistenceCoordinator(
        store = store,
        bookingProvider = { session },
        callProvider = { CallInfo("call_1", "+48123456789", "incoming", 1_000L) },
        worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") },
    )

    private fun completedSession(confirmed: Boolean): BookingSession = BookingSession(
        language = "pl",
        state = BookingState.COMPLETED,
        callId = "call_1",
        checkIn = LocalDate.of(2026, 12, 1),
        checkOut = LocalDate.of(2026, 12, 3),
        nights = 2,
        adults = 2,
        children = 0,
        rooms = 1,
        roomType = "double",
        guestName = "Anna Smith",
        phoneNumber = "+48123456789",
        confirmed = confirmed,
        extractionConfidence = 0.91f,
        sttConfidence = 0.88f,
        transcriptCount = 4,
    )

    private fun sampleBooking(): BookingRecord = BookingRecord(
        reference = "VA-20261122-00000001",
        callId = "call_1",
        language = "pl",
        checkIn = "2026-12-01",
        checkOut = "2026-12-03",
        nights = 2,
        adults = 2,
        children = 0,
        rooms = 1,
        roomType = "double",
        guestName = "Anna Smith",
        phoneNumber = "+48123456789",
        specialRequests = listOf("quiet room"),
        status = BookingStatus.CONFIRMED,
        createdAt = 1_000L,
        confirmedAt = 1_500L,
        updatedAt = 1_500L,
        extractionConfidence = 0.91f,
        sttConfidence = 0.88f,
        inventoryChecked = true,
    )

    private open class FakeStore(
        results: List<CommitResult> = listOf(CommitResult.Stored("VA-test")),
        private val committedCallIds: Set<String> = emptySet(),
        private val committedReferences: Map<String, String> = emptyMap(),
    ) : BookingStore {
        val commitResults = ArrayDeque(results)
        var lastCommitResult: CommitResult? = null
        var startedCalls = 0
        var updatedCalls = 0
        var commitCalls = 0
        var finishedCalls = 0

        override fun startCall(call: CallInfo) {
            startedCalls++
        }

        override fun recordEvent(callId: String, type: String, detail: String?) = Unit

        override fun updateCall(callId: String, session: BookingSession, lastEvent: String?) {
            updatedCalls++
        }

        override fun finishCall(callId: String, session: BookingSession?) {
            finishedCalls++
        }

        override fun commit(session: BookingSession): CommitResult {
            commitCalls++
            val result = commitResults.removeFirstOrNull()
                ?: CommitResult.Failed("no commit result queued")
            lastCommitResult = result
            return result
        }

        override fun changeStatus(
            reference: String,
            to: BookingStatus,
            reason: String?,
        ): StatusChangeResult = StatusChangeResult.Stored

        override fun snapshot(): PersistenceSnapshot = PersistenceSnapshot()

        override fun bookingCount(): Int = if (lastCommitResult is CommitResult.Stored) 1 else 0

        override fun hasCommittedCall(callId: String): Boolean = callId in committedCallIds

        override fun committedReference(callId: String): String? = committedReferences[callId]
    }

    private class FakeRoomInventoryDao(initial: RoomInventoryEntity) : RoomInventoryDao {
        var row: RoomInventoryEntity = initial
        var staleFind: RoomInventoryEntity? = null

        override fun insert(inventory: RoomInventoryEntity): Long {
            if (row.roomType == inventory.roomType) return -1L
            row = inventory
            return 1L
        }

        override fun all(): List<RoomInventoryEntity> = listOf(row)

        override fun find(roomType: String): RoomInventoryEntity? {
            val current = staleFind ?: row
            return current.takeIf { it.roomType == roomType }
        }

        override fun deleteIfEmpty(roomType: String): Int {
            if (row.roomType != roomType || row.reserved > 0) return 0
            row = row.copy(capacity = -1) // sentinel for deleted in this single-row fake
            return 1
        }

        override fun updateCapacity(roomType: String, capacity: Int, now: Long): Int {
            if (row.roomType != roomType) return 0
            row = row.copy(
                capacity = if (capacity < row.reserved) row.reserved else capacity,
                updatedAt = now,
            )
            return 1
        }

        override fun deleteAll() = Unit
    }

    private class StubCallSessionDao : CallSessionDao {
        override fun upsert(call: CallSessionEntity) = Unit
        override fun find(callId: String): CallSessionEntity? = null
        override fun finish(callId: String, endedAt: Long, finalState: String?, reference: String?) = Unit
        override fun setBookingReference(callId: String, reference: String) = Unit
        override fun recordTranscript(callId: String, detail: String?) = Unit
        override fun recordEvent(callId: String, detail: String?) = Unit
        override fun all(): List<CallSessionEntity> = emptyList()
        override fun deleteAll() = Unit
    }

    private open class StubBookingDao : BookingDao() {
        override fun insertBooking(booking: BookingEntity) = Unit
        override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        override fun reserve(roomType: String, rooms: Int, now: Long): Int = 0
        override fun markInventoryChecked(reference: String) = Unit
        override fun statusOf(reference: String): String? = null
        override fun updateStatus(reference: String, status: String, now: Long) = Unit
        override fun allBookings(): List<BookingEntity> = emptyList()
        override fun hasConfirmedBooking(callId: String): Boolean = false
        override fun confirmedReference(callId: String): String? = null
        override fun allHistory(): List<BookingStatusHistoryEntity> = emptyList()
        override fun count(): Int = 0
        override fun deleteBookings() = Unit
        override fun deleteHistory() = Unit
        override fun insertCall(call: CallSessionEntity) = Unit
        override fun deleteCalls() = Unit
        override fun insertInventory(item: RoomInventoryEntity) = Unit
        override fun deleteInventory() = Unit
    }

    private class RecordingCallSessionDao : CallSessionDao {
        private val calls = linkedMapOf<String, CallSessionEntity>()

        override fun upsert(call: CallSessionEntity) {
            calls[call.callId] = call
        }

        override fun find(callId: String): CallSessionEntity? = calls[callId]

        override fun finish(callId: String, endedAt: Long, finalState: String?, reference: String?) {
            val current = calls[callId] ?: return
            calls[callId] = current.copy(
                endedAt = endedAt,
                finalState = finalState,
                bookingReference = reference ?: current.bookingReference,
            )
        }

        override fun setBookingReference(callId: String, reference: String) {
            val current = calls[callId] ?: return
            calls[callId] = current.copy(bookingReference = reference)
        }

        override fun recordTranscript(callId: String, detail: String?) = Unit
        override fun recordEvent(callId: String, detail: String?) = Unit
        override fun all(): List<CallSessionEntity> = calls.values.toList()
        override fun deleteAll() {
            calls.clear()
        }
    }

    private class RecordingBookingDao(private val reserveResult: Int = 0) : BookingDao() {
        private val bookings = mutableListOf<BookingEntity>()

        override fun insertBooking(booking: BookingEntity) {
            bookings += booking
        }

        override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        override fun reserve(roomType: String, rooms: Int, now: Long): Int = reserveResult
        override fun markInventoryChecked(reference: String) = Unit
        override fun statusOf(reference: String): String? = bookings.firstOrNull { it.reference == reference }?.status
        override fun updateStatus(reference: String, status: String, now: Long) = Unit
        override fun allBookings(): List<BookingEntity> = bookings.toList()
        override fun hasConfirmedBooking(callId: String): Boolean = bookings.any { it.callId == callId }
        override fun confirmedReference(callId: String): String? =
            bookings.lastOrNull { it.callId == callId }?.reference
        override fun allHistory(): List<BookingStatusHistoryEntity> = emptyList()
        override fun count(): Int = bookings.size
        override fun deleteBookings() { bookings.clear() }
        override fun deleteHistory() = Unit
        override fun insertCall(call: CallSessionEntity) = Unit
        override fun deleteCalls() = Unit
        override fun insertInventory(item: RoomInventoryEntity) = Unit
        override fun deleteInventory() = Unit
    }
}
