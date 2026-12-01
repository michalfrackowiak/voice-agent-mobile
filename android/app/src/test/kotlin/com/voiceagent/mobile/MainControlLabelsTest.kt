package com.voiceagent.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class MainControlLabelsTest {
    @Test
    fun `control labels follow current preferences after admin changes`() {
        val initial = formatMainControlLabels(
            language = "pl",
            ttsProvider = "recorded",
            ttsFallback = true,
            languageLabel = { "Language: $it" },
            ttsLabel = { "TTS: $it" },
            fallbackLabel = { "TTS fallback: $it" },
        )

        assertEquals("Language: pl", initial.language)
        assertEquals("TTS: recorded", initial.tts)
        assertEquals("TTS fallback: on", initial.ttsFallback)

        val changed = formatMainControlLabels(
            language = "en",
            ttsProvider = "android",
            ttsFallback = false,
            languageLabel = { "Language: $it" },
            ttsLabel = { "TTS: $it" },
            fallbackLabel = { "TTS fallback: $it" },
        )

        assertEquals("Language: en", changed.language)
        assertEquals("TTS: android", changed.tts)
        assertEquals("TTS fallback: off", changed.ttsFallback)
    }

    @Test
    fun `model button label follows install state but keeps download progress`() {
        val installedText = "Install STT model (installed)"
        val missingText = "Install STT model"
        val downloadingText = "Downloading pl model…"

        assertEquals(
            downloadingText,
            refreshedModelLabel(true, downloadingText, false, installedText, missingText),
        )
        assertEquals(
            installedText,
            refreshedModelLabel(false, missingText, true, installedText, missingText),
        )
        assertEquals(
            missingText,
            refreshedModelLabel(false, installedText, false, installedText, missingText),
        )
    }

    @Test
    fun `model install failure label survives refreshes until retry or success`() {
        val installedText = "Install STT model (installed)"
        val missingText = "Install STT model"
        val failureText = "Install STT model (failed: offline)"
        val downloadingText = "Downloading pl model…"

        assertEquals(
            failureText,
            refreshedModelLabel(
                downloading = false,
                currentLabel = missingText,
                installed = false,
                installedText = installedText,
                missingText = missingText,
                failure = failureText,
            ),
        )
        assertEquals(
            installedText,
            refreshedModelLabel(
                downloading = false,
                currentLabel = failureText,
                installed = true,
                installedText = installedText,
                missingText = missingText,
                failure = failureText,
            ),
        )
        assertEquals(
            downloadingText,
            refreshedModelLabel(
                downloading = true,
                currentLabel = downloadingText,
                installed = false,
                installedText = installedText,
                missingText = missingText,
                failure = null,
            ),
        )
        assertEquals(
            installedText,
            refreshedModelLabel(
                downloading = false,
                currentLabel = failureText,
                installed = true,
                installedText = installedText,
                missingText = missingText,
                failure = null,
            ),
        )
        assertEquals(
            missingText,
            refreshedModelLabel(
                downloading = false,
                currentLabel = failureText,
                installed = false,
                installedText = installedText,
                missingText = missingText,
                failure = null,
            ),
        )
    }

    @Test
    fun `install action is disabled during download and drops a duplicate-tap failure`() {
        val downloading = installAction(downloading = true, failure = null)
        assertEquals(false, downloading.enabled)
        assertEquals(null, downloading.label)

        // The backend guard rejects the second tap; that error must not override the first
        // download's progress label or re-enable the button mid-download.
        val duplicateTap = installAction(
            downloading = true,
            failure = "Install STT model (failed: pl model download already in progress)",
        )
        assertEquals(false, duplicateTap.enabled)
        assertEquals(null, duplicateTap.label)

        val retryable = installAction(downloading = false, failure = "Install STT model (failed: offline)")
        assertEquals(true, retryable.enabled)
        assertEquals("Install STT model (failed: offline)", retryable.label)

        val idle = installAction(downloading = false, failure = null)
        assertEquals(true, idle.enabled)
        assertEquals(null, idle.label)
    }

    @Test
    fun `model label keeps download progress even with an in-progress guard failure`() {
        val progress = "Downloading Polish model… 42%"
        val guardFailure = "pl model download already in progress"
        assertEquals(
            progress,
            refreshedModelLabel(
                downloading = true,
                currentLabel = progress,
                installed = false,
                installedText = "Install STT model (installed)",
                missingText = "Install STT model",
                failure = installAction(downloading = true, failure = guardFailure).label,
            ),
        )
        assertEquals(
            "Install STT model (failed: offline)",
            refreshedModelLabel(
                downloading = false,
                currentLabel = progress,
                installed = false,
                installedText = "Install STT model (installed)",
                missingText = "Install STT model",
                failure = installAction(downloading = false, failure = "Install STT model (failed: offline)").label,
            ),
        )
    }

    @Test
    fun `language codes have readable display names and unknown codes pass through`() {
        assertEquals("Polish", languageDisplayName("pl"))
        assertEquals("English", languageDisplayName("en"))
        assertEquals("de", languageDisplayName("de"))
        assertEquals("", languageDisplayName(""))
    }

    @Test
    fun `resuming adopts an admin-changed endpoint but keeps an unsaved local edit`() {
        assertEquals(
            "http://10.0.0.9:8080",
            syncedPreferenceField(
                field = "http://10.0.0.2:8080",
                lastSynced = "http://10.0.0.2:8080",
                stored = "http://10.0.0.9:8080",
            ),
        )

        assertEquals(
            "http://localhost:9999",
            syncedPreferenceField(
                field = "http://localhost:9999",
                lastSynced = "http://10.0.0.2:8080",
                stored = "http://10.0.0.9:8080",
            ),
        )

        assertEquals(
            "http://10.0.0.9:8080",
            syncedPreferenceField(
                field = "http://10.0.0.9:8080",
                lastSynced = "http://10.0.0.9:8080",
                stored = "http://10.0.0.9:8080",
            ),
        )
    }
}
