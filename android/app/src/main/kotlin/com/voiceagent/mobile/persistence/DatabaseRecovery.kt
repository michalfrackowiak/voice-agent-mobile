package com.voiceagent.mobile.persistence

import android.database.sqlite.SQLiteException
import java.io.File

/** Pure quarantine plan used when SQLite reports a corrupt database. */
object DatabaseRecovery {
    data class Plan(val source: String, val quarantine: String)

    /**
     * True only when [error], or one of its causes, is an [SQLiteException] whose message reports
     * genuine database damage. Room's main-thread access violation and other ordinary failures
     * must never cause a healthy database to be quarantined.
     */
    fun shouldQuarantine(error: Throwable): Boolean = hasCorruptionSignature(errorSignatures(error))

    /** Cause-chain signatures are extracted separately so the rule is verifiable without Android. */
    internal data class ErrorSignature(val isSqlite: Boolean, val message: String?)

    internal fun errorSignatures(error: Throwable): List<ErrorSignature> {
        val seen = mutableSetOf<Throwable>()
        val signatures = mutableListOf<ErrorSignature>()
        var current: Throwable? = error
        while (current != null && seen.add(current)) {
            signatures += ErrorSignature(current is SQLiteException, current.message)
            current = current.cause
        }
        return signatures
    }

    internal fun hasCorruptionSignature(signatures: List<ErrorSignature>): Boolean =
        signatures.any { it.isSqlite && isCorruptionMessage(it.message) }

    /** Conservative, pure check for SQLite file-damage markers; does not call into Android. */
    fun isCorruptionMessage(message: String?): Boolean {
        if (message == null) return false
        val lower = message.lowercase()
        return listOf("malformed", "not a database", "corrupt", "disk image")
            .any { lower.contains(it) }
    }

    fun planFor(paths: List<String>, nowMillis: Long): List<Plan> = paths
        .filter { it.isNotBlank() }
        .distinct()
        .map { path -> Plan(path, "$path.corrupt-$nowMillis") }

    /** Matches the main SQLite file and its rollback journals. */
    fun filesFor(base: File): List<String> = listOf(
        base.path,
        File("${base.path}-wal").path,
        File("${base.path}-shm").path,
        File("${base.path}-journal").path,
    )
}
