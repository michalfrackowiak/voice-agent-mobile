package com.voiceagent.mobile

import com.voiceagent.mobile.config.PreferenceValues
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class PreferenceValuesTest {
    @Test
    fun `language variants normalize to supported codes`() {
        assertEquals("pl", PreferenceValues.language(null))
        assertEquals("pl", PreferenceValues.language(""))
        assertEquals("pl", PreferenceValues.language("de"))
        assertEquals("pl", PreferenceValues.language(" pl-PL "))
        assertEquals("en", PreferenceValues.language("EN_us"))
    }

    @Test
    fun `normalization is locale independent`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("disabled", PreferenceValues.sttEngine(" DISABLED "))
            assertEquals("vosk", PreferenceValues.sttEngine(" VOSK "))
            assertEquals("silent", PreferenceValues.ttsProvider("SILENT"))
            assertEquals("recorded", PreferenceValues.ttsProvider(" RECORDED "))
            assertEquals("en", PreferenceValues.language("EN_us"))
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `engine and provider values fall back when unsupported`() {
        assertEquals("vosk", PreferenceValues.sttEngine(null))
        assertEquals("disabled", PreferenceValues.sttEngine(" DISABLED "))
        assertEquals("vosk", PreferenceValues.sttEngine("cloud"))

        assertEquals("recorded", PreferenceValues.ttsProvider(""))
        assertEquals("lan", PreferenceValues.ttsProvider(" LAN "))
        assertEquals("recorded", PreferenceValues.ttsProvider("unknown"))
    }

    @Test
    fun `numeric settings are bounded`() {
        assertEquals(1_000, PreferenceValues.ttsTimeoutMs(-1))
        assertEquals(8_000, PreferenceValues.ttsTimeoutMs(8_000))
        assertEquals(30_000, PreferenceValues.ttsTimeoutMs(Int.MAX_VALUE))
        assertEquals(1, PreferenceValues.conversationAttempts(0))
        assertEquals(6, PreferenceValues.conversationAttempts(9))
    }
}
