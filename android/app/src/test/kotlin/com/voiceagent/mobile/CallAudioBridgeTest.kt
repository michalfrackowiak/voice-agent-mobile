package com.voiceagent.mobile

import com.voiceagent.mobile.audio.PcmWriteTarget
import com.voiceagent.mobile.audio.canRecoverAudioForCall
import com.voiceagent.mobile.audio.planCallEndTeardown
import com.voiceagent.mobile.audio.planCallerPcmDelivery
import com.voiceagent.mobile.audio.planHealthyHelperReroute
import com.voiceagent.mobile.audio.planHealthyHelperTick
import com.voiceagent.mobile.audio.planPcmWrite
import com.voiceagent.mobile.audio.planPostLaunchRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAudioBridgeTest {
    @Test
    fun `ended call always stops shell audio even when another call is active`() {
        val teardown = planCallEndTeardown(activeCallId = "call-B", endedCallId = "call-A")

        assertTrue(teardown.stopShellCall)
        assertFalse(teardown.stopLocalChannel)
    }

    @Test
    fun `ended active call tears down both local channel and shell audio`() {
        val teardown = planCallEndTeardown(activeCallId = "call-A", endedCallId = "call-A")

        assertTrue(teardown.stopShellCall)
        assertTrue(teardown.stopLocalChannel)
    }

    @Test
    fun `call still awaiting setup route is rerouted when helper recovers`() {
        val callId = planHealthyHelperReroute(
            activeCallId = "call-A",
            awaitingRoute = true,
            restartFailures = 0,
            recoveryOwner = null,
        )

        assertEquals("call-A", callId)
    }

    @Test
    fun `healthy routed call is not rerouted every watchdog tick`() {
        assertNull(
            planHealthyHelperReroute(
                activeCallId = "call-A",
                awaitingRoute = false,
                restartFailures = 0,
                recoveryOwner = null,
            ),
        )
    }

    @Test
    fun `recovery owning the helper blocks a watchdog reroute`() {
        assertNull(
            planHealthyHelperReroute(
                activeCallId = "call-A",
                awaitingRoute = true,
                restartFailures = 2,
                recoveryOwner = "call-A",
            ),
        )
    }

    @Test
    fun `watchdog does not reset restart budget while recovery owns the helper`() {
        val tick = planHealthyHelperTick(
            activeCallId = "call-A",
            awaitingRoute = true,
            restartFailures = 2,
            recoveryOwner = "call-A",
        )

        assertNull(tick.rerouteCallId)
        assertFalse(tick.resetRestartFailures)
    }

    @Test
    fun `watchdog reroute clears the restart budget`() {
        val tick = planHealthyHelperTick(
            activeCallId = "call-A",
            awaitingRoute = false,
            restartFailures = 3,
            recoveryOwner = null,
        )

        assertEquals("call-A", tick.rerouteCallId)
        assertTrue(tick.resetRestartFailures)
    }

    @Test
    fun `healthy routed call watchdog tick leaves the restart budget alone`() {
        val tick = planHealthyHelperTick(
            activeCallId = "call-A",
            awaitingRoute = false,
            restartFailures = 0,
            recoveryOwner = null,
        )

        assertNull(tick.rerouteCallId)
        assertFalse(tick.resetRestartFailures)
    }

    @Test
    fun `post-launch route aborts when a newer call claimed ownership`() {
        val decision = planPostLaunchRoute(activeCallId = "call-B", callId = "call-A")

        assertTrue(decision.awaitingRoute)
        assertFalse(decision.proceed)
    }

    @Test
    fun `post-launch route proceeds for the still-active call`() {
        val decision = planPostLaunchRoute(activeCallId = "call-A", callId = "call-A")

        assertFalse(decision.awaitingRoute)
        assertTrue(decision.proceed)
    }

    @Test
    fun `displaced call cannot resume audio recovery`() {
        assertTrue(canRecoverAudioForCall("call-A", "call-A", "call-A"))
        // Call waiting made B current while the bridge still claims A: A must not be rebound.
        assertFalse(canRecoverAudioForCall("call-B", "call-A", "call-A"))
        assertFalse(canRecoverAudioForCall(null, "call-A", "call-A"))
        // The bridge claim can also lag behind the current session.
        assertFalse(canRecoverAudioForCall("call-B", "call-A", "call-B"))
    }

    @Test
    fun `stale call pcm is dropped`() {
        assertEquals(
            PcmWriteTarget.DROP,
            planPcmWrite(
                currentCallId = "call-B",
                targetCallId = "call-A",
                discarded = false,
                hasOutput = true,
                installedCallId = "call-A",
            ),
        )
    }

    @Test
    fun `discarded call pcm is dropped`() {
        assertEquals(
            PcmWriteTarget.DROP,
            planPcmWrite(
                currentCallId = "call-A",
                targetCallId = "call-A",
                discarded = true,
                hasOutput = true,
                installedCallId = "call-A",
            ),
        )
    }

    @Test
    fun `pcm is buffered before any output is installed`() {
        assertEquals(
            PcmWriteTarget.BUFFER,
            planPcmWrite(
                currentCallId = "call-A",
                targetCallId = "call-A",
                discarded = false,
                hasOutput = false,
                installedCallId = null,
            ),
        )
    }

    @Test
    fun `current call pcm writes directly to its installed output`() {
        assertEquals(
            PcmWriteTarget.DIRECT,
            planPcmWrite(
                currentCallId = "call-A",
                targetCallId = "call-A",
                discarded = false,
                hasOutput = true,
                installedCallId = "call-A",
            ),
        )
    }

    @Test
    fun `new current call pcm is buffered while displaced call output remains installed`() {
        assertEquals(
            PcmWriteTarget.BUFFER,
            planPcmWrite(
                currentCallId = "call-B",
                targetCallId = "call-B",
                discarded = false,
                hasOutput = true,
                installedCallId = "call-A",
            ),
        )
    }

    @Test
    fun `same call pcm keeps buffering after a recovery detach`() {
        // detachForRecovery() leaves the call current and untombstoned but clears the dead output.
        assertEquals(
            PcmWriteTarget.BUFFER,
            planPcmWrite(
                currentCallId = "call-A",
                targetCallId = "call-A",
                discarded = false,
                hasOutput = false,
                installedCallId = null,
            ),
        )
    }

    @Test
    fun `same call pcm keeps buffering after a start failure cleanup`() {
        // A recoverable LocalPcmChannel.start() failure must not tombstone the active call; route()
        // schedules recovery and queued greeting PCM must remain bufferable.
        assertEquals(
            PcmWriteTarget.BUFFER,
            planPcmWrite(
                currentCallId = "call-A",
                targetCallId = "call-A",
                discarded = false,
                hasOutput = false,
                installedCallId = null,
            ),
        )
    }

    @Test
    fun `a stopped call pcm is dropped even when the call is still current`() {
        // Contrast with the recovery path: stop() tombstones the call, so its frames are lost.
        assertEquals(
            PcmWriteTarget.DROP,
            planPcmWrite(
                currentCallId = "call-A",
                targetCallId = "call-A",
                discarded = true,
                hasOutput = false,
                installedCallId = null,
            ),
        )
    }

    @Test
    fun `caller pcm from displaced call is not delivered`() {
        assertFalse(
            planCallerPcmDelivery(
                currentCallId = "call-B",
                frameCallId = "call-A",
                ended = false,
            ),
        )
    }

    @Test
    fun `caller pcm with no active session is not delivered`() {
        assertFalse(
            planCallerPcmDelivery(
                currentCallId = null,
                frameCallId = "call-A",
                ended = false,
            ),
        )
    }

    @Test
    fun `ended call caller pcm is not delivered`() {
        assertFalse(
            planCallerPcmDelivery(
                currentCallId = "call-A",
                frameCallId = "call-A",
                ended = true,
            ),
        )
    }

    @Test
    fun `current call caller pcm is delivered`() {
        assertTrue(
            planCallerPcmDelivery(
                currentCallId = "call-A",
                frameCallId = "call-A",
                ended = false,
            ),
        )
    }
}
