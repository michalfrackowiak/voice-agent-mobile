package com.voiceagent.mobile.persistence

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "call_sessions",
    indices = [Index(value = ["started_at"])],
)
data class CallSessionEntity(
    @PrimaryKey
    @ColumnInfo(name = "call_id")
    val callId: String,
    @ColumnInfo(name = "phone_number")
    val phoneNumber: String? = null,
    val direction: String = "unknown",
    @ColumnInfo(name = "started_at")
    val startedAt: Long,
    @ColumnInfo(name = "ended_at")
    val endedAt: Long? = null,
    val language: String? = null,
    @ColumnInfo(name = "final_state")
    val finalState: String? = null,
    @ColumnInfo(name = "booking_reference")
    val bookingReference: String? = null,
    @ColumnInfo(name = "transcript_count")
    val transcriptCount: Int = 0,
    @ColumnInfo(name = "last_event")
    val lastEvent: String? = null,
)

@Entity(
    tableName = "bookings",
    indices = [
        Index(value = ["reference"], unique = true),
        Index(value = ["call_id"]),
        Index(value = ["status"]),
    ],
)
data class BookingEntity(
    @PrimaryKey
    val reference: String,
    @ColumnInfo(name = "call_id")
    val callId: String?,
    val language: String,
    @ColumnInfo(name = "check_in")
    val checkIn: String,
    @ColumnInfo(name = "check_out")
    val checkOut: String,
    val nights: Int,
    val adults: Int,
    val children: Int,
    val rooms: Int,
    @ColumnInfo(name = "room_type")
    val roomType: String,
    @ColumnInfo(name = "guest_name")
    val guestName: String?,
    @ColumnInfo(name = "phone_number")
    val phoneNumber: String?,
    @ColumnInfo(name = "special_requests")
    val specialRequests: String,
    val status: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "confirmed_at")
    val confirmedAt: Long?,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "extraction_confidence")
    val extractionConfidence: Float,
    @ColumnInfo(name = "stt_confidence")
    val sttConfidence: Float?,
    @ColumnInfo(name = "inventory_checked")
    val inventoryChecked: Boolean = false,
)

@Entity(
    tableName = "room_inventory",
    indices = [Index(value = ["room_type"], unique = true)],
)
data class RoomInventoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "room_type")
    val roomType: String,
    val capacity: Int,
    val reserved: Int,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "booking_status_history",
    indices = [Index(value = ["booking_reference"])],
)
data class BookingStatusHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "booking_reference")
    val bookingReference: String,
    @ColumnInfo(name = "from_status")
    val fromStatus: String?,
    @ColumnInfo(name = "to_status")
    val toStatus: String,
    val reason: String?,
    @ColumnInfo(name = "changed_at")
    val changedAt: Long,
)
