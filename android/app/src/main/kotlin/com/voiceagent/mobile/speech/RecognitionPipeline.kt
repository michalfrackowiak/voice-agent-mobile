package com.voiceagent.mobile.speech

import android.annotation.SuppressLint
import android.content.Context
import com.voiceagent.mobile.audio.VoiceActivityDetector
import com.voiceagent.mobile.config.AppPreferences
import com.voiceagent.mobile.diagnostics.FailurePolicy
import com.voiceagent.mobile.languageDisplayName
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import java.util.concurrent.Executors

/**
 * Turns caller PCM into final transcripts using energy VAD + offline Vosk. The dialogue engine
 * consumes [VoiceAgentEvent.TranscriptReceived] and never sees audio frames.
 *
 * The model is warmed up in the background and reset (not unloaded) between calls to keep the
 * first utterance fast; low-memory callbacks release it.
 */
@SuppressLint("StaticFieldLeak") // initialize() stores only context.applicationContext
object RecognitionPipeline : VoiceAgentEventBus.Listener {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "recognition-pipeline") }
    private val vad = VoiceActivityDetector()
    @Volatile private var engine: SttEngine = VoskSttEngine()

    @Volatile private var context: Context? = null
    @Volatile private var callInProgress = false
    @Volatile private var active = false
    @Volatile private var language = "pl"
    @Volatile private var warmedLanguage: String? = null
    @Volatile var lastPartial: String? = null
        private set

    @Volatile var status: String = "idle"
        private set

    fun initialize(context: Context) {
        this.context = context.applicationContext
        reconfigure()
        VoiceAgentEventBus.subscribe(this)
    }

    /** Applies the admin STT selection without reinstalling the app. */
    @Synchronized
    fun reconfigure() {
        val appContext = context ?: return
        val preferences = AppPreferences(appContext)
        val selected = preferences.sttEngine
        val resumeCall = callInProgress
        active = false
        vad.reset()
        lastPartial = null
        val previous = engine
        worker.execute { previous.release() }
        warmedLanguage = null
        engine = when (selected) {
            "disabled" -> DisabledSttEngine
            else -> VoskSttEngine()
        }
        status = if (selected == "disabled") {
            "STT disabled by admin"
        } else {
            "ready (${languageDisplayName(preferences.language)} model not loaded)"
        }
        // A settings change must not leave an ongoing call deaf. start() runs after the queued
        // release on the single worker and also handles disabled/missing-model states.
        if (resumeCall) start()
    }

    /**
     * Resumes recognition when a model was installed during an active call that had previously
     * bailed out with `active = false` because the model was missing.
     */
    @Synchronized
    fun onModelInstalled(language: String) {
        if (!callInProgress || active) return
        val appContext = context ?: return
        if (AppPreferences(appContext).language != language) return
        start()
    }

    /** Loads the installed model before a call arrives. Safe to call repeatedly. */
    fun warmUp() {
        val appContext = context ?: return
        val preferences = AppPreferences(appContext)
        if (preferences.sttEngine == "disabled") return
        val targetLanguage = preferences.language
        worker.execute {
            if (engine === DisabledSttEngine) return@execute
            if (engine.isReady && warmedLanguage == targetLanguage) return@execute
            if (!SpeechModelManager.isInstalled(appContext, targetLanguage)) {
                status = "${languageDisplayName(targetLanguage)} model missing - install it from the admin panel"
                return@execute
            }
            status = "warming up ${languageDisplayName(targetLanguage)} model..."
            runCatching {
                engine.initialize(targetLanguage, SpeechModelManager.modelPath(appContext, targetLanguage))
                warmedLanguage = targetLanguage
                status = "${languageDisplayName(targetLanguage)} model ready"
            }.onFailure {
                status = "model load failed: ${it.message ?: it.javaClass.simpleName}"
            }
        }
    }

    override fun onEvent(event: VoiceAgentEvent) {
        when (event) {
            VoiceAgentEvent.CallStarted, is VoiceAgentEvent.CallRecovered -> start()
            VoiceAgentEvent.CallEnded -> stop()
            is VoiceAgentEvent.AudioReceived -> onAudio(event.pcm)
            else -> Unit
        }
    }

    @Synchronized
    private fun start() {
        val appContext = context ?: return
        callInProgress = true
        if (active) return
        active = true
        language = AppPreferences(appContext).language
        worker.execute {
            if (engine === DisabledSttEngine) {
                active = false
                status = "STT disabled by admin"
                return@execute
            }
            if (engine.isReady && warmedLanguage == language) {
                engine.reset()
                vad.reset()
                lastPartial = null
                status = "${languageDisplayName(language)} model ready"
                return@execute
            }
            status = "loading ${languageDisplayName(language)} model..."
            if (!SpeechModelManager.isInstalled(appContext, language)) {
                status = "${languageDisplayName(language)} model missing - install it from the admin panel"
                active = false
                return@execute
            }
            runCatching {
                engine.initialize(language, SpeechModelManager.modelPath(appContext, language))
                warmedLanguage = language
                engine.reset()
                vad.reset()
                lastPartial = null
                status = "${languageDisplayName(language)} model ready"
            }.onFailure {
                status = "model load failed: ${it.message ?: it.javaClass.simpleName}"
                active = false
            }
        }
    }

    private fun onAudio(pcm: ByteArray) {
        if (!active) return
        val currentEngine = engine
        if (!currentEngine.isReady) return
        val partial = runCatching { currentEngine.acceptPcm(pcm) }.getOrNull()
        if (!active) return
        if (partial != null) lastPartial = partial
        for (event in vad.accept(pcm)) {
            if (!active) return
            when (event) {
                VoiceActivityDetector.Event.SpeechStarted -> lastPartial = null
                VoiceActivityDetector.Event.SpeechEnded -> {
                    if (!active) return
                    val final = runCatching { currentEngine.finishUtterance() }.getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: lastPartial?.takeIf { it.isNotBlank() }
                    if (final != null && active) {
                        VoiceAgentEventBus.emit(VoiceAgentEvent.TranscriptReceived(final, language))
                        lastPartial = null
                    }
                }
            }
        }
    }

    @Synchronized
    private fun stop() {
        callInProgress = false
        if (!active && !engine.isReady) return
        active = false
        vad.reset()
        lastPartial = null
        val current = engine
        val disabled = current === DisabledSttEngine
        worker.execute {
            current.reset()
            status = when {
                disabled -> "STT disabled by admin"
                warmedLanguage == null -> "idle"
                else -> "idle (model warm)"
            }
        }
    }

    /** Releases the native model when Android asks for memory. */
    @Synchronized
    fun trimMemory(action: FailurePolicy.MemoryAction) {
        when (action) {
            FailurePolicy.MemoryAction.NONE -> Unit
            FailurePolicy.MemoryAction.CLEAR_CACHES -> lastPartial = null
            FailurePolicy.MemoryAction.RELEASE_ENGINES -> {
                val resumeCall = callInProgress
                active = false
                vad.reset()
                lastPartial = null
                val current = engine
                worker.execute {
                    current.release()
                    warmedLanguage = null
                    status = "idle (released for low memory)"
                }
                // Reload after the queued release when a call still needs recognition.
                if (resumeCall) start()
            }
        }
    }
}
