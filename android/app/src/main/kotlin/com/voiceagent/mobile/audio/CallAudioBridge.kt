package com.voiceagent.mobile.audio

import android.content.Context
import android.util.Log
import com.voiceagent.mobile.diagnostics.DiagnosticsLog
import com.voiceagent.mobile.diagnostics.FailurePolicy
import com.voiceagent.mobile.shell.ShellClient
import com.voiceagent.mobile.shell.ShellLauncher
import com.voiceagent.mobile.telecom.LocalCallSessionManager
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Pure teardown decision so the call-keyed shell stop can be regression-tested without Android. */
internal data class CallEndTeardown(val stopLocalChannel: Boolean, val stopShellCall: Boolean)

internal fun planCallEndTeardown(activeCallId: String?, endedCallId: String): CallEndTeardown =
    CallEndTeardown(
        // The local channel is single-session: only its owner may tear it down.
        stopLocalChannel = activeCallId == endedCallId,
        // The shell engine is per-call and stop() ignores a non-matching target.
        stopShellCall = true,
    )

/** Pure watchdog decision: reroute a claimed call once the helper becomes healthy again. */
internal fun planHealthyHelperReroute(
    activeCallId: String?,
    awaitingRoute: Boolean,
    restartFailures: Int,
    recoveryOwner: String?,
): String? = when {
    activeCallId == null -> null
    recoveryOwner != null -> null // recovery owns the helper for another call or this one
    awaitingRoute || restartFailures > 0 -> activeCallId
    else -> null
}

/**
 * A healthy-helper watchdog tick may clear the restart budget only when it actually reroutes.
 * Resetting while recovery still owns the helper would let a slow `ensureRunning()` tick reset the
 * counter mid-sequence and defeat `MAX_HELPER_RESTARTS`.
 */
internal data class HealthyHelperTick(val rerouteCallId: String?, val resetRestartFailures: Boolean)

internal fun planHealthyHelperTick(
    activeCallId: String?,
    awaitingRoute: Boolean,
    restartFailures: Int,
    recoveryOwner: String?,
): HealthyHelperTick {
    val reroute = planHealthyHelperReroute(activeCallId, awaitingRoute, restartFailures, recoveryOwner)
    return HealthyHelperTick(reroute, resetRestartFailures = reroute != null)
}

/**
 * Caller PCM is untagged once it becomes an AudioReceived event, so only frames from the current
 * session may reach STT/barge-in. A displaced call can keep sending frames until its old connection
 * is replaced, and an ended call may still have queued frames.
 */
internal fun planCallerPcmDelivery(
    currentCallId: String?,
    frameCallId: String,
    ended: Boolean,
): Boolean = !ended && currentCallId == frameCallId

internal data class PostLaunchRouteDecision(val awaitingRoute: Boolean, val proceed: Boolean)

/** A newer route claim can win on another thread while the worker is blocked in helper launch. */
internal fun planPostLaunchRoute(activeCallId: String?, callId: String): PostLaunchRouteDecision =
    if (activeCallId != callId) PostLaunchRouteDecision(awaitingRoute = true, proceed = false)
    else PostLaunchRouteDecision(awaitingRoute = false, proceed = true)

/**
 * Recovery/watchdog paths run without the telecom callback that validates session ownership. The
 * bridge's activeCallId can lag the single-session manager when a newer call arrives (call waiting),
 * so both owners must agree before the helper is rebound to [callId].
 */
internal fun canRecoverAudioForCall(
    sessionCallId: String?,
    activeCallId: String?,
    callId: String,
): Boolean = sessionCallId == callId && activeCallId == callId

/**
 * App side of call audio: owns the local PCM endpoint and tells the shell server which call to
 * route. No remote gateway, URL or credentials are involved.
 *
 * The shell helper is a separate process. A PCM disconnect or failed ping starts a bounded recovery
 * sequence and records each attempt in the local diagnostics log.
 */
object CallAudioBridge : LocalPcmChannel.Listener {
    private const val TAG = "CallAudioBridge"
    private const val MAX_HELPER_RESTARTS = 3

