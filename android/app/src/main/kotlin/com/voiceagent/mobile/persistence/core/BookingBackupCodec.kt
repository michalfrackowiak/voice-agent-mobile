package com.voiceagent.mobile.persistence.core

import com.voiceagent.mobile.persistence.BookingRecord
import com.voiceagent.mobile.persistence.BookingStatus
import com.voiceagent.mobile.persistence.BookingStatusChange
import com.voiceagent.mobile.persistence.CallSessionRecord
import com.voiceagent.mobile.persistence.PersistenceSnapshot
import com.voiceagent.mobile.persistence.RoomInventoryRecord
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Small, dependency-free full-database backup format: tab-separated Base64 tokens with a version
 * header. Human-readable enough to debug and deterministic enough to unit-test round trips.
 */
object BookingBackupCodec {
    private const val HEADER = "VBACKUP1"
    private const val SECURE_HEADER = "VBACKUP2"
    private const val FOOTER = "END"
    private const val LIST_SEPARATOR = '\u001f'
    private const val KDF_ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun encode(snapshot: PersistenceSnapshot): String = buildString {
        appendLine(HEADER)
        snapshot.bookings.forEach { appendLine(encodeBooking(it)) }
        snapshot.calls.forEach { appendLine(encodeCall(it)) }
        snapshot.inventory.forEach { appendLine(encodeInventory(it)) }
        snapshot.history.forEach { appendLine(encodeHistory(it)) }
        appendLine(FOOTER)
    }

    fun decode(text: String): PersistenceSnapshot {
        val lines = text.lines().filter { it.isNotBlank() }
        require(lines.firstOrNull() == HEADER) { "not a VBACKUP1 backup" }
        require(lines.lastOrNull() == FOOTER) { "truncated backup" }

        val bookings = mutableListOf<BookingRecord>()
        val calls = mutableListOf<CallSessionRecord>()
        val inventory = mutableListOf<RoomInventoryRecord>()
        val history = mutableListOf<BookingStatusChange>()
        for (line in lines.drop(1).dropLast(1)) {
            val parts = line.split('\t')
            when (parts[0]) {
                "B" -> bookings += decodeBooking(parts)
                "C" -> calls += decodeCall(parts)
                "R" -> inventory += decodeInventory(parts)
                "H" -> history += decodeHistory(parts)
                else -> error("unknown backup record: ${parts[0]}")
            }
        }
        return PersistenceSnapshot(bookings, calls, inventory, history)
    }

