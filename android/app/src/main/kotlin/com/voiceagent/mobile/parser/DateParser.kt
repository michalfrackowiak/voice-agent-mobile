package com.voiceagent.mobile.parser

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class DateRange(
    val checkIn: LocalDate? = null,
    val checkOut: LocalDate? = null,
    val nights: Int? = null,
    val checkInConfidence: Float = 0f,
    val checkOutConfidence: Float = 0f,
    val nightsConfidence: Float = 0f,
    val warnings: List<String> = emptyList(),
) {
    val confidence: Float
        get() {
            val values = listOfNotNull(
                checkInConfidence.takeIf { checkIn != null },
                checkOutConfidence.takeIf { checkOut != null },
                nightsConfidence.takeIf { nights != null },
            )
            if (values.isEmpty()) return 0f
            val penalty = if (warnings.isEmpty()) 1f else 0.75f
            return values.average().toFloat() * penalty
        }
}

/** Extracts arrival/departure dates and night count from normalized text. */
class DateParser {
    fun parse(text: String, language: String, today: LocalDate): DateRange {
        val warnings = mutableListOf<String>()
        val range = parseRange(text, language, today)
        var checkIn = range?.first
        var checkOut = range?.second

        if (checkIn == null || checkOut == null) {
            val dates = findDates(text, language, today)
            if (checkIn == null) checkIn = dates.firstOrNull()
            if (checkOut == null) checkOut = dates.drop(1).firstOrNull()
            if (dates.size > 2) warnings += "more than two dates were mentioned"
        }

        if (checkIn != null && checkOut != null && !checkOut.date.isAfter(checkIn.date)) {
            // Only a strictly earlier checkout implies a missing year (e.g. "31 December to 2
            // January"). Equal endpoints are an invalid same-day stay: warn instead of silently
            // turning it into a 365-night booking a year later.
            val adjusted = if (checkOut.date.isBefore(checkIn.date) && !checkOut.explicitYear) {
                checkOut.copy(date = checkOut.date.plusYears(1), explicitYear = true)
            } else {
                null
            }
            if (adjusted != null && adjusted.date.isAfter(checkIn.date)) {
                checkOut = adjusted
            } else {
                warnings += "departure date is not after arrival date"
            }
        }

        val nightsMatch = NIGHTS.find(text)
        var nights = nightsMatch?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..90 }
        if (nightsMatch != null && nights == null) warnings += "night count could not be interpreted"

        val actualNights = if (checkIn != null && checkOut != null && checkOut.date.isAfter(checkIn.date)) {
            ChronoUnit.DAYS.between(checkIn.date, checkOut.date).toInt()
        } else {
            null
        }
        if (checkIn != null && checkOut != null && nights != null && actualNights != null) {
            if (actualNights != nights) warnings += "night count ($nights) disagrees with the dates ($actualNights)"
        } else if (nights == null && actualNights != null && actualNights in 1..90) {
            nights = actualNights
        } else if (checkIn != null && checkOut == null && nights != null) {
            checkOut = checkIn.copy(
                date = checkIn.date.plusDays(nights.toLong()),
                confidence = 0.8f,
                explicitYear = true,
            )
        } else if (checkIn == null && checkOut != null && nights != null) {
            checkIn = checkOut.copy(
                date = checkOut.date.minusDays(nights.toLong()),
                confidence = 0.7f,
                explicitYear = true,
            )
        }

