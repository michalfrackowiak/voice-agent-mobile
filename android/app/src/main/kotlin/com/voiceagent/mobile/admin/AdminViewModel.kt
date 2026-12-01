package com.voiceagent.mobile.admin

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voiceagent.mobile.VoiceAgentApplication
import com.voiceagent.mobile.admin.security.AdminGuard
import com.voiceagent.mobile.languageDisplayName
import com.voiceagent.mobile.diagnostics.DiagnosticEntry
import com.voiceagent.mobile.diagnostics.DiagnosticsLog
import com.voiceagent.mobile.persistence.BookingStatus
import com.voiceagent.mobile.persistence.PersistenceSnapshot
import com.voiceagent.mobile.persistence.core.BackupPassphrasePolicy
import com.voiceagent.mobile.persistence.core.RoomInventoryAllocator
import com.voiceagent.mobile.speech.RecognitionPipeline
import com.voiceagent.mobile.speech.SpeechModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** All admin writes happen off the UI thread; reads are exposed as immutable flows. */
class AdminViewModel(application: Application) : AndroidViewModel(application) {
    private val app = getApplication<VoiceAgentApplication>()
    private val preferences = app.preferences
    private val store = app.store

    private val _snapshot = MutableStateFlow(PersistenceSnapshot.EMPTY)
    val snapshot = _snapshot.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    private val _modelProgress = MutableStateFlow<Map<String, String>>(emptyMap())
    val modelProgress = _modelProgress.asStateFlow()

