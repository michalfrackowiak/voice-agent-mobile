package com.voiceagent.mobile.conversation

import com.voiceagent.mobile.parser.ValidationCode
import com.voiceagent.mobile.parser.ValidationIssue
import java.time.LocalDate
import kotlin.math.abs

/** Static PL/EN text. Phase 4 delivers fixed prompts via recordings or local TTS. */
object ConversationPrompts {
    fun greeting(language: String): String = if (isPolish(language)) {
        "Dzień dobry, mówi automatyczny asystent recepcji. Chciałbym pomóc w rezerwacji pokoju."
    } else {
        "Good morning, this is the automated reception assistant. I can help you book a room."
    }

    fun askDates(language: String): String = if (isPolish(language)) {
        "Na jakie daty chcieliby Państwo zarezerwować pokój? Proszę podać datę przyjazdu i wyjazdu."
    } else {
        "What dates would you like to book? Please give the arrival and departure dates."
    }

    fun askGuests(language: String): String = if (isPolish(language)) {
        "Ile osób dorosłych i ile dzieci będzie przebywać w pokoju? Proszę też podać liczbę pokoi."
    } else {
        "How many adults and children will be staying, and how many rooms do you need?"
    }

    fun askGuestName(language: String): String = if (isPolish(language)) {
        "Na jakie nazwisko zarezerwować pokój?"
    } else {
        "What name should the reservation be under?"
    }

    fun askPhone(language: String): String = if (isPolish(language)) {
        "Jaki jest numer telefonu do kontaktu?"
    } else {
        "What is your contact phone number?"
    }

    fun askWhatToChange(language: String): String = if (isPolish(language)) {
        "Proszę powiedzieć, którą informację mamy zmienić."
    } else {
        "Please tell me which detail you would like to change."
    }

    fun repeat(language: String): String = if (isPolish(language)) {
        "Przepraszam, nie zrozumiałem. Proszę powtórzyć."
    } else {
        "Sorry, I did not understand. Please repeat that."
    }

    fun humanTakeover(language: String): String = if (isPolish(language)) {
        "Przekierowuję rozmowę do recepcji. Dziękuję za telefon."
    } else {
        "I am transferring you to reception. Thank you for calling."
    }

    fun confirmed(language: String): String = if (isPolish(language)) {
        "Dziękuję, rezerwacja została potwierdzona. Szczegóły zostaną przekazane recepcji."
    } else {
        "Thank you, the booking is confirmed. The details will be passed to reception."
    }

    fun confirmationRequest(session: BookingSession): String {
        val readback = readback(session)
        return if (isPolish(session.language)) {
            "$readback Czy potwierdzasz powyższe dane?"
        } else {
            "$readback Do you confirm these details?"
        }
    }

    fun readback(session: BookingSession): String {
        val checkIn = session.checkIn?.let { formatDate(it, session.language) } ?: "?"
        val checkOut = session.checkOut?.let { formatDate(it, session.language) } ?: "?"
        val nights = count(session.nights, session.language, "noc", "noce", "nocy", "night", "nights")
        val adults = count(
            session.adults,
            session.language,
            "dorosły",
            "dorośli",
            "dorosłych",
            "adult",
            "adults",
        )
        val children = count(
            session.children,
            session.language,
            "dziecko",
            "dzieci",
            "dzieci",
            "child",
            "children",
        )
        val rooms = count(session.rooms, session.language, "pokój", "pokoje", "pokoi", "room", "rooms")
        val roomType = session.roomType?.let { localizeRoomType(it, session.language) } ?: ""

        return if (isPolish(session.language)) {
            buildString {
                append("Rezerwacja od $checkIn do $checkOut, $nights, $adults, ")
                append("$children, $rooms")
                if (roomType.isNotBlank()) append(" $roomType")
                if (session.childAges.isNotEmpty()) {
                    append(", wiek dzieci: ${session.childAges.joinToString(", ")}")
                }
                append(", na nazwisko ${session.guestName ?: "?"}")
                session.phoneNumber?.let { append(", telefon $it") }
                if (session.specialRequests.isNotEmpty()) {
                    append(", dodatkowe życzenia: ${session.specialRequests.joinToString(", ")}")
                }
                append('.')
            }
        } else {
            buildString {
                append("Booking from $checkIn to $checkOut, $nights, $adults, ")
                append("$children, $rooms")
                if (roomType.isNotBlank()) append(" ($roomType)")
                if (session.childAges.isNotEmpty()) {
                    append(", children's ages: ${session.childAges.joinToString(", ")}")
                }
                append(", name ${session.guestName ?: "?"}")
                session.phoneNumber?.let { append(", phone $it") }
                if (session.specialRequests.isNotEmpty()) {
                    append(", special requests: ${session.specialRequests.joinToString(", ")}")
                }
                append('.')
            }
        }
    }

