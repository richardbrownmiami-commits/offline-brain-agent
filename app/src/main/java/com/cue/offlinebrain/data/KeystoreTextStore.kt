package com.cue.offlinebrain.data

import android.content.Context
import com.cue.offlinebrain.agent.TextStore
import com.cue.offlinebrain.diagnostics.CrashLog

/** Keeps the automation agent's counts and engine log encrypted with the phone's secure key (AES-GCM). */
class KeystoreTextStore(private val context: Context, private val key: String) : TextStore {
    override fun read(): String? = try {
        KeystoreSecretStore.get(context, key)
    } catch (error: Exception) {
        CrashLog.record("AGENT", "saved agent data could not be opened key=$key", error)
        null
    }

    override fun write(value: String) = KeystoreSecretStore.put(context, key, value)
}
