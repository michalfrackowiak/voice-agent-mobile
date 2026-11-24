package com.voiceagent.mobile.parser

/** Shared plausibility bounds for contact numbers extracted from speech. */
object PhoneRules {
    const val MIN_DIGITS = 9
    const val MAX_DIGITS = 15

    fun digitCount(value: String?): Int = value?.count { it.isDigit() } ?: 0

    fun isValid(value: String?): Boolean = digitCount(value) in MIN_DIGITS..MAX_DIGITS
}
