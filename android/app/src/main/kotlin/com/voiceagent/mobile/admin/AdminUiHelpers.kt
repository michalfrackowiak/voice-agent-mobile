package com.voiceagent.mobile.admin

/**
 * Biometric unlock is only effective when a sensor exists, the persisted flag is on and an admin
 * PIN is configured. The raw preference is left untouched; this is purely what the UI reports.
 */
internal fun effectiveBiometricEnabled(
    available: Boolean,
    enabled: Boolean,
    pinConfigured: Boolean,
): Boolean = available && enabled && pinConfigured

/** Short Security-screen status line describing the effective biometric state. */
internal fun biometricUnlockStatus(
    available: Boolean,
    enabled: Boolean,
    pinConfigured: Boolean,
): String = when {
    !available -> "Biometric unlock: unavailable"
    !effectiveBiometricEnabled(available, enabled, pinConfigured) -> "Biometric unlock: off"
    else -> "Biometric unlock: active"
}

/** Accessible names for admin controls; each names the choice or target the control affects. */
internal fun languageOptionLabel(displayName: String): String = "Select language: $displayName"

internal fun sttOptionLabel(label: String): String = "Select STT engine: $label"

internal fun ttsProviderLabel(provider: String): String = "Select TTS provider: $provider"

internal fun ttsFallbackSwitchLabel(): String = "Fall back to local recordings"

internal fun biometricSwitchLabel(): String = "Unlock with biometrics"

internal fun decreaseCapacityLabel(roomType: String): String = "Decrease capacity for $roomType"

internal fun increaseCapacityLabel(roomType: String): String = "Increase capacity for $roomType"

internal fun removeRoomTypeLabel(roomType: String): String = "Remove room type $roomType"
