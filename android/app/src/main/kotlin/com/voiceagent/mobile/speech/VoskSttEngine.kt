package com.voiceagent.mobile.speech

import com.voiceagent.mobile.audio.AudioConstants
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/** Offline Vosk recognizer. Model files are installed by [SpeechModelManager]. */
class VoskSttEngine : SttEngine {
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var pendingFinal: String? = null

    // RecognitionPipeline calls lifecycle methods on its worker and feeds PCM on the audio thread.
    @get:Synchronized
    override val isReady: Boolean
        get() = recognizer != null

    @Synchronized
    override fun initialize(language: String, modelPath: String) {
        release()
        val loadedModel = Model(modelPath)
        model = loadedModel
        recognizer = try {
            Recognizer(loadedModel, AudioConstants.SAMPLE_RATE.toFloat())
        } catch (e: Throwable) {
            loadedModel.close()
            model = null
            throw e
        }
    }

    @Synchronized
    override fun acceptPcm(frame: ByteArray): String? {
        val recognizer = recognizer ?: return null
        val endpoint = recognizer.acceptWaveForm(frame, frame.size)
        if (endpoint) {
            // Vosk can fire its own endpoint before the VAD hangover expires. Keep earlier
            // endpoint text so finishUtterance() can merge it with post-reset speech.
            pendingFinal = mergeTranscripts(pendingFinal, textOf(recognizer.result))
            recognizer.reset()
            return null
        }
        return textOf(recognizer.partialResult)
    }

    @Synchronized
    override fun finishUtterance(): String? {
        val recognizer = recognizer ?: return null
        val final = mergeTranscripts(pendingFinal, textOf(recognizer.finalResult))
        pendingFinal = null
        recognizer.reset()
        return final?.takeIf { it.isNotBlank() }
    }

    @Synchronized
    override fun reset() {
        runCatching { recognizer?.reset() }
        pendingFinal = null
    }

    @Synchronized
    override fun release() {
        runCatching { recognizer?.close() }
        runCatching { model?.close() }
        recognizer = null
        model = null
        pendingFinal = null
    }

    private fun textOf(json: String?): String? = transcriptTextOf(json)

    internal companion object {
        fun transcriptTextOf(json: String?): String? = runCatching {
            json?.takeIf { it.isNotBlank() }?.let {
                val obj = JSONObject(it)
                obj.optString("text").ifBlank { obj.optString("partial") }.ifBlank { null }
            }
        }.getOrNull()

        fun mergeTranscripts(first: String?, second: String?): String? = listOfNotNull(
            first?.takeIf { it.isNotBlank() },
            second?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { null }
    }
}
