package com.voiceagent.mobile

import com.voiceagent.mobile.tts.LanTtsEngine
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets

class LanTtsEngineTest {
    /** Minimal loopback HTTP server so the timeout behavior is exercised through real sockets. */
    private inline fun withHealthServer(
        status: Int = 200,
        delayMs: Long = 0,
        block: (String) -> Unit,
    ) {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val responder = Thread {
            try {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                    while (reader.readLine()?.isNotBlank() == true) { /* drain request headers */ }
                    if (delayMs > 0) Thread.sleep(delayMs)
                    val reason = if (status == 200) "OK" else "Service Unavailable"
                    val body = "ok"
                    val response = buildString {
                        append("HTTP/1.1 $status $reason\r\n")
                        append("Content-Length: ${body.length}\r\n")
                        append("Connection: close\r\n\r\n")
                        append(body)
                    }
                    socket.getOutputStream().use { out ->
                        out.write(response.toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                    }
                }
            } catch (_: Exception) {
                // The client may disconnect on a timeout; the test asserts the observable result.
            }
        }
        responder.isDaemon = true
        responder.start()
        try {
            block("http://127.0.0.1:${server.localPort}")
        } finally {
            server.close()
        }
    }

    @Test
    fun `health check honors the configured read timeout`() {
        // The server answers after 600 ms: past the 200 ms connect timeout but well inside the
        // 1_500 ms read timeout. Using connectTimeoutMs for reads marked it unavailable.
        withHealthServer(status = 200, delayMs = 600) { baseUrl ->
            val engine = LanTtsEngine(
                baseUrl = baseUrl,
                connectTimeoutMs = 200,
                readTimeoutMs = 1_500,
            )
            assertTrue(engine.initialize("pl"))
            assertNull(engine.lastError)
        }
    }

    @Test
    fun `non 2xx health response still fails initialization`() {
        withHealthServer(status = 503) { baseUrl ->
            val engine = LanTtsEngine(baseUrl = baseUrl, readTimeoutMs = 1_500)
            assertTrue(!engine.initialize("pl"))
            assertTrue(engine.lastError?.contains("503") == true)
        }
    }
}
