package com.voiceagent.mobile.persistence.core

import com.voiceagent.mobile.persistence.RoomInventoryRecord
import java.util.Locale

class InsufficientCapacityException(message: String) : IllegalStateException(message)

data class AllocationCheck(
    val ok: Boolean,
    val remainingAfter: Int,
    val reason: String? = null,
)

/** Pure pre-check; the definitive check is the atomic conditional UPDATE in the DAO transaction. */
object RoomInventoryAllocator {
    const val DEFAULT_ROOM_TYPE = "standard"

    fun effectiveType(roomType: String?): String =
        roomType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: DEFAULT_ROOM_TYPE

    /** The fallback type must remain available for bookings that do not name a room type. */
    fun canRemove(roomType: String?): Boolean = effectiveType(roomType) != DEFAULT_ROOM_TYPE

    /** Capacity cannot be set below rooms already reserved. */
    fun effectiveCapacity(requested: Int, reserved: Int): Int = requested.coerceAtLeast(reserved)

    fun check(
        inventory: Map<String, RoomInventoryRecord>,
        roomType: String?,
        rooms: Int,
    ): AllocationCheck {
        if (rooms <= 0) return AllocationCheck(false, 0, "invalid room count")
        val type = effectiveType(roomType)
        val entry = inventory[type] ?: return AllocationCheck(false, 0, "unknown room type: $type")
        val remaining = entry.capacity - entry.reserved
        if (remaining < rooms) {
            return AllocationCheck(false, remaining, "no capacity for $type ($remaining left)")
        }
        return AllocationCheck(true, remaining - rooms)
    }
}
