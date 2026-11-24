package com.voiceagent.mobile.shell

import android.os.Process
import android.util.Log
import com.voiceagent.mobile.audio.CallAudioEngine
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.system.exitProcess

/**
 * Entry point of the shell-UID server, launched by [ShellLauncher] through wireless ADB:
 *   app_process /system/bin --nice-name=voiceagent_shell ...ShellServerMain <port> <token> <version>
 *
 * Control protocol: one JSON object per line on 127.0.0.1:<port>, each carrying the token.
 *   {"op":"ping"} -> {"ok":true,"uid":2000,"version":N,"callId":...}
 *   {"op":"start","callId","pcmPort","pcmToken"} / {"op":"stop","callId"} / {"op":"exit"}
 */
/** Control decision for one shell command, so the exit gate is unit-testable pure Kotlin. */
internal enum class ControlDecision { ACCEPT, ACCEPT_AND_EXIT, REJECT }

internal fun controlDecision(exiting: Boolean, op: String): ControlDecision = when {
    exiting -> ControlDecision.REJECT
    op == "exit" -> ControlDecision.ACCEPT_AND_EXIT
    else -> ControlDecision.ACCEPT
}

object ShellServerMain {
    private const val TAG = "VoiceAgentShell"

    /**
     * Set atomically with the first `exit` request, before its reply is written. A helper that has
     * been asked to stop must stop advertising itself as healthy, or the app's `ping()` sees the
     * old process (still tearing down its audio threads) and skips launching a replacement.
     */
    private val exitGate = Any()
    @Volatile private var exiting = false

    @JvmStatic
    fun main(args: Array<String>) {
        val port = args.getOrNull(0)?.toIntOrNull() ?: exitWith("missing port")
        val token = args.getOrNull(1) ?: exitWith("missing token")
        val version = args.getOrNull(2)?.toLongOrNull() ?: 0L

        val context = runCatching { ShellRuntime.install() }
            .onFailure { Log.e(TAG, "shell context unavailable", it) }
            .getOrNull()
        val engine = CallAudioEngine(context)
        val server = try {
            ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"))
        } catch (e: Exception) {
            exitWith("cannot bind 127.0.0.1:$port: $e")
        }
        Log.i(TAG, "listening on 127.0.0.1:$port uid=${Process.myUid()} version=$version")

        while (true) {
            val socket = server.accept()
            Thread({ serve(socket, token, version, engine) }, "shell-control").start()
        }
    }

    private fun serve(socket: Socket, token: String, version: Long, engine: CallAudioEngine) {
        socket.use {
            socket.soTimeout = 10_000
            val reader = socket.getInputStream().bufferedReader()
            val writer = socket.getOutputStream().bufferedWriter()
            val request = JSONObject(reader.readLine() ?: return)
            if (request.optString("token") != token) return
            val decision = synchronized(exitGate) {
                controlDecision(exiting, request.optString("op")).also {
                    if (it == ControlDecision.ACCEPT_AND_EXIT) exiting = true
                }
            }
            val reply = if (decision == ControlDecision.REJECT) {
                JSONObject().put("ok", false).put("error", "helper shutting down")
            } else {
                runCatching { handle(request, version, engine) }
                    .getOrElse { JSONObject().put("ok", false).put("error", it.message ?: it.toString()) }
            }
            writer.write(reply.toString())
            writer.newLine()
            writer.flush()
        }
    }

    private fun handle(request: JSONObject, version: Long, engine: CallAudioEngine): JSONObject {
        val ok = JSONObject().put("ok", true)
        when (request.getString("op")) {
            "ping" -> ok.put("uid", Process.myUid()).put("version", version).put("callId", engine.activeCallId())
            "start" -> engine.start(
                CallAudioEngine.Target(
                    callId = request.getString("callId"),
                    pcmPort = request.getInt("pcmPort"),
                    pcmToken = request.getString("pcmToken"),
                ),
            )
            "stop" -> engine.stop(request.optString("callId").takeIf { it.isNotEmpty() })
            // `exiting` was set atomically in serve() before this reply; shutdown runs off-thread
            // so the acknowledgement is written while later commands are already refused.
            "exit" -> Thread {
                engine.stop()
                Thread.sleep(200)
                exitProcess(0)
            }.start()
            else -> return JSONObject().put("ok", false).put("error", "unknown op")
        }
        return ok
    }

    private fun exitWith(message: String): Nothing {
        Log.e(TAG, message)
        System.err.println(message)
        exitProcess(1)
    }
}
