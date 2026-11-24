package com.voiceagent.mobile.recovery

import android.content.Context
import androidx.core.content.edit

/** Minimal sink used by the recovery coordinator; also lets pure JVM tests capture snapshots. */
interface CallRecoverySnapshotStore {
    fun save(state: CallRecoveryState)
    fun clear()
}

/** App-private, synchronous store for the in-flight call snapshot. Call off the main thread. */
class CallRecoveryStore(context: Context) : CallRecoverySnapshotStore {
    private val prefs = context.applicationContext
        .getSharedPreferences("call_recovery", Context.MODE_PRIVATE)

    fun load(): CallRecoveryState? = prefs.getString(KEY_SNAPSHOT, null)?.let { text ->
        runCatching { CallRecoveryCodec.decode(text) }.getOrNull()
    }

    override fun save(state: CallRecoveryState) {
        prefs.edit(commit = true) { putString(KEY_SNAPSHOT, CallRecoveryCodec.encode(state)) }
    }

    override fun clear() = prefs.edit(commit = true) { remove(KEY_SNAPSHOT) }

    private companion object {
        const val KEY_SNAPSHOT = "snapshot"
    }
}
