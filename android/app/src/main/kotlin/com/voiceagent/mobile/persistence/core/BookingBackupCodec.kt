package com.voiceagent.mobile.persistence.core

import com.voiceagent.mobile.parser.PhoneRules
import com.voiceagent.mobile.persistence.BookingRecord
import com.voiceagent.mobile.persistence.BookingStatus
import com.voiceagent.mobile.persistence.BookingStatusChange
import com.voiceagent.mobile.persistence.CallSessionRecord
import com.voiceagent.mobile.persistence.PersistenceSnapshot
import com.voiceagent.mobile.persistence.RoomInventoryRecord
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.time.LocalDate
import java.time.temporal.ChronoUnit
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
        val bookingCallIds = bookings.mapNotNull { it.callId?.takeIf(String::isNotBlank) }
        require(bookingCallIds.size == bookingCallIds.toSet().size) {
            "duplicate booking callId in backup"
        }
        val bookingReferences = bookings.map { it.reference }
        require(bookingReferences.size == bookingReferences.toSet().size) {
            "duplicate booking reference in backup"
        }
        val knownReferences = bookingReferences.toSet()
        for (change in history) {
            require(change.bookingReference in knownReferences) {
                "history references unknown booking ${change.bookingReference}"
            }
            // A null fromStatus is the initial history row written when a booking is created;
            // every later row must describe a transition the status machine permits.
            val from = change.fromStatus
            if (from != null) {
                require(BookingStatusMachine.allowed(from, change.toStatus)) {
                    "history transition not allowed: $from -> ${change.toStatus} for ${change.bookingReference}"
                }
            }
        }
        val roomTypes = inventory.map { RoomInventoryAllocator.effectiveType(it.roomType) }
        require(roomTypes.size == roomTypes.toSet().size) {
            "duplicate inventory room type in backup"
        }
        val callIds = calls.map { it.callId }
        require(callIds.size == callIds.toSet().size) {
            "duplicate call callId in backup"
        }
        val bookingByReference = bookings.associateBy { it.reference }
        for (call in calls) {
            val ref = call.bookingReference ?: continue
            val booking = bookingByReference[ref]
            require(booking != null) { "call ${call.callId} references unknown booking $ref" }
            require(booking.callId == call.callId) {
                "call ${call.callId} references booking $ref owned by ${booking.callId}"
            }
        }
        val expectedReserved = mutableMapOf<String, Int>()
        for (booking in bookings) {
            if (!booking.inventoryChecked) continue
            val type = RoomInventoryAllocator.effectiveType(booking.roomType)
            expectedReserved[type] = (expectedReserved[type] ?: 0) + booking.rooms
        }
        val inventoryTypes = inventory.map { RoomInventoryAllocator.effectiveType(it.roomType) }.toSet()
        require(expectedReserved.keys.all { it in inventoryTypes }) {
            "inventory checked booking references missing room type"
        }
        for (record in inventory) {
            val type = RoomInventoryAllocator.effectiveType(record.roomType)
            require(record.reserved == (expectedReserved[type] ?: 0)) {
                "inventory reserved mismatch for $type"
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
        } catch (e: IllegalArgumentException) {
            // Format/content validation (including history integrity) has a precise reason;
            // only decryption/format failures should be reported as a passphrase problem.
            throw e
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
        val reference = dec(p[1])!!
        val language = dec(p[3])!!
        val checkIn = dec(p[4])!!
        val checkOut = dec(p[5])!!
        val roomType = dec(p[10])!!
        require(reference.isNotBlank()) { "invalid booking reference in backup" }
        require(language.isNotBlank()) { "invalid booking language in backup" }
        require(checkIn.isNotBlank()) { "invalid booking check-in in backup" }
        require(checkOut.isNotBlank()) { "invalid booking check-out in backup" }
        require(roomType.isNotBlank()) { "invalid booking room type in backup" }
        val checkInDate = runCatching { LocalDate.parse(checkIn) }
            .getOrElse { throw IllegalArgumentException("invalid booking dates in backup", it) }
        val checkOutDate = runCatching { LocalDate.parse(checkOut) }
            .getOrElse { throw IllegalArgumentException("invalid booking dates in backup", it) }
        require(checkOutDate.isAfter(checkInDate)) { "invalid booking dates in backup" }
        val status = BookingStatus.valueOf(dec(p[14])!!)
        val confirmedAt = decLong(p[16])
        require(status != BookingStatus.CONFIRMED || confirmedAt != null) {
            "confirmed booking has no confirmation time"
        }
        require(
            confirmedAt == null ||
                status == BookingStatus.CONFIRMED ||
                status == BookingStatus.CANCELLED,
        ) { "non-confirmed booking has confirmation time" }
        val inventoryChecked = p[20].toBoolean()
        require(status != BookingStatus.CONFIRMED || inventoryChecked) {
            "confirmed booking missing inventory check"
        }
        require(
            !inventoryChecked ||
                status == BookingStatus.CONFIRMED ||
                status == BookingStatus.CANCELLED,
        ) { "inventory checked inconsistent with booking status" }
        require(!inventoryChecked || confirmedAt != null) {
            "inventory checked booking has no confirmation time"
        }
        require(confirmedAt == null || inventoryChecked) {
            "booking has confirmation time without inventory check"
        }
        val nights = p[6].toInt()
        val adults = p[7].toInt()
        val children = p[8].toInt()
        val rooms = p[9].toInt()
        require(nights >= 1) { "invalid booking nights in backup" }
        require(adults in 1..10) { "invalid booking adults in backup" }
        require(children in 0..10) { "invalid booking children in backup" }
        require(rooms in 1..10) { "invalid booking rooms in backup" }
        if (status == BookingStatus.CONFIRMED) {
            require(nights == ChronoUnit.DAYS.between(checkInDate, checkOutDate).toInt()) {
                "confirmed booking nights disagree with dates"
            }
            val name = dec(p[11])
            val phone = dec(p[12])
            require(!name.isNullOrBlank() && !phone.isNullOrBlank() && PhoneRules.isValid(phone)) {
                "confirmed booking has invalid guest identity"
            }
        }
        val callId = dec(p[2])
        require(callId == null || callId.isNotBlank()) { "invalid booking callId in backup" }
        return BookingRecord(
            reference = reference,
            callId = callId,
            language = language,
            checkIn = checkIn,
            checkOut = checkOut,
            nights = nights,
            adults = adults,
            children = children,
            rooms = rooms,
            roomType = roomType,
            guestName = dec(p[11]),
            phoneNumber = dec(p[12]),
            specialRequests = decList(p[13]),
            status = status,
            createdAt = p[15].toLong(),
            confirmedAt = confirmedAt,
            updatedAt = p[17].toLong(),
            extractionConfidence = Float.fromBits(p[18].toInt()).also {
                require(it.isFinite() && it in 0f..1f) { "invalid booking confidence in backup" }
            },
            sttConfidence = decFloat(p[19]),
            inventoryChecked = inventoryChecked,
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
        val callId = dec(p[1])!!
        val direction = dec(p[3])!!
        require(callId.isNotBlank()) { "invalid call backup record" }
        require(direction.isNotBlank()) { "invalid call backup record" }
        val transcriptCount = p[9].toInt()
        require(transcriptCount >= 0) { "invalid call backup record" }
        return CallSessionRecord(
            callId = callId,
            phoneNumber = dec(p[2]),
            direction = direction,
            startedAt = p[4].toLong(),
            endedAt = decLong(p[5]),
            language = dec(p[6]),
            finalState = dec(p[7]),
            bookingReference = dec(p[8]),
            transcriptCount = transcriptCount,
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
        val bookingReference = dec(p[1])!!
        require(bookingReference.isNotBlank()) { "invalid history backup record" }
        return BookingStatusChange(
            bookingReference = bookingReference,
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

    private fun decFloat(token: String): Float? = when (token) {
        "N" -> null
        else -> Float.fromBits(token.toInt()).also {
            require(it.isFinite() && it in 0f..1f) { "invalid backup float" }
        }
    }
}
