package com.voiceagent.mobile

import com.voiceagent.mobile.shell.ControlDecision
import com.voiceagent.mobile.shell.controlDecision
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellControlPolicyTest {
    @Test
    fun `live helper accepts control commands`() {
        assertEquals(ControlDecision.ACCEPT, controlDecision(exiting = false, op = "ping"))
        assertEquals(ControlDecision.ACCEPT, controlDecision(exiting = false, op = "start"))
        assertEquals(ControlDecision.ACCEPT_AND_EXIT, controlDecision(exiting = false, op = "exit"))
    }

    @Test
    fun `helper refuses all commands once exit is requested`() {
        // A dying helper must not answer ping with ok:true: ShellLauncher.ensureRunning() would
        // treat it as healthy and skip launching a replacement, leaving the call with no audio.
        assertEquals(ControlDecision.REJECT, controlDecision(exiting = true, op = "ping"))
        assertEquals(ControlDecision.REJECT, controlDecision(exiting = true, op = "start"))
        assertEquals(ControlDecision.REJECT, controlDecision(exiting = true, op = "exit"))
    }
}
