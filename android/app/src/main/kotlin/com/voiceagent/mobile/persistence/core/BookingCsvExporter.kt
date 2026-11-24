package com.voiceagent.mobile.persistence.core

import com.voiceagent.mobile.persistence.BookingRecord

/** Deterministic UTF-8 CSV for staff export; strings are quoted only when necessary. */
object BookingCsvExporter {
    private val FORMULA_PREFIXES = setOf('=', '+', '-', '@', '\t', '\r')

    private val header = listOf(
        "reference", "call_id", "language", "check_in", "check_out", "nights", "adults",
        "children", "rooms", "room_type", "guest_name", "phone_number", "special_requests",
        "status", "created_at", "confirmed_at", "updated_at", "extraction_confidence",
        "stt_confidence", "inventory_checked",
    )

    fun export(bookings: List<BookingRecord>): String = buildString {
        appendLine(header.joinToString(","))
        bookings.forEach { booking ->
            listOf(
                booking.reference,
                booking.callId,
                booking.language,
                booking.checkIn,
                booking.checkOut,
                booking.nights,
                booking.adults,
                booking.children,
                booking.rooms,
                booking.roomType,
                booking.guestName,
                booking.phoneNumber,
                booking.specialRequests.joinToString("; "),
                booking.status.name,
                booking.createdAt,
                booking.confirmedAt,
                booking.updatedAt,
                booking.extractionConfidence,
                booking.sttConfidence,
                booking.inventoryChecked,
            ).joinToString(",") { cell(it) }.let(::appendLine)
        }
    }

    private fun cell(value: Any?): String {
        val raw = value?.toString().orEmpty()
        // Spreadsheet apps treat these leading characters as formulas; caller text is untrusted.
        val text = if (value is String && raw.firstOrNull() in FORMULA_PREFIXES) "'$raw" else raw
        return if (text.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"${text.replace("\"", "\"\"")}\""
        } else {
            text
        }
    }
}
