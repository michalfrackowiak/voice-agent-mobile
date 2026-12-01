package com.voiceagent.mobile

import com.voiceagent.mobile.admin.biometricSwitchLabel
import com.voiceagent.mobile.admin.biometricUnlockStatus
import com.voiceagent.mobile.admin.clearedSecurityFields
import com.voiceagent.mobile.admin.decreaseCapacityLabel
import com.voiceagent.mobile.admin.effectiveBiometricEnabled
import com.voiceagent.mobile.admin.increaseCapacityLabel
import com.voiceagent.mobile.admin.languageOptionLabel
import com.voiceagent.mobile.admin.markModelRemoved
import com.voiceagent.mobile.admin.newRoomTypeAfterAttempt
import com.voiceagent.mobile.admin.removeRoomTypeLabel
import com.voiceagent.mobile.admin.restoreFieldsAfterAttempt
import com.voiceagent.mobile.admin.sttOptionLabel
import com.voiceagent.mobile.admin.ttsFallbackSwitchLabel
import com.voiceagent.mobile.admin.ttsProviderLabel
import com.voiceagent.mobile.admin.security.AdminGuard
import com.voiceagent.mobile.admin.security.PinAttemptPolicy
import com.voiceagent.mobile.admin.security.PinHasher
import com.voiceagent.mobile.persistence.BookingStore
import com.voiceagent.mobile.persistence.core.BackupPassphrasePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminPanelTest {
    @Test
    fun `pin digest is deterministic and salted`() {
        val first = PinHasher.digest("1234")
        assertEquals(64, first.length)
        assertEquals(first, PinHasher.digest("1234"))
        assertNotEquals(first, PinHasher.digest("1235"))
        assertTrue(first.all { it in '0'..'9' || it in 'A'..'F' })
    }

    @Test
    fun `pin validation accepts only four to eight digits`() {
        assertTrue(AdminGuard.isValidPin("1234"))
        assertTrue(AdminGuard.isValidPin("12345678"))
        assertFalse(AdminGuard.isValidPin("123"))
        assertFalse(AdminGuard.isValidPin("123456789"))
        assertFalse(AdminGuard.isValidPin("12ab"))
        assertFalse(AdminGuard.isValidPin(""))
    }

    @Test
    fun `pin attempts lock after repeated failures and expire`() {
        var state = PinAttemptPolicy.State()
        repeat(PinAttemptPolicy.MAX_FAILURES - 1) {
            state = PinAttemptPolicy.recordFailure(state, 1_000L)
            assertFalse(PinAttemptPolicy.isLocked(state, 1_000L))
        }
        state = PinAttemptPolicy.recordFailure(state, 1_000L)
        assertTrue(PinAttemptPolicy.isLocked(state, 1_000L))
        assertEquals(PinAttemptPolicy.LOCKOUT_MS, PinAttemptPolicy.remainingMs(state, 1_000L))
        assertEquals(
            1_000L + PinAttemptPolicy.LOCKOUT_MS,
            PinAttemptPolicy.remainingMs(state, 1_000L) + 1_000L,
        )

        assertFalse(PinAttemptPolicy.isLocked(state, 1_000L + PinAttemptPolicy.LOCKOUT_MS))
        assertEquals(0L, PinAttemptPolicy.remainingMs(state, 1_000L + PinAttemptPolicy.LOCKOUT_MS))
        assertEquals(PinAttemptPolicy.State(), PinAttemptPolicy.normalize(state, 1_000L + PinAttemptPolicy.LOCKOUT_MS))
        assertEquals(PinAttemptPolicy.State(), PinAttemptPolicy.recordSuccess())
    }

    @Test
    fun `out-of-range persisted pin state resets to clean`() {
        assertEquals(PinAttemptPolicy.State(), PinAttemptPolicy.normalize(PinAttemptPolicy.State(-1, 0L), 1_000L))
        assertEquals(PinAttemptPolicy.State(), PinAttemptPolicy.normalize(PinAttemptPolicy.State(PinAttemptPolicy.MAX_FAILURES + 1, 0L), 1_000L))
        assertEquals(PinAttemptPolicy.State(), PinAttemptPolicy.normalize(PinAttemptPolicy.State(0, -1L), 1_000L))
    }

    @Test
    fun `impossible pin lockout pair resets to clean`() {
        val now = 1_000L
        val corrupt = PinAttemptPolicy.State(
            PinAttemptPolicy.MAX_FAILURES - 1,
            now + PinAttemptPolicy.LOCKOUT_MS,
        )

        assertEquals(PinAttemptPolicy.State(), PinAttemptPolicy.normalize(corrupt, now))
        assertFalse(PinAttemptPolicy.isLocked(corrupt, now))
        assertEquals(0L, PinAttemptPolicy.remainingMs(corrupt, now))
        assertEquals(PinAttemptPolicy.State(1), PinAttemptPolicy.recordFailure(corrupt, now))
    }

    @Test
    fun `max failures without lockout resets to clean`() {
        val now = 1_000L
        val corrupt = PinAttemptPolicy.State(PinAttemptPolicy.MAX_FAILURES, 0L)

        assertEquals(PinAttemptPolicy.State(), PinAttemptPolicy.normalize(corrupt, now))
        assertFalse(PinAttemptPolicy.isLocked(corrupt, now))
        assertEquals(0L, PinAttemptPolicy.remainingMs(corrupt, now))
        assertEquals(PinAttemptPolicy.State(1), PinAttemptPolicy.recordFailure(corrupt, now))
    }

    @Test
    fun `restore form keeps fields on failure and clears them on success`() {
        val backup = "VBACKUP2:abc123"
        val passphrase = "typo-pass"

        val failed = restoreFieldsAfterAttempt(backup, passphrase, false)
        assertEquals(backup, failed.first)
        assertEquals(passphrase, failed.second)

        val succeeded = restoreFieldsAfterAttempt(backup, passphrase, true)
        assertEquals("", succeeded.first)
        assertEquals("", succeeded.second)
    }

    @Test
    fun `inventory form keeps a rejected room type and clears an added one`() {
        assertEquals("suite", newRoomTypeAfterAttempt("suite", false))
        assertEquals("", newRoomTypeAfterAttempt("deluxe", true))
    }

    @Test
    fun `removing pin also clears the biometric toggle`() {
        val (pin, biometric) = clearedSecurityFields()

        assertEquals("", pin)
        assertFalse(biometric)
    }

    @Test
    fun `deleting model always changes progress cache key`() {
        val afterDelete = markModelRemoved(emptyMap(), "pl")

        assertEquals("Not installed", afterDelete["pl"])
        assertEquals(
            "Not installed",
            markModelRemoved(mapOf("pl" to "installed"), "pl")["pl"],
        )
    }

    @Test
    fun `backup passphrase must be long enough and not blank`() {
        assertFalse(BackupPassphrasePolicy.isValid(null))
        assertFalse(BackupPassphrasePolicy.isValid(""))
        assertFalse(BackupPassphrasePolicy.isValid("        "))
        assertFalse(BackupPassphrasePolicy.isValid("1234567"))
        assertTrue(BackupPassphrasePolicy.isValid("12345678"))
        assertTrue(BackupPassphrasePolicy.isValid(" 12345678"))
    }

    @Test
    fun `booking store admin defaults are inert for simple fakes`() {
        val store = object : BookingStore {
            override fun startCall(call: com.voiceagent.mobile.persistence.CallInfo) = Unit
            override fun recordEvent(callId: String, type: String, detail: String?) = Unit
            override fun updateCall(
                callId: String,
                session: com.voiceagent.mobile.conversation.BookingSession,
                lastEvent: String?,
            ) = Unit
            override fun finishCall(callId: String, session: com.voiceagent.mobile.conversation.BookingSession?) = Unit
            override fun commit(session: com.voiceagent.mobile.conversation.BookingSession) =
                com.voiceagent.mobile.persistence.CommitResult.Rejected("not implemented")
            override fun changeStatus(
                reference: String,
                to: com.voiceagent.mobile.persistence.BookingStatus,
                reason: String?,
            ) = com.voiceagent.mobile.persistence.StatusChangeResult.Rejected("not implemented")
        }
        assertFalse(store.updateRoomInventory("standard", 10))
        assertFalse(store.addRoomType("suite", 5))
        assertFalse(store.removeRoomType("suite"))
        assertTrue(store.callSessions().isEmpty())
        assertTrue(store.statusHistory().isEmpty())
    }

    @Test
    fun `biometric unlock is effective only with sensor flag and pin`() {
        assertTrue(effectiveBiometricEnabled(true, true, true))
        assertFalse(effectiveBiometricEnabled(true, false, true))
        assertFalse(effectiveBiometricEnabled(false, true, true))
        assertFalse(effectiveBiometricEnabled(false, false, true))
        assertFalse(effectiveBiometricEnabled(true, true, false))
        assertFalse(effectiveBiometricEnabled(true, false, false))
        assertFalse(effectiveBiometricEnabled(false, true, false))
        assertFalse(effectiveBiometricEnabled(false, false, false))
    }

    @Test
    fun `biometric status reports active unavailable or off`() {
        assertEquals("Biometric unlock: active", biometricUnlockStatus(true, true, true))
        assertEquals("Biometric unlock: unavailable", biometricUnlockStatus(false, true, true))
        assertEquals("Biometric unlock: unavailable", biometricUnlockStatus(false, false, true))
        assertEquals("Biometric unlock: off", biometricUnlockStatus(true, false, true))
        assertEquals("Biometric unlock: off", biometricUnlockStatus(true, true, false))
    }

    @Test
    fun `selection controls expose stable accessible names`() {
        assertEquals("Select language: Polish", languageOptionLabel("Polish"))
        assertEquals("Select STT engine: Vosk (offline)", sttOptionLabel("Vosk (offline)"))
        assertEquals("Select TTS provider: sherpa", ttsProviderLabel("sherpa"))
        assertEquals("Fall back to local recordings", ttsFallbackSwitchLabel())
        assertEquals("Unlock with biometrics", biometricSwitchLabel())
    }

    @Test
    fun `capacity buttons name the room type they change`() {
        assertEquals("Decrease capacity for family", decreaseCapacityLabel("family"))
        assertEquals("Increase capacity for family", increaseCapacityLabel("family"))
        assertEquals("Remove room type family", removeRoomTypeLabel("family"))
    }
}
