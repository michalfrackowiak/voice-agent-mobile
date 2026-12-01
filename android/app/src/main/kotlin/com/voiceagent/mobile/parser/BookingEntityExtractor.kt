package com.voiceagent.mobile.parser

/** Extracts hotel-specific slots. All input is already normalized by [TextNormalizer]. */
class BookingEntityExtractor {
    fun extract(text: String, dates: DateRange): BookingSlots {
        val warnings = dates.warnings.toMutableList()
        val confidences = mutableMapOf<String, Float>()
        fun record(field: String, value: Float) {
            confidences[field] = value
        }

        dates.checkIn?.let { record("checkIn", dates.checkInConfidence) }
        dates.checkOut?.let { record("checkOut", dates.checkOutConfidence) }
        dates.nights?.let { record("nights", dates.nightsConfidence) }

        val adultMatches = ADULTS.findAll(text).toList()
        val statedAdultValues = adultMatches.mapIndexedNotNull { index, match ->
            // TextNormalizer strips punctuation, so the previous count phrase is the clause
            // boundary: "not two adults three adults" must keep only the second count.
            val segmentStart = adultMatches.getOrNull(index - 1)?.range?.last?.plus(1) ?: 0
            if (isNegatedMention(text, match.range.first, segmentStart, NEGATED_COUNT_PREFIX)) null
            else match.groupValues[1].toIntOrNull()
        }
        val genericGuestMatches = GENERIC_GUESTS.findAll(text).toList()
        val statedGenericValues = genericGuestMatches.mapIndexedNotNull { index, match ->
            val segmentStart = genericGuestMatches.getOrNull(index - 1)?.range?.last?.plus(1) ?: 0
            if (isNegatedMention(text, match.range.first, segmentStart, NEGATED_COUNT_PREFIX)) null
            else match.groupValues[1].toIntOrNull()
        }

        val adults = statedAdultValues.firstOrNull()
            ?: statedGenericValues.firstOrNull()
        if (adults != null) {
            record("adults", if (statedAdultValues.isNotEmpty()) 0.9f else 0.7f)
            if (statedAdultValues.any { it != adults }) warnings += "conflicting adult counts were mentioned"
        }

        val childMatches = CHILDREN.findAll(text).toList()
        val statedChildValues = childMatches.mapIndexedNotNull { index, match ->
            val segmentStart = childMatches.getOrNull(index - 1)?.range?.last?.plus(1) ?: 0
            if (isNegatedMention(text, match.range.first, segmentStart, NEGATED_COUNT_PREFIX)) null
            else match.groupValues[1].toIntOrNull()
        }
        val explicitChildren = statedChildValues.firstOrNull()
            ?: if (CHILD_SINGULAR.containsMatchIn(text)) 1
            else if (NO_CHILDREN.containsMatchIn(text)) 0
            else null
        // "two adults" without a child mention is a clear enough implicit zero for the MVP.
        val children = explicitChildren ?: if (adults != null && !CHILD_WORD.containsMatchIn(text)) 0 else null
        if (children != null) {
            record(
                "children",
                when {
                    statedChildValues.isNotEmpty() -> 0.9f
                    explicitChildren != null -> 0.7f
                    else -> 0.6f
                },
            )
            if (statedChildValues.any { it != children }) warnings += "conflicting children counts were mentioned"
        }

        val ageMatches = CHILD_AGE.findAll(text).toList()
        val childAges = ageMatches.mapIndexedNotNull { index, match ->
            val segmentStart = ageMatches.getOrNull(index - 1)?.range?.last?.plus(1) ?: 0
            if (isNegatedMention(text, match.range.first, segmentStart, NEGATED_COUNT_PREFIX)) null else match
        }
            .flatMap { match -> AGE_NUMBER.findAll(match.groupValues[1]) }
            .mapNotNull { it.value.toIntOrNull() }
            .toList()
        // Keep out-of-range ages so SlotValidator can raise INVALID_CHILD_AGE and the dialogue
        // asks for a correction; dropping them here made the guard unreachable from speech.
        if (childAges.isNotEmpty()) record("childAges", 0.8f)

        // A correction can mention the rejected type first ("not a twin, a double"). Taking the
        // first match re-applied the value the caller just ruled out. Scope each candidate to the
        // clause since its previous match, so a negation on an earlier type cannot leak onto a
        // later one when no clause punctuation separates them ("not twin double" -> double).
        val roomTypeMatches = ROOM_TYPE.findAll(text).toList()
        val roomTypeMatch = roomTypeMatches.mapIndexedNotNull { index, match ->
            val segmentStart = roomTypeMatches.getOrNull(index - 1)?.range?.last?.plus(1) ?: 0
            if (isNegatedMention(text, match.range.first, segmentStart)) null else match
        }.lastOrNull()
        val roomType = roomTypeMatch?.value?.let { ROOM_TYPE_ALIASES[it] }
        // Plain room counts need the same negation-aware scoping as typed counts and guest counts:
        // "not two rooms, one room" must keep the corrected count after normalization strips commas.
        val roomCountMatches = ROOM_COUNT.findAll(text).toList()
        val explicitRooms = roomCountMatches.mapIndexedNotNull { index, match ->
            val segmentStart = roomCountMatches.getOrNull(index - 1)?.range?.last?.plus(1) ?: 0
            if (isNegatedMention(text, match.range.first, segmentStart, NEGATED_COUNT_PREFIX)) null
            else match.groupValues[1].toIntOrNull()
        }.firstOrNull()
        val typedRoomMatches = ROOM_TYPE_COUNT.findAll(text).toList()
        val typedRooms = if (roomType != null) {
            typedRoomMatches.mapIndexedNotNull { index, match ->
                val typeStart = match.range.last - match.groupValues[2].length + 1
                val segmentStart = typedRoomMatches.getOrNull(index - 1)?.range?.last?.plus(1) ?: 0
                if (isNegatedMention(text, typeStart, segmentStart)) null else match
            }.lastOrNull()
                ?.groupValues?.get(1)?.toIntOrNull()
        } else null
        val rooms = explicitRooms ?: typedRooms ?: roomType?.let { 1 }
            ?: if (adults != null) 1 else null
        if (rooms != null) {
            record(
                "rooms",
                when {
                    explicitRooms != null -> 0.9f
                    typedRooms != null || roomType != null -> 0.7f
                    else -> 0.55f
                },
            )
        }
        if (roomType != null) record("roomType", 0.85f)

        val nameMatch = GUEST_NAME.findAll(text).toList().firstOrNull { match ->
            !NEGATED_NAME_START.containsMatchIn(match.groupValues[1])
        }
        val guestName = nameMatch?.groupValues?.get(1)
            ?.split(Regex("\\s+"))
            ?.filter { it.length >= 2 && it !in NAME_STOPWORDS }
            ?.take(3)
            ?.joinToString(" ")
            ?.takeIf { it.isNotBlank() }
        if (guestName != null) {
            val tokens = guestName.split(' ')
            record("guestName", if (tokens.size >= 2) 0.75f else 0.6f)
        }

        val anchoredPhone = firstNonNegated(
            text, ANCHORED_PHONE.findAll(text).toList(), NEGATED_COUNT_PREFIX,
        )?.groupValues?.get(1)
        val loosePhone = if (anchoredPhone == null) {
            firstNonNegated(text, LOOSE_PHONE.findAll(text).toList(), NEGATED_COUNT_PREFIX)?.value
        } else {
            null
        }
        // The shared bound also prevents spoken numeric dates such as "12 05 2027" from becoming
        // an eight-digit phone number.
        val phoneNumber = (anchoredPhone ?: loosePhone)
            ?.replace(Regex("[^0-9+]"), "")
            ?.takeIf { PhoneRules.isValid(it) }
        if (phoneNumber != null) record("phoneNumber", if (anchoredPhone != null) 0.9f else 0.6f)

        // Normalization strips commas, so the previous request phrase is the clause boundary:
        // "no breakfast parking please" must keep parking as an affirmative request. Longer
        // overlapping aliases ("quiet room" vs "quiet") are collapsed before classifying.
        val requestMatches = SPECIAL_REQUESTS.flatMap { (phrase, canonical) ->
            Regex("(?<!\\p{L})${Regex.escape(phrase)}(?!\\p{L})")
                .findAll(text)
                .map { canonical to it.range }
        }.sortedWith(compareBy<Pair<String, IntRange>> { it.second.first }
            .thenByDescending { it.second.last })
        val distinctRequests = mutableListOf<Pair<String, IntRange>>()
        for (candidate in requestMatches) {
            val overlaps = distinctRequests.any { candidate.second.first <= it.second.last &&
                it.second.first <= candidate.second.last }
            if (!overlaps) distinctRequests += candidate
        }
        val requests = mutableListOf<String>()
        val declinedRequests = mutableListOf<String>()
        distinctRequests.forEachIndexed { index, (canonical, range) ->
            val segmentStart = distinctRequests.getOrNull(index - 1)?.second?.last?.plus(1) ?: 0
            if (isNegatedRequest(text, range.first, segmentStart)) declinedRequests += canonical
            else requests += canonical
        }
        val affirmedRequests = requests.distinct()
        if (affirmedRequests.isNotEmpty()) record("specialRequests", 0.8f)

        return BookingSlots(
            checkIn = dates.checkIn,
            checkOut = dates.checkOut,
            nights = dates.nights,
            adults = adults,
            children = children,
            childrenStated = explicitChildren != null,
            childAges = childAges,
            rooms = rooms,
            roomsStated = explicitRooms != null || typedRooms != null,
            roomType = roomType,
            guestName = guestName,
            phoneNumber = phoneNumber,
            specialRequests = affirmedRequests,
            declinedSpecialRequests = declinedRequests.distinct(),
            confidenceByField = confidences,
            warnings = warnings,
        )
    }

