package com.voiceagent.mobile.persistence

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.voiceagent.mobile.persistence.core.RoomInventoryAllocator
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

@Database(
    entities = [
        CallSessionEntity::class,
        BookingEntity::class,
        RoomInventoryEntity::class,
        BookingStatusHistoryEntity::class,
    ],
    version = DatabaseMigrations.VERSION,
    exportSchema = true,
)
abstract class BookingDatabase : RoomDatabase() {
    abstract fun bookingDao(): BookingDao
    abstract fun callSessionDao(): CallSessionDao
    abstract fun roomInventoryDao(): RoomInventoryDao

    companion object {
        const val NAME = "voice_agent.db"

        /** Default capacities make inventory checks meaningful before the Phase 6 admin UI exists. */
        val DEFAULT_INVENTORY: Map<String, Int> = linkedMapOf(
            RoomInventoryAllocator.DEFAULT_ROOM_TYPE to 20,
            "single" to 10,
            "double" to 20,
            "twin" to 10,
            "family" to 8,
            "suite" to 4,
        )

        fun build(context: Context): BookingDatabase = Room
            .databaseBuilder(context.applicationContext, BookingDatabase::class.java, NAME)
            .addMigrations(*DatabaseMigrations.ALL)
            .addCallback(seedCallback)
            .build()

        /**
         * Verifies the database can be read off the main thread, then quarantines the SQLite files
         * and rebuilds only when SQLite reports genuine corruption. Other errors are rethrown so a
         * healthy database is never destroyed; the callback receives the quarantined file names.
         */
        fun openSafely(context: Context, onRecovered: (String) -> Unit = {}): BookingDatabase {
            val first = build(context)
            return try {
                runBlocking(Dispatchers.IO) { first.bookingDao().count() }
                first
            } catch (e: Exception) {
                if (!DatabaseRecovery.shouldQuarantine(e)) throw e
                runCatching { first.close() }
                val base = File(context.applicationContext.getDatabasePath(NAME).path)
                val plans = DatabaseRecovery.planFor(DatabaseRecovery.filesFor(base), System.currentTimeMillis())
                val failed = plans.filter { (source, quarantine) ->
                    File(source).exists() && !File(source).renameTo(File(quarantine))
                }
                if (failed.isNotEmpty()) {
                    throw IllegalStateException("could not quarantine corrupt database", e)
                }
                onRecovered(plans.joinToString { File(it.quarantine).name })
                build(context)
            }
        }

        private val seedCallback = object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                val now = System.currentTimeMillis()
                DEFAULT_INVENTORY.forEach { (type, capacity) ->
                    db.execSQL(
                        "INSERT OR IGNORE INTO room_inventory (room_type, capacity, reserved, updated_at) VALUES (?, ?, 0, ?)",
                        arrayOf<Any?>(type, capacity, now),
                    )
                }
            }
        }
    }
}
