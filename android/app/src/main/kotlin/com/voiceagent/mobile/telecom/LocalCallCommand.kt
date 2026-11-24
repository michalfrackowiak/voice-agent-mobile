package com.voiceagent.mobile.telecom

/** Local replacement for the gateway protocol's remote command model. */
data class LocalCallCommand(
    val callId: String,
    val action: LocalCallAction,
    val to: String? = null,
    val digits: String? = null,
)

enum class LocalCallAction { DIAL, ANSWER, REJECT, HANGUP, HOLD, UNHOLD, DTMF }
