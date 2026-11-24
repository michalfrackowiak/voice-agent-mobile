package com.voiceagent.mobile.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * `AudioTrack.write()` returns the byte count on success or a negative error code (ERROR,
 * ERROR_BAD_VALUE, ERROR_DEAD_OBJECT, INVALID_OPERATION). A negative result means the playback
 * path is dead and the loop must stop the call rather than silently discard queued PCM.
 */
internal fun playbackWriteFailed(bytesWritten: Int): Boolean = bytesWritten < 0

/**
 * A non-negative `AudioTrack.write()` result can still be shorter than requested (notably just
 * after `flush()`). Writing the remainder before consuming the next frame keeps PCM sample
 * alignment intact; a zero/no-progress result is fatal so the playback loop cannot spin.
 */
internal fun writeEntireChunk(
    chunk: ByteArray,
    write: (offset: Int, remaining: Int) -> Int,
): Boolean {
    var offset = 0
    while (offset < chunk.size) {
        val count = write(offset, chunk.size - offset)
        if (count <= 0) return false
        offset += count
    }
    return true
}

/**
 * CLEAR must be applied by the playback thread, not the pump thread: a chunk that playbackLoop
 * already dequeued is invisible to `playbackQueue.clear()`, and a `track.flush()` issued from
 * pumpLoop cannot discard a `write()` that happens afterwards. Encoding CLEAR as an in-band item
 * puts the flush between all pre-CLEAR writes and any later audio.
 */
internal sealed class PlaybackItem {
    data class Pcm(val bytes: ByteArray) : PlaybackItem()
    object Clear : PlaybackItem()
}

internal enum class PlaybackAction { WRITE, FLUSH }

/** Pure projection of playback items onto track actions so the CLEAR ordering is unit-testable. */
internal fun planPlaybackActions(items: List<PlaybackItem>): List<PlaybackAction> =
    items.map { if (it is PlaybackItem.Clear) PlaybackAction.FLUSH else PlaybackAction.WRITE }

/**
 * Runs in the shell-UID server process (CAPTURE_AUDIO_OUTPUT + MODIFY_PHONE_STATE). Captures
 * VOICE_DOWNLINK (remote party), plays agent audio into the TELEPHONY output (call uplink), and
 * exchanges both with the app process over an authenticated loopback PCM channel.
 *
 * The only change from the source gateway is the transport: the media WebSocket is gone.
 */
class CallAudioEngine(private val context: Context?) {
    data class Target(val callId: String, val pcmPort: Int, val pcmToken: String)

    private var session: Session? = null

    @Synchronized
    fun start(target: Target) {
        if (session?.target?.callId == target.callId) return
        stop()
        val next = Session(target)
        // A failed setup must release the native resources it already created before publishing
        // the session; otherwise repeated helper retries leak AudioRecord/AudioTrack clients.
        runCatching { next.start() }
            .onFailure { next.close() }
            .getOrThrow()
        session = next
    }

    @Synchronized
    fun stop(callId: String? = null) {
        val current = session ?: return
        if (callId != null && current.target.callId != callId) return
        current.close()
        session = null
    }

    @Synchronized
    fun activeCallId(): String? = session?.target?.callId

