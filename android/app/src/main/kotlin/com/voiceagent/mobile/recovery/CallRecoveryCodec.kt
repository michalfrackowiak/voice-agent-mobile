package com.voiceagent.mobile.recovery

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.Base64

data class CallRecoveryState(
    val callId: String,
    val phoneNumber: String?,
    val direction: String,
    val startedAt: Long,
    val session: BookingSession?,
    val committedReference: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * Small SDK-free snapshot of an in-flight call. It is written after every agent response so an
 * Android process restart can rejoin the same call without re-greeting or committing twice.
 */
object CallRecoveryCodec {
    private const val HEADER = "VCALL1"

    fun encode(state: CallRecoveryState): String = listOf(
        HEADER,
        enc(state.callId),
        enc(state.phoneNumber),
        enc(state.direction),
        state.startedAt.toString(),
        encLong(state.committedReference?.let { enc(it) }),
        state.updatedAt.toString(),
        state.session?.let(::encodeSession) ?: "-",
    ).joinToString("\n")

    fun decode(text: String): CallRecoveryState {
        val parts = text.lines().filter { it.isNotBlank() }
        require(parts.size == 8 && parts[0] == HEADER) { "invalid call recovery snapshot" }
        return CallRecoveryState(
            callId = dec(parts[1])!!,
            phoneNumber = dec(parts[2]),
            direction = dec(parts[3])!!,
            startedAt = parts[4].toLong(),
            committedReference = decLong(parts[5])?.let(::dec)?.takeIf { !it.isNullOrBlank() },
            updatedAt = parts[6].toLong(),
            session = if (parts[7] == "-") null else decodeSession(parts[7].split('\t')),
        )
    }

    private fun encodeSession(s: BookingSession): String = listOf(
        enc(s.language),
        s.state.name,
        enc(s.callId),
        enc(s.checkIn?.toString()),
        enc(s.checkOut?.toString()),
        encInt(s.nights),
        encInt(s.adults),
        encInt(s.children),
        s.childAges.joinToString(","),
        encInt(s.rooms),
        enc(s.roomType),
        enc(s.guestName),
        enc(s.phoneNumber),
        encList(s.specialRequests),
        s.extractionConfidence.toBits().toString(),
        encFloat(s.sttConfidence),
        s.confirmed.toString(),
        s.attempts.toString(),
        enc(s.lastError),
        enc(s.fallbackReason),
        s.transcriptCount.toString(),
        s.updatedAt.toString(),
    ).joinToString("\t")

    private fun decodeSession(p: List<String>): BookingSession {
        require(p.size == 22) { "invalid recovery session" }
        return BookingSession(
            language = dec(p[0])!!,
            state = BookingState.valueOf(p[1]),
            callId = dec(p[2]),
            checkIn = dec(p[3])?.let(LocalDate::parse),
            checkOut = dec(p[4])?.let(LocalDate::parse),
            nights = decInt(p[5]),
            adults = decInt(p[6]),
            children = decInt(p[7]),
            childAges = if (p[8].isBlank()) emptyList() else p[8].split(',').map(String::toInt),
            rooms = decInt(p[9]),
            roomType = dec(p[10]),
            guestName = dec(p[11]),
            phoneNumber = dec(p[12]),
            specialRequests = decList(p[13]),
            extractionConfidence = Float.fromBits(p[14].toInt()),
            sttConfidence = decFloat(p[15]),
            confirmed = p[16].toBoolean(),
            attempts = p[17].toInt(),
            lastError = dec(p[18]),
            fallbackReason = dec(p[19]),
            transcriptCount = p[20].toInt(),
            updatedAt = p[21].toLong(),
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
        else -> error("invalid recovery string token")
    }

    private fun encList(values: List<String>): String =
        enc(values.joinToString("\u001f"))

    private fun decList(token: String): List<String> = dec(token)
        ?.takeIf { it.isNotEmpty() }
        ?.split('\u001f')
        ?: emptyList()

    private fun encInt(value: Int?): String = value?.toString() ?: "N"

    private fun decInt(token: String): Int? = if (token == "N") null else token.toInt()

    private fun encLong(value: String?): String = value ?: "N"

    private fun decLong(token: String): String? = if (token == "N") null else token

    private fun encFloat(value: Float?): String = value?.toBits()?.toString() ?: "N"

    private fun decFloat(token: String): Float? = if (token == "N") null else Float.fromBits(token.toInt())
}
