package com.voiceagent.mobile

import com.voiceagent.mobile.persistence.DatabaseRecovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A healthy database must never be quarantined because of a non-corruption error.
 *
 * Room throws IllegalStateException when a query runs on the main thread. The old openSafely()
 * caught every Exception and treated it as SQLite damage, so opening the admin panel (which
 * initializes the store on the main thread) discarded all persisted state on every cold start.
 */
class DatabaseRecoveryTest {
    @Test
    fun `main thread access violation is not database corruption`() {
        val error = IllegalStateException(
            "Cannot access database on the main thread since it may potentially lock the UI for a long period of time.",
        )
        assertFalse(DatabaseRecovery.shouldQuarantine(error))
        assertFalse(DatabaseRecovery.isCorruptionMessage(error.message))
    }

    @Test
    fun `genuine sqlite corruption messages are recognized`() {
        assertTrue(DatabaseRecovery.isCorruptionMessage("database disk image is malformed (code 11)"))
        assertTrue(DatabaseRecovery.isCorruptionMessage("file is not a database (code 26)"))
    }

    @Test
    fun `ordinary runtime errors are not database corruption`() {
        val error = RuntimeException("disk I/O error while opening shared preferences")
        assertFalse(DatabaseRecovery.shouldQuarantine(error))
        assertFalse(DatabaseRecovery.isCorruptionMessage(error.message))
        assertFalse(DatabaseRecovery.isCorruptionMessage(null))
    }

    @Test
    fun `genuine corruption is quarantined including wrapped causes`() {
        val direct = DatabaseRecovery.hasCorruptionSignature(
            listOf(DatabaseRecovery.ErrorSignature(true, "database disk image is malformed (code 11)")),
        )
        assertTrue(direct)

        val wrapped = DatabaseRecovery.hasCorruptionSignature(
            listOf(
                DatabaseRecovery.ErrorSignature(false, "query failed"),
                DatabaseRecovery.ErrorSignature(true, "file is not a database (code 26)"),
            ),
        )
        assertTrue(wrapped)

        // The same damage wording on a non-SQLite error must not destroy a healthy database.
        assertFalse(
            DatabaseRecovery.hasCorruptionSignature(
                listOf(DatabaseRecovery.ErrorSignature(false, "database disk image is malformed")),
            ),
        )
    }

    @Test
    fun `cause chain extraction follows wrapped errors`() {
        val cause = IllegalStateException("file is not a database")
        val error = RuntimeException("wrapper", cause)
        assertEquals(listOf(false, false), DatabaseRecovery.errorSignatures(error).map { it.isSqlite })
        assertEquals(2, DatabaseRecovery.errorSignatures(error).size)
    }
}
