package com.voiceagent.mobile.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RoomInventoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(inventory: RoomInventoryEntity): Long

    @Query("SELECT * FROM room_inventory ORDER BY room_type")
    fun all(): List<RoomInventoryEntity>

    @Query("SELECT * FROM room_inventory WHERE room_type = :roomType")
    fun find(roomType: String): RoomInventoryEntity?

    @Query("DELETE FROM room_inventory WHERE room_type = :roomType AND reserved = 0")
    fun deleteIfEmpty(roomType: String): Int

    @Query(
        "UPDATE room_inventory SET capacity = CASE WHEN :capacity < reserved THEN reserved ELSE :capacity END, " +
            "updated_at = :now WHERE room_type = :roomType",
    )
    fun updateCapacity(roomType: String, capacity: Int, now: Long): Int

    @Query("DELETE FROM room_inventory")
    fun deleteAll()
}
