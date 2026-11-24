package com.voiceagent.mobile.persistence

import com.voiceagent.mobile.conversation.BookingSession

/** SDK-free persistence contract used by the event-bus coordinator and its tests. */
interface BookingStore {
    fun startCall(call: CallInfo)
    fun recordEvent(callId: String, type: String, detail: String?)
    fun updateCall(callId: String, session: BookingSession, lastEvent: String?)
    fun finishCall(callId: String, session: BookingSession?)
    fun commit(session: BookingSession): CommitResult
    fun changeStatus(reference: String, to: BookingStatus, reason: String?): StatusChangeResult

    fun snapshot(): PersistenceSnapshot = PersistenceSnapshot.EMPTY
    fun exportCsv(): String = ""
    fun createBackup(): String = ""
    fun createBackup(passphrase: String?): String = createBackup()
    fun restoreBackup(text: String) = Unit
    fun restoreBackup(text: String, passphrase: String?) = restoreBackup(text)
    fun bookingCount(): Int = snapshot().bookings.size

    /** Recovery guard: never commit a second booking for a call after process restart. */
    fun hasCommittedCall(callId: String): Boolean = false
    fun committedReference(callId: String): String? = null

    /** Admin operations have defaults so lightweight test fakes stay simple. */
    fun updateRoomInventory(roomType: String, capacity: Int): Boolean = false
    fun addRoomType(roomType: String, capacity: Int): Boolean = false
    fun removeRoomType(roomType: String): Boolean = false
    fun callSessions(): List<CallSessionRecord> = snapshot().calls
    fun statusHistory(): List<BookingStatusChange> = snapshot().history
}
