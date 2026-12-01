package com.voiceagent.mobile

/** Labels for the setup console controls, derived from the current preferences on every refresh. */
internal data class MainControlLabels(
    val language: String,
    val tts: String,
    val ttsFallback: String,
)

internal fun formatMainControlLabels(
    language: String,
    ttsProvider: String,
    ttsFallback: Boolean,
    languageLabel: (String) -> String,
    ttsLabel: (String) -> String,
    fallbackLabel: (String) -> String,
    onText: String = "on",
    offText: String = "off",
): MainControlLabels = MainControlLabels(
    language = languageLabel(language),
    tts = ttsLabel(ttsProvider),
    ttsFallback = fallbackLabel(if (ttsFallback) onText else offText),
)

/**
 * Keep in-flight download progress on the model button, and keep a recorded install failure until
 * the caller clears it on retry or language change. Otherwise derive the label from the active
 * language's install state: a one-shot result label left behind after a language switch or a model
 * deletion would falsely claim that the current language is ready.
 */
internal fun refreshedModelLabel(
    downloading: Boolean,
    currentLabel: String,
    installed: Boolean,
    installedText: String,
    missingText: String,
    failure: String? = null,
): String = when {
    downloading -> currentLabel
    installed -> installedText
    failure != null -> failure
    else -> missingText
}

/** Decision for an Install button: a download in flight owns the action, and its progress label
 * wins over a guard error raised by a duplicate tap. */
internal data class InstallAction(val enabled: Boolean, val label: String?)

internal fun installAction(downloading: Boolean, failure: String?): InstallAction =
    InstallAction(enabled = !downloading, label = if (downloading) null else failure)

/** Readable names for the supported language codes; unknown codes are shown verbatim. */
internal fun languageDisplayName(code: String): String = when (code.lowercase()) {
    "pl" -> "Polish"
    "en" -> "English"
    else -> code
}

/**
 * Value to show in a preference-backed text field after returning to the console. Adopt a value
 * written by another screen (e.g. admin) only when the field still holds what we last synced or
 * saved; an unsaved local edit must not be overwritten.
 */
internal fun syncedPreferenceField(field: String, lastSynced: String, stored: String): String =
    if (field == lastSynced) stored else field
