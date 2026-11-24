package com.voiceagent.mobile.persistence.core

/** Passphrase rules shared by the secure backup encoder and the admin UI. */
object BackupPassphrasePolicy {
    const val MIN_LENGTH = 8

    fun isValid(value: String?): Boolean =
        value != null && value.length >= MIN_LENGTH && value.any { !it.isWhitespace() }
}
