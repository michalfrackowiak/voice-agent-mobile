package com.voiceagent.mobile.admin.security

/** Pure lockout rules for the offline admin PIN gate. */
object PinAttemptPolicy {
    const val MAX_FAILURES = 5
    const val LOCKOUT_MS = 30_000L

    data class State(
        val failures: Int = 0,
        val lockedUntilMs: Long = 0L,
    )

    /** Expired lockouts and out-of-range persisted values return to a clean state. */
    fun normalize(state: State, nowMillis: Long): State {
        val failures = state.failures.coerceIn(0, MAX_FAILURES)
        val lockedUntil = state.lockedUntilMs.coerceAtLeast(0L)
        return if (lockedUntil > 0L && lockedUntil <= nowMillis) {
            State()
        } else {
            State(failures, lockedUntil)
        }
    }

    fun isLocked(state: State, nowMillis: Long): Boolean =
        normalize(state, nowMillis).lockedUntilMs > nowMillis

    fun remainingMs(state: State, nowMillis: Long): Long =
        (normalize(state, nowMillis).lockedUntilMs - nowMillis).coerceAtLeast(0L)

    fun recordFailure(state: State, nowMillis: Long): State {
        val current = normalize(state, nowMillis)
        val failures = current.failures + 1
        return if (failures >= MAX_FAILURES) {
            State(MAX_FAILURES, nowMillis + LOCKOUT_MS)
        } else {
            State(failures)
        }
    }

    fun recordSuccess(): State = State()
}
