package com.voiceagent.mobile.tts

import com.voiceagent.mobile.diagnostics.FailurePolicy
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Turns [VoiceAgentEvent.ResponseGenerated] into call audio. Pure Kotlin on purpose: the app wiring
 * supplies the PCM lambdas, which keeps synthesis, fallback and barge-in unit-testable.
 */
class TtsOutputRouter(
    private val engines: List<TtsEngine>,
    private val languageProvider: () -> String,
    private val sendPcm: (ByteArray) -> Unit,
    private val clearPlayback: () -> Unit,
    private val synthesisTimeoutMs: Long = 8_000,
    private val playback: PcmPlayback = PcmPlayback(),
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "tts-output") },
) : VoiceAgentEventBus.Listener {
    private data class CacheKey(val engine: String, val language: String, val text: String)
    private data class EngineLanguage(val engine: String, val language: String)
    private data class PendingPrompt(
        val seq: Long,
        val text: String,
        val token: Int,
        val language: String,
    )

    /** Prompts enqueued by [speak] but not yet started by [render]. Guarded by itself. */
    private val pending = mutableListOf<PendingPrompt>()
    private val promptSeq = AtomicLong(0)

    /**
     * Set by [transferPendingTo] under [pending]. An `emit()` may have snapshotted this router
     * before the handoff but dispatch to it afterwards; forwarding keeps that late prompt from
     * hitting the already-shutdown worker and being silently swallowed by the event bus.
     */
    @Volatile
    private var transferTarget: TtsOutputRouter? = null

    /** [transferTarget]'s generation at handoff start; a lifecycle event since then invalidates replay. */
    @Volatile
    private var transferTargetGeneration: Int = -1

    private val cache = LinkedHashMap<CacheKey, AudioData>()
    private val initialized = HashSet<EngineLanguage>()
    private val bargeIn = BargeInDetector()
    private val generation = AtomicInteger(0)
    private val cancelled = AtomicBoolean(false)
    private val speaking = AtomicBoolean(false)
    @Volatile
    private var speakingToken: Int = -1

    @Volatile
    private var currentEngine: TtsEngine? = null

    @Volatile
    var status: String = "idle"
        private set

    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    var activeEngineId: String? = null
        private set

    @Volatile
    var framesPlayed: Int = 0
        private set

    @Volatile
    var cachedEntries: Int = 0
        private set

    fun attach() {
        VoiceAgentEventBus.subscribe(this)
    }

    fun detach() {
        VoiceAgentEventBus.unsubscribe(this)
    }

    /**
     * Marks [next] as the successor before the event-bus swap. An emit that snapshotted this router
     * before the swap must still deliver late events to [next]; capturing its generation here also
     * lets [transferPendingTo] detect an intervening call lifecycle change.
     */
    fun beginHandoff(next: TtsOutputRouter) {
        synchronized(pending) {
            transferTarget = next
            transferTargetGeneration = next.generation.get()
        }
    }

    override fun onEvent(event: VoiceAgentEvent) {
        // A late dispatch from an emit snapshot taken before reconfiguration must not be handled
        // here: this router is already shut down, while the successor still owns the call state.
        val target = transferTarget
        if (target != null && target !== this) {
            target.onEvent(event)
            return
        }
        when (event) {
            VoiceAgentEvent.CallStarted -> resetForCall()
            is VoiceAgentEvent.CallRecovered -> resetForCall(recovered = true)
            is VoiceAgentEvent.ResponseGenerated -> speak(event.text, event.language)
            is VoiceAgentEvent.AudioReceived -> onCallerAudio(event.pcm)
            VoiceAgentEvent.CallEnded -> stopCurrent()
            else -> Unit
        }
    }

    /**
     * Ignores blank text and the Phase 0 debug marker emitted with the manual test tone. An explicit
     * [language] (from the generated reply) wins over the configured provider, which may still be
     * the other language during a cross-language exchange.
     */
    fun speak(text: String, language: String? = null) {
        val message = text.trim()
        if (message.isBlank() || message.startsWith("[")) return
        // Resolve once at enqueue time so the worker, the handoff and the late-dispatch forward all
        // use the same language even if the provider changes in between.
        val resolvedLanguage = language ?: languageProvider()
        // Hold [pending] across the target check and the enqueue so a concurrent handoff cannot
        // land between them: either we enqueue before the snapshot is taken (and get replayed), or
        // we observe the successor and forward. Forward outside the lock to avoid nested locking.
        val forwardTo = synchronized(pending) {
            val target = transferTarget
            if (target == null) {
                val token = generation.get()
                val seq = promptSeq.incrementAndGet()
                pending += PendingPrompt(seq, message, token, resolvedLanguage)
                worker.execute { render(message, resolvedLanguage, token, seq) }
            }
            target
        }
        forwardTo?.speak(message, resolvedLanguage)
    }

    /** Test/debug helper: waits until all queued synthesis and playback work has finished. */
    fun awaitIdle() {
        worker.submit(Callable { Unit }).get()
    }

    /** Texts queued by [speak] but not yet started by [render], for handoff on reconfigure. */
    internal fun pendingTexts(): List<String> = synchronized(pending) {
        val gen = generation.get()
        pending.filter { it.token == gen }.map { it.text }
    }

    /**
     * Stops this router and replays anything still queued on [next]. Non-blocking: the replay is
     * enqueued on [next]'s worker, so callers (including Compose click handlers) never wait on
     * synthesis. Without this, [shutdown] bumps generation and silently drops queued prompts.
     */
    fun transferPendingTo(next: TtsOutputRouter) {
        val (replay, targetGeneration) = synchronized(pending) {
            if (transferTarget !== next) {
                transferTarget = next
                transferTargetGeneration = next.generation.get()
            }
            val gen = generation.get()
            val texts = pending.filter { it.token == gen }.map { it.text to it.language }
            texts to transferTargetGeneration
        }
        shutdown()
        // A CallEnded/CallStarted delivered during the handoff invalidates prompts from the old
        // call; speaking them into the successor would leak audio after hangup or into a new call.
        if (next.generation.get() == targetGeneration) {
            replay.forEach { (text, language) -> next.speak(text, language) }
        }
    }

    /** Must be called on [worker]; an engine may need a different voice for each language. */
    private fun ensureInitialized(engine: TtsEngine, language: String): Boolean {
        val key = EngineLanguage(engine.id, language)
        if (key in initialized) return true
        val ok = runCatching { engine.initialize(language) }.getOrDefault(false)
        if (ok) initialized += key
        return ok
    }

    /** Pre-renders fixed prompts so the first response of a call does not pay decode latency. */
    fun warmUp(texts: List<String>) {
        if (texts.isEmpty()) return
        worker.execute {
            val language = languageProvider()
            val engine = engines.firstOrNull { it.id == "recorded" } ?: return@execute
            if (!ensureInitialized(engine, language)) return@execute
            texts.forEach { text ->
                val key = CacheKey(engine.id, language, text)
                if (key in cache) return@forEach
                val audio = runCatching {
                    engine.synthesize(text, language)
                        .takeIf { it.ok }?.audio?.let(PcmResampler::toCallAudio)
                }.getOrNull() ?: return@forEach
                if (cache.size >= MAX_CACHE) cache.remove(cache.keys.first())
                cache[key] = audio
            }
            cachedEntries = cache.size
        }
    }

    /** Reduces memory use without changing the configured provider chain. */
    fun trimMemory(action: FailurePolicy.MemoryAction) {
        when (action) {
            FailurePolicy.MemoryAction.NONE -> Unit
            FailurePolicy.MemoryAction.CLEAR_CACHES -> worker.execute {
                cache.clear()
                cachedEntries = 0
                status = "cache cleared (low memory)"
            }
            FailurePolicy.MemoryAction.RELEASE_ENGINES -> {
                worker.execute {
                    cache.clear()
                    cachedEntries = 0
                }
                stopCurrent()
            }
        }
    }

    /** Stops playback, releases engines and clears per-call state. */
    fun stopCurrent() {
        generation.incrementAndGet()
        cancelled.set(true)
        clearPlayback()
        currentEngine?.stop()
        status = "stopped"
        worker.execute {
            engines.forEach { engine -> runCatching { engine.release() } }
            initialized.clear()
            speaking.set(false)
            speakingToken = -1
            activeEngineId = null
            currentEngine = null
            status = "idle"
        }
    }

    fun shutdown() {
        stopCurrent()
        worker.shutdown()
    }

    private fun resetForCall(recovered: Boolean = false) {
        generation.incrementAndGet()
        worker.execute {
            cancelled.set(false)
            speaking.set(false)
            speakingToken = -1
            currentEngine = null
            activeEngineId = null
            lastError = null
            // Keep the warmed fixed-phrase cache across calls; trimMemory() clears it when needed.
            val base = if (engines.isEmpty()) {
                "no speech engine configured"
            } else if (cache.isEmpty()) {
                "ready"
            } else {
                "ready (${cache.size} prompts cached)"
            }
            // A single write inside the reset task: an event-thread write here would be clobbered
            // by this task, and a second task could clobber a concurrently queued speak().
            status = if (recovered) "ready (call recovered)" else base
        }
    }

    private fun render(text: String, language: String, token: Int, seq: Long) {
        // The render has started, so it is no longer a pending handoff candidate.
        synchronized(pending) { pending.removeAll { it.seq == seq } }
        // A response queued before hangup must not reset cancellation or speak into the next call.
        if (token != generation.get()) return
        var claimed = false
        try {
            cancelled.set(false)
            speakingToken = token
            bargeIn.arm()
            speaking.set(true)
            claimed = true
            if (token != generation.get()) return
            for (engine in engines) {
                if (token != generation.get() || cancelled.get()) break
                val key = CacheKey(engine.id, language, text)
                val cached = cache[key]
                if (cached != null) {
                    play(engine, cached, fromCache = true, token = token)
                    return
                }

                currentEngine = engine
                if (!ensureInitialized(engine, language)) {
                    lastError = "${engine.id}: engine unavailable"
                    continue
                }

                val started = System.nanoTime()
                val result = runCatching { engine.synthesize(text, language) }
                    .getOrElse { TtsResult.failure(it.message ?: "synthesis failed") }
                if (token != generation.get() || cancelled.get()) break
                if (!result.ok) {
                    lastError = "${engine.id}: ${result.error ?: "no audio"}"
                    continue
                }
                val elapsedMs = (System.nanoTime() - started) / 1_000_000
                if (elapsedMs > synthesisTimeoutMs) {
                    lastError = "${engine.id}: synthesis took ${elapsedMs}ms"
                    continue
                }

                val audio = PcmResampler.toCallAudio(result.audio!!)
                if (cache.size >= MAX_CACHE) cache.remove(cache.keys.first())
                cache[key] = audio
                cachedEntries = cache.size
                play(engine, audio, fromCache = false, token = token)
                return
            }
            if (token == generation.get() && !cancelled.get()) {
                status = "speech unavailable${lastError?.let { ": $it" } ?: ""}"
            }
        } finally {
            // A newer call owns the shared state now; its reset/release task will clear it.
            if (token == generation.get()) {
                speaking.set(false)
                speakingToken = -1
                activeEngineId = null
                currentEngine = null
            } else if (claimed) {
                // Stale render claimed shared state transiently; release only its own claim.
                speaking.set(false)
                speakingToken = -1
                if (activeEngineId == null) currentEngine = null
            }
        }
    }

    private fun play(engine: TtsEngine, audio: AudioData, fromCache: Boolean, token: Int) {
        bargeIn.arm()
        activeEngineId = engine.id
        status = "speaking (${engine.id}${if (fromCache) ", cached" else ""})"
        val stale = { token != generation.get() }
        val completed = playback.stream(
            audio.pcm,
            onFrame = { frame ->
                sendPcm(frame)
                framesPlayed++
            },
            cancelled = { stale() || cancelled.get() },
        )
        if (stale() || cancelled.get() || !completed) {
            clearPlayback()
            status = "interrupted by caller"
        } else {
            // Clear speaking before returning so a late caller-audio frame cannot treat a fully
            // played response as a barge-in and bump generation, dropping the next queued prompt.
            if (token == generation.get()) {
                speaking.set(false)
            }
            status = "spoken (${engine.id}${if (fromCache) ", cached" else ""})"
        }
    }

    private fun onCallerAudio(pcm: ByteArray) {
        val token = speakingToken
        if (!speaking.get() || token != generation.get()) return
        if (bargeIn.accept(pcm)) {
            // Invalidate same-call queued responses; a new ResponseGenerated after barge-in will
            // capture the bumped generation and remain speakable. Recheck the speaking/token state so
            // a late frame after natural completion cannot drop the next queued prompt.
            if (speaking.get() && speakingToken == token && generation.compareAndSet(token, token + 1)) {
                cancelled.set(true)
                clearPlayback()
                currentEngine?.stop()
                status = "interrupted by caller"
            }
        }
    }

    private companion object {
        const val MAX_CACHE = 24
    }
}
