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

        val adultValues = ADULTS.findAll(text).map { it.groupValues[1].toIntOrNull() }.filterNotNull().toList()
        val adults = adultValues.firstOrNull() ?: GENERIC_GUESTS.find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (adults != null) {
            record("adults", if (adultValues.isNotEmpty()) 0.9f else 0.7f)
            if (adultValues.any { it != adults }) warnings += "conflicting adult counts were mentioned"
        }

        val childValues = CHILDREN.findAll(text).map { it.groupValues[1].toIntOrNull() }.filterNotNull().toList()
        val explicitChildren = childValues.firstOrNull()
            ?: if (CHILD_SINGULAR.containsMatchIn(text)) 1
            else if (NO_CHILDREN.containsMatchIn(text)) 0
            else null
        // "two adults" without a child mention is a clear enough implicit zero for the MVP.
        val children = explicitChildren ?: if (adults != null && !CHILD_WORD.containsMatchIn(text)) 0 else null
        if (children != null) {
            record(
                "children",
                when {
                    childValues.isNotEmpty() -> 0.9f
                    explicitChildren != null -> 0.7f
                    else -> 0.6f
                },
            )
            if (childValues.any { it != children }) warnings += "conflicting children counts were mentioned"
        }

        val childAges = CHILD_AGE.findAll(text)
            .flatMap { match -> AGE_NUMBER.findAll(match.groupValues[1]) }
            .mapNotNull { it.value.toIntOrNull() }
            // Keep out-of-range ages so SlotValidator can raise INVALID_CHILD_AGE and the dialogue
            // asks for a correction; dropping them here made the guard unreachable from speech.
            .toList()
        if (childAges.isNotEmpty()) record("childAges", 0.8f)

        val roomType = ROOM_TYPE.find(text)?.value?.let { ROOM_TYPE_ALIASES[it] }
        val explicitRooms = ROOM_COUNT.find(text)?.groupValues?.get(1)?.toIntOrNull()
        val typedRooms = if (roomType != null) ROOM_TYPE_COUNT.find(text)?.groupValues?.get(1)?.toIntOrNull() else null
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

        val nameMatch = GUEST_NAME.find(text)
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

        val anchoredPhone = ANCHORED_PHONE.find(text)?.groupValues?.get(1)
        val loosePhone = if (anchoredPhone == null) {
            LOOSE_PHONE.find(text)?.value
        } else {
            null
        }
        // The shared bound also prevents spoken numeric dates such as "12 05 2027" from becoming
        // an eight-digit phone number.
        val phoneNumber = (anchoredPhone ?: loosePhone)
            ?.replace(Regex("[^0-9+]"), "")
            ?.takeIf { PhoneRules.isValid(it) }
        if (phoneNumber != null) record("phoneNumber", if (anchoredPhone != null) 0.9f else 0.6f)

        val requests = SPECIAL_REQUESTS.filter { (phrase, _) ->
            Regex("(?<!\\p{L})${Regex.escape(phrase)}(?!\\p{L})").containsMatchIn(text)
        }.map { (_, canonical) -> canonical }.distinct()
        if (requests.isNotEmpty()) record("specialRequests", 0.8f)

        return BookingSlots(
            checkIn = dates.checkIn,
            checkOut = dates.checkOut,
            nights = dates.nights,
            adults = adults,
            children = children,
            childAges = childAges,
            rooms = rooms,
            roomType = roomType,
            guestName = guestName,
            phoneNumber = phoneNumber,
            specialRequests = requests,
            confidenceByField = confidences,
            warnings = warnings,
        )
    }

    private companion object {
        val ADULTS = Regex(
            "\\b(\\d{1,2})\\s*(?:adults?|doroslych|dorosli|dorosla|dorosle|osob doroslych)\\b",
        )
        val GENERIC_GUESTS = Regex("\\b(?:dla|for)\\s+(\\d{1,2})\\s*(?:osob|people|guests?|persons?)\\b")
        // The Polish instrumental forms follow a number ("z 1 dzieckiem", "z 2 dziećmi");
        // without them the implicit-zero heuristic below silently drops the children.
        val CHILDREN = Regex(
            "\\b(\\d{1,2})\\s*(?:children|child|kids?|dzieci|dziecka|dziecko|dzieckiem|dziecmi)\\b",
        )
        val CHILD_SINGULAR = Regex("\\b(?:z dzieckiem|with (?:a|one) child|with (?:a|one) kid)\\b")
        val NO_CHILDREN = Regex("\\b(?:bez dzieci|no children|without children)\\b")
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
            "single" to "single",
            "dwuosobowy" to "double",
            "podwojny" to "double",
            "double" to "double",
            "blizniaczy" to "twin",
            "twin" to "twin",
            "rodzinny" to "family",
            "family" to "family",
            "apartament" to "suite",
            "suite" to "suite",
        )
        private val ROOM_TYPE_PATTERN = ROOM_TYPE_ALIASES.keys
            .sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
        val ROOM_COUNT = Regex("\\b(\\d{1,2})\\s*(?:rooms?|pokoi|pokoje|pokoju)\\b")
        val ROOM_TYPE_COUNT = Regex("\\b(\\d{1,2})\\s+(?:$ROOM_TYPE_PATTERN)\\b")
        val ROOM_TYPE = Regex("\\b(?:$ROOM_TYPE_PATTERN)\\b")

        val GUEST_NAME = Regex(
            "\\b(?:nazywam sie|na nazwisko|my name is|name is|this is|it s|i am|jestem)\\s+" +
                "([a-z]+(?:\\s+[a-z]+){0,2})",
        )
        val NAME_STOPWORDS = setOf(
            "and", "the", "for", "with", "would", "like", "book", "booking", "room", "reservation",
            "chcialbym", "chcialabym", "rezerwowac", "rezerwacje", "pokoj", "dla", "prosze", "jestem",
            "nazywam", "sie", "name", "my", "is", "i", "am", "to", "na", "od", "do",
            // A name answer can run straight into the next field label ("... phone 600 100 200");
            // the greedy capture must not swallow it into the stored guest name.
            "telefon", "numer", "phone", "number", "mobile", "contact",
        )

        // The final digit must touch the preceding digit: a trailing standalone number is the next
        // slot ("phone 600 100 200, 2 rooms"), not part of the contact number. Without the lookbehind
        // the greedy middle group swallowed it and validation still accepted the extra digit.
        val ANCHORED_PHONE = Regex(
            "\\b(?:telefon|numer telefonu|numer|phone|mobile|contact number)\\b[^0-9+]*" +
                "(\\+?[0-9][0-9 ]{6,16}(?<!\\s)[0-9])",
        )
        val LOOSE_PHONE = Regex("\\+?[0-9][0-9 ]{7,17}(?<!\\s)[0-9]")

        val SPECIAL_REQUESTS = listOf(
            "parkowanie" to "parking",
            "parking" to "parking",
            "sniadanie" to "breakfast",
            "breakfast" to "breakfast",
            "cichy pokoj" to "quiet room",
            "cicha pokoj" to "quiet room",
            "quiet room" to "quiet room",
            "quiet" to "quiet room",
            "pozne zameldowanie" to "late check-in",
            "late check in" to "late check-in",
            "late arrival" to "late check-in",
            "wyzsze pietro" to "high floor",
            "high floor" to "high floor",
            "zwierze" to "pet-friendly room",
            "pet" to "pet-friendly room",
            "dog" to "pet-friendly room",
            "wi fi" to "wi-fi",
            "wifi" to "wi-fi",
        )
    }
}