    private inner class Session(val target: Target) {
        private lateinit var record: AudioRecord
        private lateinit var track: AudioTrack
        private var recordCreated = false
        private var trackCreated = false
        private val playbackQueue = LinkedBlockingQueue<PlaybackItem>()
        private val writeLock = Any()
        private val reconnecting = AtomicBoolean(false)
        private val closed = AtomicBoolean(false)

        @Volatile private var running = true
        @Volatile private var socket: Socket? = null
        @Volatile private var output: OutputStream? = null
        private val threads = mutableListOf<Thread>()

        fun start() {
            record = buildRecord()
            recordCreated = true
            track = buildTrack()
            trackCreated = true
            record.startRecording()
            track.play()
            Log.i(TAG, "audio started for ${target.callId}; playback routed to type=${track.routedDevice?.type}")
            threads += thread("capture", ::captureLoop)
            threads += thread("pump", ::pumpLoop)
            threads += thread("playback", ::playbackLoop)
            connect()
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            running = false
            closeSocket()
            threads.forEach(Thread::interrupt)
            if (recordCreated) runCatching { record.stop() }
            if (trackCreated) runCatching { track.stop() }
            threads.forEach { if (it !== Thread.currentThread()) it.join(500) }
            if (recordCreated) runCatching { record.release() }
            if (trackCreated) runCatching { track.release() }
            playbackQueue.clear()
            Log.i(TAG, "audio stopped for ${target.callId}")
        }

        private fun connect() {
            if (!connectOnce()) retry()
        }

        private fun connectOnce(): Boolean {
            if (!running) return false
            val connection = Socket()
            return try {
                connection.connect(InetSocketAddress("127.0.0.1", target.pcmPort), 1_000)
                connection.soTimeout = 0
                val out = connection.getOutputStream()
                // Bind the handshake to this session's call so a stale session cannot attach to
                // a channel that has already been re-installed for a newer call.
                PcmFraming.write(out, AudioConstants.TYPE_HANDSHAKE, encodeHandshake(target.pcmToken, target.callId))
                synchronized(writeLock) {
                    if (!running || closed.get()) {
                        runCatching { connection.close() }
                        return false
                    }
                    socket = connection
                    output = out
                }
                Log.i(TAG, "connected to app PCM channel for ${target.callId}")
                true
            } catch (e: Exception) {
                Log.w(TAG, "app PCM channel unavailable for ${target.callId}", e)
                runCatching { connection.close() }
                false
            }
        }

        /** Phone -> app: caller audio in 20 ms frames. */
        private fun captureLoop() {
            val frame = ByteArray(AudioConstants.FRAME_BYTES)
            while (running) {
                if (!readFrame(frame)) {
                    if (running) {
                        Log.e(TAG, "capture failed for ${target.callId}")
                        Thread({ this@CallAudioEngine.stop(target.callId) }, "callaudio-capture-fail").start()
                    }
                    return
                }
                val stream = output ?: continue
                val writeFailed = runCatching {
                    synchronized(writeLock) {
                        val current = output ?: return@runCatching
                        PcmFraming.write(current, AudioConstants.TYPE_CALLER_PCM, frame)
                    }
                }.onFailure { Log.w(TAG, "PCM send failed", it) }.isFailure
                if (writeFailed) {
                    val current = output
                    if (current === stream || (current == null && !reconnecting.get())) retry()
                }
            }
        }

        /** A zero-byte read is transient; only a negative error ends the capture loop. */
        private fun readFrame(frame: ByteArray): Boolean {
            var read = 0
            while (read < frame.size && running) {
                val count = record.read(frame, read, frame.size - read)
                if (count == 0) {
                    Thread.sleep(5)
                    continue
                }
                if (count < 0) return false
                read += count
            }
            return running
        }

        /** App -> phone: agent audio queued for injection into the call. */
        private fun pumpLoop() {
            while (running) {
                val currentSocket = socket
                val stream = if (currentSocket == null) null
                else runCatching { currentSocket.getInputStream() }.getOrNull()
                if (stream == null) {
                    if (currentSocket != null && running) {
                        val now = socket
                        if (now === currentSocket || (now == null && !reconnecting.get())) retry()
                    }
                    Thread.sleep(100)
                    continue
                }
                try {
                    when (val frame = PcmFraming.read(stream)) {
                        null -> {
                            if (running) {
                                val now = socket
                                if (now === currentSocket || (now == null && !reconnecting.get())) retry()
                            }
                        }
                        else -> when (frame.type) {
                            AudioConstants.TYPE_AGENT_PCM ->
                                playbackQueue.offer(PlaybackItem.Pcm(frame.payload))
                            AudioConstants.TYPE_CLEAR -> {
                                // Flush on the playback thread: a frame it already dequeued is
                                // written before the marker, then discarded by the marker's flush.
                                playbackQueue.clear()
                                playbackQueue.offer(PlaybackItem.Clear)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (running) {
                        Log.w(TAG, "PCM receive failed", e)
                        val now = socket
                        if (now === currentSocket || (now == null && !reconnecting.get())) retry()
                    }
                }
            }
        }

        private fun playbackLoop() {
            while (running) {
                val item = try {
                    playbackQueue.poll(100, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    return
                } ?: continue
                if (item is PlaybackItem.Clear) {
                    runCatching {
                        track.pause()
                        track.flush()
                        track.play()
                    }
                    continue
                }
                val chunk = (item as PlaybackItem.Pcm).bytes
                // Mirror the fatal capture-read path: an invalid AudioTrack must stop this call
                // instead of spinning through the queue with no sound reaching the caller. Short
                // writes are completed in writeEntireChunk rather than dropping frame bytes.
                val completed = runCatching {
                    writeEntireChunk(chunk) { offset, remaining ->
                        track.write(chunk, offset, remaining)
                    }
                }.onFailure { Log.w(TAG, "playback write threw for ${target.callId}", it) }
                    .getOrDefault(false)
                if (!completed) {
                    if (running) {
                        Log.e(TAG, "playback write failed for ${target.callId}")
                        Thread({ this@CallAudioEngine.stop(target.callId) }, "callaudio-playback-fail")
                            .start()
                    }
                    return
                }
            }
        }

        private fun closeSocket() {
            var old: Socket? = null
            synchronized(writeLock) {
                old = socket
                socket = null
                output = null
            }
            runCatching { old?.close() }
        }

        private fun retry() {
            if (!running || !reconnecting.compareAndSet(false, true)) return
            thread("reconnect") {
                closeSocket()
                Thread.sleep(1_000)
                val connected = if (running) connectOnce() else false
                reconnecting.set(false)
                if (!connected && running) retry()
            }
        }

        private fun thread(name: String, body: () -> Unit) =
            Thread({ runCatching(body).onFailure { Log.w(TAG, "$name loop ended", it) } }, "callaudio-$name")
                .apply { start() }

        @SuppressLint("MissingPermission")
        private fun buildRecord(): AudioRecord {
            val minBuf = AudioRecord.getMinBufferSize(
                AudioConstants.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val builder = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_DOWNLINK)
                .setAudioFormat(pcmFormat(AudioFormat.CHANNEL_IN_MONO))
                .setBufferSizeInBytes(maxOf(minBuf, AudioConstants.FRAME_BYTES) * 4)
            if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setContext(context)
            val record = builder.build()
            check(record.state == AudioRecord.STATE_INITIALIZED) {
                record.release()
                "VOICE_DOWNLINK capture unavailable"
            }
            return record
        }

        private fun buildTrack(): AudioTrack {
            val minBuf = AudioTrack.getMinBufferSize(
                AudioConstants.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val builder = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(pcmFormat(AudioFormat.CHANNEL_OUT_MONO))
                .setBufferSizeInBytes(maxOf(minBuf, AudioConstants.FRAME_BYTES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
            if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                builder.setContext(context)
            }
            val track = builder.build()
            val telephony = telephonyOutput() ?: run {
                track.release()
                throw IllegalStateException("TELEPHONY output device not found")
            }
            track.setPreferredDevice(telephony)
            return track
        }
    }

    /**
     * Uses the public AudioManager API. The previously used hidden getDevicesStatic() is blocked
     * by the Android 15 (API 35) hidden-API policy and would throw at runtime for this target.
     */
    private fun telephonyOutput(): AudioDeviceInfo? {
        val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        return manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY }
    }

    private companion object {
        const val TAG = "CallAudioEngine"

        fun pcmFormat(channelMask: Int): AudioFormat = AudioFormat.Builder()
            .setSampleRate(AudioConstants.SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(channelMask)
            .build()
    }
}
