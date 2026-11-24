package com.voiceagent.mobile

import com.voiceagent.mobile.conversation.BookingSession
import com.voiceagent.mobile.parser.PhoneRules
import com.voiceagent.mobile.parser.SlotValidator
import com.voiceagent.mobile.parser.ValidationCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SlotValidatorTest {
    private val today = LocalDate.of(2027, 6, 30)
    private val validator = SlotValidator { today }
    private val valid = BookingSession.empty("pl", "call_1").copy(
        checkIn = today.plusDays(7),
        checkOut = today.plusDays(9),
        nights = 2,
        adults = 2,
        children = 0,
        rooms = 1,
        guestName = "jan kowalski",
        phoneNumber = "600100200",
    )

    @Test
    fun `phone validation uses the shared extraction bounds`() {
        assertTrue(validator.validate(valid).isValid)
        assertTrue(validator.validate(valid.copy(phoneNumber = "+48123456789")).isValid)
        assertEquals(11, PhoneRules.digitCount("+48 123 456 789"))

        val short = validator.validate(valid.copy(phoneNumber = "12345678"))
        assertFalse(short.isValid)
        assertTrue(short.errors.any { it.code == ValidationCode.INVALID_PHONE })

        val long = validator.validate(valid.copy(phoneNumber = "1234567890123456"))
        assertFalse(long.isValid)
        assertTrue(long.errors.any { it.code == ValidationCode.INVALID_PHONE })
    }

    @Test
    fun `low stt confidence triggers low confidence warning`() {
        val session = valid.copy(extractionConfidence = 0.9f, sttConfidence = 0.3f)

        val result = validator.validate(session)

        assertTrue(result.warnings.any { it.code == ValidationCode.LOW_CONFIDENCE })
    }

    @Test
    fun `zero stt confidence is weak not unknown`() {
        val weak = validator.validate(valid.copy(extractionConfidence = 0.9f, sttConfidence = 0.0f))
        assertTrue(weak.warnings.any { it.code == ValidationCode.LOW_CONFIDENCE })

        // No signal at all is still allowed, e.g. a restored session without confidence data.
        val unknown = validator.validate(valid)
        assertFalse(unknown.warnings.any { it.code == ValidationCode.LOW_CONFIDENCE })
    }
}
