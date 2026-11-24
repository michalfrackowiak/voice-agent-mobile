package com.voiceagent.mobile.admin.security

import com.voiceagent.mobile.config.AppPreferences
import java.security.MessageDigest

/** Deterministic salted digest used by the local PIN gate. */
object PinHasher {
    private const val SALT = "voice-agent-mobile:admin-panel:v1"

    fun digest(pin: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest((SALT + pin).toByteArray())
        return bytes.joinToString("") { "%02X".format(it) }
    }
}

/** Local PIN gate. Only a salted SHA-256 digest is stored; biometric unlock is optional. */
object AdminGuard {
    fun isConfigured(preferences: AppPreferences): Boolean = preferences.adminPinHash.isNotBlank()

    fun isValidPin(pin: String): Boolean = pin.length in 4..8 && pin.all(Char::isDigit)

    fun configure(preferences: AppPreferences, pin: String, biometric: Boolean): Boolean {
        if (!isValidPin(pin)) return false
        preferences.adminPinHash = PinHasher.digest(pin)
        preferences.adminBiometricEnabled = biometric
        resetAttempts(preferences)
        return true
    }

    fun verify(
        preferences: AppPreferences,
        pin: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!isConfigured(preferences)) return false
        val state = PinAttemptPolicy.State(preferences.pinFailedAttempts, preferences.pinLockedUntilMs)
        if (PinAttemptPolicy.isLocked(state, nowMillis)) return false

        val valid = PinHasher.digest(pin) == preferences.adminPinHash
        val next = if (valid) {
            PinAttemptPolicy.recordSuccess()
        } else {
            PinAttemptPolicy.recordFailure(state, nowMillis)
        }
        preferences.pinFailedAttempts = next.failures
        preferences.pinLockedUntilMs = next.lockedUntilMs
        return valid
    }

    fun lockRemainingMs(
        preferences: AppPreferences,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long = PinAttemptPolicy.remainingMs(
        PinAttemptPolicy.State(preferences.pinFailedAttempts, preferences.pinLockedUntilMs),
        nowMillis,
    )

    fun clear(preferences: AppPreferences) {
        preferences.adminPinHash = ""
        preferences.adminBiometricEnabled = false
        resetAttempts(preferences)
    }

    private fun resetAttempts(preferences: AppPreferences) {
        val clean = PinAttemptPolicy.recordSuccess()
        preferences.pinFailedAttempts = clean.failures
        preferences.pinLockedUntilMs = clean.lockedUntilMs
    }
}
