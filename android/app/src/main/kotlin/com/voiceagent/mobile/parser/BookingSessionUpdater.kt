package com.voiceagent.mobile.parser

import com.voiceagent.mobile.conversation.BookingSession

/** Applies extracted slots without ever losing already validated information. */
class BookingSessionUpdater {
    fun apply(
        session: BookingSession,
        utterance: ParsedUtterance,
        sttConfidence: Float?,
    ): BookingSession {
        val slots = utterance.slots
        // A corrected child count invalidates ages collected for the previous count.
        val childrenChanged = slots.children != null && slots.children != session.children
        val next = if (slots.hasSlots()) {
            session.copy(
                language = utterance.language,
                checkIn = slots.checkIn ?: session.checkIn,
                checkOut = slots.checkOut ?: session.checkOut,
                nights = slots.nights ?: session.nights,
                adults = slots.adults ?: session.adults,
                children = slots.children ?: session.children,
                childAges = when {
                    slots.childAges.isNotEmpty() -> slots.childAges
                    childrenChanged || slots.children == 0 -> emptyList()
                    else -> session.childAges
                },
                rooms = slots.rooms ?: session.rooms,
                roomType = slots.roomType ?: session.roomType,
                guestName = slots.guestName ?: session.guestName,
                phoneNumber = slots.phoneNumber ?: session.phoneNumber,
                specialRequests = slots.specialRequests.ifEmpty { session.specialRequests },
                extractionConfidence = slots.confidence.takeIf { it > 0f } ?: session.extractionConfidence,
                sttConfidence = sttConfidence ?: session.sttConfidence,
                confirmed = false,
                attempts = 0,
                lastError = slots.warnings.joinToString("; ").ifBlank { null },
                transcriptCount = session.transcriptCount + 1,
                updatedAt = System.currentTimeMillis(),
            )
        } else {
            session.copy(
                language = utterance.language,
                sttConfidence = sttConfidence ?: session.sttConfidence,
                transcriptCount = session.transcriptCount + 1,
                updatedAt = System.currentTimeMillis(),
            )
        }
        return next
    }
}
