package com.voiceagent.mobile

import com.voiceagent.mobile.audio.AudioConstants
import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import com.voiceagent.mobile.diagnostics.FailurePolicy
import com.voiceagent.mobile.persistence.BookingRecord
import com.voiceagent.mobile.persistence.BookingStatus
import com.voiceagent.mobile.persistence.DatabaseRecovery
import com.voiceagent.mobile.persistence.PersistenceSnapshot
import com.voiceagent.mobile.persistence.RoomInventoryRecord
import com.voiceagent.mobile.persistence.core.BookingBackupCodec
import com.voiceagent.mobile.recovery.CallRecoveryCodec
import com.voiceagent.mobile.recovery.CallRecoveryState
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.tts.AudioData
import com.voiceagent.mobile.tts.PcmPlayback
import com.voiceagent.mobile.tts.TtsEngine
import com.voiceagent.mobile.tts.TtsOutputRouter
import com.voiceagent.mobile.tts.TtsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Pure-JVM checks for the Phase 7 hardening components; no Android SDK or device needed. */
class Phase7HardeningTest {
    @Test
    fun `helper restart is bounded and backs off`() {
        val first = FailurePolicy.helperRestart(0)
        val second = FailurePolicy.helperRestart(1)
        assertTrue(first.shouldRetry)
        assertTrue(second.shouldRetry)
        assertTrue(second.delayMs > first.delayMs)
        val exhausted = FailurePolicy.helperRestart(3)
        assertFalse(exhausted.shouldRetry)
        assertTrue(exhausted.reason.contains("limit"))
        assertFalse(FailurePolicy.canStartWithoutWifi(false, false))
        assertTrue(FailurePolicy.canStartWithoutWifi(true, false))
        assertTrue(FailurePolicy.canStartWithoutWifi(false, true))
    }

    @Test
    fun `memory trim maps Android levels to component actions`() {
        assertEquals(FailurePolicy.MemoryAction.NONE, FailurePolicy.memoryAction(5))
        assertEquals(FailurePolicy.MemoryAction.CLEAR_CACHES, FailurePolicy.memoryAction(20))
        assertEquals(FailurePolicy.MemoryAction.RELEASE_ENGINES, FailurePolicy.memoryAction(15))
        assertEquals(FailurePolicy.MemoryAction.RELEASE_ENGINES, FailurePolicy.memoryAction(80))
    }

    @Test
    fun `call recovery snapshot round trips a confirmed session`() {
        val session = BookingSession(
            language = "pl",
            state = BookingState.COMPLETED,
            callId = "call-1",
            checkIn = LocalDate.of(2026, 12, 1),
            checkOut = LocalDate.of(2026, 12, 4),
            nights = 3,
            adults = 2,
            children = 1,
            childAges = listOf(7),
            rooms = 1,
            roomType = "family",
            guestName = "Anna Kowalska",
            phoneNumber = "+48123456789",
            specialRequests = listOf("late check-in", "quiet room"),
            extractionConfidence = 0.9f,
            sttConfidence = 0.8f,
            confirmed = true,
            attempts = 1,
            transcriptCount = 6,
            updatedAt = 42L,
        )
        val state = CallRecoveryState(
            callId = "call-1",
            phoneNumber = "+48123456789",
            direction = "incoming",
            startedAt = 1_000L,
            session = session,
            committedReference = "VA-20261201-ABCDEF12",
            updatedAt = 2_000L,
        )
        val decoded = CallRecoveryCodec.decode(CallRecoveryCodec.encode(state))
        assertEquals(state, decoded)
        assertEquals(session, decoded.session)
        assertEquals("VA-20261201-ABCDEF12", decoded.committedReference)
    }

