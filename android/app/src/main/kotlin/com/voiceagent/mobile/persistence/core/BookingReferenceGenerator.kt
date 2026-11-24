package com.voiceagent.mobile.persistence.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger

/**
 * Human-readable, collision-resistant local reference: VA-<yyyyMMdd>-<8 hex digits>.
 * Uniqueness is also enforced by a SQLite unique index; the generator reduces retries.
 */
class BookingReferenceGenerator(
    private val clock: () -> Long = System::currentTimeMillis,
    private val salt: () -> Int = { Random().nextInt() },
) {
    private val sequence = AtomicInteger()

    fun next(): String {
        val millis = clock()
        val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
            .toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE)
        val suffix = (millis xor (salt().toLong() and 0xFFFFL) xor
            (sequence.incrementAndGet().toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        return "VA-$date-%08X".format(suffix)
    }
}
