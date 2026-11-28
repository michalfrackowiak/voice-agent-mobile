package com.voiceagent.mobile.persistence

import android.database.sqlite.SQLiteConstraintException
import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import com.voiceagent.mobile.parser.PhoneRules
import com.voiceagent.mobile.persistence.core.BookingBackupCodec
import com.voiceagent.mobile.persistence.core.BookingCsvExporter
import com.voiceagent.mobile.persistence.core.BookingReferenceGenerator
import com.voiceagent.mobile.persistence.core.InsufficientCapacityException
import com.voiceagent.mobile.persistence.core.RoomInventoryAllocator
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/** Room-backed implementation. All methods are synchronous and must be called off the main thread. */
class BookingRepository(
    private val bookings: BookingDao,
    private val calls: CallSessionDao,
    private val inventory: RoomInventoryDao,
) : BookingStore {
    constructor(database: BookingDatabase) : this(
        database.bookingDao(),
        database.callSessionDao(),
        database.roomInventoryDao(),
    )

    private val generator = BookingReferenceGenerator()
    private val referencesByCall = ConcurrentHashMap<String, String>()

    override fun startCall(call: CallInfo) {
        val existing = calls.find(call.callId)
        if (existing == null) {
            calls.upsert(call.toEntity())
        } else {
            // Recovery/process restart can re-register the same call; preserve accumulated session
            // fields because CallSessionDao.upsert uses REPLACE. Clear ended/final markers so a
            // reactivated same callId is not left marked ended in the DB.
            calls.upsert(
                existing.copy(
                    phoneNumber = call.number?.takeIf { it.isNotBlank() } ?: existing.phoneNumber,
                    direction = call.direction,
                    startedAt = call.startedAt,
                    endedAt = null,
                    finalState = null,
                ),
            )
        }
    }

    override fun recordEvent(callId: String, type: String, detail: String?) {
        if (calls.find(callId) == null) return
        if (type == "transcript") calls.recordTranscript(callId, detail) else calls.recordEvent(callId, detail)
    }

    override fun updateCall(callId: String, session: BookingSession, lastEvent: String?) {
        val current = calls.find(callId) ?: CallSessionEntity(
            callId = callId,
            startedAt = System.currentTimeMillis(),
        )
        calls.upsert(current.withSession(session, lastEvent))
    }

    override fun finishCall(callId: String, session: BookingSession?) {
        calls.finish(
            callId = callId,
            endedAt = System.currentTimeMillis(),
            finalState = session?.state?.name,
            reference = referencesByCall[callId] ?: bookings.confirmedReference(callId),
        )
    }

    override fun commit(session: BookingSession): CommitResult {
        // Enforce the commit invariant at the durability boundary, not just in the coordinator:
        // a CONFIRMED row with a null confirmedAt (or a stale in-progress state) must never be
        // persisted, regardless of which caller reaches this store.
        if (session.state != BookingState.COMPLETED || !session.confirmed) {
            return CommitResult.Rejected("booking is not explicitly completed and confirmed")
        }
        val callId = session.callId?.takeIf { it.isNotBlank() }
            ?: return CommitResult.Rejected("booking has no call id")
        bookings.confirmedReference(callId)?.let { existing ->
            referencesByCall[callId] = existing
            runCatching { calls.setBookingReference(callId, existing) }
            return CommitResult.Stored(existing)
        }
        val roomType = RoomInventoryAllocator.effectiveType(session.roomType)
        val rooms = session.rooms ?: 1
        val nights = session.nights ?: 0
        val adults = session.adults ?: 0
        val children = session.children ?: 0
        if (nights < 1 || adults !in 1..10 || children !in 0..10 || rooms !in 1..10) {
            return CommitResult.Rejected("booking has invalid counts")
        }
        // The mapper requires dates, so reject missing or invalid-order dates here instead of
        // persisting a zero-length stay or throwing at the durability boundary.
        val checkIn = session.checkIn
        val checkOut = session.checkOut
        if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
            return CommitResult.Rejected("booking has invalid dates")
        }
        val actualNights = ChronoUnit.DAYS.between(checkIn, checkOut).toInt()
        if (actualNights < 1 || (session.nights != null && session.nights != actualNights)) {
            return CommitResult.Rejected("booking nights disagree with dates")
        }
        val guestName = session.guestName
        val phoneNumber = session.phoneNumber
        if (guestName.isNullOrBlank() || phoneNumber.isNullOrBlank() || !PhoneRules.isValid(phoneNumber)) {
            return CommitResult.Rejected("booking has invalid guest identity")
        }

        for (attempt in 0 until MAX_REFERENCE_ATTEMPTS) {
            val reference = generator.next()
            val now = System.currentTimeMillis()
            val entity = session.toBookingEntity(reference, BookingStatus.CONFIRMED, now)
            try {
                bookings.commit(entity, roomType, rooms, now)
            } catch (e: AlreadyCommittedException) {
                referencesByCall[callId] = e.reference
                runCatching { calls.setBookingReference(callId, e.reference) }
                return CommitResult.Stored(e.reference)
            } catch (e: SQLiteConstraintException) {
                if (attempt == MAX_REFERENCE_ATTEMPTS - 1) {
                    return CommitResult.Failed("could not allocate a unique booking reference")
                }
                continue
            } catch (e: InsufficientCapacityException) {
                return CommitResult.Rejected(e.message ?: "insufficient room capacity")
            } catch (e: Exception) {
                return CommitResult.Failed(e.message ?: e.javaClass.simpleName)
            }
            // The booking is already durable; a failed call-row update must not report failure.
            referencesByCall[callId] = reference
            runCatching { calls.setBookingReference(callId, reference) }
            return CommitResult.Stored(reference)
        }
        return CommitResult.Failed("could not allocate a unique booking reference")
    }

    override fun changeStatus(
        reference: String,
        to: BookingStatus,
        reason: String?,
    ): StatusChangeResult = try {
        bookings.changeStatus(reference, to, reason, System.currentTimeMillis())
        StatusChangeResult.Stored
    } catch (e: NoSuchBookingException) {
        StatusChangeResult.Rejected(e.message ?: "booking not found")
    } catch (e: IllegalStatusTransitionException) {
        StatusChangeResult.Rejected(e.message ?: "status transition not allowed")
    } catch (e: InsufficientCapacityException) {
        StatusChangeResult.Rejected(e.message ?: "insufficient room capacity")
    } catch (e: Exception) {
        StatusChangeResult.Failed(e.message ?: e.javaClass.simpleName)
    }

    override fun snapshot(): PersistenceSnapshot = bookings.snapshot(calls, inventory)

    override fun exportCsv(): String = BookingCsvExporter.export(snapshot().bookings)

    override fun createBackup(): String = createBackup(null)

    override fun createBackup(passphrase: String?): String = if (passphrase == null) {
        BookingBackupCodec.encode(snapshot())
    } else {
        // Any supplied passphrase must produce VBACKUP2; blank values fail in encodeSecure instead
        // of silently downgrading an "encrypted" export to plaintext.
        BookingBackupCodec.encodeSecure(snapshot(), passphrase)
    }

    override fun restoreBackup(text: String) = restoreBackup(text, null)

    override fun restoreBackup(text: String, passphrase: String?) {
        val snapshot = BookingBackupCodec.decodeAny(text, passphrase)
        bookings.replaceAll(snapshot)
        referencesByCall.clear()
        snapshot.calls.forEach { call ->
            val reference = call.bookingReference
            if (reference != null && call.finalState == "COMPLETED") {
                referencesByCall[call.callId] = reference
            }
        }
    }

    override fun bookingCount(): Int = bookings.count()

    override fun hasCommittedCall(callId: String): Boolean = bookings.hasConfirmedBooking(callId)

    override fun committedReference(callId: String): String? = bookings.confirmedReference(callId)

    override fun updateRoomInventory(roomType: String, capacity: Int): Boolean {
        val normalized = RoomInventoryAllocator.effectiveType(roomType)
        if (capacity < 0) return false
        return inventory.updateCapacity(normalized, capacity, System.currentTimeMillis()) > 0
    }

    override fun addRoomType(roomType: String, capacity: Int): Boolean {
        val normalized = RoomInventoryAllocator.effectiveType(roomType)
        if (capacity < 0) return false
        return inventory.insert(
            RoomInventoryEntity(
                roomType = normalized,
                capacity = capacity,
                reserved = 0,
                updatedAt = System.currentTimeMillis(),
            ),
        ) != -1L
    }

    override fun removeRoomType(roomType: String): Boolean {
        val normalized = RoomInventoryAllocator.effectiveType(roomType)
        if (!RoomInventoryAllocator.canRemove(normalized)) return false
        return inventory.deleteIfEmpty(normalized) > 0
    }

    override fun callSessions(): List<CallSessionRecord> = calls.all().map { it.toRecord() }

    override fun statusHistory(): List<BookingStatusChange> = bookings.allHistory().map { it.toRecord() }

    private companion object {
        const val MAX_REFERENCE_ATTEMPTS = 4
    }
}
