package com.voiceagent.mobile.parser

import com.voiceagent.mobile.conversation.BookingSession
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class ValidationCode {
    MISSING_DATES,
    MISSING_CHECK_IN,
    MISSING_CHECK_OUT,
    PAST_CHECK_IN,
    INVALID_DATE_ORDER,
    INVALID_NIGHTS,
    NIGHTS_MISMATCH,
    TOO_FAR_IN_FUTURE,
    MISSING_ADULTS,
    INVALID_ADULT_COUNT,
    MISSING_CHILDREN,
    INVALID_CHILD_COUNT,
    INVALID_CHILD_AGE,
    MISSING_ROOMS,
    INVALID_ROOM_COUNT,
    TOO_MANY_GUESTS,
    MISSING_GUEST_NAME,
    MISSING_PHONE,
    INVALID_PHONE,
    LOW_CONFIDENCE,
    CONTRADICTORY_INFORMATION,
}

data class ValidationIssue(val code: ValidationCode, val detail: String? = null)

data class ValidationResult(
    val errors: List<ValidationIssue> = emptyList(),
    val warnings: List<ValidationIssue> = emptyList(),
) {
    val isValid: Boolean get() = errors.isEmpty()
}

/** Context-aware checks. The output codes are localized by ConversationPrompts. */
class SlotValidator(
    private val minNights: Int = 1,
    private val maxAdvanceDays: Long = 365,
    private val clock: () -> LocalDate = LocalDate::now,
) {
    fun validate(session: BookingSession): ValidationResult {
        val errors = mutableListOf<ValidationIssue>()
        val warnings = mutableListOf<ValidationIssue>()
        val today = clock()

        when {
            session.checkIn == null && session.checkOut == null ->
                errors += ValidationIssue(ValidationCode.MISSING_DATES)
            session.checkIn == null -> errors += ValidationIssue(ValidationCode.MISSING_CHECK_IN)
            session.checkOut == null -> errors += ValidationIssue(ValidationCode.MISSING_CHECK_OUT)
            else -> {
                if (session.checkIn.isBefore(today)) errors += ValidationIssue(ValidationCode.PAST_CHECK_IN)
                if (!session.checkOut.isAfter(session.checkIn)) {
                    errors += ValidationIssue(ValidationCode.INVALID_DATE_ORDER)
                } else {
                    val actualNights = ChronoUnit.DAYS.between(session.checkIn, session.checkOut).toInt()
                    if (actualNights < minNights) errors += ValidationIssue(ValidationCode.INVALID_NIGHTS)
                    if (session.nights != null && session.nights != actualNights) {
                        errors += ValidationIssue(ValidationCode.NIGHTS_MISMATCH, "$actualNights")
                    }
                    if (session.checkIn.isAfter(today.plusDays(maxAdvanceDays))) {
                        // This must block voice confirmation: the localized prompt tells the caller
                        // to confirm with reception, not to finalize the booking in the agent.
                        errors += ValidationIssue(ValidationCode.TOO_FAR_IN_FUTURE)
                    }
                }
            }
        }

        when {
            session.adults == null -> errors += ValidationIssue(ValidationCode.MISSING_ADULTS)
            session.adults !in 1..10 -> errors += ValidationIssue(ValidationCode.INVALID_ADULT_COUNT)
        }
        when {
            session.children == null -> errors += ValidationIssue(ValidationCode.MISSING_CHILDREN)
            session.children !in 0..10 -> errors += ValidationIssue(ValidationCode.INVALID_CHILD_COUNT)
        }
        if (session.childAges.any { it !in 0..17 }) {
            errors += ValidationIssue(ValidationCode.INVALID_CHILD_AGE)
        }
        if (session.children != null && session.childAges.size > session.children) {
            errors += ValidationIssue(ValidationCode.INVALID_CHILD_AGE, "more ages than children")
        }
        when {
            session.rooms == null -> errors += ValidationIssue(ValidationCode.MISSING_ROOMS)
            session.rooms !in 1..10 -> errors += ValidationIssue(ValidationCode.INVALID_ROOM_COUNT)
        }

        if (session.adults != null && session.children != null && session.rooms != null) {
            val guests = session.adults + session.children
            val capacityPerRoom = when (session.roomType) {
                "single" -> 1
                "family", "suite" -> 4
                else -> 2
            }
            if (guests > session.rooms * capacityPerRoom) {
                errors += ValidationIssue(ValidationCode.TOO_MANY_GUESTS, "$guests")
            }
        }

        if (session.guestName.isNullOrBlank()) errors += ValidationIssue(ValidationCode.MISSING_GUEST_NAME)
        when {
            session.phoneNumber.isNullOrBlank() -> errors += ValidationIssue(ValidationCode.MISSING_PHONE)
            !PhoneRules.isValid(session.phoneNumber) ->
                errors += ValidationIssue(ValidationCode.INVALID_PHONE)
        }

        // A non-null STT confidence of 0f is an explicit weak signal, not "unknown" (null).
        // Only skip the warning when there is no confidence signal at all.
        if (session.confidence < 0.5f &&
            (session.sttConfidence != null || session.extractionConfidence > 0f)
        ) {
            warnings += ValidationIssue(ValidationCode.LOW_CONFIDENCE)
        }
        if (session.lastError?.contains("conflicting", ignoreCase = true) == true) {
            warnings += ValidationIssue(ValidationCode.CONTRADICTORY_INFORMATION)
        }

        return ValidationResult(errors, warnings)
    }
}