    enum class Status { SETUP_REQUIRED, STOPPED, READY }

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "callaudio-bridge") }
    private val watchdog: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { Thread(it, "callaudio-watchdog") }

    @Volatile private var appContext: Context? = null
    @Volatile private var activeCallId: String? = null
    private val recoveringCallId = AtomicReference<String?>(null)
    private val endedCallIds = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var restartFailures = 0
    // Call claimed by route() but not yet handed to a running helper (e.g. pairing/wifi setup).
    @Volatile private var awaitingRoute = false
    val agent = Phase0LocalAgent()

    fun initialize(context: Context) {
        appContext = context.applicationContext
        // Subscribed for debug counters only; playTestTone() is the only way it emits audio.
        VoiceAgentEventBus.subscribe(agent)
        worker.execute { ShellLauncher.ensureRunning(context.applicationContext) }
        watchdog.scheduleWithFixedDelay({ checkHelperHealth() }, 15, 15, TimeUnit.SECONDS)
    }

    override fun onCallerPcm(callId: String, pcm: ByteArray) {
        if (!planCallerPcmDelivery(
                currentCallId = LocalCallSessionManager.current?.callId,
                frameCallId = callId,
                ended = endedCallIds.contains(callId),
            )
        ) return
        VoiceAgentEventBus.emit(VoiceAgentEvent.AudioReceived(pcm))
    }

    override fun onDisconnected(callId: String) {
        VoiceAgentEventBus.emit(VoiceAgentEvent.AudioChannelDisconnected(callId))
        if (activeCallId == callId) recover(callId, "PCM channel disconnected")
    }

    /** Blocking (local socket); call off the main thread. */
    fun status(context: Context): Status = when {
        ShellClient(context).isRunning() -> Status.READY
        !ShellLauncher.isPaired(context) -> Status.SETUP_REQUIRED
        else -> Status.STOPPED
    }

    fun restart(context: Context, onResult: (ShellLauncher.Result) -> Unit) {
        worker.execute {
            ShellClient(context).exit()
            Thread.sleep(300)
            onResult(ShellLauncher.ensureRunning(context.applicationContext))
        }
    }

    /** Call became ACTIVE: start the local channel, then ask the shell to route this call. */
    fun onCallActive(callId: String) = route(callId, resetAgent = true)

    /** Same call after process death: restore audio without restarting the dialogue. */
    fun onCallRecovered(callId: String) {
        DiagnosticsLog.record("WARN", "audio", "restoring audio for $callId")
        route(callId, resetAgent = false)
    }

    private fun route(callId: String, resetAgent: Boolean, force: Boolean = false) {
        val context = appContext ?: return
        if (endedCallIds.contains(callId)) return
        val current = activeCallId
        if (current == callId && !force) return
        if (force && current != callId) return
        // Claim the call before any blocking launch so CallEnded and the watchdog can see it.
        activeCallId = callId
        awaitingRoute = true
        if (current != callId) {
            restartFailures = 0
            if (current != null) recoveringCallId.compareAndSet(current, null)
        }
        if (endedCallIds.contains(callId)) {
            if (activeCallId == callId) {
                activeCallId = null
                awaitingRoute = false
            }
            return
        }
        worker.execute {
            try {
                if (activeCallId != callId || endedCallIds.contains(callId)) return@execute // ended while this route was queued
                val client = ShellClient(context)
                val launch = ShellLauncher.ensureRunning(context)
                if (activeCallId != callId) return@execute // ended during the blocking launch
                if (launch != ShellLauncher.Result.Running) {
                    Log.w(TAG, "call audio unavailable for $callId: $launch")
                    DiagnosticsLog.record("ERROR", "audio", "helper unavailable: $launch")
                    if (launch is ShellLauncher.Result.Failed &&
                        activeCallId == callId &&
                        recoveringCallId.get() != callId
                    ) {
                        recover(callId, "helper unavailable: $launch")
                    }
                    return@execute
                }
                // Past the setup gate: later failures are handled by bounded recovery, so the
                // watchdog must not retry this route forever once the helper is running.
                val postLaunch = planPostLaunchRoute(activeCallId, callId)
                awaitingRoute = postLaunch.awaitingRoute
                if (!postLaunch.proceed) return@execute
                if (activeCallId != callId) {
                    awaitingRoute = true // newer route() claimed ownership during post-launch gate
                    return@execute
                }
                if (resetAgent) agent.reset()
                LocalPcmChannel.start(callId, client.token, this)
                restartFailures = 0
                val reply = client.start(callId)
                if (reply?.optBoolean("ok") == true) {
                    Log.i(TAG, "start $callId -> $reply")
                    DiagnosticsLog.record("INFO", "audio", "routed $callId to shell helper")
                } else {
                    Log.w(TAG, "start failed for $callId: $reply")
                    DiagnosticsLog.record("ERROR", "audio", "helper start failed for $callId: $reply")
                    // Same call is still active and about to be recovered: keep its greeting queued.
                    LocalPcmChannel.detachForRecovery(callId)
                    if (activeCallId == callId && recoveringCallId.get() != callId) {
                        recover(callId, "helper start failed")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "route failed for $callId", e)
                DiagnosticsLog.record(
                    "ERROR",
                    "audio",
                    "route failed for $callId: ${e.message ?: e.javaClass.simpleName}",
                )
                if (activeCallId == callId && recoveringCallId.get() != callId) {
                    recover(callId, "route failed")
                }
            }
        }
    }

    fun onCallEnded(callId: String) {
        endedCallIds.add(callId)
        val teardown = planCallEndTeardown(activeCallId, callId)
        if (teardown.stopLocalChannel) {
            activeCallId = null
            awaitingRoute = false
            recoveringCallId.compareAndSet(callId, null)
        }
        val context = appContext ?: return
        worker.execute {
            if (teardown.stopLocalChannel) {
                LocalPcmChannel.stop(callId)
                restartFailures = 0
            }
            // A failed route for a newer call can leave this call still routed in the shell.
            // The shell stop is call-keyed, so it is safe even when another call owns the helper.
            if (teardown.stopShellCall) ShellClient(context).stop(callId)
        }
    }

    private fun checkHelperHealth() {
        val callId = activeCallId ?: return
        // A displaced call can still own activeCallId until the newer call reaches ACTIVE.
        if (!canRecoverAudioForCall(LocalCallSessionManager.current?.callId, activeCallId, callId)) return
        val context = appContext ?: return
        if (ShellClient(context).isRunning()) {
            val tick = planHealthyHelperTick(
                activeCallId = callId,
                awaitingRoute = awaitingRoute,
                restartFailures = restartFailures,
                recoveryOwner = recoveringCallId.get(),
            )
            if (tick.resetRestartFailures) restartFailures = 0
            tick.rerouteCallId?.let { reroute ->
                DiagnosticsLog.record("INFO", "audio", "helper back for $reroute, rerouting")
                route(reroute, resetAgent = false, force = true)
            }
            return
        }
        DiagnosticsLog.record("WARN", "audio", "helper ping failed during call $callId")
        recover(callId, "helper ping failed")
    }

    /** Bounded reconnect: a dying helper is restarted, but pairing/setup errors stop the loop. */
    private fun recover(callId: String, reason: String) {
        if (!canRecoverAudioForCall(LocalCallSessionManager.current?.callId, activeCallId, callId)) return
        while (true) {
            val owner = recoveringCallId.get()
            if (owner == callId) return // same-call recovery already queued/running
            if (owner != null && activeCallId == owner) return // another active call owns recovery
            if (recoveringCallId.compareAndSet(owner, callId)) break // claim or steal stale gate
        }
        worker.execute { attemptRecovery(callId, reason) }
    }

    private fun attemptRecovery(callId: String, reason: String) {
        if (recoveringCallId.get() != callId) return
        val context = appContext
        if (context == null ||
            !canRecoverAudioForCall(LocalCallSessionManager.current?.callId, activeCallId, callId)
        ) {
            recoveringCallId.compareAndSet(callId, null)
            return
        }
        try {
            val decision = FailurePolicy.helperRestart(restartFailures, MAX_HELPER_RESTARTS)
            if (!decision.shouldRetry) {
                DiagnosticsLog.record("ERROR", "audio", decision.reason)
                awaitingRoute = false
                recoveringCallId.compareAndSet(callId, null)
                return
            }
            DiagnosticsLog.record("WARN", "audio", "$reason: ${decision.reason}")
            restartFailures++
            // The helper is dying but the call is not over; retain its buffered prompt.
            LocalPcmChannel.detachForRecovery(callId)
            val client = ShellClient(context)
            runCatching { client.exit() }
            if (activeCallId != callId) {
                recoveringCallId.compareAndSet(callId, null)
                return
            }
            watchdog.schedule(
                { worker.execute { resumeRecovery(callId) } },
                decision.delayMs,
                TimeUnit.MILLISECONDS,
            )
        } catch (e: Exception) {
            Log.w(TAG, "recovery attempt failed for $callId", e)
            DiagnosticsLog.record(
                "WARN",
                "audio",
                "recovery failed for $callId: ${e.message ?: e.javaClass.simpleName}",
            )
            scheduleRecoveryRetry(callId, "recovery attempt failed")
        }
    }

    private fun resumeRecovery(callId: String) {
        if (recoveringCallId.get() != callId) return
        val context = appContext
        if (context == null ||
            !canRecoverAudioForCall(LocalCallSessionManager.current?.callId, activeCallId, callId)
        ) {
            recoveringCallId.compareAndSet(callId, null)
            return
        }
        try {
            when (val launch = ShellLauncher.ensureRunning(context)) {
                ShellLauncher.Result.Running -> {
                    if (!canRecoverAudioForCall(LocalCallSessionManager.current?.callId, activeCallId, callId)) {
                        recoveringCallId.compareAndSet(callId, null)
                        return
                    }
                    val postLaunch = planPostLaunchRoute(activeCallId, callId)
                    awaitingRoute = postLaunch.awaitingRoute
                    if (!postLaunch.proceed) {
                        recoveringCallId.compareAndSet(callId, null)
                        return
                    }
                    if (activeCallId != callId) {
                        awaitingRoute = true // newer route() claimed ownership during post-launch gate
                        recoveringCallId.compareAndSet(callId, null)
                        return
                    }
                    val client = ShellClient(context)
                    LocalPcmChannel.start(callId, client.token, this)
                    val reply = client.start(callId)
                    if (reply?.optBoolean("ok") == true) {
                        restartFailures = 0
                        DiagnosticsLog.record("INFO", "audio", "helper recovered for $callId")
                        recoveringCallId.compareAndSet(callId, null)
                        return
                    }
                    Log.w(TAG, "recovery start failed for $callId: $reply")
                    DiagnosticsLog.record(
                        "WARN",
                        "audio",
                        "helper start failed during recovery for $callId: $reply",
                    )
                    // Another restart is queued; keep buffering this call's frames until it lands.
                    LocalPcmChannel.detachForRecovery(callId)
                    scheduleRecoveryRetry(callId, "helper start failed during recovery")
                }
                ShellLauncher.Result.PairingRequired, ShellLauncher.Result.NeedsWifi -> {
                    DiagnosticsLog.record("ERROR", "audio", "helper recovery stopped: $launch")
                    awaitingRoute = false
                    recoveringCallId.compareAndSet(callId, null)
                }
                is ShellLauncher.Result.Failed -> scheduleRecoveryRetry(callId, "helper unavailable: $launch")
            }
        } catch (e: Exception) {
            Log.w(TAG, "recovery attempt failed for $callId", e)
            DiagnosticsLog.record(
                "WARN",
                "audio",
                "recovery failed for $callId: ${e.message ?: e.javaClass.simpleName}",
            )
            scheduleRecoveryRetry(callId, "recovery failed")
        }
    }

    private fun scheduleRecoveryRetry(callId: String, reason: String) {
        if (recoveringCallId.get() != callId || activeCallId != callId) {
            recoveringCallId.compareAndSet(callId, null)
            return
        }
        worker.execute { attemptRecovery(callId, reason) }
    }
}
