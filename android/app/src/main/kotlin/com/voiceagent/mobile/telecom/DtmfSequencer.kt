package com.voiceagent.mobile.telecom

/**
 * Plays one DTMF sequence at a time. Every new command (or cancellation on hangup/reject) bumps a
 * generation token, so delayed callbacks from an older sequence become no-ops. Without this, an
 * earlier sequence's `stopTone()` could cut off the digit a newer sequence had just started.
 *
 * Pure Kotlin: tone I/O and scheduling are injected so the ordering rules are JVM-testable.
 */
internal class DtmfSequencer(
    private val toneDurationMs: Long = DEFAULT_TONE_MS,
    private val toneGapMs: Long = DEFAULT_GAP_MS,
    private val schedule: (Long, () -> Unit) -> Unit,
) {
    data class Target(
        val play: (Char) -> Boolean,
        val stop: () -> Boolean,
        val isCurrent: () -> Boolean,
    )

    private var generation = 0
    private var activeTarget: Target? = null

    /** Starts [digits], superseding any sequence already in flight. */
    fun start(digits: String, target: Target) {
        val token = ++generation
        val previous = activeTarget
        activeTarget = target
        // Telecom holds a single live DTMF tone, so clear the tone on the target that was
        // actually playing - not on the new target, which may belong to a different call. The
        // old sequence's delayed stop will be ignored by its stale generation token.
        runCatching { previous?.stop() }
        playAt(token, digits, 0, target)
    }

    /** Invalidates every pending callback, e.g. when the call is hung up or rejected. */
    fun cancel() {
        generation++
        activeTarget = null
    }

    private fun playAt(token: Int, digits: String, index: Int, target: Target) {
        if (token != generation || !target.isCurrent() || index >= digits.length) return
        if (!target.play(digits[index])) return
        schedule(toneDurationMs) {
            if (token != generation || !target.isCurrent()) return@schedule
            if (!target.stop()) return@schedule
            schedule(toneGapMs) { playAt(token, digits, index + 1, target) }
        }
    }

    private companion object {
        const val DEFAULT_TONE_MS = 120L
        const val DEFAULT_GAP_MS = 70L
    }
}
