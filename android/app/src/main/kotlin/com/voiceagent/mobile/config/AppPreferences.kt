package com.voiceagent.mobile.config

import android.content.Context
import androidx.core.content.edit
import com.voiceagent.mobile.admin.security.PinAttemptPolicy

/** Local-only settings. Replaces the old server pairing/credential store. */
class AppPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("voice_agent", Context.MODE_PRIVATE)

    /** Explicit PL/EN selection is the MVP default; automatic detection is a later option. */
    var language: String
        get() = PreferenceValues.language(prefs.getString(KEY_LANGUAGE, PreferenceValues.DEFAULT_LANGUAGE))
        set(value) = prefs.edit { putString(KEY_LANGUAGE, PreferenceValues.language(value)) }

    /** Offline engines only: `vosk` (default) or `disabled`. */
    var sttEngine: String
        get() = PreferenceValues.sttEngine(
            prefs.getString(KEY_STT_ENGINE, PreferenceValues.DEFAULT_STT_ENGINE),
        )
        set(value) = prefs.edit { putString(KEY_STT_ENGINE, PreferenceValues.sttEngine(value)) }

    /** TTS providers: recorded (default), android, lan, sherpa, silent. */
    var ttsProvider: String
        get() = PreferenceValues.ttsProvider(
            prefs.getString(KEY_TTS_PROVIDER, PreferenceValues.DEFAULT_TTS_PROVIDER),
        )
        set(value) = prefs.edit { putString(KEY_TTS_PROVIDER, PreferenceValues.ttsProvider(value)) }

    /** Falls back to local recordings when the selected provider cannot produce audio. */
    var ttsFallback: Boolean
        get() = prefs.getBoolean(KEY_TTS_FALLBACK, true)
        set(value) = prefs.edit { putBoolean(KEY_TTS_FALLBACK, value) }

    /** Optional LAN TTS base URL; blank means the adapter is unavailable. */
    var lanTtsEndpoint: String
        get() = prefs.getString(KEY_LAN_TTS_ENDPOINT, "") ?: ""
        set(value) = prefs.edit { putString(KEY_LAN_TTS_ENDPOINT, value) }

    /** Bounds both engine timeouts and the router's post-synthesis deadline. */
    var ttsTimeoutMs: Int
        get() = PreferenceValues.ttsTimeoutMs(
            prefs.getInt(KEY_TTS_TIMEOUT_MS, PreferenceValues.DEFAULT_TTS_TIMEOUT_MS),
        )
        set(value) = prefs.edit { putInt(KEY_TTS_TIMEOUT_MS, PreferenceValues.ttsTimeoutMs(value)) }

    // --- Phase 6 admin settings -------------------------------------------------------------

    var hotelName: String
        get() = prefs.getString(KEY_HOTEL_NAME, "Hotel") ?: "Hotel"
        set(value) = prefs.edit { putString(KEY_HOTEL_NAME, value) }

    var hotelAddress: String
        get() = prefs.getString(KEY_HOTEL_ADDRESS, "") ?: ""
        set(value) = prefs.edit { putString(KEY_HOTEL_ADDRESS, value) }

    var hotelPhone: String
        get() = prefs.getString(KEY_HOTEL_PHONE, "") ?: ""
        set(value) = prefs.edit { putString(KEY_HOTEL_PHONE, value) }

    var hotelEmail: String
        get() = prefs.getString(KEY_HOTEL_EMAIL, "") ?: ""
        set(value) = prefs.edit { putString(KEY_HOTEL_EMAIL, value) }

    /** Number of retries before the deterministic dialogue offers human takeover. */
    var conversationAttempts: Int
        get() = PreferenceValues.conversationAttempts(
            prefs.getInt(KEY_CONVERSATION_ATTEMPTS, 3),
        )
        set(value) = prefs.edit {
            putInt(KEY_CONVERSATION_ATTEMPTS, PreferenceValues.conversationAttempts(value))
        }

    /** SHA-256 of the admin PIN; blank means the panel is not protected. */
    var adminPinHash: String
        get() = prefs.getString(KEY_ADMIN_PIN_HASH, "") ?: ""
        set(value) = prefs.edit { putString(KEY_ADMIN_PIN_HASH, value) }

    var adminBiometricEnabled: Boolean
        get() = prefs.getBoolean(KEY_ADMIN_BIOMETRIC, false)
        set(value) = prefs.edit { putBoolean(KEY_ADMIN_BIOMETRIC, value) }

    var pinFailedAttempts: Int
        get() = prefs.getInt(KEY_PIN_FAILED_ATTEMPTS, 0)
            .coerceIn(0, PinAttemptPolicy.MAX_FAILURES)
        set(value) = prefs.edit {
            putInt(KEY_PIN_FAILED_ATTEMPTS, value.coerceIn(0, PinAttemptPolicy.MAX_FAILURES))
        }

    var pinLockedUntilMs: Long
        get() = prefs.getLong(KEY_PIN_LOCKED_UNTIL_MS, 0L).coerceAtLeast(0L)
        set(value) = prefs.edit { putLong(KEY_PIN_LOCKED_UNTIL_MS, value.coerceAtLeast(0L)) }

    private companion object {
        const val KEY_LANGUAGE = "language"
        const val KEY_STT_ENGINE = "stt_engine"
        const val KEY_TTS_PROVIDER = "tts_provider"
        const val KEY_TTS_FALLBACK = "tts_fallback"
        const val KEY_LAN_TTS_ENDPOINT = "lan_tts_endpoint"
        const val KEY_TTS_TIMEOUT_MS = "tts_timeout_ms"
        const val KEY_HOTEL_NAME = "hotel_name"
        const val KEY_HOTEL_ADDRESS = "hotel_address"
        const val KEY_HOTEL_PHONE = "hotel_phone"
        const val KEY_HOTEL_EMAIL = "hotel_email"
        const val KEY_CONVERSATION_ATTEMPTS = "conversation_attempts"
        const val KEY_ADMIN_PIN_HASH = "admin_pin_hash"
        const val KEY_ADMIN_BIOMETRIC = "admin_biometric_enabled"
        const val KEY_PIN_FAILED_ATTEMPTS = "pin_failed_attempts"
        const val KEY_PIN_LOCKED_UNTIL_MS = "pin_locked_until_ms"
    }
}
