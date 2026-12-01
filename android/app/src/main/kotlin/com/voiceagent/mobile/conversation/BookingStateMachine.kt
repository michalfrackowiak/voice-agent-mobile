package com.voiceagent.mobile.conversation

import com.voiceagent.mobile.parser.BookingIntent
import com.voiceagent.mobile.parser.BookingSessionUpdater
import com.voiceagent.mobile.parser.ConfirmationAnswer
import com.voiceagent.mobile.parser.BookingTextParser
import com.voiceagent.mobile.parser.ParsedUtterance
import com.voiceagent.mobile.parser.PhoneRules
import com.voiceagent.mobile.parser.SlotValidator
import com.voiceagent.mobile.parser.ValidationCode
import com.voiceagent.mobile.parser.ValidationIssue

data class AgentReply(
    val session: BookingSession,
    /** Combined text kept for persistence/recovery and diagnostics. */
    val response: String,
    val ended: Boolean = false,
    /**
     * Individually speakable prompts. Composite replies must list their catalogued phrases so the
     * recorded-TTS provider can serve each one; a whole combined string matches no recording.
     */
    val prompts: List<String> = listOf(response),
)

/**
 * Pure deterministic dialogue engine. It never speaks or touches audio; callers emit one
 * [com.voiceagent.mobile.telecom.VoiceAgentEvent.ResponseGenerated] per [AgentReply.prompts].
 */
