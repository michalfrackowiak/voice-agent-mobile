package com.voiceagent.mobile.recovery

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.conversation.BookingState
import com.voiceagent.mobile.parser.PhoneRules
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.temporal.ChronoUnit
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
        val callId = dec(parts[1])!!
        val direction = dec(parts[3])!!
        require(callId.isNotBlank()) { "invalid recovery callId" }
        require(direction.isNotBlank()) { "invalid recovery direction" }
        val session = if (parts[7] == "-") null else decodeSession(parts[7].split('\t'))
        if (session != null) {
            require(!session.callId.isNullOrBlank()) { "invalid recovery session callId" }
            require(session.callId == callId) { "recovery session callId mismatch" }
        }
        return CallRecoveryState(
            callId = callId,
            phoneNumber = dec(parts[2]),
            direction = direction,
            startedAt = parts[4].toLong(),
            committedReference = decLong(parts[5])?.let(::dec)?.takeIf { !it.isNullOrBlank() },
            updatedAt = parts[6].toLong(),
            session = session,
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
        val language = dec(p[0])!!
        require(language.isNotBlank()) { "invalid recovery session language" }
        val attempts = p[17].toInt()
        require(attempts in 0..1_000) { "invalid recovery attempts" }
        val transcriptCount = p[20].toInt()
        require(transcriptCount >= 0) { "invalid recovery transcript count" }
        val nights = decInt(p[5])
        val adults = decInt(p[6])
        val children = decInt(p[7])
        val rooms = decInt(p[9])
        val childAges = if (p[8].isBlank()) emptyList() else p[8].split(',').map(String::toInt)
        require(nights == null || nights >= 1) { "invalid recovery nights" }
        require(adults == null || adults in 1..10) { "invalid recovery adults" }
        require(children == null || children in 0..10) { "invalid recovery children" }
        require(rooms == null || rooms in 1..10) { "invalid recovery rooms" }
        require(childAges.all { it in 0..17 }) { "invalid recovery child age" }
        if (children != null) {
            require(childAges.size <= children) { "invalid recovery child age count" }
        }
        val state = BookingState.valueOf(p[1])
        val confirmed = p[16].toBoolean()
        require((state == BookingState.COMPLETED) == confirmed) {
            "invalid recovery confirmation state"
        }
        val checkInDate = dec(p[3])?.let { raw ->
            runCatching { LocalDate.parse(raw) }
                .getOrElse { throw IllegalArgumentException("invalid recovery check-in", it) }
        }
        val checkOutDate = dec(p[4])?.let { raw ->
            runCatching { LocalDate.parse(raw) }
                .getOrElse { throw IllegalArgumentException("invalid recovery check-out", it) }
        }
        if (checkInDate != null && checkOutDate != null) {
            require(checkOutDate.isAfter(checkInDate)) { "invalid recovery dates" }
        }
        if (confirmed) {
            require(checkInDate != null && checkOutDate != null) { "confirmed recovery session has no dates" }
            require(
                nights != null &&
                    nights == ChronoUnit.DAYS.between(checkInDate, checkOutDate).toInt(),
            ) { "confirmed recovery nights disagree with dates" }
            require(adults != null && adults in 1..10) { "confirmed recovery session has invalid adults" }
            require(children != null && children in 0..10) { "confirmed recovery session has invalid children" }
            require(rooms != null && rooms in 1..10) { "confirmed recovery session has invalid rooms" }
            val name = dec(p[11])
            val phone = dec(p[12])
            require(!name.isNullOrBlank() && !phone.isNullOrBlank() && PhoneRules.isValid(phone)) {
                "confirmed recovery session has invalid guest identity"
            }
        }
        return BookingSession(
            language = language,
            state = state,
            callId = dec(p[2]),
            checkIn = checkInDate,
            checkOut = checkOutDate,
            nights = nights,
            adults = adults,
            children = children,
            childAges = childAges,
            rooms = rooms,
            roomType = dec(p[10]),
            guestName = dec(p[11]),
            phoneNumber = dec(p[12]),
            specialRequests = decList(p[13]),
            extractionConfidence = Float.fromBits(p[14].toInt()).also {
                require(it.isFinite() && it in 0f..1f) { "invalid recovery confidence" }
            },
            sttConfidence = decFloat(p[15]),
            confirmed = confirmed,
            attempts = attempts,
            lastError = dec(p[18]),
            fallbackReason = dec(p[19]),
            transcriptCount = transcriptCount,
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

    private fun decFloat(token: String): Float? = when (token) {
        "N" -> null
        else -> Float.fromBits(token.toInt()).also {
            require(it.isFinite() && it in 0f..1f) { "invalid recovery float" }
        }
    }
}
