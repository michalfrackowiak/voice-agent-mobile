package com.voiceagent.mobile.admin.security

/** Pure lockout rules for the offline admin PIN gate. */
object PinAttemptPolicy {
    const val MAX_FAILURES = 5
    const val LOCKOUT_MS = 30_000L

    data class State(
        val failures: Int = 0,
        val lockedUntilMs: Long = 0L,
    )

    /** Expired lockouts, impossible persisted lockout pairs, and out-of-range values return to a clean state. */
    fun normalize(state: State, nowMillis: Long): State {
        // Persisted counters/timestamps outside their valid domains are treated as corrupt and
        // reset, rather than being clamped into a plausible-looking (but still wrong) state.
        // A live lockout is only reachable after MAX_FAILURES failures, so both a future
        // lockedUntilMs with fewer failures and MAX_FAILURES without a lockout timestamp are
        // impossible persisted pairs and are treated as corrupt.
        if (state.failures !in 0..MAX_FAILURES || state.lockedUntilMs < 0L) return State()
        if (state.lockedUntilMs > nowMillis && state.failures < MAX_FAILURES) return State()
        if (state.failures == MAX_FAILURES && state.lockedUntilMs == 0L) return State()
        val failures = state.failures
        val lockedUntil = state.lockedUntilMs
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
