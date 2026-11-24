package com.voiceagent.mobile.audio

import android.util.Log
import com.voiceagent.mobile.telecom.LocalCallSessionManager
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Where an agent PCM frame should go, given the current call and the installed connection. */
internal enum class PcmWriteTarget { DROP, BUFFER, DIRECT }

internal fun planPcmWrite(
    currentCallId: String?,
    targetCallId: String,
    discarded: Boolean,
    hasOutput: Boolean,
    installedCallId: String?,
): PcmWriteTarget = when {
    currentCallId == null || currentCallId != targetCallId || discarded -> PcmWriteTarget.DROP
    !hasOutput -> PcmWriteTarget.BUFFER
    installedCallId == targetCallId -> PcmWriteTarget.DIRECT
    // A newer call is current, but the displaced call's output is still installed. Hold its
    // frames for start()/handshake instead of writing them into the old call's stream.
    else -> PcmWriteTarget.BUFFER
}

/**
 * Index of the first failed write, or [frames] when all succeeded. Stops at the first failure so
 * the caller can restore only the frames that were never handed to the (now broken) stream.
 */
internal fun firstFailedWriteIndex(frames: Int, write: (Int) -> Boolean): Int {
    for (index in 0 until frames) {
        if (!write(index)) return index
    }
    return frames
}

/**
 * App-process endpoint of the local call-audio bridge. The shell-UID process connects here and
 * exchanges raw PCM frames; no network server is involved.
 *
 * Frames use [PcmFraming]. The first frame must carry the shared token; a connection is not
 * installed as the active output until that handshake succeeds, so another app on the device
 * cannot inject audio or knock the current shell connection offline.
 *
 * Telecom emits CallStarted while the call is still ringing/dialing, so the greeting is rendered
 * before this channel is started. Frames for the current call are buffered until the handshake
 * completes; frames from a previous call are never flushed into a newer call.
 */
object LocalPcmChannel {
    interface Listener {
        fun onCallerPcm(callId: String, pcm: ByteArray)
        fun onDisconnected(callId: String)
    }

    private const val TAG = "LocalPcmChannel"
    private val worker = Executors.newCachedThreadPool { Thread(it, "local-pcm-${it.hashCode()}") }
    private val writeLock = Any()
    private val running = AtomicBoolean(false)
    private val connectionGeneration = AtomicLong(0)
    private val pendingOutput = PendingPcmBuffer()
    private val discardedCalls = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var server: ServerSocket? = null
    @Volatile private var client: Socket? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var listener: Listener? = null
    @Volatile private var callId: String? = null
    @Volatile private var token: String? = null

    /** Starts listening for the shell process. Safe to call again; replaces any previous session. */
    @Synchronized
    fun start(callId: String, token: String, listener: Listener) {
        discardedCalls.remove(callId)
        stopLocked(keepRunning = true) { it.retain(callId) }
        val generation = connectionGeneration.incrementAndGet()
        this.callId = callId
        this.token = token
        this.listener = listener
        running.set(true)
        try {
            val socket = ServerSocket(AudioConstants.LOCAL_PCM_PORT, 2, InetAddress.getByName("127.0.0.1"))
            server = socket
            worker.execute { acceptLoop(socket, callId, token, listener, generation) }
            Log.i(TAG, "listening on 127.0.0.1:${AudioConstants.LOCAL_PCM_PORT} for $callId")
        } catch (e: Exception) {
            // A bind/start failure keeps the call recoverable; preserve queued greeting PCM like
            // detachForRecovery() so CallAudioBridge can retry without dropping agent audio.
            discardedCalls.remove(callId)
            stopLocked(keepRunning = false) { it.retain(callId) }
            throw e
        }
    }

    fun sendAgentPcm(callId: String, pcm: ByteArray) = write(callId, AudioConstants.TYPE_AGENT_PCM, pcm)

    fun clearPlayback(callId: String) = write(callId, AudioConstants.TYPE_CLEAR, ByteArray(0))

    private fun write(callId: String, type: Int, payload: ByteArray) {
        synchronized(writeLock) {
            // Only the current telecom call may contribute agent audio. A stale TTS/barge-in frame
            // from a displaced call must not clear or join the new call's queued greeting.
            val target = planPcmWrite(
                currentCallId = LocalCallSessionManager.current?.callId,
                targetCallId = callId,
                discarded = discardedCalls.contains(callId),
                hasOutput = output != null,
                installedCallId = this@LocalPcmChannel.callId,
            )
            if (target == PcmWriteTarget.DROP) return
            if (target == PcmWriteTarget.BUFFER) {
                // Buffer even before start(): the greeting is generated while the call is ringing.
                pendingOutput.enqueue(callId, type, payload)
                return
            }
            val stream = output ?: return
            runCatching { PcmFraming.write(stream, type, payload) }
                .onFailure { Log.w(TAG, "PCM write failed", it) }
        }
    }