    /**
     * Encrypted, tamper-evident backup. The passphrase is never stored; PBKDF2-HMAC-SHA256 derives
     * a 256-bit AES-GCM key from a fresh random salt. Use at least 8 characters.
     */
    fun encodeSecure(snapshot: PersistenceSnapshot, passphrase: String): String {
        require(BackupPassphrasePolicy.isValid(passphrase)) {
            "backup passphrase must be at least ${BackupPassphrasePolicy.MIN_LENGTH} characters and not blank"
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val plain = encode(snapshot).toByteArray(StandardCharsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt, KDF_ITERATIONS), GCMParameterSpec(TAG_BITS, iv))
        }
        return listOf(
            SECURE_HEADER,
            b64(salt),
            b64(iv),
            KDF_ITERATIONS.toString(),
            b64(cipher.doFinal(plain)),
            FOOTER,
        ).joinToString("\n")
    }

    /** Accepts both encrypted VBACKUP2 and legacy plaintext VBACKUP1. */
    fun decodeAny(text: String, passphrase: String?): PersistenceSnapshot = when (headerOf(text)) {
        SECURE_HEADER -> {
            require(!passphrase.isNullOrBlank()) { "a passphrase is required for this backup" }
            decodeSecure(text, passphrase)
        }
        HEADER -> {
            // A passphrase is an explicit request for the encrypted format. Silently restoring a
            // plaintext backup in that case would bypass the passphrase authentication the caller
            // expects (and mirror the already-blocked plaintext downgrade on backup creation).
            require(passphrase.isNullOrBlank()) {
                "a passphrase was supplied for a plaintext VBACKUP1 backup"
            }
            decode(text)
        }
        else -> error("unsupported backup format")
    }

    fun decodeSecure(text: String, passphrase: String): PersistenceSnapshot {
        val lines = text.lines().filter { it.isNotBlank() }
        require(lines.size == 6 && lines[0] == SECURE_HEADER && lines[5] == FOOTER) {
            "invalid secure backup"
        }
        return try {
            val iterations = lines[3].toInt()
            require(iterations in 50_000..1_000_000) { "unsupported key derivation strength" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(
                    Cipher.DECRYPT_MODE,
                    deriveKey(passphrase, unb64(lines[1]), iterations),
                    GCMParameterSpec(TAG_BITS, unb64(lines[2])),
                )
            }
            val plain = String(cipher.doFinal(unb64(lines[4])), StandardCharsets.UTF_8)
            require(headerOf(plain) == HEADER) { "decrypted content is not a VBACKUP1 snapshot" }
            decode(plain)
        } catch (e: Exception) {
            throw IllegalArgumentException("invalid passphrase or corrupted secure backup", e)
        }
    }

    private fun headerOf(text: String): String? = text.lines().firstOrNull { it.isNotBlank() }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    private fun b64(value: ByteArray): String = Base64.getEncoder().encodeToString(value)

    private fun unb64(value: String): ByteArray = Base64.getDecoder().decode(value)

    private fun encodeBooking(b: BookingRecord) = listOf(
        "B",
        enc(b.reference),
        enc(b.callId),
        enc(b.language),
        enc(b.checkIn),
        enc(b.checkOut),
        b.nights.toString(),
        b.adults.toString(),
        b.children.toString(),
        b.rooms.toString(),
        enc(b.roomType),
        enc(b.guestName),
        enc(b.phoneNumber),
        encList(b.specialRequests),
        enc(b.status.name),
        b.createdAt.toString(),
        encLong(b.confirmedAt),
        b.updatedAt.toString(),
        b.extractionConfidence.toBits().toString(),
        encFloat(b.sttConfidence),
        b.inventoryChecked.toString(),
    ).joinToString("\t")

    private fun decodeBooking(p: List<String>): BookingRecord {
        require(p.size == 21) { "invalid booking backup record" }
        return BookingRecord(
            reference = dec(p[1])!!,
            callId = dec(p[2]),
            language = dec(p[3])!!,
            checkIn = dec(p[4])!!,
            checkOut = dec(p[5])!!,
            nights = p[6].toInt(),
            adults = p[7].toInt(),
            children = p[8].toInt(),
            rooms = p[9].toInt(),
            roomType = dec(p[10])!!,
            guestName = dec(p[11]),
            phoneNumber = dec(p[12]),
            specialRequests = decList(p[13]),
            status = BookingStatus.valueOf(dec(p[14])!!),
            createdAt = p[15].toLong(),
            confirmedAt = decLong(p[16]),
            updatedAt = p[17].toLong(),
            extractionConfidence = Float.fromBits(p[18].toInt()),
            sttConfidence = decFloat(p[19]),
            inventoryChecked = p[20].toBoolean(),
        )
    }

    private fun encodeCall(c: CallSessionRecord) = listOf(
        "C",
        enc(c.callId),
        enc(c.phoneNumber),
        enc(c.direction),
        c.startedAt.toString(),
        encLong(c.endedAt),
        enc(c.language),
        enc(c.finalState),
        enc(c.bookingReference),
        c.transcriptCount.toString(),
        enc(c.lastEvent),
    ).joinToString("\t")

    private fun decodeCall(p: List<String>): CallSessionRecord {
        require(p.size == 11) { "invalid call backup record" }
        return CallSessionRecord(
            callId = dec(p[1])!!,
            phoneNumber = dec(p[2]),
            direction = dec(p[3])!!,
            startedAt = p[4].toLong(),
            endedAt = decLong(p[5]),
            language = dec(p[6]),
            finalState = dec(p[7]),
            bookingReference = dec(p[8]),
            transcriptCount = p[9].toInt(),
            lastEvent = dec(p[10]),
        )
    }

    private fun encodeInventory(i: RoomInventoryRecord) = listOf(
        "R", enc(i.roomType), i.capacity.toString(), i.reserved.toString(), i.updatedAt.toString(),
    ).joinToString("\t")

    private fun decodeInventory(p: List<String>): RoomInventoryRecord {
        require(p.size == 5) { "invalid inventory backup record" }
        val roomType = dec(p[1])!!
        val capacity = p[2].toInt()
        val reserved = p[3].toInt()
        val updatedAt = p[4].toLong()
        require(roomType.isNotBlank()) { "invalid inventory backup record" }
        require(capacity >= 0) { "invalid inventory backup record" }
        require(reserved in 0..capacity) { "invalid inventory backup record" }
        return RoomInventoryRecord(roomType, capacity, reserved, updatedAt)
    }

    private fun encodeHistory(h: BookingStatusChange) = listOf(
        "H",
        enc(h.bookingReference),
        h.fromStatus?.name?.let(::enc) ?: "N",
        enc(h.toStatus.name),
        enc(h.reason),
        h.changedAt.toString(),
    ).joinToString("\t")

    private fun decodeHistory(p: List<String>): BookingStatusChange {
        require(p.size == 6) { "invalid history backup record" }
        return BookingStatusChange(
            bookingReference = dec(p[1])!!,
            fromStatus = dec(p[2])?.let(BookingStatus::valueOf),
            toStatus = BookingStatus.valueOf(dec(p[3])!!),
            reason = dec(p[4]),
            changedAt = p[5].toLong(),
        )
    }

    private fun enc(value: String?): String = if (value == null) {
        "N"
    } else {
        "S" + Base64.getEncoder().encodeToString(value.toByteArray(StandardCharsets.UTF_8))
    }

    private fun dec(token: String): String? = when {
        token == "N" -> null
        token.startsWith("S") ->
            String(Base64.getDecoder().decode(token.substring(1)), StandardCharsets.UTF_8)
        else -> error("invalid backup string token")
    }

    private fun encList(values: List<String>): String = enc(values.joinToString(LIST_SEPARATOR.toString()))

    private fun decList(token: String): List<String> = dec(token)
        ?.takeIf { it.isNotEmpty() }
        ?.split(LIST_SEPARATOR)
        ?: emptyList()

    private fun encLong(value: Long?): String = value?.toString() ?: "N"

    private fun decLong(token: String): Long? = if (token == "N") null else token.toLong()

    private fun encFloat(value: Float?): String = value?.toBits()?.toString() ?: "N"

    private fun decFloat(token: String): Float? = if (token == "N") null else Float.fromBits(token.toInt())
}
