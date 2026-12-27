package com.cue.offlinebrain.phone

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.Telephony
import com.cue.offlinebrain.OfflineBrainApplication
import com.cue.offlinebrain.data.BrainDatabase
import com.cue.offlinebrain.diagnostics.CrashLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class PhoneContentObserver(
    private val onChangeTrigger: () -> Unit
) : ContentObserver(Handler(Looper.getMainLooper())) {
    override fun onChange(selfChange: Boolean, uri: Uri?) {
        super.onChange(selfChange, uri)
        onChangeTrigger()
    }
}

object PhoneMirrorManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null
    private var debounceJob: Job? = null
    private val isSyncing = AtomicBoolean(false)

    private var observersRegistered = false
    private var smsObserver: PhoneContentObserver? = null
    private var callObserver: PhoneContentObserver? = null

    fun init(application: OfflineBrainApplication) {
        val context = application.applicationContext
        if (PhonePermissions.anyPermissionGranted(context)) {
            registerObservers(context, application.database)
            if (!PhoneMirrorState.isFirstSyncCompleted(context)) {
                startSync(context, application.database, isFirstSync = true)
            }
        }
    }

    fun onAppOpen(context: Context) {
        val app = context.applicationContext as? OfflineBrainApplication ?: return
        if (PhonePermissions.anyPermissionGranted(context)) {
            registerObservers(context, app.database)
            val isFirst = !PhoneMirrorState.isFirstSyncCompleted(context)
            startSync(context, app.database, isFirstSync = isFirst)
        }
    }

    fun onPermissionsGranted(context: Context) {
        val app = context.applicationContext as? OfflineBrainApplication ?: return
        registerObservers(context, app.database)
        startSync(context, app.database, isFirstSync = !PhoneMirrorState.isFirstSyncCompleted(context))
    }

    fun startSync(context: Context, database: BrainDatabase, isFirstSync: Boolean = false): Job {
        synchronized(this) {
            syncJob?.let { if (it.isActive) return it }
            val job = scope.launch {
                if (isSyncing.compareAndSet(false, true)) {
                    try {
                        PhoneMirrorSyncer.sync(context, database, isFirstSync = isFirstSync)
                        com.cue.offlinebrain.attention.AttentionScanner.run(context)
                    } finally {
                        isSyncing.set(false)
                    }
                }
            }
            syncJob = job
            return job
        }
    }

    fun registerObservers(context: Context, database: BrainDatabase) {
        if (observersRegistered) return
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver

        smsObserver = PhoneContentObserver {
            scheduleDebouncedSync(appContext, database)
        }
        callObserver = PhoneContentObserver {
            scheduleDebouncedSync(appContext, database)
        }

        try {
            if (PhonePermissions.hasSmsPermission(appContext)) {
                resolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, smsObserver!!)
            }
            if (PhonePermissions.hasCallLogPermission(appContext)) {
                resolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, callObserver!!)
            }
            observersRegistered = true
        } catch (e: Exception) {
            CrashLog.record("PHONE_SYNC", "Failed to register ContentObserver", e)
        }
    }

    fun unregisterObservers(context: Context) {
        if (!observersRegistered) return
        val resolver = context.applicationContext.contentResolver
        try {
            smsObserver?.let { resolver.unregisterContentObserver(it) }
            callObserver?.let { resolver.unregisterContentObserver(it) }
        } catch (_: Exception) {}
        smsObserver = null
        callObserver = null
        observersRegistered = false
    }

    private fun scheduleDebouncedSync(context: Context, database: BrainDatabase) {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(2000L) // Debounce 2 seconds
            startSync(context, database, isFirstSync = false)
        }
    }
}
