package com.voiceagent.mobile.conversation

import java.time.LocalDate

/** Mutable booking context for one call. Replaced with a copy on every transition. */
data class BookingSession(
    val language: String,
    val state: BookingState,
    val callId: String? = null,
    val checkIn: LocalDate? = null,
    val checkOut: LocalDate? = null,
    val nights: Int? = null,
    val adults: Int? = null,
    val children: Int? = null,
    val childAges: List<Int> = emptyList(),
    val rooms: Int? = null,
    val roomType: String? = null,
    val guestName: String? = null,
    val phoneNumber: String? = null,
    val specialRequests: List<String> = emptyList(),
    val extractionConfidence: Float = 0f,
    val sttConfidence: Float? = null,
    val confirmed: Boolean = false,
    val attempts: Int = 0,
    val lastError: String? = null,
    val fallbackReason: String? = null,
    val transcriptCount: Int = 0,
    val updatedAt: Long = 0L,
) {
    /** Overall confidence is never allowed to hide a weak field behind a strong transcription. */
    val confidence: Float
        get() = if (sttConfidence == null) extractionConfidence else minOf(extractionConfidence, sttConfidence)

    companion object {
        fun empty(language: String, callId: String? = null, phoneNumber: String? = null): BookingSession =
            BookingSession(
                language = language,
                state = BookingState.GREETING,
                callId = callId,
                phoneNumber = phoneNumber?.takeIf { it.isNotBlank() },
            )
    }
}
