package com.voiceagent.mobile.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.voiceagent.mobile.parser.PhoneRules
import com.voiceagent.mobile.persistence.core.BookingStatusMachine
import com.voiceagent.mobile.persistence.core.InsufficientCapacityException
import com.voiceagent.mobile.persistence.core.RoomInventoryAllocator
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class NoSuchBookingException(reference: String) : IllegalArgumentException("booking not found: $reference")

class IllegalStatusTransitionException(reason: String) : IllegalStateException(reason)

class AlreadyCommittedException(val reference: String) :
    IllegalStateException("booking already committed: $reference")

@Dao
interface CallSessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(call: CallSessionEntity)

    @Query("SELECT * FROM call_sessions WHERE call_id = :callId")
    fun find(callId: String): CallSessionEntity?

    @Query(
        "UPDATE call_sessions SET ended_at = :endedAt, final_state = :finalState, " +
            "booking_reference = COALESCE(:reference, booking_reference) WHERE call_id = :callId",
    )
    fun finish(callId: String, endedAt: Long, finalState: String?, reference: String?)

    @Query("UPDATE call_sessions SET booking_reference = :reference WHERE call_id = :callId")
    fun setBookingReference(callId: String, reference: String)

    @Query(
        "UPDATE call_sessions SET transcript_count = transcript_count + 1, " +
            "last_event = :detail WHERE call_id = :callId",
    )
    fun recordTranscript(callId: String, detail: String?)

    @Query("UPDATE call_sessions SET last_event = :detail WHERE call_id = :callId")
    fun recordEvent(callId: String, detail: String?)

    @Query("SELECT * FROM call_sessions ORDER BY started_at DESC")
    fun all(): List<CallSessionEntity>

    @Query("DELETE FROM call_sessions")
    fun deleteAll()
}