    /** Stops the channel for [callId] without clearing a newer call's buffered greeting. */
    @Synchronized
    fun stop(callId: String) {
        discardedCalls.add(callId)
        stopLocked { it.clear(callId) }
    }

    /**
     * Tears down a failed helper connection while [callId] is still the active call being
     * recovered. Unlike [stop], the call is not tombstoned and its queued PCM (typically the
     * greeting generated at CallStarted) survives; frames produced during the restart keep
     * buffering and flush once the next handshake succeeds.
     */
    @Synchronized
    fun detachForRecovery(callId: String) {
        discardedCalls.remove(callId)
        stopLocked(keepRunning = false) { it.retain(callId) }
    }

    private fun stopLocked(
        keepRunning: Boolean = false,
        pending: (PendingPcmBuffer) -> Unit = { it.clearAll() },
    ) {
        running.set(keepRunning)
        runCatching { server?.close() }
        runCatching { client?.close() }
        synchronized(writeLock) {
            pending(pendingOutput)
            client = null
            output = null
        }
        server = null
        listener = null
        callId = null
        token = null
    }

    private fun acceptLoop(
        socket: ServerSocket,
        callId: String,
        token: String,
        listener: Listener,
        generation: Long,
    ) {
        while (running.get() && !socket.isClosed) {
            val connection = try {
                socket.accept()
            } catch (_: Exception) {
                return
            }
            if (!running.get()) {
                runCatching { connection.close() }
                return
            }
            // One shell connection at a time; serve() installs it only after the token handshake.
            worker.execute { serve(connection, callId, token, listener, generation) }
        }
    }

    private fun serve(
        connection: Socket,
        callId: String,
        token: String,
        listener: Listener,
        generation: Long,
    ) {
        connection.use { socket ->
            try {
                socket.soTimeout = 0
                val input = socket.getInputStream()
                val first = PcmFraming.read(input)
                if (first == null || first.type != AudioConstants.TYPE_HANDSHAKE ||
                    !handshakeAccepted(token, callId, first.payload)
                ) {
                    Log.w(TAG, "rejected unauthenticated PCM connection for $callId")
                    return
                }
                val install = synchronized(writeLock) {
                    if (!running.get() ||
                        this@LocalPcmChannel.callId != callId ||
                        this@LocalPcmChannel.token != token ||
                        this@LocalPcmChannel.connectionGeneration.get() != generation
                    ) {
                        Log.w(TAG, "rejected stale PCM connection for $callId")
                        null
                    } else {
                        val old = client
                        val stream = socket.getOutputStream()
                        val drained = pendingOutput.drain(callId)
                        val failedAt = firstFailedWriteIndex(drained.size) { index ->
                            val frame = drained[index]
                            runCatching { PcmFraming.write(stream, frame.type, frame.payload) }.isSuccess
                        }
                        if (failedAt < drained.size) {
                            // Only the suffix was never written; replaying the delivered prefix
                            // would make the caller hear the start of the greeting twice.
                            pendingOutput.restoreFront(callId, drained.drop(failedAt))
                            Log.w(
                                TAG,
                                "PCM flush failed for $callId after $failedAt frames; retaining the rest",
                            )
                            null
                        } else {
                            client = connection
                            output = stream
                            old
                        }
                    }
                } ?: return
                runCatching { install.close() }
                Log.i(TAG, "shell PCM connection established for $callId")
                while (running.get()) {
                    val frame = PcmFraming.read(input) ?: break
                    if (frame.type == AudioConstants.TYPE_CALLER_PCM) {
                        val active = synchronized(writeLock) { client === connection }
                        if (!active) break
                        listener.onCallerPcm(callId, frame.payload)
                    }
                }
            } catch (e: Exception) {
                if (running.get()) Log.w(TAG, "PCM connection ended for $callId", e)
            } finally {
                var wasActive = false
                synchronized(writeLock) {
                    if (client === connection) {
                        client = null
                        output = null
                        wasActive = true
                    }
                }
                // A rejected or superseded connection must not trigger helper recovery.
                if (wasActive && running.get()) listener.onDisconnected(callId)
            }
        }
    }
}
