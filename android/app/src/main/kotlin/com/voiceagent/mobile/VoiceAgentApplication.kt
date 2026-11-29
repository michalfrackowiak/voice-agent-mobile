package com.voiceagent.mobile

import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import com.voiceagent.mobile.audio.CallAudioBridge
import com.voiceagent.mobile.audio.LocalPcmChannel
import com.voiceagent.mobile.config.AppPreferences
import com.voiceagent.mobile.conversation.BookingAgent
import com.voiceagent.mobile.diagnostics.DiagnosticsLog
import com.voiceagent.mobile.diagnostics.FailurePolicy
import com.voiceagent.mobile.persistence.BookingDatabase
import com.voiceagent.mobile.persistence.BookingPersistenceCoordinator
import com.voiceagent.mobile.persistence.BookingRepository
import com.voiceagent.mobile.persistence.BookingStore
import com.voiceagent.mobile.persistence.CallInfo
import com.voiceagent.mobile.recovery.CallRecoveryCoordinator
import com.voiceagent.mobile.recovery.CallRecoveryStore
import com.voiceagent.mobile.speech.RecognitionPipeline
import com.voiceagent.mobile.telecom.LocalCallSessionManager
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import com.voiceagent.mobile.tts.TtsEngineFactory
import com.voiceagent.mobile.tts.TtsOutputRouter
import com.voiceagent.mobile.tts.TtsPhraseCatalog

class VoiceAgentApplication : Application() {
    val preferences: AppPreferences by lazy { AppPreferences(this) }
    val callRecovery: CallRecoveryStore by lazy { CallRecoveryStore(this) }

    lateinit var bookingAgent: BookingAgent
        private set

    lateinit var ttsRouter: TtsOutputRouter
        private set

    lateinit var persistence: BookingPersistenceCoordinator
        private set

    lateinit var recoveryCoordinator: CallRecoveryCoordinator
        private set

    val store: BookingStore by lazy {
        BookingRepository(
            BookingDatabase.openSafely(this) { quarantined ->
                DiagnosticsLog.record(
                    "ERROR",
                    "database",
                    "corrupt database files quarantined: $quarantined",
                )
            },
        )
    }

    /** Alias used by coordinators; openSafely() runs its verification query off the caller's thread. */
    private val workerStore: BookingStore by lazy { store }

    override fun onCreate() {
        super.onCreate()
        CallAudioBridge.initialize(this)
        RecognitionPipeline.initialize(this)
        DiagnosticsLog.attach()

        // Subscribe before BookingAgent: its CallStarted handler emits the greeting synchronously.
        ttsRouter = createTtsRouter()
        ttsRouter.attach()

        bookingAgent = createBookingAgent()
        persistence = BookingPersistenceCoordinator(
            store = workerStore,
            bookingProvider = { bookingAgent.session },
            callProvider = { currentCallInfo() },
        )
        recoveryCoordinator = CallRecoveryCoordinator(
            store = callRecovery,
            sessionProvider = { bookingAgent.session },
            callProvider = { currentCallInfo() },
            committedProvider = { currentCallInfo()?.callId?.let(persistence::committedReferenceForCall) },
        )
        recoveryCoordinator.attach()
        persistence.attach()
        bookingAgent.attach()

        // Warm both offline engines in the background so the first prompt is not delayed.
        RecognitionPipeline.warmUp()
        warmUpTts()
    }

    /** Pre-renders the fixed prompts for the currently configured language. */
    fun warmUpTts() {
        ttsRouter.warmUp(TtsPhraseCatalog.entries(preferences.language).map { it.text })
    }

    /** Applies TTS setting changes without reinstalling the APK. */
    @Synchronized
    fun reconfigureTts() {
        val previous = ttsRouter
        val next = createTtsRouter()
        // Keep BookingAgent last: its CallStarted handler emits the greeting synchronously and TTS
        // must handle CallStarted before that nested ResponseGenerated. Swapping in one bus critical
        // section avoids gaps with no TTS subscriber and the wrong-order post-attach window.
        // Mark the successor first: an emit that already snapshotted the old router can otherwise
        // deliver hangup/call-start events only to it, leaving the new router with stale call state.
        previous.beginHandoff(next)
        VoiceAgentEventBus.replaceAndOrder(previous, next, bookingAgent)
        ttsRouter = next
        // Warm the new router first so replayed fixed prompts hit the cache, then hand off any
        // prompts queued on the old router. shutdown() alone would bump its generation and drop
        // them, leaving the caller waiting for a prompt they never heard.
        warmUpTts()
        previous.transferPendingTo(next)
    }

    /** Applies STT selection changes from the admin panel. */
    fun reconfigureStt() {
        RecognitionPipeline.reconfigure()
        RecognitionPipeline.warmUp()
    }

    /** Applies the admin-configured retry limit without dropping an in-flight call. */
    @Synchronized
    fun reconfigureBookingAgent() {
        bookingAgent.setMaxAttempts(preferences.conversationAttempts)
    }

    fun bookingCount(): Int = store.bookingCount()

    fun exportCsv(): String = store.exportCsv()

    fun createBackup(passphrase: String? = null): String = store.createBackup(passphrase)

    fun restoreBackup(text: String, passphrase: String? = null) {
        Thread {
            runCatching {
                persistence.restoreBackup(text, passphrase)
            }.onFailure {
                Log.e("VoiceAgentApplication", "Backup restore failed", it)
                DiagnosticsLog.record("ERROR", "backup", it.message ?: "restore failed")
            }
        }.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val action = FailurePolicy.memoryAction(level)
        ttsRouter.trimMemory(action)
        RecognitionPipeline.trimMemory(action)
        if (action == FailurePolicy.MemoryAction.RELEASE_ENGINES) DiagnosticsLog.clear()
        if (action != FailurePolicy.MemoryAction.NONE) {
            DiagnosticsLog.record("WARN", "memory", "trim level $level -> $action")
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    private fun currentCallInfo(): CallInfo? {
        val current = LocalCallSessionManager.current ?: return null
        // The recovery snapshot keeps the original start time across a process restart.
        val saved = callRecovery.load()?.takeIf { it.callId == current.callId }
        return CallInfo(
            callId = current.callId,
            number = current.number,
            direction = current.direction,
            startedAt = saved?.startedAt ?: current.startedAt,
        )
    }

    private fun createBookingAgent(): BookingAgent = BookingAgent(
        languageProvider = { preferences.language },
        maxAttempts = preferences.conversationAttempts,
    )

    private fun createTtsRouter(): TtsOutputRouter = TtsOutputRouter(
        engines = TtsEngineFactory(this, preferences).create(),
        languageProvider = { preferences.language },
        sendPcm = { LocalPcmChannel.sendAgentPcm(LocalCallSessionManager.current?.callId.orEmpty(), it) },
        clearPlayback = { LocalPcmChannel.clearPlayback(LocalCallSessionManager.current?.callId.orEmpty()) },
        synthesisTimeoutMs = preferences.ttsTimeoutMs.toLong(),
    )
}