@Dao
abstract class BookingDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun insertBooking(booking: BookingEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun insertHistory(history: BookingStatusHistoryEntity)

    /** Atomic capacity check: zero rows updated means another booking took the last room. */
    @Query(
        "UPDATE room_inventory SET reserved = reserved + :rooms, updated_at = :now " +
            "WHERE room_type = :roomType AND capacity - reserved >= :rooms",
    )
    abstract fun reserve(roomType: String, rooms: Int, now: Long): Int

    @Query("UPDATE bookings SET inventory_checked = 1 WHERE reference = :reference")
    abstract fun markInventoryChecked(reference: String)

    @Query("SELECT status FROM bookings WHERE reference = :reference")
    abstract fun statusOf(reference: String): String?

    @Query(
        "UPDATE bookings SET status = :status, updated_at = :now, " +
            "confirmed_at = CASE WHEN :status = 'CONFIRMED' AND confirmed_at IS NULL THEN :now ELSE confirmed_at END " +
            "WHERE reference = :reference",
    )
    abstract fun updateStatus(reference: String, status: String, now: Long)

    @Query("UPDATE bookings SET room_type = :roomType WHERE reference = :reference")
    abstract fun updateRoomType(reference: String, roomType: String)

    @Query("SELECT * FROM bookings ORDER BY created_at DESC")
    abstract fun allBookings(): List<BookingEntity>

    /** One transaction so backups never mix pre-commit and post-commit table state. */
    @Transaction
    open fun snapshot(
        calls: CallSessionDao,
        inventory: RoomInventoryDao,
    ): PersistenceSnapshot = PersistenceSnapshot(
        bookings = allBookings().map { it.toRecord() },
        calls = calls.all().map { it.toRecord() },
        inventory = inventory.all().map { it.toRecord() },
        history = allHistory().map { it.toRecord() },
    )

    // Any booking row for the call means the call was already committed; admin cancellation
    // changes status but must not allow a recovered process to re-commit and re-reserve inventory.
    @Query("SELECT EXISTS(SELECT 1 FROM bookings WHERE call_id = :callId)")
    abstract fun hasConfirmedBooking(callId: String): Boolean

    @Query("SELECT reference FROM bookings WHERE call_id = :callId ORDER BY rowid DESC LIMIT 1")
    abstract fun confirmedReference(callId: String): String?

    @Query("SELECT * FROM booking_status_history ORDER BY changed_at, id")
    abstract fun allHistory(): List<BookingStatusHistoryEntity>

    @Query("SELECT COUNT(*) FROM bookings")
    abstract fun count(): Int

    @Query("DELETE FROM bookings")
    abstract fun deleteBookings()

    @Query("DELETE FROM booking_status_history")
    abstract fun deleteHistory()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun insertCall(call: CallSessionEntity)

    @Query("DELETE FROM call_sessions")
    abstract fun deleteCalls()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun insertInventory(item: RoomInventoryEntity)

    @Query("DELETE FROM room_inventory")
    abstract fun deleteInventory()

    private fun requireConfirmedContent(booking: BookingEntity) {
        require(booking.nights >= 1) { "confirmed booking has invalid nights" }
        require(booking.adults in 1..10) { "confirmed booking has invalid adults" }
        require(booking.children in 0..10) { "confirmed booking has invalid children" }
        require(booking.rooms in 1..10) { "confirmed booking has invalid rooms" }
        val checkIn = runCatching { LocalDate.parse(booking.checkIn) }.getOrNull()
            ?: throw IllegalArgumentException("confirmed booking has invalid dates")
        val checkOut = runCatching { LocalDate.parse(booking.checkOut) }.getOrNull()
            ?: throw IllegalArgumentException("confirmed booking has invalid dates")
        require(checkOut.isAfter(checkIn)) { "confirmed booking has invalid dates" }
        val actualNights = ChronoUnit.DAYS.between(checkIn, checkOut).toInt()
        require(booking.nights == actualNights) { "confirmed booking nights disagree with dates" }
        val name = booking.guestName
        val phone = booking.phoneNumber
        require(!name.isNullOrBlank() && !phone.isNullOrBlank() && PhoneRules.isValid(phone)) {
            "confirmed booking has invalid guest identity"
        }
    }

    /**
     * Insert first so a duplicate reference aborts before capacity is reserved. Any exception
     * escapes the transaction so Room rolls back both the insert and the inventory decrement.
     */
    @Transaction
    open fun commit(booking: BookingEntity, roomType: String, rooms: Int, now: Long) {
        val callId = booking.callId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("booking has no call id")
        confirmedReference(callId)?.let { existing ->
            throw AlreadyCommittedException(existing)
        }
        val effectiveRoomType = RoomInventoryAllocator.effectiveType(roomType)
        if (effectiveRoomType.isBlank() || rooms <= 0) {
            throw InsufficientCapacityException("no capacity for $effectiveRoomType")
        }
        require(booking.status == BookingStatus.CONFIRMED.name) { "booking is not confirmed" }
        require(booking.confirmedAt != null) { "confirmed booking has no confirmation time" }
        require(!booking.inventoryChecked) { "booking inventory already checked" }
        require(
            effectiveRoomType == RoomInventoryAllocator.effectiveType(booking.roomType),
        ) { "booking room type mismatch" }
        require(rooms == booking.rooms) { "booking room count mismatch" }
        val normalizedBooking = if (booking.roomType == effectiveRoomType) {
            booking
        } else {
            booking.copy(roomType = effectiveRoomType)
        }
        requireConfirmedContent(normalizedBooking)
        insertBooking(normalizedBooking)
        if (reserve(effectiveRoomType, rooms, now) != 1) {
            throw InsufficientCapacityException("no capacity for $effectiveRoomType")
        }
        markInventoryChecked(normalizedBooking.reference)
        insertHistory(
            BookingStatusHistoryEntity(
                bookingReference = normalizedBooking.reference,
                fromStatus = null,
                toStatus = normalizedBooking.status,
                reason = "confirmed by caller",
                changedAt = now,
            ),
        )
    }

    @Transaction
    open fun changeStatus(reference: String, to: BookingStatus, reason: String?, now: Long) {
        val fromName = statusOf(reference) ?: throw NoSuchBookingException(reference)
        val from = BookingStatus.valueOf(fromName)
        val transition = BookingStatusMachine.transition(from, to)
        if (!transition.allowed) {
            throw IllegalStatusTransitionException(transition.reason ?: "transition not allowed")
        }
        if (to == BookingStatus.CONFIRMED) {
            val booking = allBookings().firstOrNull { it.reference == reference }
                ?: throw NoSuchBookingException(reference)
            requireConfirmedContent(booking)
            if (!booking.inventoryChecked) {
                val effectiveRoomType = RoomInventoryAllocator.effectiveType(booking.roomType)
                if (effectiveRoomType.isBlank() || booking.rooms <= 0) {
                    throw InsufficientCapacityException("no capacity for $effectiveRoomType")
                }
                if (reserve(effectiveRoomType, booking.rooms, now) != 1) {
                    throw InsufficientCapacityException("no capacity for $effectiveRoomType")
                }
                if (booking.roomType != effectiveRoomType) {
                    updateRoomType(reference, effectiveRoomType)
                }
                markInventoryChecked(reference)
            }
        }
        updateStatus(reference, to.name, now)
        insertHistory(
            BookingStatusHistoryEntity(
                bookingReference = reference,
                fromStatus = from.name,
                toStatus = to.name,
                reason = reason,
                changedAt = now,
            ),
        )
    }

    @Transaction
    open fun replaceAll(snapshot: PersistenceSnapshot) {
        deleteBookings()
        deleteHistory()
        deleteCalls()
        deleteInventory()
        snapshot.bookings.forEach { insertBooking(it.toEntity()) }
        snapshot.history.forEach { insertHistory(it.toEntity()) }
        snapshot.calls.forEach { insertCall(it.toEntity()) }
        snapshot.inventory.forEach { insertInventory(it.toEntity()) }
    }
}
