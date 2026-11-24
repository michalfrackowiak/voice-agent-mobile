package com.voiceagent.mobile.speech

/**
 * Common contract so Vosk, Whisper or Sherpa-ONNX can be swapped without touching the dialogue.
 * Implementations must be thread-safe: PCM callbacks and lifecycle changes arrive on different
 * threads.
 */
interface SttEngine {
    val isReady: Boolean

    /** Loads the model; blocking, so callers must use a background thread. */
    fun initialize(language: String, modelPath: String)

    /** Feeds one PCM16 mono frame. Returns the current partial transcript, if any. */
    fun acceptPcm(frame: ByteArray): String?

    /** Flushes the current utterance and returns its final transcript. */
    fun finishUtterance(): String?

    /** Clears utterance state between calls without unloading the model. */
    fun reset() = Unit

    fun release()
}

/** Explicit opt-out used by the admin panel; keeps the pipeline event-driven without recognition. */
object DisabledSttEngine : SttEngine {
    override val isReady: Boolean = true
    override fun initialize(language: String, modelPath: String) = Unit
    override fun acceptPcm(frame: ByteArray): String? = null
    override fun finishUtterance(): String? = null
    override fun release() = Unit
}
