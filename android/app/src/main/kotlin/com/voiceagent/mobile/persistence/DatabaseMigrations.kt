package com.voiceagent.mobile.persistence

import androidx.room.migration.Migration

/**
 * Room schema version and registered migrations. Add every future upgrade to [ALL] and bump
 * [VERSION]; schemas are exported to android/app/schemas for review.
 */
object DatabaseMigrations {
    const val VERSION = 1

    val ALL: Array<Migration> = emptyArray()
}
