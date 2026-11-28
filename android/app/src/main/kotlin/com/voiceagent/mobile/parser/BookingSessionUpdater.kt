package com.voiceagent.mobile.parser

import com.voiceagent.mobile.conversation.BookingSession
import java.time.temporal.ChronoUnit

/** Applies extracted slots without ever losing already validated information. */
class BookingSessionUpdater {
    fun apply(
        session: BookingSession,
        utterance: ParsedUtterance,
        sttConfidence: Float?,
    ): BookingSession {
        val slots = utterance.slots
        // "Three adults" implies zero children on a first pass, but at confirmation it is only an
        // adult correction: an unmentioned child slot must not erase confirmed children or ages.
        val implicitChildZero = slots.children == 0 && !slots.childrenStated
        val effectiveChildren = if (implicitChildZero) session.children ?: 0 else slots.children
        // A corrected child count invalidates ages collected for the previous count.
        val childrenChanged = effectiveChildren != null && effectiveChildren != session.children
        val next = if (slots.hasSlots()) {
            session.copy(
                language = utterance.language,
                checkIn = slots.checkIn ?: session.checkIn,
                checkOut = slots.checkOut ?: session.checkOut,
                nights = slots.nights ?: session.nights,
                adults = slots.adults ?: session.adults,
                children = effectiveChildren ?: session.children,
                childAges = when {
                    slots.childAges.isNotEmpty() -> slots.childAges
                    childrenChanged || effectiveChildren == 0 -> emptyList()
                    else -> session.childAges
                },
                // A room-type-only mention fabricates an implicit single room; at confirmation
                // it is only a type correction and must not erase an already-confirmed count.
                rooms = when {
                    slots.roomsStated -> slots.rooms ?: session.rooms
                    session.rooms != null -> session.rooms
                    else -> slots.rooms
                },
                roomType = slots.roomType ?: session.roomType,
                guestName = slots.guestName ?: session.guestName,
                phoneNumber = slots.phoneNumber ?: session.phoneNumber,
                specialRequests = when {
                    // One utterance can decline an old request and affirm a new one at once; keep
                    // unrelated saved requests instead of replacing the whole list.
                    slots.specialRequests.isNotEmpty() && slots.declinedSpecialRequests.isNotEmpty() -> {
                        val declined = slots.declinedSpecialRequests.toSet()
                        (session.specialRequests - declined +
                            slots.specialRequests.filterNot { it in declined }).distinct()
                    }
                    slots.specialRequests.isNotEmpty() -> slots.specialRequests
                    slots.declinedSpecialRequests.isNotEmpty() ->
                        session.specialRequests - slots.declinedSpecialRequests.toSet()
                    else -> session.specialRequests
                },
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
        return withConsistentDates(next, slots)
    }

    /**
     * A later utterance may supply only one side of the stay. Derive the missing piece exactly as
     * [DateParser] does for a fresh utterance, so a nights-only or checkout-only correction does
     * not leave a stale value that fails NIGHTS_MISMATCH validation at confirmation.
     */
    private fun withConsistentDates(session: BookingSession, slots: BookingSlots): BookingSession {
        if (slots.checkIn == null && slots.checkOut == null && slots.nights == null) return session
        val newNights = slots.nights?.takeIf { it in 1..90 }
        val checkIn = slots.checkIn ?: session.checkIn
        val checkOut = slots.checkOut ?: session.checkOut
        return when {
            newNights != null && slots.checkOut == null && checkIn != null ->
                session.copy(checkOut = checkIn.plusDays(newNights.toLong()))
            newNights != null && slots.checkIn == null && checkOut != null ->
                session.copy(checkIn = checkOut.minusDays(newNights.toLong()))
            slots.nights == null && checkIn != null && checkOut != null && checkOut.isAfter(checkIn) ->
                session.copy(nights = ChronoUnit.DAYS.between(checkIn, checkOut).toInt())
            else -> session
        }
    }
}
