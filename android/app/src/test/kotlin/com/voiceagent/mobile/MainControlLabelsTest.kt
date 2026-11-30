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
