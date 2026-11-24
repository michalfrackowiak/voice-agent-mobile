package com.voiceagent.mobile.persistence

/** Local booking lifecycle. Only an explicit verbal confirmation can produce CONFIRMED. */
enum class BookingStatus {
    PENDING,
    CONFIRMED,
    CANCELLED,
    HUMAN_REVIEW,
}

data class BookingRecord(
    val reference: String,
    val callId: String?,
    val language: String,
    val checkIn: String,
    val checkOut: String,
    val nights: Int,
    val adults: Int,
    val children: Int,
    val rooms: Int,
    val roomType: String,
    val guestName: String?,
    val phoneNumber: String?,
    val specialRequests: List<String>,
    val status: BookingStatus,
    val createdAt: Long,
    val confirmedAt: Long?,
    val updatedAt: Long,
    val extractionConfidence: Float,
    val sttConfidence: Float?,
    val inventoryChecked: Boolean,
)

data class CallSessionRecord(
    val callId: String,
    val phoneNumber: String?,
    val direction: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val language: String? = null,
    val finalState: String? = null,
    val bookingReference: String? = null,
    val transcriptCount: Int = 0,
    val lastEvent: String? = null,
)

data class RoomInventoryRecord(
    val roomType: String,
    val capacity: Int,
    val reserved: Int,
    val updatedAt: Long,
)

data class BookingStatusChange(
    val bookingReference: String,
    val fromStatus: BookingStatus?,
    val toStatus: BookingStatus,
    val reason: String?,
    val changedAt: Long,
)

data class PersistenceSnapshot(
    val bookings: List<BookingRecord> = emptyList(),
    val calls: List<CallSessionRecord> = emptyList(),
    val inventory: List<RoomInventoryRecord> = emptyList(),
    val history: List<BookingStatusChange> = emptyList(),
) {
    companion object {
        val EMPTY: PersistenceSnapshot = PersistenceSnapshot()
    }
}

sealed interface CommitResult {
    data class Stored(val reference: String) : CommitResult
    data class Rejected(val reason: String) : CommitResult
    data class Failed(val reason: String) : CommitResult
}

sealed interface StatusChangeResult {
    data object Stored : StatusChangeResult
    data class Rejected(val reason: String) : StatusChangeResult
    data class Failed(val reason: String) : StatusChangeResult
}

/** SDK-free call snapshot supplied by the Telecom layer. */
data class CallInfo(
    val callId: String,
    val number: String?,
    val direction: String,
    val startedAt: Long = System.currentTimeMillis(),
)
