package com.voiceagent.mobile

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.voiceagent.mobile.audio.CallAudioBridge
import com.voiceagent.mobile.config.AppPreferences
import com.voiceagent.mobile.conversation.ConversationPrompts
import com.voiceagent.mobile.shell.PairingService
import com.voiceagent.mobile.shell.ShellLauncher
import com.voiceagent.mobile.telecom.CallCommandController
import com.voiceagent.mobile.telecom.LocalCallAction
import com.voiceagent.mobile.telecom.LocalCallCommand
import com.voiceagent.mobile.speech.RecognitionPipeline
import com.voiceagent.mobile.speech.SpeechModelManager
import com.voiceagent.mobile.tts.PrerecordedTtsEngine
import com.voiceagent.mobile.tts.TtsPhraseCatalog
import java.io.File

/** Phase 0 setup + feasibility console. Jetpack Compose admin UI arrives in Phase 6. */
class MainActivity : Activity() {
    private lateinit var statusText: TextView
    private lateinit var numberInput: EditText
    private lateinit var languageButton: Button
    private lateinit var modelButton: Button
    private lateinit var ttsButton: Button
    private lateinit var ttsFallbackButton: Button
    private lateinit var lanEndpointInput: EditText
    private var lastSyncedLanEndpoint: String = ""
    private lateinit var controller: CallCommandController
    private lateinit var preferences: AppPreferences
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var audioStatus: CallAudioBridge.Status? = null
    @Volatile private var needsWifi = false
    @Volatile private var downloadingModel = false
    @Volatile private var modelFailure: String? = null
    // Disk-backed values are refreshed only when a relevant change happens; the ticker reads
    // these snapshots instead of rescanning the model directory and phrase files every second.
    @Volatile private var cachedModelInstalled = false
    @Volatile private var cachedRecordings = 0

