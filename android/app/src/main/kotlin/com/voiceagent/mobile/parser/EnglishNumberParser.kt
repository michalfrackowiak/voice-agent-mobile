package com.voiceagent.mobile.parser

/** English cardinals and ordinals, including unhyphenated spoken forms such as "twenty one". */
class EnglishNumberParser : MapNumberParser() {
    override val wordValues: Map<String, Int> by lazy { buildValues() }

    private fun buildValues(): Map<String, Int> = buildMap {
        val units = mapOf(
            1 to listOf("one"),
            2 to listOf("two", "couple"),
            3 to listOf("three"),
            4 to listOf("four"),
            5 to listOf("five"),
            6 to listOf("six"),
            7 to listOf("seven"),
            8 to listOf("eight"),
            9 to listOf("nine"),
        )
        val teens = mapOf(
            10 to listOf("ten"),
            11 to listOf("eleven"),
            12 to listOf("twelve"),
            13 to listOf("thirteen"),
            14 to listOf("fourteen"),
            15 to listOf("fifteen"),
            16 to listOf("sixteen"),
            17 to listOf("seventeen"),
            18 to listOf("eighteen"),
            19 to listOf("nineteen"),
        )
        val tens = mapOf(
            20 to listOf("twenty"),
            30 to listOf("thirty"),
            40 to listOf("forty", "fourty"),
            50 to listOf("fifty"),
            60 to listOf("sixty"),
            70 to listOf("seventy"),
            80 to listOf("eighty"),
            90 to listOf("ninety"),
        )

        put("zero", 0)
        for ((value, words) in units + teens) words.forEach { put(it, value) }
        for ((value, words) in tens) words.forEach { put(it, value) }
        put("hundred", 100)
        put("a hundred", 100)

        val canonicalUnder100 = mutableMapOf<Int, String>()
        for (value in 1..9) canonicalUnder100[value] = units.getValue(value).first()
        for (value in 10..19) canonicalUnder100[value] = teens.getValue(value).first()
        for ((base, words) in tens) {
            canonicalUnder100[base] = words.first()
            for (unit in 1..9) {
                val value = base + unit
                canonicalUnder100[value] = "${words.first()} ${units.getValue(unit).first()}"
                put(canonicalUnder100.getValue(value), value)
            }
        }
        for (hundred in 1..9) {
            val base = hundred * 100
            put("${units.getValue(hundred).first()} hundred", base)
            for (rest in 1..99) {
                put("${units.getValue(hundred).first()} hundred ${canonicalUnder100.getValue(rest)}", base + rest)
            }
        }
        // "a hundred" is a supported cardinal too, so its compounds must map to single numbers
        // rather than leaving a stray "100" next to the trailing "twenty one".
        for (rest in 1..99) {
            put("a hundred ${canonicalUnder100.getValue(rest)}", 100 + rest)
        }

        val ordinals = mapOf(
            1 to listOf("first"),
            2 to listOf("second"),
            3 to listOf("third"),
            4 to listOf("fourth"),
            5 to listOf("fifth"),
            6 to listOf("sixth"),
            7 to listOf("seventh"),
            8 to listOf("eighth"),
            9 to listOf("ninth"),
            10 to listOf("tenth"),
            11 to listOf("eleventh"),
            12 to listOf("twelfth"),
            13 to listOf("thirteenth"),
            14 to listOf("fourteenth"),
            15 to listOf("fifteenth"),
            16 to listOf("sixteenth"),
            17 to listOf("seventeenth"),
            18 to listOf("eighteenth"),
            19 to listOf("nineteenth"),
            20 to listOf("twentieth"),
            30 to listOf("thirtieth"),
        )
        for ((value, words) in ordinals) words.forEach { put(it, value) }
        for (unit in 1..9) {
            put("twenty ${ordinals.getValue(unit).first()}", 20 + unit)
            if (unit <= 1) put("thirty ${ordinals.getValue(unit).first()}", 30 + unit)
        }
    }
}
