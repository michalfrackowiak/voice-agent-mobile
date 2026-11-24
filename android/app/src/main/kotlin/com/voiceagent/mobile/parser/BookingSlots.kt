package com.voiceagent.mobile.parser

import java.time.LocalDate

/** Structured fields extracted from one utterance. Confidence is separate from STT confidence. */
data class BookingSlots(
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
    val confidenceByField: Map<String, Float> = emptyMap(),
    val warnings: List<String> = emptyList(),
) {
    val confidence: Float
        get() = if (confidenceByField.isEmpty()) 0f else confidenceByField.values.average().toFloat()

    fun hasSlots(): Boolean = checkIn != null || checkOut != null || nights != null ||
        adults != null || children != null || childAges.isNotEmpty() || rooms != null ||
        roomType != null || guestName != null || phoneNumber != null || specialRequests.isNotEmpty()
}