class BookingStateMachine(
    private val parser: BookingTextParser = BookingTextParser(),
    private val updater: BookingSessionUpdater = BookingSessionUpdater(),
    private val validator: SlotValidator = SlotValidator(),
    private var maxAttempts: Int = 3,
) {
    /** Applies an admin retry-limit change without discarding the caller's in-flight session. */
    fun setMaxAttempts(attempts: Int) {
        maxAttempts = attempts.coerceAtLeast(1)
    }

    fun begin(session: BookingSession): AgentReply {
        val next = session.copy(
            state = BookingState.DATES,
            updatedAt = System.currentTimeMillis(),
        )
        val greeting = ConversationPrompts.greeting(next.language)
        val askDates = ConversationPrompts.askDates(next.language)
        return AgentReply(
            session = next,
            response = "$greeting $askDates",
            prompts = listOf(greeting, askDates),
        )
    }

    fun handle(
        session: BookingSession,
        text: String,
        transcriptLanguage: String?,
        sttConfidence: Float? = null,
    ): AgentReply {
        // Terminal sessions must stay terminal even when STT emits an empty transcript.
        if (session.state == BookingState.COMPLETED || session.state == BookingState.HUMAN_TAKEOVER) {
            val next = session.copy(
                language = transcriptLanguage ?: session.language,
                updatedAt = System.currentTimeMillis(),
            )
            return AgentReply(next, closingText(next))
        }
        if (text.isBlank()) {
            val prompts = promptForState(session)
            return repeatWithAttempt(session, prompts.joinToString(" "), prompts)
        }

        val parsed = parser.parse(text, transcriptLanguage ?: session.language)
        val next = session.copy(language = parsed.language, updatedAt = System.currentTimeMillis())
        // An explicit refusal during confirmation ("No, cancel that") is a normal correction,
        // not a request to cancel the whole call and hand over to a human.
        val confirmationRefusal = session.state == BookingState.CONFIRMATION &&
            parsed.confirmation == ConfirmationAnswer.NO
        // At confirmation a caller may cancel a *detail* ("yes, but cancel the breakfast"). That is
        // a slot correction, not a request to cancel the whole booking; routing it to a human ended
        // the call and dropped both the confirmation and the correction.
        val confirmationDetailCorrection = session.state == BookingState.CONFIRMATION &&
            parsed.intent == BookingIntent.CANCELLATION && parsed.slots.hasSlots()
        if (!confirmationRefusal && !confirmationDetailCorrection &&
            (parsed.intent == BookingIntent.CANCELLATION || parsed.intent == BookingIntent.INFORMATION)
        ) {
            return takeover(next, "unsupported intent: ${parsed.intent}")
        }

        return when (session.state) {
            BookingState.GREETING, BookingState.INTENT -> handleIntent(next, parsed, sttConfidence)
            BookingState.CONFIRMATION -> handleConfirmation(next, parsed, sttConfidence)
            else -> handleData(next, parsed, sttConfidence)
        }
    }

    private fun handleIntent(
        session: BookingSession,
        parsed: ParsedUtterance,
        sttConfidence: Float?,
    ): AgentReply {
        if (!parsed.slots.hasSlots()) {
            return if (parsed.intent == BookingIntent.NEW_BOOKING) {
                val ready = session.copy(state = BookingState.DATES, attempts = 0)
                AgentReply(ready, ConversationPrompts.askDates(ready.language))
            } else {
                val greeting = ConversationPrompts.greeting(session.language)
                val askDates = ConversationPrompts.askDates(session.language)
                repeatWithAttempt(session, "$greeting $askDates", listOf(greeting, askDates))
            }
        }
        return continueFlow(updater.apply(session, parsed, sttConfidence), session.attempts)
    }

    private fun handleData(
        session: BookingSession,
        parsed: ParsedUtterance,
        sttConfidence: Float?,
    ): AgentReply {
        if (!parsed.slots.hasSlots()) {
            val prompts = promptForState(session)
            return repeatWithAttempt(session, prompts.joinToString(" "), prompts)
        }
        return continueFlow(updater.apply(session, parsed, sttConfidence), session.attempts)
    }

    private fun handleConfirmation(
        session: BookingSession,
        parsed: ParsedUtterance,
        sttConfidence: Float?,
    ): AgentReply {
        // Any new detail is treated as a correction, even if the caller also said "yes".
        if (parsed.slots.hasSlots()) {
            return continueFlow(updater.apply(session, parsed, sttConfidence), session.attempts)
        }

        val heard = session.copy(
            sttConfidence = sttConfidence ?: session.sttConfidence,
            transcriptCount = session.transcriptCount + 1,
            updatedAt = System.currentTimeMillis(),
        )

        return when (parsed.confirmation) {
            com.voiceagent.mobile.parser.ConfirmationAnswer.YES -> {
                val validation = validator.validate(heard)
                val error = validation.errors.firstOrNull()
                if (error != null) return askIssue(heard, error, session.attempts)
                val seriousWarning = validation.warnings.firstOrNull {
                    it.code == ValidationCode.LOW_CONFIDENCE || it.code == ValidationCode.CONTRADICTORY_INFORMATION
                }
                if (seriousWarning != null) {
                    return repeatWithAttempt(heard, ConversationPrompts.confirmationRequest(heard))
                }
                val done = heard.copy(
                    state = BookingState.COMPLETED,
                    confirmed = true,
                    attempts = 0,
                    lastError = null,
                    updatedAt = System.currentTimeMillis(),
                )
                AgentReply(done, ConversationPrompts.confirmed(done.language), ended = true)
            }
            com.voiceagent.mobile.parser.ConfirmationAnswer.NO -> {
                val changed = heard.copy(
                    state = BookingState.DATES,
                    confirmed = false,
                    attempts = 0,
                    lastError = null,
                    updatedAt = System.currentTimeMillis(),
                )
                AgentReply(changed, ConversationPrompts.askWhatToChange(changed.language))
            }
            com.voiceagent.mobile.parser.ConfirmationAnswer.UNKNOWN ->
                repeatWithAttempt(heard, ConversationPrompts.confirmationRequest(heard))
        }
    }

    private fun continueFlow(session: BookingSession, previousAttempts: Int = session.attempts): AgentReply {
        val validation = validator.validate(session)
        val error = validation.errors.firstOrNull()
        if (error != null) return askIssue(session, error, previousAttempts)

        val seriousWarning = validation.warnings.firstOrNull {
            it.code == ValidationCode.LOW_CONFIDENCE || it.code == ValidationCode.CONTRADICTORY_INFORMATION
        }
        if (seriousWarning != null) {
            val attempts = previousAttempts + 1
            if (attempts >= maxAttempts) {
                return takeover(
                    session.copy(attempts = attempts),
                    "repeated low confidence or contradictory information",
                )
            }
            val next = session.copy(
                state = stateForIssue(seriousWarning.code, session.lastError),
                attempts = attempts,
                lastError = seriousWarning.code.name,
                updatedAt = System.currentTimeMillis(),
            )
            return AgentReply(next, ConversationPrompts.issue(next.language, seriousWarning))
        }

        val ready = session.copy(
            state = BookingState.CONFIRMATION,
            attempts = 0,
            lastError = null,
            updatedAt = System.currentTimeMillis(),
        )
        return AgentReply(ready, ConversationPrompts.confirmationRequest(ready))
    }

    private fun askIssue(
        session: BookingSession,
        issue: ValidationIssue,
        previousAttempts: Int,
    ): AgentReply {
        // MISSING_* codes mean the caller supplied valid information but the booking is not
        // complete yet - ordinary multi-turn progress, not a failed attempt. Counting these toward
        // the retry budget would hand over to a human after a few normal slot-advance turns (e.g.
        // dates, then guests, then name, while the phone is still missing).
        // A parseable but invalid detail is still a failed turn; resetting attempts for those would
        // let the same bad value loop forever instead of reaching the bounded human takeover.
        val failedTurn = !issue.code.name.startsWith("MISSING_")
        val attempts = if (failedTurn) previousAttempts + 1 else previousAttempts
        if (failedTurn && attempts >= maxAttempts) {
            return takeover(session.copy(attempts = attempts), "repeated invalid booking details")
        }
        val next = session.copy(
            state = stateForIssue(issue.code, session.lastError),
            attempts = attempts,
            lastError = issue.code.name,
            updatedAt = System.currentTimeMillis(),
        )
        return AgentReply(next, ConversationPrompts.issue(next.language, issue))
    }

    private fun repeatWithAttempt(
        session: BookingSession,
        response: String,
        prompts: List<String> = listOf(response),
    ): AgentReply {
        val attempts = session.attempts + 1
        if (attempts >= maxAttempts) {
            return takeover(session.copy(attempts = attempts), "too many unrecognized utterances")
        }
        return AgentReply(
            session.copy(attempts = attempts, updatedAt = System.currentTimeMillis()),
            response,
            prompts = prompts,
        )
    }

    private fun takeover(session: BookingSession, reason: String): AgentReply {
        val next = session.copy(
            state = BookingState.HUMAN_TAKEOVER,
            confirmed = false,
            fallbackReason = reason,
            updatedAt = System.currentTimeMillis(),
        )
        return AgentReply(next, ConversationPrompts.humanTakeover(next.language), ended = true)
    }

    private fun promptForState(session: BookingSession): List<String> = when (session.state) {
        BookingState.DATES -> listOf(ConversationPrompts.askDates(session.language))
        BookingState.GUESTS_AND_ROOMS -> listOf(ConversationPrompts.askGuests(session.language))
        BookingState.GUEST_DETAILS -> {
            // Only re-ask what is actually missing. A retry after an unrecognized utterance must
            // not repeat a name captured earlier or a number supplied by caller ID.
            val prompts = mutableListOf<String>()
            if (session.guestName.isNullOrBlank()) prompts += ConversationPrompts.askGuestName(session.language)
            if (session.phoneNumber.isNullOrBlank() || !PhoneRules.isValid(session.phoneNumber)) {
                prompts += ConversationPrompts.askPhone(session.language)
            }
            prompts.ifEmpty { listOf(ConversationPrompts.repeat(session.language)) }
        }
        BookingState.CONFIRMATION -> listOf(ConversationPrompts.confirmationRequest(session))
        else -> listOf(ConversationPrompts.repeat(session.language))
    }

    private fun stateForIssue(code: ValidationCode, lastError: String? = null): BookingState = when (code) {
        ValidationCode.MISSING_DATES, ValidationCode.MISSING_CHECK_IN, ValidationCode.MISSING_CHECK_OUT,
        ValidationCode.PAST_CHECK_IN, ValidationCode.INVALID_DATE_ORDER, ValidationCode.INVALID_NIGHTS,
        ValidationCode.NIGHTS_MISMATCH, ValidationCode.TOO_FAR_IN_FUTURE -> BookingState.DATES
        ValidationCode.CONTRADICTORY_INFORMATION -> {
            val detail = lastError.orEmpty()
            if (detail.contains("adult", ignoreCase = true) ||
                detail.contains("child", ignoreCase = true) ||
                detail.contains("room", ignoreCase = true)
            ) {
                BookingState.GUESTS_AND_ROOMS
            } else {
                BookingState.DATES
            }
        }
        ValidationCode.MISSING_ADULTS, ValidationCode.INVALID_ADULT_COUNT,
        ValidationCode.MISSING_CHILDREN, ValidationCode.INVALID_CHILD_COUNT,
        ValidationCode.INVALID_CHILD_AGE, ValidationCode.MISSING_ROOMS,
        ValidationCode.INVALID_ROOM_COUNT, ValidationCode.TOO_MANY_GUESTS -> BookingState.GUESTS_AND_ROOMS
        ValidationCode.MISSING_GUEST_NAME, ValidationCode.MISSING_PHONE, ValidationCode.INVALID_PHONE,
        ValidationCode.LOW_CONFIDENCE -> BookingState.GUEST_DETAILS
    }

    private fun closingText(session: BookingSession): String = when (session.state) {
        BookingState.COMPLETED -> ConversationPrompts.confirmed(session.language)
        BookingState.HUMAN_TAKEOVER -> ConversationPrompts.humanTakeover(session.language)
        else -> ConversationPrompts.repeat(session.language)
    }
}