    /**
     * True when a mention sits inside a rejected clause such as "not a twin" or
     * "not two adults". A comma or a contrast word opens the replacement clause, so a
     * nearby negation from the rejected value must not discard the corrected one.
     */
    private fun isNegatedMention(
        text: String,
        mentionStart: Int,
        segmentStart: Int = 0,
        negation: Regex = NEGATED_VALUE_PREFIX,
    ): Boolean {
        val prefix = text.substring(segmentStart, mentionStart)
        val scopedPrefix = CLAUSE_BREAK.findAll(prefix).lastOrNull()
            ?.let { prefix.substring(it.range.last + 1) }
            ?: prefix
        return negation.containsMatchIn(scopedPrefix)
    }

    private fun <T : MatchResult> firstNonNegated(
        text: String,
        matches: List<T>,
        negation: Regex,
    ): T? = matches.firstOrNull { match ->
        val segmentStart = matches.filter { it.range.first < match.range.first }
            .maxOfOrNull { it.range.last + 1 } ?: 0
        !isNegatedMention(text, match.range.first, segmentStart, negation)
    }

    /** True for "no breakfast" / "nie chce sniadania"; clause breaks start a fresh request. */
    private fun isNegatedRequest(text: String, phraseStart: Int, segmentStart: Int = 0): Boolean {
        val prefix = text.substring(segmentStart, phraseStart)
        val scopedPrefix = CLAUSE_BREAK.findAll(prefix).lastOrNull()
            ?.let { prefix.substring(it.range.last + 1) }
            ?: prefix
        return NEGATED_REQUEST_PREFIX.containsMatchIn(scopedPrefix)
    }