    private val _logs = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    val logs = _logs.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _snapshot.value = store.snapshot()
            _logs.value = DiagnosticsLog.recent()
        }
    }

    fun refreshLogs() {
        viewModelScope.launch(Dispatchers.IO) { _logs.value = DiagnosticsLog.recent() }
    }

    fun consumeMessage() {
        _message.value = null
    }

    fun saveHotelProfile(name: String, address: String, phone: String, email: String) {
        preferences.hotelName = name.trim().ifBlank { "Hotel" }
        preferences.hotelAddress = address.trim()
        preferences.hotelPhone = phone.trim()
        preferences.hotelEmail = email.trim()
        _message.value = "Hotel profile saved locally"
    }

    fun setLanguage(language: String) {
        if (language !in setOf("pl", "en")) return
        preferences.language = language
        app.reconfigureStt()
        app.warmUpTts()
        _message.value = "Agent language set to $language"
    }

    fun setConversationAttempts(attempts: Int) {
        preferences.conversationAttempts = attempts
        app.reconfigureBookingAgent()
        _message.value = "Retry limit set to ${preferences.conversationAttempts}"
    }

    fun setSttEngine(engine: String) {
        if (engine !in setOf("vosk", "disabled")) return
        preferences.sttEngine = engine
        app.reconfigureStt()
        _message.value = "STT engine set to $engine"
    }

    fun setTts(provider: String, fallback: Boolean, endpoint: String, timeoutMs: Int) {
        if (provider !in setOf("recorded", "android", "lan", "sherpa", "silent")) return
        preferences.ttsProvider = provider
        preferences.ttsFallback = fallback
        preferences.lanTtsEndpoint = endpoint.trim()
        preferences.ttsTimeoutMs = timeoutMs
        app.reconfigureTts()
        _message.value = "TTS settings saved (timeout ${preferences.ttsTimeoutMs} ms)"
    }

    fun updateCapacity(roomType: String, capacity: Int) = viewModelScope.launch(Dispatchers.IO) {
        val type = RoomInventoryAllocator.effectiveType(roomType)
        val ok = store.updateRoomInventory(type, capacity)
        val stored = if (ok) {
            store.snapshot().inventory.firstOrNull { it.roomType == type }?.capacity
        } else {
            null
        }
        _message.value = if (stored != null) {
            "$type capacity set to $stored"
        } else {
            "Could not update $type"
        }
        refresh()
    }

    fun addRoomType(
        roomType: String,
        capacity: Int,
        onComplete: (Boolean) -> Unit = {},
    ) = viewModelScope.launch(Dispatchers.IO) {
        val type = RoomInventoryAllocator.effectiveType(roomType)
        val ok = store.addRoomType(type, capacity)
        _message.value = if (ok) "Added $type" else "Room type already exists or is invalid"
        refresh()
        // Deliver the outcome on the main thread so callers may safely update Compose state.
        withContext(Dispatchers.Main) { onComplete(ok) }
    }

    fun removeRoomType(roomType: String) = viewModelScope.launch(Dispatchers.IO) {
        val type = RoomInventoryAllocator.effectiveType(roomType)
        val ok = store.removeRoomType(type)
        _message.value = if (ok) {
            "Removed $type"
        } else {
            "Cannot remove a type with active reservations or the default type"
        }
        refresh()
    }

    fun cancelBooking(reference: String, reason: String) = viewModelScope.launch(Dispatchers.IO) {
        val result = store.changeStatus(reference, BookingStatus.CANCELLED, reason)
        _message.value = when (result) {
            is com.voiceagent.mobile.persistence.StatusChangeResult.Stored -> "$reference cancelled"
            is com.voiceagent.mobile.persistence.StatusChangeResult.Rejected ->
                "Cancel rejected: ${result.reason}"
            is com.voiceagent.mobile.persistence.StatusChangeResult.Failed ->
                "Cancel failed: ${result.reason}"
        }
        refresh()
    }

    fun exportCsv() = viewModelScope.launch(Dispatchers.IO) {
        runCatching { writeExport(store.exportCsv(), "csv") }
            .onFailure { _message.value = "CSV export failed: ${it.message}" }
    }

    fun createEncryptedBackup(passphrase: String) = viewModelScope.launch(Dispatchers.IO) {
        if (!BackupPassphrasePolicy.isValid(passphrase)) {
            _message.value = "Backup passphrase must be at least 8 characters and not blank"
            return@launch
        }
        runCatching {
            writeExport(store.createBackup(passphrase), "vbackup2")
        }.onFailure { _message.value = "Backup failed: ${it.message}" }
    }

    fun createLegacyBackup() = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            writeExport(store.createBackup(null), "vbackup")
        }.onFailure { _message.value = "Legacy backup failed: ${it.message}" }
    }

    fun restoreBackup(
        text: String,
        passphrase: String = "",
        onComplete: (Boolean) -> Unit = {},
    ) = viewModelScope.launch(Dispatchers.IO) {
        val success = runCatching {
            app.persistence.restoreBackup(text, passphrase.ifBlank { null })
        }.onSuccess {
            refresh()
            _message.value = "Backup restored"
        }.onFailure {
            _message.value = "Restore failed: ${it.message ?: "invalid backup"}"
        }.isSuccess
        // Deliver the outcome on the main thread so callers may safely update Compose state.
        withContext(Dispatchers.Main) { onComplete(success) }
    }

    fun installModel(language: String) = viewModelScope.launch(Dispatchers.IO) {
        // A second tap before the disabled button redraws must not overwrite the first
        // download's progress with the manager's in-progress guard error.
        if (SpeechModelManager.isDownloading(language)) return@launch
        _modelProgress.value = _modelProgress.value + (language to "starting...")
        runCatching {
            SpeechModelManager.download(app, language) { downloaded, total ->
                val text = if (total > 0) "${downloaded * 100 / total}%" else "$downloaded bytes"
                _modelProgress.value = _modelProgress.value + (language to text)
            }
        }.onSuccess {
            _modelProgress.value = _modelProgress.value + (language to "installed")
            _message.value = "${languageDisplayName(language)} model installed"
            // A call that started before the model existed had STT disabled; resume it now.
            RecognitionPipeline.onModelInstalled(language)
        }.onFailure {
            _modelProgress.value = _modelProgress.value + (language to "failed: ${it.message}")
            _message.value = "${languageDisplayName(language)} model install failed"
        }
    }

    fun deleteModel(language: String) = viewModelScope.launch(Dispatchers.IO) {
        SpeechModelManager.delete(app, language)
        _modelProgress.value = markModelRemoved(_modelProgress.value, language)
        _message.value = "${languageDisplayName(language)} model removed"
    }

    fun savePin(pin: String, biometric: Boolean): Boolean {
        val ok = AdminGuard.configure(preferences, pin, biometric)
        _message.value = if (ok) "Admin PIN saved" else "PIN must be at least 4 digits"
        return ok
    }

    fun clearPin() {
        AdminGuard.clear(preferences)
        _message.value = "Admin PIN removed"
    }

    fun clearLog() {
        DiagnosticsLog.clear()
        refreshLogs()
        _message.value = "Local log cleared"
    }

    fun statusLines(): List<String> = listOf(
        "Hotel: ${preferences.hotelName}",
        "Language: ${languageDisplayName(preferences.language)}",
        "STT: ${com.voiceagent.mobile.speech.RecognitionPipeline.status}",
        "STT engine: ${preferences.sttEngine}",
        "TTS: ${app.ttsRouter.status} (${preferences.ttsProvider})",
        "TTS last error: ${app.ttsRouter.lastError.orEmpty()}",
        "Persistence: ${app.persistence.status}",
        "Persistence last error: ${app.persistence.lastError.orEmpty()}",
        "Last committed reference: ${app.persistence.committedReference.orEmpty()}",
    )

    private fun writeExport(text: String, extension: String) {
        val directory = app.getExternalFilesDir("exports") ?: app.filesDir
        val file = File(directory, "bookings-${System.currentTimeMillis()}.$extension")
        file.writeText(text, Charsets.UTF_8)
        _message.value = "Saved ${file.name} to ${file.parent}"
    }
}

/**
 * Keep a terminal entry after deletion: the Models screen caches isInstalled() on the progress
 * value, so removing the key would leave a stale "Installed" until the screen is recreated.
 */
internal fun markModelRemoved(
    progress: Map<String, String>,
    language: String,
): Map<String, String> = progress + (language to "Not installed")

/**
 * Decide what to do with the restore form after an async attempt. Keep the pasted backup and
 * passphrase on failure so a wrong passphrase can be corrected without re-pasting the blob.
 */
internal fun restoreFieldsAfterAttempt(
    restoreText: String,
    restorePassphrase: String,
    success: Boolean,
): Pair<String, String> = if (success) "" to "" else restoreText to restorePassphrase

/**
 * Keep a rejected room type in the form so it can be corrected; only a successful add clears it.
 */
internal fun newRoomTypeAfterAttempt(roomType: String, success: Boolean): String =
    if (success) "" else roomType

/**
 * AdminGuard.clear() also persists adminBiometricEnabled = false, so the Security form must drop
 * its local toggle too; otherwise the next PIN save would silently re-enable biometrics.
 */
internal fun clearedSecurityFields(): Pair<String, Boolean> = "" to false