    fun issue(language: String, issue: ValidationIssue): String = if (isPolish(language)) {
        when (issue.code) {
            ValidationCode.MISSING_DATES, ValidationCode.MISSING_CHECK_IN, ValidationCode.MISSING_CHECK_OUT ->
                askDates(language)
            ValidationCode.PAST_CHECK_IN -> "Proszę podać datę przyjazdu w przyszłości."
            ValidationCode.INVALID_DATE_ORDER -> "Data wyjazdu musi być późniejsza niż data przyjazdu. Proszę powtórzyć daty."
            ValidationCode.INVALID_NIGHTS -> "Minimalny pobyt to jedna noc. Proszę podać dłuższy pobyt."
            ValidationCode.NIGHTS_MISMATCH ->
                "Liczba nocy nie zgadza się z datami. Z podanych dat wynika ${formattedNights(issue.detail, language)}. Proszę poprawić."
            ValidationCode.TOO_FAR_IN_FUTURE -> "Ta data jest bardzo odległa. Proszę potwierdzić ją ze recepcją."
            ValidationCode.MISSING_ADULTS, ValidationCode.INVALID_ADULT_COUNT -> "Ile osób dorosłych będzie przebywać w pokoju?"
            ValidationCode.MISSING_CHILDREN, ValidationCode.INVALID_CHILD_COUNT ->
                "Czy będą dzieci? Proszę podać ich liczbę, a jeśli możliwe, także wiek."
            ValidationCode.INVALID_CHILD_AGE -> if (issue.detail == "more ages than children") {
                "Liczba podanych wieków dzieci nie zgadza się z liczbą dzieci. Proszę poprawić."
            } else {
                "Wiek dziecka musi być poniżej 18 lat."
            }
            ValidationCode.MISSING_ROOMS, ValidationCode.INVALID_ROOM_COUNT -> "Ile pokoi potrzebują Państwo zarezerwować?"
            ValidationCode.TOO_MANY_GUESTS ->
                "Liczba gości przekracza pojemność pokoi. Proszę zwiększyć liczbę pokoi lub zmienić ich typ."
            ValidationCode.MISSING_GUEST_NAME -> askGuestName(language)
            ValidationCode.MISSING_PHONE, ValidationCode.INVALID_PHONE -> askPhone(language)
            ValidationCode.LOW_CONFIDENCE -> "Nie jestem pewien, czy dobrze zrozumiałem. Proszę powtórzyć wolniej."
            ValidationCode.CONTRADICTORY_INFORMATION ->
                "Otrzymałem sprzeczne informacje. Proszę powtórzyć szczegóły rezerwacji."
        }
    } else {
        when (issue.code) {
            ValidationCode.MISSING_DATES, ValidationCode.MISSING_CHECK_IN, ValidationCode.MISSING_CHECK_OUT ->
                askDates(language)
            ValidationCode.PAST_CHECK_IN -> "Please give an arrival date in the future."
            ValidationCode.INVALID_DATE_ORDER -> "The departure date must be after the arrival date. Please repeat the dates."
            ValidationCode.INVALID_NIGHTS -> "The minimum stay is one night. Please give a longer stay."
            ValidationCode.NIGHTS_MISMATCH ->
                "The night count does not match the dates. The dates give ${formattedNights(issue.detail, language)}. Please correct it."
            ValidationCode.TOO_FAR_IN_FUTURE -> "That date is quite far ahead. Please confirm it with reception."
            ValidationCode.MISSING_ADULTS, ValidationCode.INVALID_ADULT_COUNT -> "How many adults will be staying?"
            ValidationCode.MISSING_CHILDREN, ValidationCode.INVALID_CHILD_COUNT ->
                "Will there be any children? Please give their number and, if possible, their ages."
            ValidationCode.INVALID_CHILD_AGE -> if (issue.detail == "more ages than children") {
                "The number of children's ages does not match the number of children. Please correct it."
            } else {
                "A child's age must be under 18."
            }
            ValidationCode.MISSING_ROOMS, ValidationCode.INVALID_ROOM_COUNT -> "How many rooms would you like?"
            ValidationCode.TOO_MANY_GUESTS ->
                "The number of guests exceeds the room capacity. Please add rooms or choose a larger room type."
            ValidationCode.MISSING_GUEST_NAME -> askGuestName(language)
            ValidationCode.MISSING_PHONE, ValidationCode.INVALID_PHONE -> askPhone(language)
            ValidationCode.LOW_CONFIDENCE -> "I am not certain I understood. Please repeat that more slowly."
            ValidationCode.CONTRADICTORY_INFORMATION ->
                "I received conflicting details. Please repeat the booking information."
        }
    }

    fun isPolish(language: String): Boolean = language.lowercase().startsWith("pl")

    private fun formattedNights(detail: String?, language: String): String =
        count(detail?.toIntOrNull(), language, "noc", "noce", "nocy", "night", "nights")

    private fun count(
        value: Int?,
        language: String,
        polishOne: String,
        polishFew: String,
        polishMany: String,
        englishOne: String,
        englishMany: String,
    ): String {
        if (value == null) return "?"
        val noun = if (isPolish(language)) {
            polishNoun(value, polishOne, polishFew, polishMany)
        } else if (value == 1) {
            englishOne
        } else {
            englishMany
        }
        return "$value $noun"
    }

    private fun polishNoun(value: Int, one: String, few: String, many: String): String {
        val last = abs(value % 10)
        val lastTwo = abs(value % 100)
        return when {
            last == 1 && lastTwo != 11 -> one
            last in 2..4 && lastTwo !in 12..14 -> few
            else -> many
        }
    }

    private fun formatDate(date: LocalDate, language: String): String =
        "${date.dayOfMonth} ${monthName(date.monthValue, language)} ${date.year}"

    private fun monthName(month: Int, language: String): String {
        val polish = listOf(
            "stycznia", "lutego", "marca", "kwietnia", "maja", "czerwca",
            "lipca", "sierpnia", "września", "października", "listopada", "grudnia",
        )
        val english = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December",
        )
        return if (isPolish(language)) polish[month - 1] else english[month - 1]
    }

    private fun localizeRoomType(roomType: String, language: String): String {
        val polish = mapOf(
            "single" to "jednosobowy",
            "double" to "dwuosobowy",
            "twin" to "bliźniaczy",
            "family" to "rodzinny",
            "suite" to "apartament",
        )
        return if (isPolish(language)) polish[roomType] ?: roomType else roomType
    }
}
