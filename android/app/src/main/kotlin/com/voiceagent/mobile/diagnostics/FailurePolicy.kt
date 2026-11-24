package com.voiceagent.mobile.diagnostics

/** Pure retry/network decisions used by the shell watchdog and admin diagnostics. */
object FailurePolicy {
    data class Retry(val shouldRetry: Boolean, val delayMs: Long, val reason: String)

    fun helperRestart(failureCount: Int, maxAttempts: Int = 3): Retry {
        val attempt = failureCount.coerceAtLeast(0)
        return if (attempt >= maxAttempts.coerceAtLeast(0)) {
            Retry(false, 0L, "helper restart limit reached ($attempt/$maxAttempts)")
        } else {
            Retry(true, 250L * (attempt + 1), "restarting helper (${attempt + 1}/$maxAttempts)")
        }
    }

    /** Classic adbd on loopback survives Wi-Fi loss; otherwise Wi-Fi is required to start. */
    fun canStartWithoutWifi(loopbackAdbAvailable: Boolean, wifiAvailable: Boolean): Boolean =
        loopbackAdbAvailable || wifiAvailable

    enum class MemoryAction { NONE, CLEAR_CACHES, RELEASE_ENGINES }

    /** ComponentCallbacks2 levels: RUNNING_CRITICAL=15, TRIM_MEMORY_COMPLETE=80. */
    fun memoryAction(level: Int): MemoryAction = when {
        level >= 80 || level == 15 -> MemoryAction.RELEASE_ENGINES
        level >= 10 -> MemoryAction.CLEAR_CACHES
        else -> MemoryAction.NONE
    }
}
