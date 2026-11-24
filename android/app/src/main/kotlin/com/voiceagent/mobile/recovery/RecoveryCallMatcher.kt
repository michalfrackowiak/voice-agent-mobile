package com.voiceagent.mobile.recovery

import kotlin.math.abs

/**
 * Decides whether a freshly rebound Telecom call is the same one held in the last process's
 * recovery snapshot. The snapshot's call ID must be reused in that case, otherwise call-scoped
 * duplicate-booking protection and dialogue restoration are both lost on process death.
 */
object RecoveryCallMatcher {
    /** Snapshots are refreshed after every response; this only guards against stale replays. */
    private const val MAX_SNAPSHOT_AGE_MS = 30L * 60 * 1_000

    fun preferredCallId(
        saved: CallRecoveryState?,
        number: String?,
        direction: String,
        now: Long = System.currentTimeMillis(),
    ): String? {
        val snapshot = saved ?: return null
        if (snapshot.callId.isBlank()) return null
        if (!snapshot.direction.equals(direction, ignoreCase = true)) return null
        if (!numbersEquivalent(snapshot.phoneNumber, number)) return null
        // A negative/extreme timestamp makes `now - updatedAt` overflow, and abs(Long.MIN_VALUE)
        // is still Long.MIN_VALUE — that would slip past the age gate and replay a stale call ID.
        if (snapshot.updatedAt <= 0L) return null
        if (abs(now - snapshot.updatedAt) > MAX_SNAPSHOT_AGE_MS) return null
        return snapshot.callId
    }

    private fun numbersEquivalent(a: String?, b: String?): Boolean {
        val aDigits = a.orEmpty().filter(Char::isDigit)
        val bDigits = b.orEmpty().filter(Char::isDigit)
        if (aDigits.isEmpty() || bDigits.isEmpty()) return aDigits.isEmpty() && bDigits.isEmpty()
        return aDigits == bDigits || aDigits.takeLast(10) == bDigits.takeLast(10)
    }
}