    @Test
    fun `secure backup round trips and rejects wrong passphrase`() {
        val snapshot = PersistenceSnapshot(
            bookings = listOf(
                BookingRecord(
                    reference = "VA-20261201-ABCDEF12",
                    callId = "call-1",
                    language = "en",
                    checkIn = "2026-12-01",
                    checkOut = "2026-12-04",
                    nights = 3,
                    adults = 2,
                    children = 0,
                    rooms = 1,
                    roomType = "double",
                    guestName = "John Smith",
                    phoneNumber = "+15551234567",
                    specialRequests = listOf("high floor"),
                    status = BookingStatus.CONFIRMED,
                    createdAt = 100L,
                    confirmedAt = 200L,
                    updatedAt = 200L,
                    extractionConfidence = 0.95f,
                    sttConfidence = 0.85f,
                    inventoryChecked = true,
                ),
            ),
            inventory = listOf(RoomInventoryRecord("double", 2, 1, 100L)),
        )
        val encrypted = BookingBackupCodec.encodeSecure(snapshot, "correct horse")
        assertTrue(encrypted.startsWith("VBACKUP2\n"))
        assertFalse(encrypted.contains("John Smith"))
        assertEquals(snapshot, BookingBackupCodec.decodeAny(encrypted, "correct horse"))
        assertEquals(snapshot, BookingBackupCodec.decodeAny(BookingBackupCodec.encode(snapshot), null))
        assertTrue(
            runCatching { BookingBackupCodec.decodeSecure(encrypted, "wrong passphrase") }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `plaintext backup is rejected when a passphrase is supplied`() {
        val plain = BookingBackupCodec.encode(PersistenceSnapshot())
        // The explicit legacy/null path still works (a blank passphrase is treated as absent).
        assertEquals(PersistenceSnapshot(), BookingBackupCodec.decodeAny(plain, null))
        assertEquals(PersistenceSnapshot(), BookingBackupCodec.decodeAny(plain, ""))
        assertTrue(
            runCatching { BookingBackupCodec.decodeAny(plain, "correct horse") }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `secure backup rejects a whitespace-only passphrase`() {
        val result = runCatching {
            BookingBackupCodec.encodeSecure(PersistenceSnapshot(), "        ")
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `secure backup detects tampering with the ciphertext`() {
        val lines = BookingBackupCodec.encodeSecure(PersistenceSnapshot(), "correct horse")
            .lines().toMutableList()
        val ciphertext = lines[4]
        val index = ciphertext.length / 2
        val replacement = if (ciphertext[index] == 'A') 'B' else 'A'
        lines[4] = ciphertext.replaceRange(index..index, replacement.toString())

        val result = runCatching {
            BookingBackupCodec.decodeSecure(lines.joinToString("\n"), "correct horse")
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `decode rejects inventory with invalid reserved count`() {
        val badNegative = BookingBackupCodec.encode(
            PersistenceSnapshot(inventory = listOf(RoomInventoryRecord("STANDARD", 1, -1, 0L))),
        )
        assertTrue(
            runCatching { BookingBackupCodec.decode(badNegative) }
                .exceptionOrNull() is IllegalArgumentException,
        )

        val badOverReserved = BookingBackupCodec.encode(
            PersistenceSnapshot(inventory = listOf(RoomInventoryRecord("STANDARD", 1, 2, 0L))),
        )
        assertTrue(
            runCatching { BookingBackupCodec.decode(badOverReserved) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `database recovery plan quarantines main file and journals`() {
        val base = File("db", "voice_agent.db")
        val files = DatabaseRecovery.filesFor(base)
        assertEquals(4, files.size)
        val plan = DatabaseRecovery.planFor(files + files.first() + listOf(""), 1_234L)
        assertEquals(4, plan.size)
        assertTrue(plan.all { it.quarantine.endsWith(".corrupt-1234") })
        assertEquals(files.toSet(), plan.map { it.source }.toSet())
    }

    @Test
    fun `tts warm up survives call reset and is cleared by memory trim`() {
        val engine = CountingEngine()
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { "pl" },
            sendPcm = { },
            clearPlayback = { },
            playback = PcmPlayback(frameBytes = AudioConstants.FRAME_BYTES, frameMs = 1, sleeper = { }),
        )
        router.warmUp(listOf("Dzień dobry"))
        router.awaitIdle()
        assertEquals(1, engine.synthesizeCalls)
        assertEquals(1, router.cachedEntries)

        router.onEvent(VoiceAgentEvent.CallStarted)
        router.awaitIdle()
        router.speak("Dzień dobry")
        router.awaitIdle()
        assertEquals(1, engine.synthesizeCalls)
        assertTrue(router.status.startsWith("spoken (recorded, cached)"))

        router.trimMemory(FailurePolicy.MemoryAction.CLEAR_CACHES)
        router.awaitIdle()
        assertEquals(0, router.cachedEntries)
        router.shutdown()
    }

    private class CountingEngine : TtsEngine {
        override val id: String = "recorded"
        var synthesizeCalls: Int = 0
            private set

        override fun initialize(language: String): Boolean = true

        override fun synthesize(text: String, language: String): TtsResult {
            synthesizeCalls++
            return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), AudioConstants.SAMPLE_RATE, 1))
        }

        override fun stop() = Unit
        override fun release() = Unit
    }
}
