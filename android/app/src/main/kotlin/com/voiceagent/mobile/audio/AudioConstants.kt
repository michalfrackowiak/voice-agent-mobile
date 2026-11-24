package com.voiceagent.mobile.audio

/** Shared audio/transport constants. Pure Kotlin so the shell process can use them too. */
object AudioConstants {
    const val SAMPLE_RATE = 16_000
    const val FRAME_MS = 20
    const val FRAME_BYTES = SAMPLE_RATE * FRAME_MS / 1_000 * 2 // PCM16 mono

    /** Loopback TCP port used between the app process and the shell-UID audio process. */
    const val LOCAL_PCM_PORT = 47_812

    const val TYPE_HANDSHAKE = 0
    const val TYPE_CALLER_PCM = 1
    const val TYPE_AGENT_PCM = 2
    const val TYPE_CLEAR = 3
}