    private companion object {
        val ADULTS = Regex(
            "\\b(\\d{1,2})\\s*(?:of\\s+)?(?:adults?|doroslych|dorosli|dorosla|dorosle|osob doroslych)\\b",
        )
        val GENERIC_GUESTS = Regex("\\b(?:dla|for)\\s+(\\d{1,2})\\s*(?:of\\s+)?(?:osob|gosci|people|guests?|persons?)\\b")
        // The Polish instrumental forms follow a number ("z 1 dzieckiem", "z 2 dziećmi");
        // without them the implicit-zero heuristic below silently drops the children.
        val CHILDREN = Regex(
            "\\b(\\d{1,2})\\s*(?:of\\s+)?(?:children|child|kids?|dzieci|dziecka|dziecko|dzieckiem|dziecmi)\\b",
        )
        val CHILD_SINGULAR = Regex("\\b(?:z dzieckiem|with (?:a|one) child|with (?:a|one) kid)\\b")
        // These phrasings still contain a child noun, so the implicit-zero heuristic is suppressed.
        // Without explicit zero markers the agent re-asks for a count the caller already answered.
        val NO_CHILDREN = Regex(
            "\\b(?:bez dzieci|bez dziecka|no children|no child|no kids?|" +
                "without children|without child|without kids?)\\b",
        )
        val CHILD_WORD = Regex("\\b(?:children|child|kids?|dzieci|dziecka|dziecko|dzieckiem|dziecmi)\\b")
        // Slot nouns that must not be swallowed as the next age in a coordinated list.
        val AGE_LIST_SLOT_NOUNS =
            "adults?|doroslych|dorosli|dorosla|dorosle|osob|people|guests?|persons?|" +
                "children|child|kids?|dzieci|dziecka|dziecko|dzieckiem|dziecmi|" +
                "nights?|noce|noc|nocy|noci|rooms?|pokoi|pokoje|pokoju|pokoj"
        // One age marker can introduce a coordinated list ("aged 5 and 7", "w wieku 5 i 7 lat").
        // The continuation number must be a whole number and must not start another slot count
        // ("aged 5 and 2 adults" must not fabricate age 2).
        val CHILD_AGE = Regex(
            "\\b(?:w wieku|aged|age of|age)\\s+" +
                "(\\d{1,2}(?:\\s*(?:lat|lata|latek|years?|yrs?)?\\s*(?:,|\\b(?:and|i)\\b)\\s*" +
                "\\d{1,2}(?!\\d)(?!\\s*(?:$AGE_LIST_SLOT_NOUNS)\\b))*)\\b",
        )
        val AGE_NUMBER = Regex("\\d{1,2}")

        val ROOM_TYPE_ALIASES = mapOf(
            "jednosobowy" to "single",
            // The standard Polish spelling is "jednoosobowy"; the shorter form above alone made
            // "pokój jednoosobowy" fall through to no room type and no inferred room count.
            "jednoosobowy" to "single",
            "single" to "single",
            "dwuosobowy" to "double",
            "podwojny" to "double",
            "double" to "double",
            "blizniaczy" to "twin",
            "twin" to "twin",
            "rodzinny" to "family",
            "family" to "family",
            "apartament" to "suite",
            // The English cognate was missing; "apartment" must map to suite just like "apartament".
            "apartment" to "suite",
            "suite" to "suite",
        )
        private val ROOM_TYPE_PATTERN = ROOM_TYPE_ALIASES.keys
            .sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
        val ROOM_COUNT = Regex("\\b(\\d{1,2})\\s*(?:of\\s+)?(?:rooms?|pokoi|pokoje|pokoju|pokoj)\\b")
        val ROOM_TYPE_COUNT = Regex("\\b(\\d{1,2})\\s+($ROOM_TYPE_PATTERN)\\b")
        val ROOM_TYPE = Regex("\\b(?:$ROOM_TYPE_PATTERN)\\b")
        val NEGATED_VALUE_PREFIX = Regex(
            "(?<!\\p{L})(?:not|no|nie|bez|zamiast|instead of|don t|do not|won t|would not|wouldn t|couldn t|shouldn t|isn t|aren t|wasn t|weren t|doesn t|didn t|hasn t|haven t|hadn t|mustn t|can t|without)" +
                "(?:[\\s,;:-]+[a-z0-9]+){0,3}[\\s,;:-]*$",
        )
        // Counts use a shorter window: "not a twin room three adults" must not negate the
        // adults, while "not two adults" and "don t want two adults" still do.
        val NEGATED_COUNT_PREFIX = Regex(
            "(?<!\\p{L})(?:not|no|nie|bez|zamiast|instead of|don t|do not|won t|would not|wouldn t|couldn t|shouldn t|isn t|aren t|wasn t|weren t|doesn t|didn t|hasn t|haven t|hadn t|mustn t|can t|without)" +
                "(?:[\\s,;:-]+[a-z0-9]+){0,2}[\\s,;:-]*$",
        )
        val CLAUSE_BREAK = Regex("[;,]|\\b(?:but|ale|tylko|zamiast|instead of|instead)\\b")

        val GUEST_NAME = Regex(
            "\\b(?:nazywam sie|na nazwisko|my name is|name is|this is|it s|i am|jestem)\\s+" +
                "(?=([a-z]+(?:\\s+[a-z]+){0,2}))",
        )
        val NEGATED_NAME_START = Regex("^(?:not|no|nie|bez|without|zamiast|instead of)\\b")
        val NAME_STOPWORDS = setOf(
            "and", "the", "for", "with", "would", "like", "want", "book", "booking", "room", "reservation",
            "chcialbym", "chcialabym", "chce", "rezerwowac", "rezerwacje", "pokoj", "dla", "prosze", "jestem",
            "nazywam", "sie", "name", "my", "is", "i", "am", "to", "na", "od", "do",
            // A name answer can run straight into the next field label ("... phone 600 100 200");
            // the greedy capture must not swallow it into the stored guest name.
            "telefon", "numer", "phone", "number", "mobile", "contact",
            // Ordinary request filler such as "I want a double room" / "chcę pokój", confirmation
            // fillers such as "yes, this is correct" / "tak, jestem pewien" and refusal fillers
            // such as "no, I am not sure" also match the name anchors above.
            // Treating their filler as a name diverts the answer into the correction branch and
            // overwrites the saved guest name.
            "correct", "sure", "certain", "right", "okay", "fine", "true", "confirmed", "not",
            "pewien", "pewna", "pewne", "pewni", "przekonany", "przekonana", "dobrze",
            // A name answer can also run straight into the next slot ("My name is John Smith,
            // twin room please", "... apartament prosze", "... breakfast included"). Filtering
            // happens before take(3), so dropping these tokens keeps genuine multi-word names.
            "single", "double", "twin", "family", "suite", "apartament", "jednosobowy",
            "dwuosobowy", "podwojny", "blizniaczy", "rodzinny", "rooms", "pokoje", "pokoju",
            "parking", "parkowanie", "parkingu", "breakfast", "sniadanie", "sniadania",
            "sniadaniem", "quiet", "cichy", "cicha", "late", "pozne", "high", "wyzsze",
            "pet", "zwierze", "dog", "wifi", "included", "please",
            // Closing politeness can also land inside the three-word capture ("... thank you",
            // "... dziękuję"), so drop those tokens rather than storing them as surnames.
            "thank", "thanks", "you", "dziekuje", "dziekujemy", "dziekuja",
        )

        // The final digit must touch the preceding digit: a trailing standalone number is the next
        // slot ("phone 600 100 200, 2 rooms"), not part of the contact number. Without the lookbehind
        // the greedy middle group swallowed it and validation still accepted the extra digit.
        // Hyphens between digit groups are a common spoken/written form; TextNormalizer preserves
        // them and PhoneRules counts digits only, so extraction must accept them too. The trailing
        // lookbehind still stops a following slot number from being absorbed.
        val ANCHORED_PHONE = Regex(
            "\\b(?:telefon|numer telefonu|numer|phone|mobile|contact number)\\b[^0-9+]*" +
                "(\\+?[0-9][0-9 -]{6,16}(?<![\\s-])[0-9])",
        )
        val LOOSE_PHONE = Regex("\\+?[0-9][0-9 -]{7,17}(?<![\\s-])[0-9]")

        val NEGATED_REQUEST_PREFIX = Regex(
            "(?<!\\p{L})(?:not|no|nie|bez|without|don t|do not|won t|would not|wouldn t|couldn t|shouldn t|isn t|aren t|wasn t|weren t|doesn t|didn t|hasn t|haven t|hadn t|mustn t|can t|" +
                "zamiast|instead of)(?:[\\s,;:-]+[a-z]+){0,4}[\\s,;:-]*$",
        )
        val SPECIAL_REQUESTS = listOf(
            "parkowanie" to "parking",
            "parkingu" to "parking",
            "parking" to "parking",
            "sniadanie" to "breakfast",
            "sniadania" to "breakfast",
            "sniadaniem" to "breakfast",
            "breakfast" to "breakfast",
            "cichy pokoj" to "quiet room",
            "cicha pokoj" to "quiet room",
            // TextNormalizer folds diacritics but does not lemmatize; natural Polish requests use
            // declined forms, which must map to the same canonical readback value.
            "cichego pokoju" to "quiet room",
            "cichym pokoju" to "quiet room",
            "quiet room" to "quiet room",
            "quiet" to "quiet room",
            "pozne zameldowanie" to "late check-in",
            "poznego zameldowania" to "late check-in",
            "poznym zameldowaniem" to "late check-in",
            "late check in" to "late check-in",
            "late arrival" to "late check-in",
            "wyzsze pietro" to "high floor",
            "wyzszym pietrze" to "high floor",
            "wysokie pietro" to "high floor",
            "wysokim pietrze" to "high floor",
            "high floor" to "high floor",
            "zwierze" to "pet-friendly room",
            "zwierzeta" to "pet-friendly room",
            "psa" to "pet-friendly room",
            "pies" to "pet-friendly room",
            "psem" to "pet-friendly room",
            "pet" to "pet-friendly room",
            "dog" to "pet-friendly room",
            "wi fi" to "wi-fi",
            "wifi" to "wi-fi",
        )
    }
}
