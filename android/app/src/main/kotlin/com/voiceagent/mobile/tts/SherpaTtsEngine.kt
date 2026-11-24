package com.voiceagent.mobile.tts

/**
 * Extension seam for Piper voices through Sherpa-ONNX. No native runtime or model is bundled in
 * this build; adding one only requires implementing this interface and registering it in
 * [TtsEngineFactory].
 */
class SherpaTtsEngine : TtsEngine {
    override val id: String = "sherpa"

    override fun initialize(language: String): Boolean = false

    override fun synthesize(text: String, language: String): TtsResult =
        TtsResult.failure("Sherpa/Piper TTS is not bundled in this build")

    override fun stop() = Unit

    override fun release() = Unit
}
