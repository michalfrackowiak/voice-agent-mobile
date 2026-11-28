package com.voiceagent.mobile.parser

/** Polish cardinals (guest counts) and ordinals (dates), including common inflections. */
class PolishNumberParser : MapNumberParser() {
    override val wordValues: Map<String, Int> by lazy { buildValues() }

    private fun buildValues(): Map<String, Int> = buildMap {
        val units = mapOf(
            1 to listOf("jeden", "jedna", "jedno", "jednego", "jednej", "jednym"),
            2 to listOf("dwa", "dwie", "dwoch", "dwoje", "dwoma", "dwu", "dwojga", "dwojgiem"),
            3 to listOf("trzy", "trzech", "troje", "trzema", "trojga", "trojgiem"),
            4 to listOf("cztery", "czterech", "czworo", "czterema", "czworga", "czworgiem"),
            5 to listOf("piec", "pieciu", "piecioro", "pieciorga"),
            6 to listOf("szesc", "szesciu", "szescioro"),
            7 to listOf("siedem", "siedmiu", "siedmioro"),
            8 to listOf("osiem", "osmiu", "osmioro"),
            9 to listOf("dziewiec", "dziewieciu", "dziewiecioro"),
        )
        val teens = mapOf(
            10 to listOf("dziesiec", "dziesieciu"),
            11 to listOf("jedenascie", "jedenastu"),
            12 to listOf("dwanascie", "dwunastu"),
            13 to listOf("trzynascie", "trzynastu"),
            14 to listOf("czternascie", "czternastu"),
            15 to listOf("pietnascie", "pietnastu"),
            16 to listOf("szesnascie", "szesnastu"),
            17 to listOf("siedemnascie", "siedemnastu"),
            18 to listOf("osiemnascie", "osiemnastu"),
            19 to listOf("dziewietnascie", "dziewietnastu"),
        )
        val tens = mapOf(
            20 to listOf("dwadziescia", "dwudziestu"),
            30 to listOf("trzydziesci", "trzydziestu"),
            40 to listOf("czterdziesci", "czterdziestu"),
            50 to listOf("piecdziesiat", "piecdziesieciu"),
            60 to listOf("szescdziesiat", "szescdziesieciu"),
            70 to listOf("siedemdziesiat", "siedemdziesieciu"),
            80 to listOf("osiemdziesiat", "osiemdziesieciu"),
            90 to listOf("dziewiecdziesiat", "dziewiecdziesieciu"),
        )
        val hundreds = mapOf(
            100 to listOf("sto"),
            200 to listOf("dwiescie"),
            300 to listOf("trzysta"),
            400 to listOf("czterysta"),
            500 to listOf("piecset"),
            600 to listOf("szescset"),
            700 to listOf("siedemset"),
            800 to listOf("osiemset"),
            900 to listOf("dziewiecset"),
        )

        put("zero", 0)
        for ((value, words) in units + teens) words.forEach { put(it, value) }
        for ((value, words) in tens) words.forEach { put(it, value) }
        for ((value, words) in hundreds) words.forEach { put(it, value) }

        val canonicalUnder100 = mutableMapOf<Int, String>()
        for (value in 1..9) canonicalUnder100[value] = units.getValue(value).first()
        for (value in 10..19) canonicalUnder100[value] = teens.getValue(value).first()
        for ((base, words) in tens) {
            canonicalUnder100[base] = words.first()
            for (unit in 1..9) {
                val value = base + unit
                canonicalUnder100[value] = "${words.first()} ${units.getValue(unit).first()}"
                for (tensWord in words) {
                    for (unitWord in units.getValue(unit)) put("$tensWord $unitWord", value)
                }
            }
        }
        for ((base, words) in hundreds) {
            for (rest in 1..99) put("${words.first()} ${canonicalUnder100.getValue(rest)}", base + rest)
        }

        val ordinals = mapOf(
            1 to listOf("pierwszy", "pierwszego", "pierwsza", "pierwszej", "pierwsze"),
            2 to listOf("drugi", "drugiego", "druga", "drugiej", "drugie"),
            3 to listOf("trzeci", "trzeciego", "trzecia", "trzeciej", "trzecie"),
            4 to listOf("czwarty", "czwartego", "czwarta", "czwartej"),
            5 to listOf("piaty", "piatego", "piata", "piatej"),
            6 to listOf("szosty", "szostego", "szosta", "szostej"),
            7 to listOf("siodmy", "siodmego", "siodma", "siodmej"),
            8 to listOf("osmy", "osmego", "osma", "osmej"),
            9 to listOf("dziewiaty", "dziewiatego", "dziewiata", "dziewiatej"),
            10 to listOf("dziesiaty", "dziesiatego", "dziesiata", "dziesiatej"),
            11 to listOf("jedenasty", "jedenastego", "jedenasta", "jedenastej"),
            12 to listOf("dwunasty", "dwunastego", "dwunasta", "dwunastej"),
            13 to listOf("trzynasty", "trzynastego", "trzynasta", "trzynastej"),
            14 to listOf("czternasty", "czternastego", "czternasta", "czternastej"),
            15 to listOf("pietnasty", "pietnastego", "pietnasta", "pietnastej"),
            16 to listOf("szesnasty", "szesnastego", "szesnasta", "szesnastej"),
            17 to listOf("siedemnasty", "siedemnastego", "siedemnasta", "siedemnastej"),
            18 to listOf("osiemnasty", "osiemnastego", "osiemnasta", "osiemnastej"),
            19 to listOf("dziewietnasty", "dziewietnastego", "dziewietnasta", "dziewietnastej"),
        )
        for ((value, words) in ordinals) words.forEach { put(it, value) }

        val ordinalTens = listOf(
            20 to listOf("dwudziesty", "dwudziestego", "dwudziesta", "dwudziestej"),
            30 to listOf("trzydziesty", "trzydziestego", "trzydziesta", "trzydziestej"),
        )
        for ((base, tensWords) in ordinalTens) {
            tensWords.forEach { put(it, base) }
            for (unit in 1..9) {
                if (base + unit > 31) continue
                for (tensWord in tensWords) {
                    for (unitWord in ordinals.getValue(unit)) put("$tensWord $unitWord", base + unit)
                }
            }
        }
    }
}