        return DateRange(
            checkIn = checkIn?.date,
            checkOut = checkOut?.date,
            nights = nights,
            checkInConfidence = checkIn?.confidence ?: 0f,
            checkOutConfidence = checkOut?.confidence ?: 0f,
            nightsConfidence = if (nights != null) 0.9f else 0f,
            warnings = warnings,
        )
    }

    private data class ParsedDate(
        val date: LocalDate,
        val month: Int,
        val confidence: Float,
        val explicitYear: Boolean,
        val start: Int,
        val end: Int,
        /** True when this side was a bare day resolved from the other side's month. */
        val bareDay: Boolean = false,
    )

    private fun parseRange(text: String, language: String, today: LocalDate): Pair<ParsedDate, ParsedDate>? {
        val match = RANGE.find(text) ?: return null
        val leftText = match.groupValues[1]
        val rightText = match.groupValues[2]
        val left = parseDatePhrase(leftText, firstMonth(rightText), language, today, match.range.first)
            ?: return null
        val right = parseDatePhrase(rightText, firstMonth(leftText) ?: left.month, language, today, match.range.last)
            ?: return null
        // A bare side must resolve against the sibling's year, not today's. When the checkout is
        // bare and its day is earlier than the check-in's, the stay crosses into the next month
        // (e.g. "od 30 grudnia do 2" -> 30 Dec to 2 Jan). A bare check-in does not step back a
        // month: "od 15 do 12 lipca" keeps the same month and rolls the checkout to next year.
        val resolvedLeft = if (left.bareDay) resolveBareDay(left, right, isCheckout = false) else left
        val resolvedRight = if (right.bareDay) resolveBareDay(right, resolvedLeft, isCheckout = true) else right
        return resolvedLeft to resolvedRight
    }

    private fun resolveBareDay(bare: ParsedDate, sibling: ParsedDate, isCheckout: Boolean): ParsedDate {
        val length = YearMonth.of(sibling.date.year, bare.month).lengthOfMonth()
        var date = LocalDate.of(sibling.date.year, bare.month, bare.date.dayOfMonth.coerceAtMost(length))
        if (isCheckout && bare.date.dayOfMonth < sibling.date.dayOfMonth) {
            date = date.plusMonths(1)
        }
        return bare.copy(date = date, explicitYear = sibling.explicitYear)
    }

    private fun findDates(text: String, language: String, today: LocalDate): List<ParsedDate> {
        val candidates = mutableListOf<ParsedDate>()

        for (phrase in RELATIVE_PHRASES) {
            var fromIndex = 0
            while (true) {
                val index = text.indexOf(phrase, fromIndex)
                if (index < 0) break
                candidates += relativeDate(phrase, today, index)
                fromIndex = index + phrase.length
            }
        }

        for (match in MONTH_DAY.findAll(text)) {
            val month = aliasToMonth[match.groupValues[1]] ?: continue
            val date = makeDate(
                day = match.groupValues[2].toIntOrNull() ?: continue,
                month = month,
                year = match.groupValues[3].toIntOrNull(),
                today = today,
                index = match.range.first,
                end = match.range.last,
            ) ?: continue
            candidates += date.copy(month = month, confidence = 0.9f * date.confidence)
        }

        for (match in DAY_MONTH.findAll(text)) {
            val month = aliasToMonth[match.groupValues[2]] ?: continue
            val date = makeDate(
                day = match.groupValues[1].toIntOrNull() ?: continue,
                month = month,
                year = match.groupValues[3].toIntOrNull(),
                today = today,
                index = match.range.first,
                end = match.range.last,
            ) ?: continue
            candidates += date.copy(month = month, confidence = 0.9f * date.confidence)
        }

        for (match in NUMERIC_DATE.findAll(text)) {
            val first = match.groupValues[1].toIntOrNull() ?: continue
            val second = match.groupValues[3].toIntOrNull() ?: continue
            val (day, month) = splitNumericDate(first, second, language)
            val date = makeDate(
                day = day,
                month = month,
                year = match.groupValues[4].toIntOrNull(),
                today = today,
                index = match.range.first,
                end = match.range.last,
            ) ?: continue
            candidates += date.copy(month = month, confidence = 0.8f * date.confidence)
        }

        return candidates
            .sortedWith(compareBy<ParsedDate> { it.start }.thenBy { -(it.end - it.start) })
            .fold(mutableListOf<ParsedDate>()) { accepted, candidate ->
                val overlaps = accepted.any { candidate.start <= it.end && it.start <= candidate.end }
                if (!overlaps) accepted += candidate
                accepted
            }
    }

    private fun parseDatePhrase(
        phrase: String,
        defaultMonth: Int?,
        language: String,
        today: LocalDate,
        offset: Int,
    ): ParsedDate? {
        val local = findDates(phrase, language, today).firstOrNull() ?: run {
            // Bare day inside a range: "od 12 do 15 lipca". Only accept it when the other
            // side supplied a month, otherwise numbers like "2 adults" would become dates.
            val month = defaultMonth ?: return null
            val day = BARE_DAY.find(phrase)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            val parsed = makeDate(day, month, null, today, offset) ?: return null
            parsed.copy(month = month, confidence = 0.65f, bareDay = true)
        }
        // A resolved date already carries its own month (relative, numeric or named). Reassigning
        // the other side's month here corrupts e.g. "from tomorrow to 5 July" (tomorrow gets
        // forced into July, pushing the real checkout a year forward) and "od 12/07 do 15/08"
        // (15 August becomes 15 July). The bare-day branch above already applies defaultMonth.
        return local
    }

    private fun relativeDate(phrase: String, today: LocalDate, index: Int): ParsedDate {
        val days = RELATIVE_DAYS.getValue(phrase)
        val date = today.plusDays(days.toLong())
        return ParsedDate(
            date = date,
            month = date.monthValue,
            confidence = 0.85f,
            explicitYear = false,
            start = index,
            end = index + phrase.length - 1,
        )
    }

    private fun firstMonth(text: String): Int? {
        val match = MONTH_ONLY.find(text) ?: return null
        return aliasToMonth[match.value]
    }

    private fun makeDate(
        day: Int,
        month: Int,
        year: Int?,
        today: LocalDate,
        index: Int,
        end: Int = index + 7,
    ): ParsedDate? {
        if (month !in 1..12 || day < 1 || day > 31) return null
        val resolvedYear = when {
            year == null -> today.year
            year < 100 -> 2000 + year
            else -> year
        }
        val length = YearMonth.of(resolvedYear, month).lengthOfMonth()
        val safeDay = day.coerceAtMost(length)
        var date = LocalDate.of(resolvedYear, month, safeDay)
        if (year == null && date.isBefore(today)) date = date.plusYears(1)
        val clampedPenalty = if (safeDay != day) 0.8f else 1f
        return ParsedDate(
            date = date,
            month = month,
            confidence = clampedPenalty,
            explicitYear = year != null,
            start = index,
            end = end,
        )
    }

    /** Returns (day, month). The utterance language disambiguates numeric dates like 03/04. */
    private fun splitNumericDate(first: Int, second: Int, language: String): Pair<Int, Int> {
        val firstCanBeMonth = first in 1..12
        val secondCanBeMonth = second in 1..12
        return when {
            firstCanBeMonth && secondCanBeMonth ->
                if (language.equals("en", ignoreCase = true)) second to first else first to second
            secondCanBeMonth -> first to second // unambiguous day/month, e.g. 25/03
            firstCanBeMonth -> second to first // unambiguous month/day, e.g. 03/25
            else -> first to second
        }
    }

    private companion object {
        val POLISH_MONTHS = mapOf(
            1 to listOf("stycznia", "styczen", "styczniu"),
            2 to listOf("lutego", "luty", "lutym"),
            3 to listOf("marca", "marzec", "marcu"),
            4 to listOf("kwietnia", "kwiecien", "kwietniu"),
            5 to listOf("maja", "maj", "maju"),
            6 to listOf("czerwca", "czerwiec", "czerwcu"),
            7 to listOf("lipca", "lipiec", "lipcu"),
            8 to listOf("sierpnia", "sierpien", "sierpniu"),
            9 to listOf("wrzesnia", "wrzesien", "wrzesniu"),
            10 to listOf("pazdziernika", "pazdziernik", "pazdzierniku"),
            11 to listOf("listopada", "listopad", "listopadzie"),
            12 to listOf("grudnia", "grudzien", "grudniu"),
        )
        val ENGLISH_MONTHS = mapOf(
            1 to listOf("january", "jan"),
            2 to listOf("february", "feb"),
            3 to listOf("march", "mar"),
            4 to listOf("april", "apr"),
            5 to listOf("may"),
            6 to listOf("june", "jun"),
            7 to listOf("july", "jul"),
            8 to listOf("august", "aug"),
            9 to listOf("september", "sept", "sep"),
            10 to listOf("october", "oct"),
            11 to listOf("november", "nov"),
            12 to listOf("december", "dec"),
        )
        val aliasToMonth: Map<String, Int> =
            (POLISH_MONTHS.toList() + ENGLISH_MONTHS.toList())
                .flatMap { (month, aliases) -> aliases.map { it to month } }
                .toMap()

        private fun regexOf(aliases: Iterable<String>): String =
            aliases.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }

        private val MONTH_ALTERNATIVES = regexOf(aliasToMonth.keys)

        val MONTH_ONLY = Regex("\\b($MONTH_ALTERNATIVES)\\b")
        val MONTH_DAY = Regex("\\b($MONTH_ALTERNATIVES)\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:\\s+(\\d{2,4}))?\\b")
        val DAY_MONTH = Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+($MONTH_ALTERNATIVES)(?:\\s+(\\d{2,4}))?\\b")
        val NUMERIC_DATE = Regex("\\b(\\d{1,2})([./-])(\\d{1,2})(?:\\2(\\d{2,4}))?\\b")
        val NIGHTS = Regex("\\b(\\d{1,2})\\s*(?:nights?|noce|noc|nocy|noci)\\b")
        val BARE_DAY = Regex("\\b(\\d{1,2})\\b")
        val RANGE = Regex(
            "\\b(?:od|from)\\b(.+?)\\b(?:do|to|until|till)\\b(.+?)(?:[.,]|$)",
        )

        val RELATIVE_DAYS = mapOf(
            "po jutrze" to 2,
            "day after tomorrow" to 2,
            "dzisiaj" to 0,
            "today" to 0,
            "jutro" to 1,
            "tomorrow" to 1,
        )
        val RELATIVE_PHRASES = RELATIVE_DAYS.keys.sortedByDescending { it.length }
    }
}
