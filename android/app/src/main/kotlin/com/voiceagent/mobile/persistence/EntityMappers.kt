package com.voiceagent.mobile.persistence

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.persistence.core.RoomInventoryAllocator

private const val LIST_SEPARATOR = "\u001f"

internal fun encodeList(values: List<String>): String = values.joinToString(LIST_SEPARATOR)

internal fun decodeList(value: String): List<String> =
    value.takeIf { it.isNotBlank() }?.split(LIST_SEPARATOR) ?: emptyList()

fun CallInfo.toEntity(): CallSessionEntity = CallSessionEntity(
    callId = callId,
    phoneNumber = number?.takeIf { it.isNotBlank() },
    direction = direction,
    startedAt = startedAt,
)

fun CallSessionEntity.withSession(session: BookingSession, event: String?): CallSessionEntity = copy(
    language = session.language,
    finalState = session.state.name,
    transcriptCount = session.transcriptCount,
    lastEvent = event ?: lastEvent,
)

fun BookingSession.toBookingEntity(
    reference: String,
    status: BookingStatus,
    now: Long,
    inventoryChecked: Boolean = false,
): BookingEntity = BookingEntity(
    reference = reference,
    callId = callId,
    language = language,
    checkIn = requireNotNull(checkIn) { "check-in is required to store a booking" }.toString(),
    checkOut = requireNotNull(checkOut) { "check-out is required to store a booking" }.toString(),
    nights = requireNotNull(nights) { "nights are required to store a booking" },
    adults = requireNotNull(adults) { "adult count is required to store a booking" },
    children = children ?: 0,
    rooms = rooms ?: 1,
    roomType = RoomInventoryAllocator.effectiveType(roomType),
    guestName = guestName,
    phoneNumber = phoneNumber,
    specialRequests = encodeList(specialRequests),
    status = status.name,
    createdAt = now,
    confirmedAt = now.takeIf { confirmed },
    updatedAt = now,
    extractionConfidence = extractionConfidence,
    sttConfidence = sttConfidence,
    inventoryChecked = inventoryChecked,
)

fun BookingEntity.toRecord(): BookingRecord = BookingRecord(
    reference = reference,
    callId = callId,
    language = language,
    checkIn = checkIn,
    checkOut = checkOut,
    nights = nights,
    adults = adults,
    children = children,
    rooms = rooms,
    roomType = roomType,
    guestName = guestName,
    phoneNumber = phoneNumber,
    specialRequests = decodeList(specialRequests),
    status = BookingStatus.valueOf(status),
    createdAt = createdAt,
    confirmedAt = confirmedAt,
    updatedAt = updatedAt,
    extractionConfidence = extractionConfidence,
    sttConfidence = sttConfidence,
    inventoryChecked = inventoryChecked,
)

fun CallSessionEntity.toRecord(): CallSessionRecord = CallSessionRecord(
    callId = callId,
    phoneNumber = phoneNumber,
    direction = direction,
    startedAt = startedAt,
    endedAt = endedAt,
    language = language,
    finalState = finalState,
    bookingReference = bookingReference,
    transcriptCount = transcriptCount,
    lastEvent = lastEvent,
)

fun RoomInventoryEntity.toRecord(): RoomInventoryRecord = RoomInventoryRecord(
    roomType = roomType,
    capacity = capacity,
    reserved = reserved,
    updatedAt = updatedAt,
)

fun BookingStatusHistoryEntity.toRecord(): BookingStatusChange = BookingStatusChange(
    bookingReference = bookingReference,
    fromStatus = fromStatus?.let(BookingStatus::valueOf),
    toStatus = BookingStatus.valueOf(toStatus),
    reason = reason,
    changedAt = changedAt,
)

fun BookingRecord.toEntity(): BookingEntity = BookingEntity(
    reference = reference,
    callId = callId,
    language = language,
    checkIn = checkIn,
    checkOut = checkOut,
    nights = nights,
    adults = adults,
    children = children,
    rooms = rooms,
    roomType = RoomInventoryAllocator.effectiveType(roomType),
    guestName = guestName,
    phoneNumber = phoneNumber,
    specialRequests = encodeList(specialRequests),
    status = status.name,
    createdAt = createdAt,
    confirmedAt = confirmedAt,
    updatedAt = updatedAt,
    extractionConfidence = extractionConfidence,
    sttConfidence = sttConfidence,
    inventoryChecked = inventoryChecked,
)

fun CallSessionRecord.toEntity(): CallSessionEntity = CallSessionEntity(
    callId = callId,
    phoneNumber = phoneNumber,
    direction = direction,
    startedAt = startedAt,
    endedAt = endedAt,
    language = language,
    finalState = finalState,
    bookingReference = bookingReference,
    transcriptCount = transcriptCount,
    lastEvent = lastEvent,
)

fun RoomInventoryRecord.toEntity(): RoomInventoryEntity = RoomInventoryEntity(
    // Restored backups may carry non-canonical keys. Normalize at the write boundary so the
    // stored row matches what admin edits target via RoomInventoryAllocator.effectiveType().
    roomType = RoomInventoryAllocator.effectiveType(roomType),
    capacity = capacity,
    reserved = reserved,
    updatedAt = updatedAt,
)

fun BookingStatusChange.toEntity(id: Long = 0L): BookingStatusHistoryEntity = BookingStatusHistoryEntity(
    id = id,
    bookingReference = bookingReference,
    fromStatus = fromStatus?.name,
    toStatus = toStatus.name,
    reason = reason,
    changedAt = changedAt,
)
