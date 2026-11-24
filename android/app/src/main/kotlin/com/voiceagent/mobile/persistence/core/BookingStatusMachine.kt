package com.voiceagent.mobile.persistence.core

import com.voiceagent.mobile.persistence.BookingStatus

data class StatusTransition(
    val allowed: Boolean,
    val reason: String? = null,
)

/** Explicit transitions; terminal CANCELLED cannot be re-opened from the call flow. */
object BookingStatusMachine {
    fun transition(from: BookingStatus, to: BookingStatus): StatusTransition = when (from) {
        BookingStatus.PENDING -> when (to) {
            BookingStatus.CONFIRMED, BookingStatus.CANCELLED, BookingStatus.HUMAN_REVIEW ->
                StatusTransition(true)
            else -> StatusTransition(false, "cannot move $from -> $to")
        }
        BookingStatus.HUMAN_REVIEW -> when (to) {
            BookingStatus.CONFIRMED, BookingStatus.CANCELLED -> StatusTransition(true)
            else -> StatusTransition(false, "cannot move $from -> $to")
        }
        BookingStatus.CONFIRMED -> when (to) {
            BookingStatus.CANCELLED -> StatusTransition(true)
            else -> StatusTransition(false, "cannot move $from -> $to")
        }
        BookingStatus.CANCELLED -> StatusTransition(false, "cancelled bookings are terminal")
    }

    fun allowed(from: BookingStatus, to: BookingStatus): Boolean = transition(from, to).allowed
}