    private val ticker = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = CallCommandController(this)
        preferences = AppPreferences(this)
        // A download started before a rotation is still owned by the process-wide manager.
        downloadingModel = SpeechModelManager.isDownloading(preferences.language)
        refreshCachedStatus()
        setContentView(buildUi())
        intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() }?.let { numberInput.setText(it) }
    }

    override fun onResume() {
        super.onResume()
        if (::lanEndpointInput.isInitialized) {
            val field = lanEndpointInput.text.toString()
            val synced = syncedPreferenceField(field, lastSyncedLanEndpoint, preferences.lanTtsEndpoint)
            if (synced != field) {
                lanEndpointInput.setText(synced)
                lastSyncedLanEndpoint = synced
            }
        }
        // Another screen (e.g. admin) may have changed the language or a model while paused.
        downloadingModel = SpeechModelManager.isDownloading(preferences.language)
        refreshCachedStatus()
        handler.post(ticker)
        Thread {
            val result = ShellLauncher.ensureRunning(applicationContext)
            needsWifi = result == ShellLauncher.Result.NeedsWifi
            audioStatus = CallAudioBridge.status(this)
        }.start()
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun buildUi(): ScrollView {
        val padding = dp(20)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        statusText = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.TOP
            setPadding(0, 0, 0, dp(20))
        }
        column.addView(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }

        column.addView(button("1. Set as default phone app") { requestDialerRole() })
        column.addView(button("2. Set up Wireless debugging") { startAudioSetup() })
        column.addView(button("3. Restart call-audio helper") { restartAudio() })

        val labels = currentControlLabels()
        languageButton = button(labels.language) {
            preferences.language = if (preferences.language == "pl") "en" else "pl"
            // Match the admin language control: the running recognizer caches its language, so a
            // preference-only change would keep emitting transcripts with the old language hint.
            val app = application as VoiceAgentApplication
            app.reconfigureStt()
            app.warmUpTts()
            modelFailure = null
            refreshCachedStatus()
            refreshControlLabels()
        }
        column.addView(languageButton)
        modelButton = button(modelLabel(getString(R.string.main_install_stt_model))) { installModel() }
        column.addView(modelButton)

        ttsButton = button(labels.tts) { cycleTtsProvider() }
        column.addView(ttsButton)
        ttsFallbackButton = button(labels.ttsFallback) {
            preferences.ttsFallback = !preferences.ttsFallback
            refreshControlLabels()
            applyTtsSettings()
        }
        column.addView(ttsFallbackButton)
        lanEndpointInput = EditText(this).apply {
            hint = "Optional LAN TTS base URL"
            setText(preferences.lanTtsEndpoint)
        }
        lastSyncedLanEndpoint = preferences.lanTtsEndpoint
        column.addView(lanEndpointInput)
        column.addView(button("Save LAN TTS URL") { saveLanEndpoint() })
        column.addView(button("Speak test response") {
            val app = application as VoiceAgentApplication
            app.ttsRouter.speak(ConversationPrompts.greeting(preferences.language))
        })
        column.addView(button("Open admin panel") {
            startActivity(Intent(this, com.voiceagent.mobile.admin.AdminActivity::class.java))
        })
        column.addView(button("Export bookings CSV") { exportData("csv") })
        column.addView(button("Create backup file") { exportData("vbackup") })

        numberInput = EditText(this).apply { hint = "Phone number to test" }
        column.addView(numberInput)
        column.addView(button("Place test call") {
            if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQUEST_CALL_PHONE)
                return@button
            }
            dial(numberInput.text.toString().trim())
        })
        column.addView(button("Play test tone into active call") { CallAudioBridge.agent.playTestTone() })
        return ScrollView(this).apply {
            // Mirror InCallActivity: targetSdk 35 draws edge-to-edge, so pad the scroll root by the
            // system bars. The inner column keeps its original 20dp padding.
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            addView(column)
        }
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun installModel() {
        // A second tap can arrive before the disabled button is redrawn; keep the first download
        // and its progress label intact instead of surfacing the backend's in-progress guard.
        // The manager check also covers a download begun by a previous Activity instance.
        if (downloadingModel || SpeechModelManager.isDownloading(preferences.language)) return
        val language = preferences.language
        val displayLanguage = languageDisplayName(language)
        modelFailure = null
        downloadingModel = true
        modelButton.isEnabled = installAction(downloading = true, failure = null).enabled
        modelButton.text = getString(R.string.main_downloading_model, displayLanguage)
        refreshCachedStatus()
        Thread {
            val result = runCatching {
                SpeechModelManager.download(applicationContext, language) { downloaded, total ->
                    val percent = if (total > 0) getString(R.string.main_download_percent, downloaded * 100 / total) else ""
                    runOnUiThread {
                        // Rotation destroys the view that posted this callback; never mutate it.
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        modelButton.text = getString(R.string.main_downloading_model_progress, displayLanguage, percent)
                    }
                }
            }
            if (result.isSuccess) RecognitionPipeline.onModelInstalled(language)
            refreshCachedStatus()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                downloadingModel = false
                modelButton.isEnabled = installAction(downloadingModel, modelFailure).enabled
                if (result.isSuccess) {
                    modelFailure = null
                    modelButton.text = getString(R.string.main_model_installed)
                } else {
                    val message = result.exceptionOrNull()?.message ?: getString(R.string.main_model_unknown_error)
                    val label = getString(R.string.main_model_failed, message)
                    modelFailure = label
                    modelButton.text = label
                }
            }
        }.start()
    }

    private fun cycleTtsProvider() {
        val providers = listOf("recorded", "android", "lan", "sherpa", "silent")
        val current = providers.indexOf(preferences.ttsProvider).coerceAtLeast(0)
        val next = providers[(current + 1) % providers.size]
        preferences.ttsProvider = next
        refreshCachedStatus()
        refreshControlLabels()
        applyTtsSettings()
    }

    private fun saveLanEndpoint() {
        val value = lanEndpointInput.text.toString().trim()
        preferences.lanTtsEndpoint = value
        // Show the stored value so a later admin change can be adopted on resume.
        lanEndpointInput.setText(value)
        lastSyncedLanEndpoint = value
        toast("LAN TTS URL saved")
        applyTtsSettings()
    }

    private fun applyTtsSettings() {
        Thread { (application as VoiceAgentApplication).reconfigureTts() }.start()
    }

    private fun exportData(extension: String) {
        Thread {
            val app = application as VoiceAgentApplication
            val content = if (extension == "csv") app.exportCsv() else app.createBackup()
            val name = "bookings-${System.currentTimeMillis()}.$extension"
            val directory = getExternalFilesDir("exports") ?: filesDir
            runCatching { File(directory, name).writeText(content, Charsets.UTF_8) }
                .onSuccess { toast("$name saved to $directory") }
                .onFailure { toast("Export failed: ${it.message ?: "unknown error"}") }
        }.start()
    }

    /** Refresh the disk-backed snapshots. Called on relevant changes, never from the ticker. */
    private fun refreshCachedStatus() {
        val language = preferences.language
        cachedModelInstalled = SpeechModelManager.status(this, language).installed
        cachedRecordings = PrerecordedTtsEngine.installedCount(this, language)
    }

    private fun currentControlLabels(): MainControlLabels = formatMainControlLabels(
        language = preferences.language,
        ttsProvider = preferences.ttsProvider,
        ttsFallback = preferences.ttsFallback,
        languageLabel = { getString(R.string.main_language, languageDisplayName(it)) },
        ttsLabel = { getString(R.string.main_tts, it) },
        fallbackLabel = { getString(R.string.main_tts_fallback, it) },
        onText = getString(R.string.main_tts_on),
        offText = getString(R.string.main_tts_off),
    )

    private fun modelLabel(currentLabel: String): String = refreshedModelLabel(
        downloading = downloadingModel,
        currentLabel = currentLabel,
        installed = cachedModelInstalled,
        installedText = getString(R.string.main_model_installed),
        missingText = getString(R.string.main_install_stt_model),
        failure = installAction(downloadingModel, modelFailure).label,
    )

    private fun refreshControlLabels() {
        val labels = currentControlLabels()
        languageButton.text = labels.language
        modelButton.isEnabled = installAction(downloadingModel, modelFailure).enabled
        modelButton.text = modelLabel(modelButton.text.toString())
        ttsButton.text = labels.tts
        ttsFallbackButton.text = labels.ttsFallback
    }

    private fun render() {
        refreshControlLabels()
        val defaultDialer = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)
        val agent = CallAudioBridge.agent
        val language = preferences.language
        val modelInstalled = cachedModelInstalled
        val app = application as VoiceAgentApplication
        val booking = app.bookingAgent.session
        val tts = app.ttsRouter
        val recordings = cachedRecordings
        val recordingTotal = TtsPhraseCatalog.entries(language).size
        statusText.text = buildString {
            appendLine("Standalone voice agent - offline feasibility console")
            appendLine()
            appendLine("Default phone app: ${if (defaultDialer) "yes" else "NO - set it first"}")
            appendLine("Call-audio helper: ${audioStatus ?: "checking..."}")
            if (needsWifi) appendLine("Wireless debugging setup needs Wi-Fi.")
            appendLine()
            appendLine("STT: ${RecognitionPipeline.status}")
            appendLine("${languageDisplayName(language)} model installed: ${if (modelInstalled) "yes" else "no"}")
            appendLine("Partial transcript: ${RecognitionPipeline.lastPartial.orEmpty()}")
            appendLine()
            appendLine("Booking state: ${booking.state} (confirmed: ${booking.confirmed})")
            appendLine("Extraction confidence: ${"%.2f".format(booking.extractionConfidence)}")
            appendLine("Dates: ${booking.checkIn} -> ${booking.checkOut}; nights: ${booking.nights}")
            appendLine("Guests: ${booking.adults} adults, ${booking.children} children; rooms: ${booking.rooms}")
            appendLine("Last agent reply: ${app.bookingAgent.lastResponse.orEmpty()}")
            appendLine()
            appendLine("TTS: ${tts.status} (provider: ${preferences.ttsProvider}, engine: ${tts.activeEngineId ?: "none"})")
            appendLine("TTS last error: ${tts.lastError.orEmpty()}")
            appendLine("TTS frames played: ${tts.framesPlayed}")
            appendLine("Recordings installed: $recordings/$recordingTotal")
            appendLine()
            appendLine("Persistence: ${app.persistence.status}")
            appendLine("Persisted booking reference: ${app.persistence.committedReference.orEmpty()}")
            appendLine("Persistence last error: ${app.persistence.lastError.orEmpty()}")
            appendLine("Stored bookings: ${app.persistence.storedBookingCount}")
            appendLine()
            appendLine("Caller PCM frames received: ${agent.framesReceived}")
            appendLine("Agent PCM frames sent: ${agent.framesSent}")
            appendLine("Last event: ${agent.lastEvent}")
            appendLine()
            appendLine("No backend or cloud STT is used; LAN TTS is optional.")
        }
    }

    private fun requestDialerRole() {
        val roleManager = getSystemService(RoleManager::class.java)
        if (!roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
            toast("This phone does not allow apps to become the default phone app")
            return
        }
        @Suppress("DEPRECATION")
        startActivityForResult(roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQUEST_DIALER_ROLE)
    }

    private fun startAudioSetup() {
        PairingService.start(this)
        val wireless = Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS")
        val target = if (wireless.resolveActivity(packageManager) != null) {
            wireless
        } else {
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        }
        runCatching { startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { toast("Open Developer options, then Wireless debugging") }
        toast("Enable Wireless debugging, pair with code, then enter it in the notification")
    }

    private fun restartAudio() {
        Thread {
            com.voiceagent.mobile.shell.ShellClient(this).exit()
            Thread.sleep(300)
            val result = ShellLauncher.ensureRunning(applicationContext)
            needsWifi = result == ShellLauncher.Result.NeedsWifi
            audioStatus = CallAudioBridge.status(this)
        }.start()
    }

    private fun dial(number: String) {
        if (number.isBlank()) return
        controller.handle(
            LocalCallCommand(callId = "call_${System.currentTimeMillis()}", action = LocalCallAction.DIAL, to = number),
        ) { result -> if (!result.ok) runOnUiThread { toast(result.error ?: "Call failed") } }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (requestCode == REQUEST_CALL_PHONE && granted) dial(numberInput.text.toString().trim())
        if (requestCode == REQUEST_NOTIFICATIONS && granted) startAudioSetup()
    }

    private fun toast(message: String) {
        handler.post { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val REQUEST_DIALER_ROLE = 1001
        const val REQUEST_CALL_PHONE = 1002
        const val REQUEST_NOTIFICATIONS = 1003
    }
}
