package com.voiceagent.mobile.persistence

import java.io.File

/** Pure quarantine plan used when SQLite reports a corrupt database. */
object DatabaseRecovery {
    data class Plan(val source: String, val quarantine: String)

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
