package com.voiceagent.mobile.conversation

/** Deterministic reservation flow. No LLM and no network calls are involved. */
enum class BookingState {
    GREETING,
    INTENT,
    DATES,
    GUESTS_AND_ROOMS,
    GUEST_DETAILS,
    VALIDATION,
    CONFIRMATION,
    COMPLETED,
    HUMAN_TAKEOVER,
}
