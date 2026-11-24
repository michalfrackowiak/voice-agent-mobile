package com.voiceagent.mobile

import com.voiceagent.mobile.diagnostics.DiagnosticsLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsLogTest {
    @Test
    fun `identical entries receive unique sequence keys`() {
        DiagnosticsLog.clear()
        try {
            DiagnosticsLog.record("INFO", "call", "disconnected")
            DiagnosticsLog.record("INFO", "call", "disconnected")

            val logs = DiagnosticsLog.recent(2)

            assertEquals(2, logs.size)
            assertEquals(2, logs.map { it.seq }.distinct().size)
            assertTrue(logs[1].seq > logs[0].seq)
        } finally {
            DiagnosticsLog.clear()
        }
    }
}
