package com.voiceagent.mobile.telecom

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.TelephonyManager

class CallCommandController(context: Context) {
    data class Result(val ok: Boolean, val error: String? = null)

    private val appContext = context.applicationContext
    private val telecomManager = appContext.getSystemService(TelecomManager::class.java)
    private val telephonyManager = appContext.getSystemService(TelephonyManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    // All commands and delayed callbacks run on mainHandler's thread, so this sequencer is
    // effectively single-threaded; its generation token keeps stale tone stops from firing.
    private val dtmfSequencer = DtmfSequencer { delay, action -> mainHandler.postDelayed(action, delay) }

    fun handle(command: LocalCallCommand, callback: (Result) -> Unit) {
        mainHandler.post {
            val result = try {
                execute(command)
            } catch (_: SecurityException) {
                Result(false, "telecom_permission_denied")
            } catch (_: Exception) {
                Result(false, "telecom_action_failed")
            }
            callback(result)
        }
    }

    private fun execute(command: LocalCallCommand): Result = when (command.action) {
        LocalCallAction.DIAL -> dial(command.callId, requireNotNull(command.to))
        LocalCallAction.ANSWER -> withCall(command.callId) {
            it.answer(VideoProfile.STATE_AUDIO_ONLY)
            Result(true)
        }
        LocalCallAction.REJECT -> withCall(command.callId) {
            dtmfSequencer.cancel()
            CallRegistry.markRejected(command.callId)
            try {
                it.reject(false, null)
                Result(true)
            } catch (error: Exception) {
                CallRegistry.clearRejected(command.callId)
                throw error
            }
        }
        LocalCallAction.HANGUP -> withCall(command.callId) {
            dtmfSequencer.cancel()
            it.disconnect()
            Result(true)
        }
        LocalCallAction.HOLD -> withCall(command.callId) {
            it.hold()
            Result(true)
        }
        LocalCallAction.UNHOLD -> withCall(command.callId) {
            it.unhold()
            Result(true)
        }
        LocalCallAction.DTMF -> withCall(command.callId) { call ->
            val callId = command.callId
            dtmfSequencer.start(
                requireNotNull(command.digits),
                DtmfSequencer.Target(
                    play = { digit ->
                        try {
                            call.playDtmfTone(digit)
                            true
                        } catch (_: Exception) {
                            false
                        }
                    },
                    stop = {
                        try {
                            call.stopDtmfTone()
                            true
                        } catch (_: Exception) {
                            false
                        }
                    },
                    isCurrent = { CallRegistry.get(callId) === call },
                ),
            )
            Result(true)
        }
    }

    private fun dial(callId: String, number: String): Result {
        if (appContext.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            return Result(false, "call_phone_permission_missing")
        }
        if (telephonyManager.isEmergencyNumber(number)) {
            return Result(false, "emergency_number_not_allowed")
        }

        CallRegistry.reserveOutgoing(callId, number)
        return try {
            telecomManager.placeCall(Uri.fromParts("tel", number, null), Bundle())
            Result(true)
        } catch (e: Exception) {
            CallRegistry.cancelOutgoingReservation(callId)
            throw e
        }
    }

    private inline fun withCall(callId: String, action: (Call) -> Result): Result {
        val call = CallRegistry.get(callId) ?: return Result(false, "call_not_found")
        return action(call)
    }

}
