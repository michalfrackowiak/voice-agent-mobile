package com.voiceagent.mobile.tts

/** Raw decoded audio. Call audio always uses 16 kHz mono PCM16 before injection. */
data class AudioData(
    val pcm: ByteArray,
    val sampleRate: Int,
    val channels: Int,
) {
    val durationMs: Long
        get() = pcm.size * 1_000L / (sampleRate * channels * 2).coerceAtLeast(1)
}

data class TtsResult(
    val audio: AudioData? = null,
    val error: String? = null,
) {
    /** Empty PCM is not speech: it must trigger the next engine in the fallback chain. */
    val ok: Boolean get() = audio?.pcm?.isNotEmpty() == true

    companion object {
        fun failure(message: String): TtsResult = TtsResult(audio = null, error = message)

        /** Use at engine boundaries so empty output is never cached or reported as spoken. */
        fun success(audio: AudioData): TtsResult =
            if (audio.pcm.isEmpty()) failure("empty audio") else TtsResult(audio = audio)
    }
}

/**
 * Common speech-output contract. Implementations may synthesize from files, a local engine or a
 * LAN service; all calls are synchronous because [TtsOutputRouter] invokes them on its own worker.
 */
interface TtsEngine {
    val id: String

    /** Returns false when the engine or its voice/model is unavailable. */
    fun initialize(language: String): Boolean

    fun synthesize(text: String, language: String): TtsResult

    fun stop()

    fun release()
}

class SilentTtsEngine : TtsEngine {
    override val id: String = "silent"

    override fun initialize(language: String): Boolean = true

    override fun synthesize(text: String, language: String): TtsResult =
        TtsResult.failure("speech output disabled")

    override fun stop() = Unit

    override fun release() = Unit
}
