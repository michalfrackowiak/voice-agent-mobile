package com.voiceagent.mobile.audio

import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Encodes the shared token and the target call into a handshake payload. The call binding is what
 * keeps a stale shell session for call A from authenticating against a channel freshly installed
 * for call B: both fields must match the channel's current route.
 */
internal fun encodeHandshake(token: String, callId: String): ByteArray {
    val tokenBytes = token.toByteArray(Charsets.UTF_8)
    val callBytes = callId.toByteArray(Charsets.UTF_8)
    return ByteBuffer.allocate(Int.SIZE_BYTES + tokenBytes.size + callBytes.size)
        .putInt(tokenBytes.size)
        .put(tokenBytes)
        .put(callBytes)
        .array()
}

/** True only when [payload] was encoded for exactly [expectedToken] and [expectedCallId]. */
internal fun handshakeAccepted(expectedToken: String, expectedCallId: String, payload: ByteArray): Boolean {
    if (payload.size < Int.SIZE_BYTES) return false
    val tokenLength = ByteBuffer.wrap(payload, 0, Int.SIZE_BYTES).int
    if (tokenLength < 0 || tokenLength > payload.size - Int.SIZE_BYTES) return false
    val token = String(payload, Int.SIZE_BYTES, tokenLength, Charsets.UTF_8)
    val callId = String(payload, Int.SIZE_BYTES + tokenLength, payload.size - Int.SIZE_BYTES - tokenLength, Charsets.UTF_8)
    return token == expectedToken && callId == expectedCallId
}

/**
 * Length-prefixed frames for the app <-> shell PCM channel: [4-byte length][1-byte type][payload].
 * Handshake frames carry [encodeHandshake] output; audio frames carry raw PCM16 mono bytes.
 */
object PcmFraming {
    class Frame(val type: Int, val payload: ByteArray)

    fun write(output: OutputStream, type: Int, payload: ByteArray) {
        val length = 1 + payload.size
        output.write(length and 0xFF)
        output.write((length shr 8) and 0xFF)
        output.write((length shr 16) and 0xFF)
        output.write((length shr 24) and 0xFF)
        output.write(type)
        output.write(payload)
        output.flush()
    }

    /** Returns null on clean EOF; throws on truncated frames. */
    fun read(input: InputStream): Frame? {
        val header = readFully(input, 4) ?: return null
        val length = (header[0].toInt() and 0xFF) or
            ((header[1].toInt() and 0xFF) shl 8) or
            ((header[2].toInt() and 0xFF) shl 16) or
            ((header[3].toInt() and 0xFF) shl 24)
        require(length in 1..(1 shl 20)) { "invalid PCM frame length: $length" }
        val body = readFully(input, length) ?: error("truncated PCM frame")
        return Frame(body[0].toInt() and 0xFF, body.copyOfRange(1, body.size))
    }

    private fun readFully(input: InputStream, size: Int): ByteArray? {
        val buffer = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = input.read(buffer, offset, size - offset)
            if (read < 0) return if (offset == 0) null else error("truncated PCM frame")
            offset += read
        }
        return buffer
    }
}
