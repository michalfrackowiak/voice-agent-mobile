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
                    callId = "call_2",
                    status = BookingStatus.CANCELLED,
                    confirmedAt = 1_500L,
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
            inventory = listOf(
                RoomInventoryRecord("double", 4, 2, 123L),
                RoomInventoryRecord("suite", 4, 0, 456L),
            ),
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
    fun `restored booking room type is normalized`() {
        val restored = mutableListOf<BookingEntity>()
        val bookings = object : StubBookingDao() {
            override fun insertBooking(booking: BookingEntity) {
                restored += booking
            }
        }

        bookings.replaceAll(
            PersistenceSnapshot(
                bookings = listOf(sampleBooking().copy(roomType = "SUITE")),
            ),
        )

        assertEquals("suite", restored.single().roomType)
    }

    @Test
    fun `backup decode rejects confirmed booking without confirmation time`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(bookings = listOf(sampleBooking().copy(confirmedAt = null))),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects confirmation time on non-confirmed non-cancelled booking`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(
                    sampleBooking().copy(
                        status = BookingStatus.PENDING,
                        confirmedAt = 1_500L,
                        inventoryChecked = false,
                    ),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects confirmed booking without inventory check`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(bookings = listOf(sampleBooking().copy(inventoryChecked = false))),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects inventory checked on non-confirmed non-cancelled booking`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(
                    sampleBooking().copy(
                        status = BookingStatus.PENDING,
                        confirmedAt = null,
                        inventoryChecked = true,
                    ),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects inventory checked booking without confirmation time`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(
                    sampleBooking().copy(
                        status = BookingStatus.CANCELLED,
                        confirmedAt = null,
                        inventoryChecked = true,
                        rooms = 1,
                        roomType = "double",
                    ),
                ),
                inventory = listOf(
                    RoomInventoryRecord("double", capacity = 2, reserved = 1, updatedAt = 1L),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects cancelled booking with confirmation time but no inventory check`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(
                    sampleBooking().copy(
                        status = BookingStatus.CANCELLED,
                        confirmedAt = 1_500L,
                        inventoryChecked = false,
                        rooms = 1,
                        roomType = "double",
                    ),
                ),
                inventory = listOf(
                    RoomInventoryRecord("double", capacity = 2, reserved = 0, updatedAt = 1L),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects invalid booking room count`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(bookings = listOf(sampleBooking().copy(rooms = 0))),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects other impossible booking counts`() {
        val invalidBookings = listOf(
            sampleBooking().copy(nights = 0),
            sampleBooking().copy(adults = 0),
            sampleBooking().copy(adults = 11),
            sampleBooking().copy(children = -1),
            sampleBooking().copy(children = 11),
            sampleBooking().copy(rooms = 11),
        )
        invalidBookings.forEach { booking ->
            val backup = BookingBackupCodec.encode(
                PersistenceSnapshot(bookings = listOf(booking)),
            )
            assertTrue(
                runCatching { BookingBackupCodec.decode(backup) }
                    .exceptionOrNull() is IllegalArgumentException,
            )
        }
    }

    @Test
    fun `backup decode rejects blank booking reference`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(bookings = listOf(sampleBooking().copy(reference = ""))),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects blank call id`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                calls = listOf(
                    CallSessionRecord(
                        callId = "",
                        phoneNumber = null,
                        direction = "inbound",
                        startedAt = 1L,
                    ),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects blank booking call id`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(bookings = listOf(sampleBooking().copy(callId = ""))),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects malformed or out-of-order booking dates`() {
        fun backupFor(checkIn: String, checkOut: String): String = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(sampleBooking().copy(checkIn = checkIn, checkOut = checkOut)),
                inventory = listOf(RoomInventoryRecord("double", 2, 1, 1L)),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backupFor("12/01/2026", "2026-12-03")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { BookingBackupCodec.decode(backupFor("2026-12-04", "2026-12-01")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { BookingBackupCodec.decode(backupFor("2026-12-01", "2026-12-01")) }
                .exceptionOrNull() is IllegalArgumentException,
        )

        val valid = BookingBackupCodec.decode(backupFor("2026-12-01", "2026-12-03"))
        assertEquals("2026-12-01", valid.bookings.single().checkIn)
        assertEquals("2026-12-03", valid.bookings.single().checkOut)
    }

    @Test
    fun `backup decode rejects blank history booking reference`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                history = listOf(
                    BookingStatusChange(
                        bookingReference = "",
                        fromStatus = null,
                        toStatus = BookingStatus.CONFIRMED,
                        reason = "confirmed",
                        changedAt = 1_000L,
                    ),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects history referencing unknown booking`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(sampleBooking()),
                inventory = listOf(RoomInventoryRecord("double", 2, 1, 1L)),
                history = listOf(
                    BookingStatusChange(
                        bookingReference = "VA-20261201-00000099",
                        fromStatus = null,
                        toStatus = BookingStatus.CONFIRMED,
                        reason = "confirmed",
                        changedAt = 1_500L,
                    ),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects forbidden history status transition`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(sampleBooking()),
                inventory = listOf(RoomInventoryRecord("double", 2, 1, 1L)),
                history = listOf(
                    BookingStatusChange(
                        bookingReference = "VA-20261122-00000001",
                        fromStatus = BookingStatus.CONFIRMED,
                        toStatus = BookingStatus.PENDING,
                        reason = "reopened",
                        changedAt = 1_600L,
                    ),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `secure backup inherits history validation and reports the integrity failure`() {
        val backup = BookingBackupCodec.encodeSecure(
            PersistenceSnapshot(
                bookings = listOf(sampleBooking()),
                inventory = listOf(RoomInventoryRecord("double", 2, 1, 1L)),
                history = listOf(
                    BookingStatusChange(
                        bookingReference = "VA-20261122-00000001",
                        fromStatus = BookingStatus.CONFIRMED,
                        toStatus = BookingStatus.PENDING,
                        reason = "reopened",
                        changedAt = 1_600L,
                    ),
                ),
            ),
            "correct horse",
        )

        val error = runCatching { BookingBackupCodec.decodeSecure(backup, "correct horse") }
            .exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(
            "expected the integrity failure, got: ${error?.message}",
            error?.message?.contains("history transition not allowed") == true,
        )
    }

    @Test
    fun `backup decode accepts history with known booking and allowed transition`() {
        val change = BookingStatusChange(
            bookingReference = "VA-20261122-00000001",
            fromStatus = null,
            toStatus = BookingStatus.CONFIRMED,
            reason = "confirmed by caller",
            changedAt = 1_500L,
        )
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(sampleBooking()),
                inventory = listOf(RoomInventoryRecord("double", 2, 1, 1L)),
                history = listOf(change),
            ),
        )

        assertEquals(listOf(change), BookingBackupCodec.decode(backup).history)
    }

    @Test
    fun `backup decode rejects duplicate booking call id`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(
                    sampleBooking().copy(reference = "VA-20261201-AAAA1111", callId = "call-dup"),
                    sampleBooking().copy(reference = "VA-20261201-BBBB2222", callId = "call-dup"),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects duplicate booking reference`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(
                    sampleBooking().copy(reference = "VA-20261201-AAAA1111", callId = "call-1"),
                    sampleBooking().copy(reference = "VA-20261201-AAAA1111", callId = "call-2"),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects duplicate inventory room type`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                inventory = listOf(
                    RoomInventoryRecord("standard", 2, 2, 100L),
                    RoomInventoryRecord("standard", 2, 0, 200L),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects call with booking reference owned by another call`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(
                    sampleBooking().copy(reference = "VA-20261122-00000001", callId = "call_1"),
                    sampleBooking().copy(reference = "VA-20261122-00000002", callId = "call_2"),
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
                        bookingReference = "VA-20261122-00000002",
                        transcriptCount = 7,
                        lastEvent = "done",
                    ),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects inventory reserved mismatch for checked bookings`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                bookings = listOf(
                    sampleBooking().copy(
                        status = BookingStatus.CONFIRMED,
                        confirmedAt = 1_500L,
                        inventoryChecked = true,
                        rooms = 2,
                        roomType = "double",
                    ),
                ),
                inventory = listOf(
                    RoomInventoryRecord("double", capacity = 2, reserved = 0, updatedAt = 1L),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects duplicate call id`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                calls = listOf(
                    CallSessionRecord(
                        callId = "call-dup",
                        phoneNumber = null,
                        direction = "inbound",
                        startedAt = 1L,
                    ),
                    CallSessionRecord(
                        callId = "call-dup",
                        phoneNumber = null,
                        direction = "outbound",
                        startedAt = 2L,
                    ),
                ),
            ),
        )

        assertTrue(
            runCatching { BookingBackupCodec.decode(backup) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects negative call transcript count`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(
                calls = listOf(
                    CallSessionRecord(
                        callId = "call-1",
                        phoneNumber = null,
                        direction = "inbound",
                        startedAt = 1L,
                        transcriptCount = 0,
                    ),
                ),
            ),
        )
        val lines = backup.lines().toMutableList()
        val callIndex = lines.indexOfFirst { it.startsWith("C\t") }
        val call = lines[callIndex].split('\t').toMutableList()
        call[9] = "-1" // transcriptCount
        lines[callIndex] = call.joinToString("\t")

        assertTrue(
            runCatching { BookingBackupCodec.decode(lines.joinToString("\n")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects non-finite booking confidence`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(bookings = listOf(sampleBooking())),
        )
        val lines = backup.lines().toMutableList()
        val bookingIndex = lines.indexOfFirst { it.startsWith("B\t") }
        val booking = lines[bookingIndex].split('\t').toMutableList()
        booking[19] = Float.NaN.toRawBits().toString() // sttConfidence
        lines[bookingIndex] = booking.joinToString("\t")

        assertTrue(
            runCatching { BookingBackupCodec.decode(lines.joinToString("\n")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `backup decode rejects out-of-range booking confidence`() {
        val backup = BookingBackupCodec.encode(
            PersistenceSnapshot(bookings = listOf(sampleBooking())),
        )
        val lines = backup.lines().toMutableList()
        val bookingIndex = lines.indexOfFirst { it.startsWith("B\t") }
        val booking = lines[bookingIndex].split('\t').toMutableList()
        booking[18] = 2.0f.toRawBits().toString() // extractionConfidence
        lines[bookingIndex] = booking.joinToString("\t")

        assertTrue(
            runCatching { BookingBackupCodec.decode(lines.joinToString("\n")) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `restored inventory keys are normalized so admin edits target the same row`() {
        val restored = mutableListOf<RoomInventoryEntity>()
        val bookings = object : StubBookingDao() {
            override fun insertInventory(item: RoomInventoryEntity) {
                restored += item
            }
        }
        bookings.replaceAll(
            PersistenceSnapshot(
                inventory = listOf(RoomInventoryRecord("SUITE", 4, 1, 123L)),
            ),
        )

        assertEquals(1, restored.size)
        val row = restored.single()
        assertEquals("suite", row.roomType)
        assertEquals(4, row.capacity)
        assertEquals(1, row.reserved)

        val inventory = FakeRoomInventoryDao(row)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = inventory,
        )
        assertTrue(repository.updateRoomInventory("SUITE", 5))
        assertEquals(5, inventory.find("suite")?.capacity)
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
    fun `call end retries confirmed commit when same call id is reactivated before worker runs`() {
        val worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") }
        val gate = CountDownLatch(1)
        val store = FakeStore(
            results = listOf(
                CommitResult.Failed("db locked"),
                CommitResult.Stored("VA-001"),
            ),
        )
        val call = CallInfo("call_1", "+48123456789", "incoming", 1_000L)
        val session = completedSession(confirmed = true)
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { session },
            callProvider = { call },
            worker = worker,
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.awaitIdle()
        coordinator.onEvent(VoiceAgentEvent.ResponseGenerated("summary"))
        coordinator.awaitIdle()
        assertEquals(1, store.commitCalls) // transient failure, no terminal commit

        worker.submit(java.util.concurrent.Callable { gate.await(5, TimeUnit.SECONDS) })
        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.onEvent(VoiceAgentEvent.CallStarted) // same callId, new activation before worker runs CallEnded
        gate.countDown()
        coordinator.awaitIdle()

        assertEquals(2, store.commitCalls)
        assertTrue(store.lastCommitResult is CommitResult.Stored)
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
    fun `repository rejects commit when call id is blank`() {
        val bookings = RecordingBookingDao(reserveResult = 1)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )

        val result = repository.commit(completedSession(confirmed = true).copy(callId = ""))

        assertEquals(CommitResult.Rejected("booking has no call id"), result)
        assertEquals(0, bookings.count())
    }

    @Test
    fun `repository rejects commit when booking counts are invalid`() {
        val bookings = RecordingBookingDao(reserveResult = 1)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )
        val valid = completedSession(confirmed = true)

        listOf(
            valid.copy(nights = 0),
            valid.copy(adults = 0),
            valid.copy(adults = 11),
            valid.copy(children = -1),
            valid.copy(children = 11),
            valid.copy(rooms = 0),
            valid.copy(rooms = 11),
        ).forEach { invalid ->
            val result = repository.commit(invalid)
            assertTrue("Expected Rejected but was $result for $invalid", result is CommitResult.Rejected)
        }
        assertEquals(0, bookings.count())

        assertTrue(repository.commit(valid) is CommitResult.Stored)
        assertEquals(1, bookings.count())
    }

    @Test
    fun `repository rejects commit when booking dates are missing`() {
        val bookings = RecordingBookingDao(reserveResult = 1)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )
        val valid = completedSession(confirmed = true)

        assertEquals(
            CommitResult.Rejected("booking has invalid dates"),
            repository.commit(valid.copy(checkIn = null)),
        )
        assertEquals(
            CommitResult.Rejected("booking has invalid dates"),
            repository.commit(valid.copy(checkOut = null)),
        )
        assertEquals(0, bookings.count())
        assertEquals(0, bookings.reserves)

        assertTrue(repository.commit(valid) is CommitResult.Stored)
        assertEquals(1, bookings.count())
        assertEquals(1, bookings.reserves)
    }

    @Test
    fun `repository rejects commit when booking dates are out of order`() {
        val bookings = RecordingBookingDao(reserveResult = 1)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )
        val valid = completedSession(confirmed = true)
        val invalidDates = listOf(
            valid.copy(
                checkIn = LocalDate.of(2026, 12, 3),
                checkOut = LocalDate.of(2026, 12, 1),
            ),
            valid.copy(
                checkIn = LocalDate.of(2026, 12, 1),
                checkOut = LocalDate.of(2026, 12, 1),
            ),
        )

        invalidDates.forEach { invalid ->
            assertEquals(
                CommitResult.Rejected("booking has invalid dates"),
                repository.commit(invalid),
            )
        }
        assertEquals(0, bookings.count())
        assertEquals(0, bookings.reserves)

        assertTrue(repository.commit(valid) is CommitResult.Stored)
        assertEquals(1, bookings.count())
        assertEquals(1, bookings.reserves)
    }

    @Test
    fun `repository commit is idempotent for an already committed call`() {
        val bookings = RecordingBookingDao(reserveResult = 1)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )
        val session = completedSession(confirmed = true)

        val first = repository.commit(session)
        val second = repository.commit(session)

        assertTrue(first is CommitResult.Stored)
        assertEquals(1, bookings.count())
        assertEquals(first, second)
    }

    @Test
    fun `changeStatus to confirmed sets confirmedAt`() {
        val now = 5_000L
        val booking = BookingEntity(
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
            specialRequests = "",
            status = BookingStatus.PENDING.name,
            createdAt = 1_000L,
            confirmedAt = null,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = true,
        )
        val bookings = mutableListOf(booking)
        val dao = object : StubBookingDao() {
            override fun statusOf(reference: String): String? =
                bookings.firstOrNull { it.reference == reference }?.status

            override fun allBookings(): List<BookingEntity> = bookings.toList()

            override fun updateStatus(reference: String, status: String, now: Long) {
                // Mirrors SQL: status, updated_at, and confirmed_at on first confirmation.
                val index = bookings.indexOfFirst { it.reference == reference }
                if (index >= 0) {
                    val current = bookings[index]
                    bookings[index] = current.copy(
                        status = status,
                        updatedAt = now,
                        confirmedAt = if (status == BookingStatus.CONFIRMED.name && current.confirmedAt == null) {
                            now
                        } else {
                            current.confirmedAt
                        },
                    )
                }
            }

            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        }

        dao.changeStatus(booking.reference, BookingStatus.CONFIRMED, "admin confirmed", now)

        assertEquals(now, bookings.single().confirmedAt)
    }

    @Test
    fun `changeStatus to confirmed rejects invalid confirmed booking content`() {
        val now = 5_000L
        val invalid = BookingEntity(
            reference = "VA-20261122-00000001",
            callId = "call_1",
            language = "pl",
            checkIn = "2026-12-01",
            checkOut = "2026-12-06",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "double",
            guestName = null,
            phoneNumber = null,
            specialRequests = "",
            status = BookingStatus.PENDING.name,
            createdAt = 1_000L,
            confirmedAt = null,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var reserves = 0
        val bookings = mutableListOf(invalid)
        val dao = object : StubBookingDao() {
            override fun statusOf(reference: String): String? =
                bookings.firstOrNull { it.reference == reference }?.status
            override fun allBookings(): List<BookingEntity> = bookings.toList()
            override fun reserve(roomType: String, rooms: Int, now: Long): Int { reserves++; return 1 }
            override fun updateStatus(reference: String, status: String, now: Long) {
                val i = bookings.indexOfFirst { it.reference == reference }
                if (i >= 0) bookings[i] = bookings[i].copy(status = status, updatedAt = now, confirmedAt = now)
            }
            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        }

        assertTrue(
            runCatching { dao.changeStatus(invalid.reference, BookingStatus.CONFIRMED, "admin", now) }
                .exceptionOrNull() != null,
        )
        assertEquals(0, reserves)
        assertEquals(BookingStatus.PENDING.name, bookings.single().status)
    }

    @Test
    fun `changeStatus to confirmed reserves inventory when not yet checked`() {
        val now = 5_000L
        val booking = BookingEntity(
            reference = "VA-20261122-00000001",
            callId = "call_1",
            language = "pl",
            checkIn = "2026-12-01",
            checkOut = "2026-12-03",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 2,
            roomType = "double",
            guestName = "Anna Smith",
            phoneNumber = "+48123456789",
            specialRequests = "",
            status = BookingStatus.PENDING.name,
            createdAt = 1_000L,
            confirmedAt = null,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var reservedRoomType: String? = null
        var reservedRooms = -1
        var markedChecked: String? = null
        val dao = object : StubBookingDao() {
            override fun statusOf(reference: String): String? =
                booking.takeIf { it.reference == reference }?.status

            override fun allBookings(): List<BookingEntity> = listOf(booking)

            override fun reserve(roomType: String, rooms: Int, now: Long): Int {
                reservedRoomType = roomType
                reservedRooms = rooms
                return 1
            }

            override fun markInventoryChecked(reference: String) {
                markedChecked = reference
            }

            override fun updateStatus(reference: String, status: String, now: Long) = Unit
            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        }

        dao.changeStatus(booking.reference, BookingStatus.CONFIRMED, "admin confirmed", now)

        assertEquals("double", reservedRoomType)
        assertEquals(2, reservedRooms)
        assertEquals(booking.reference, markedChecked)
    }

    @Test
    fun `changeStatus to confirmed reserves canonical room type for non-canonical booking`() {
        val now = 5_000L
        val booking = BookingEntity(
            reference = "VA-20261122-00000001",
            callId = "call_1",
            language = "pl",
            checkIn = "2026-12-01",
            checkOut = "2026-12-03",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "SUITE",
            guestName = "Anna Smith",
            phoneNumber = "+48123456789",
            specialRequests = "",
            status = BookingStatus.PENDING.name,
            createdAt = 1_000L,
            confirmedAt = null,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var reservedRoomType: String? = null
        var reservedRooms = -1
        var markedChecked: String? = null
        var updatedRoomType: Pair<String, String>? = null
        var updatedStatus: String? = null
        val dao = object : StubBookingDao() {
            override fun statusOf(reference: String): String? =
                booking.takeIf { it.reference == reference }?.status

            override fun allBookings(): List<BookingEntity> = listOf(booking)

            override fun reserve(roomType: String, rooms: Int, now: Long): Int {
                reservedRoomType = roomType
                reservedRooms = rooms
                return 1
            }

            override fun updateRoomType(reference: String, roomType: String) {
                updatedRoomType = reference to roomType
            }

            override fun markInventoryChecked(reference: String) {
                markedChecked = reference
            }

            override fun updateStatus(reference: String, status: String, now: Long) {
                updatedStatus = status
            }
            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        }

        dao.changeStatus(booking.reference, BookingStatus.CONFIRMED, "admin confirmed", now)

        assertEquals("suite", reservedRoomType)
        assertEquals(1, reservedRooms)
        assertEquals(booking.reference to "suite", updatedRoomType)
        assertEquals(booking.reference, markedChecked)
        assertEquals(BookingStatus.CONFIRMED.name, updatedStatus)
    }

    @Test
    fun `changeStatus to confirmed rejects unchecked booking with invalid room count`() {
        val booking = BookingEntity(
            reference = "VA-20261122-00000001",
            callId = "call_1",
            language = "pl",
            checkIn = "2026-12-01",
            checkOut = "2026-12-03",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 0,
            roomType = "double",
            guestName = "Anna Smith",
            phoneNumber = "+48123456789",
            specialRequests = "",
            status = BookingStatus.PENDING.name,
            createdAt = 1_000L,
            confirmedAt = null,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        val bookings = mutableListOf(booking)
        var reserveCalled = false
        val dao = object : StubBookingDao() {
            override fun statusOf(reference: String): String? =
                bookings.firstOrNull { it.reference == reference }?.status

            override fun allBookings(): List<BookingEntity> = bookings.toList()

            override fun reserve(roomType: String, rooms: Int, now: Long): Int {
                reserveCalled = true
                return 1
            }

            override fun markInventoryChecked(reference: String) = Unit

            override fun updateStatus(reference: String, status: String, now: Long) {
                val index = bookings.indexOfFirst { it.reference == reference }
                if (index >= 0) {
                    val current = bookings[index]
                    bookings[index] = current.copy(
                        status = status,
                        updatedAt = now,
                        confirmedAt = if (status == BookingStatus.CONFIRMED.name && current.confirmedAt == null) {
                            now
                        } else {
                            current.confirmedAt
                        },
                    )
                }
            }

            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        }

        val error = runCatching {
            dao.changeStatus(booking.reference, BookingStatus.CONFIRMED, "admin confirmed", 5_000L)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException || error is com.voiceagent.mobile.persistence.core.InsufficientCapacityException)
        assertFalse(reserveCalled)
        assertEquals(BookingStatus.PENDING.name, bookings.single().status)
        assertNull(bookings.single().confirmedAt)
    }

    @Test
    fun `commit rejects unchecked booking with invalid inventory state`() {
        val booking = BookingEntity(
            reference = "VA-20261122-00000001",
            callId = "call_1",
            language = "pl",
            checkIn = "2026-12-01",
            checkOut = "2026-12-03",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 0,
            roomType = "double",
            guestName = "Anna Smith",
            phoneNumber = "+48123456789",
            specialRequests = "",
            status = BookingStatus.CONFIRMED.name,
            createdAt = 1_000L,
            confirmedAt = 1_000L,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var inserted = false
        val dao = object : StubBookingDao() {
            override fun insertBooking(booking: BookingEntity) {
                inserted = true
            }

            override fun reserve(roomType: String, rooms: Int, now: Long): Int = 1
            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        }

        val error = runCatching {
            dao.commit(booking, "double", 0, 2_000L)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException || error is com.voiceagent.mobile.persistence.core.InsufficientCapacityException)
        assertFalse(inserted)
    }

    @Test
    fun `commit rejects confirmed booking with invalid content`() {
        val invalid = BookingEntity(
            reference = "VA-20261126-00000001",
            callId = "call-1",
            language = "pl",
            checkIn = "2026-12-01",
            checkOut = "2026-12-06",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "double",
            guestName = null,
            phoneNumber = null,
            specialRequests = "",
            status = BookingStatus.CONFIRMED.name,
            createdAt = 1_000L,
            confirmedAt = 1_500L,
            updatedAt = 1_500L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var inserted = false
        var reserved = false
        val dao = object : StubBookingDao() {
            override fun insertBooking(booking: BookingEntity) { inserted = true }
            override fun reserve(roomType: String, rooms: Int, now: Long): Int { reserved = true; return 1 }
            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        }

        assertTrue(
            runCatching { dao.commit(invalid, "double", 1, 2_000L) }.exceptionOrNull() != null,
        )
        assertFalse(inserted)
        assertFalse(reserved)
    }

    @Test
    fun `commit rejects non-confirmed booking status`() {
        val booking = BookingEntity(
            reference = "VA-20261126-00000001",
            callId = "call-pending",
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
            specialRequests = "",
            status = BookingStatus.PENDING.name,
            createdAt = 1_000L,
            confirmedAt = null,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var inserted = false
        var reserved = false
        var markedChecked = false
        var historyInserted = false
        val dao = object : StubBookingDao() {
            override fun insertBooking(booking: BookingEntity) {
                inserted = true
            }

            override fun reserve(roomType: String, rooms: Int, now: Long): Int {
                reserved = true
                return 1
            }

            override fun markInventoryChecked(reference: String) {
                markedChecked = true
            }

            override fun insertHistory(history: BookingStatusHistoryEntity) {
                historyInserted = true
            }
        }

        val error = runCatching {
            dao.commit(booking, "double", 1, 2_000L)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertFalse(inserted)
        assertFalse(reserved)
        assertFalse(markedChecked)
        assertFalse(historyInserted)
    }

    @Test
    fun `commit rejects mismatched inventory reservation args`() {
        val booking = BookingEntity(
            reference = "VA-20261126-00000009",
            callId = "call-mismatch",
            language = "en",
            checkIn = "2026-12-01",
            checkOut = "2026-12-03",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 5,
            roomType = "suite",
            guestName = "Alex Smith",
            phoneNumber = "+48123456789",
            specialRequests = "",
            status = BookingStatus.CONFIRMED.name,
            createdAt = 1_000L,
            confirmedAt = 1_000L,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var inserted = false
        var reservedRoomType: String? = null
        var reservedRooms: Int? = null
        var markedChecked = false
        var historyInserted = false
        val dao = object : StubBookingDao() {
            override fun insertBooking(booking: BookingEntity) {
                inserted = true
            }

            override fun reserve(roomType: String, rooms: Int, now: Long): Int {
                reservedRoomType = roomType
                reservedRooms = rooms
                return 1
            }

            override fun markInventoryChecked(reference: String) {
                markedChecked = true
            }

            override fun insertHistory(history: BookingStatusHistoryEntity) {
                historyInserted = true
            }
        }

        val error = runCatching {
            dao.commit(booking, "standard", 1, 2_000L)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertFalse(inserted)
        assertTrue(reservedRoomType == null)
        assertTrue(reservedRooms == null)
        assertFalse(markedChecked)
        assertFalse(historyInserted)
    }

    @Test
    fun `commit rejects blank call id`() {
        val booking = BookingEntity(
            reference = "VA-20261126-00000010",
            callId = " ",
            language = "en",
            checkIn = "2026-12-01",
            checkOut = "2026-12-03",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "double",
            guestName = "Alex Smith",
            phoneNumber = "+48123456789",
            specialRequests = "",
            status = BookingStatus.CONFIRMED.name,
            createdAt = 1_000L,
            confirmedAt = 1_000L,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var inserted = false
        var reserved = false
        var markedChecked = false
        var historyInserted = false
        val dao = object : StubBookingDao() {
            override fun insertBooking(booking: BookingEntity) {
                inserted = true
            }

            override fun reserve(roomType: String, rooms: Int, now: Long): Int {
                reserved = true
                return 1
            }

            override fun markInventoryChecked(reference: String) {
                markedChecked = true
            }

            override fun insertHistory(history: BookingStatusHistoryEntity) {
                historyInserted = true
            }
        }

        val error = runCatching {
            dao.commit(booking, "double", 1, 2_000L)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertFalse(inserted)
        assertFalse(reserved)
        assertFalse(markedChecked)
        assertFalse(historyInserted)
    }

    @Test
    fun `commit reserves canonical room type for equivalent non-canonical arg`() {
        val booking = BookingEntity(
            reference = "VA-20261126-00000011",
            callId = "call-canonical-room",
            language = "en",
            checkIn = "2026-12-01",
            checkOut = "2026-12-03",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "suite",
            guestName = "Alex Smith",
            phoneNumber = "+48123456789",
            specialRequests = "",
            status = BookingStatus.CONFIRMED.name,
            createdAt = 1_000L,
            confirmedAt = 1_000L,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var inserted = false
        var reservedRoomType: String? = null
        var markedChecked = false
        var historyInserted = false
        val dao = object : StubBookingDao() {
            override fun insertBooking(booking: BookingEntity) {
                inserted = true
            }

            override fun reserve(roomType: String, rooms: Int, now: Long): Int {
                reservedRoomType = roomType
                return if (roomType == "suite") 1 else 0
            }

            override fun markInventoryChecked(reference: String) {
                markedChecked = true
            }

            override fun insertHistory(history: BookingStatusHistoryEntity) {
                historyInserted = true
            }
        }

        dao.commit(booking, "SUITE", 1, 2_000L)

        assertTrue(inserted)
        assertEquals("suite", reservedRoomType)
        assertTrue(markedChecked)
        assertTrue(historyInserted)
    }

    @Test
    fun `commit normalizes non-canonical booking room type`() {
        val booking = BookingEntity(
            reference = "VA-20261126-00000012",
            callId = "call-canonical-booking-room",
            language = "en",
            checkIn = "2026-12-01",
            checkOut = "2026-12-03",
            nights = 2,
            adults = 2,
            children = 0,
            rooms = 1,
            roomType = "SUITE",
            guestName = "Alex Smith",
            phoneNumber = "+48123456789",
            specialRequests = "",
            status = BookingStatus.CONFIRMED.name,
            createdAt = 1_000L,
            confirmedAt = 1_000L,
            updatedAt = 1_000L,
            extractionConfidence = 0.91f,
            sttConfidence = 0.88f,
            inventoryChecked = false,
        )
        var inserted: BookingEntity? = null
        var reservedRoomType: String? = null
        var markedChecked = false
        val dao = object : StubBookingDao() {
            override fun insertBooking(booking: BookingEntity) {
                inserted = booking
            }

            override fun reserve(roomType: String, rooms: Int, now: Long): Int {
                reservedRoomType = roomType
                return if (roomType == "suite") 1 else 0
            }

            override fun markInventoryChecked(reference: String) {
                markedChecked = true
            }

            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        }

        dao.commit(booking, "SUITE", 1, 2_000L)

        assertEquals("suite", inserted?.roomType)
        assertEquals("suite", reservedRoomType)
        assertTrue(markedChecked)
    }

    @Test
    fun `repository concurrent commits for same call are idempotent`() {
        val entered = CountDownLatch(2)
        val release = CountDownLatch(1)
        val bookings = object : BookingDao() {
            val items = java.util.concurrent.CopyOnWriteArrayList<BookingEntity>()
            val refChecks = java.util.concurrent.atomic.AtomicInteger(0)

            @Synchronized
            override fun commit(booking: BookingEntity, roomType: String, rooms: Int, now: Long) {
                super.commit(booking, roomType, rooms, now)
            }

            override fun insertBooking(booking: BookingEntity) { items += booking }
            override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
            override fun reserve(roomType: String, rooms: Int, now: Long): Int = 1
            override fun markInventoryChecked(reference: String) = Unit
            override fun statusOf(reference: String): String? =
                items.firstOrNull { it.reference == reference }?.status
            override fun updateStatus(reference: String, status: String, now: Long) = Unit
            override fun updateRoomType(reference: String, roomType: String) {
                val index = items.indexOfFirst { it.reference == reference }
                if (index >= 0) items[index] = items[index].copy(roomType = roomType)
            }
            override fun allBookings(): List<BookingEntity> = items.toList()
            override fun hasConfirmedBooking(callId: String): Boolean = items.any { it.callId == callId }
            override fun confirmedReference(callId: String): String? {
                val ref = items.lastOrNull { it.callId == callId }?.reference
                if (ref == null && refChecks.incrementAndGet() <= 2) {
                    entered.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                }
                return items.lastOrNull { it.callId == callId }?.reference
            }
            override fun allHistory(): List<BookingStatusHistoryEntity> = emptyList()
            override fun count(): Int = items.size
            override fun deleteBookings() { items.clear() }
            override fun deleteHistory() = Unit
            override fun insertCall(call: CallSessionEntity) = Unit
            override fun deleteCalls() = Unit
            override fun insertInventory(item: RoomInventoryEntity) = Unit
            override fun deleteInventory() = Unit
        }

        val repository = BookingRepository(
            bookings,
            StubCallSessionDao(),
            FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )
        val session = completedSession(confirmed = true)
        val results = java.util.concurrent.CopyOnWriteArrayList<CommitResult>()
        val threads = (1..2).map {
            kotlin.concurrent.thread { results += repository.commit(session) }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        release.countDown()
        threads.forEach { it.join(5_000) }

        assertEquals(1, bookings.count())
        assertTrue(results.all { it is CommitResult.Stored })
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
    fun `restore backup does not recommit session after same-call reactivation`() {
        val restoreStarted = CountDownLatch(1)
        val allowRestore = CountDownLatch(1)
        val store = object : FakeStore(
            results = listOf(CommitResult.Stored("VA-stale")),
        ) {
            override fun restoreBackup(text: String, passphrase: String?) {
                restoreStarted.countDown()
                assertTrue(allowRestore.await(5, TimeUnit.SECONDS))
            }
        }
        val call = CallInfo("call_1", "+48123456789", "incoming", 1_000L)
        val staleSession = completedSession(confirmed = true)
        val coordinator = BookingPersistenceCoordinator(
            store = store,
            bookingProvider = { staleSession },
            callProvider = { call },
            worker = Executors.newSingleThreadExecutor { Thread(it, "persistence-test") },
        )

        coordinator.onEvent(VoiceAgentEvent.CallStarted)
        coordinator.awaitIdle()

        val restoreThread = Thread { coordinator.restoreBackup("VBACKUP1:...", null) }
        restoreThread.start()
        assertTrue(restoreStarted.await(5, TimeUnit.SECONDS))

        coordinator.onEvent(VoiceAgentEvent.CallEnded)
        coordinator.onEvent(VoiceAgentEvent.CallStarted) // same call id, new activation generation

        allowRestore.countDown()
        restoreThread.join(5_000)
        coordinator.awaitIdle()

        // CallEnded may save the confirmed booking; restore must not add an extra commit.
        assertEquals(1, store.commitCalls)
        assertNull(coordinator.committedReferenceForCall("call_1"))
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

        // CallEnded must still save the confirmed booking; stale ResponseGenerated must not persist.
        assertEquals(1, store.commitCalls)
        assertTrue(store.lastCommitResult is CommitResult.Stored)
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
        override fun updateRoomType(reference: String, roomType: String) = Unit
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
        var reserves = 0

        override fun insertBooking(booking: BookingEntity) {
            bookings += booking
        }

        override fun insertHistory(history: BookingStatusHistoryEntity) = Unit
        override fun reserve(roomType: String, rooms: Int, now: Long): Int {
            reserves++
            return reserveResult
        }
        override fun markInventoryChecked(reference: String) = Unit
        override fun statusOf(reference: String): String? = bookings.firstOrNull { it.reference == reference }?.status
        override fun updateStatus(reference: String, status: String, now: Long) = Unit
        override fun updateRoomType(reference: String, roomType: String) {
            val index = bookings.indexOfFirst { it.reference == reference }
            if (index >= 0) bookings[index] = bookings[index].copy(roomType = roomType)
        }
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

    @Test
    fun `commit rejects nights mismatch`() {
        val bookings = RecordingBookingDao(reserveResult = 1)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )
        val valid = completedSession(confirmed = true)
        assertTrue(repository.commit(valid.copy(nights = 5)) is CommitResult.Rejected)
        assertEquals(0, bookings.count())
        assertTrue(repository.commit(valid) is CommitResult.Stored)
    }

    @Test
    fun `commit rejects invalid confirmed identity`() {
        val bookings = RecordingBookingDao(reserveResult = 1)
        val repository = BookingRepository(
            bookings = bookings,
            calls = StubCallSessionDao(),
            inventory = FakeRoomInventoryDao(RoomInventoryEntity("double", 20, 0, 0L)),
        )
        val valid = completedSession(confirmed = true)
        assertTrue(
            repository.commit(valid.copy(guestName = "", phoneNumber = "12345")) is CommitResult.Rejected,
        )
        assertEquals(0, bookings.count())
        assertTrue(repository.commit(valid) is CommitResult.Stored)
    }

    @Test
    fun `backup decode rejects invalid confirmed bookings`() {
        val inventory = listOf(RoomInventoryRecord("double", 2, 1, 1L))
        listOf(
            sampleBooking().copy(nights = 5),
            sampleBooking().copy(guestName = "", phoneNumber = "12345"),
        ).forEach { invalid ->
            val encoded = BookingBackupCodec.encode(
                PersistenceSnapshot(bookings = listOf(invalid), inventory = inventory),
            )
            assertTrue(
                runCatching { BookingBackupCodec.decode(encoded) }
                    .exceptionOrNull() is IllegalArgumentException,
            )
        }
        val valid = BookingBackupCodec.encode(
            PersistenceSnapshot(bookings = listOf(sampleBooking()), inventory = inventory),
        )
        assertEquals(1, BookingBackupCodec.decode(valid).bookings.size)
    }
}
