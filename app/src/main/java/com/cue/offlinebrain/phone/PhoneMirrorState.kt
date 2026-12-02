package com.cue.offlinebrain.phone

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PhoneSyncProgress(
    val isSyncing: Boolean = false,
    val phase: String = "idle",
    val current: Int = 0,
    val total: Int = 0,
    val errorMessage: String? = null
)

object PhoneMirrorState {
    private const val PREFS_NAME = "phone_mirror_state"
    private const val KEY_LAST_SMS_DATE = "last_sms_date"
    private const val KEY_LAST_SMS_ID = "last_sms_id"
    private const val KEY_LAST_CALL_DATE = "last_call_date"
    private const val KEY_LAST_CALL_ID = "last_call_id"
    private const val KEY_LAST_SYNC_TIME = "last_sync_time"
    private const val KEY_LAST_SYNC_ERROR = "last_sync_error"
    private const val KEY_FIRST_SYNC_COMPLETED = "first_sync_completed"

    private val _progress = MutableStateFlow(PhoneSyncProgress())
    val progress: StateFlow<PhoneSyncProgress> = _progress.asStateFlow()

    fun updateProgress(isSyncing: Boolean, phase: String, current: Int = 0, total: Int = 0, errorMessage: String? = null) {
        _progress.value = PhoneSyncProgress(isSyncing, phase, current, total, errorMessage)
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getLastSmsCursor(context: Context): Pair<Long, Long> {
        val sp = prefs(context)
        return Pair(sp.getLong(KEY_LAST_SMS_DATE, 0L), sp.getLong(KEY_LAST_SMS_ID, 0L))
    }

    fun setLastSmsCursor(context: Context, date: Long, id: Long) {
        prefs(context).edit()
            .putLong(KEY_LAST_SMS_DATE, date)
            .putLong(KEY_LAST_SMS_ID, id)
            .apply()
    }

    fun getLastCallCursor(context: Context): Pair<Long, Long> {
        val sp = prefs(context)
        return Pair(sp.getLong(KEY_LAST_CALL_DATE, 0L), sp.getLong(KEY_LAST_CALL_ID, 0L))
    }

    fun setLastCallCursor(context: Context, date: Long, id: Long) {
        prefs(context).edit()
            .putLong(KEY_LAST_CALL_DATE, date)
            .putLong(KEY_LAST_CALL_ID, id)
            .apply()
    }

    fun getLastSyncTime(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SYNC_TIME, 0L)

    fun setLastSyncTime(context: Context, time: Long) {
        prefs(context).edit().putLong(KEY_LAST_SYNC_TIME, time).apply()
    }

    fun getLastSyncError(context: Context): String? =
        prefs(context).getString(KEY_LAST_SYNC_ERROR, null)

    fun setLastSyncError(context: Context, error: String?) {
        prefs(context).edit().putString(KEY_LAST_SYNC_ERROR, error).apply()
    }

    fun isFirstSyncCompleted(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FIRST_SYNC_COMPLETED, false)

    fun setFirstSyncCompleted(context: Context, completed: Boolean) {
        prefs(context).edit().putBoolean(KEY_FIRST_SYNC_COMPLETED, completed).apply()
    }

    fun resetCursors(context: Context) {
        prefs(context).edit().clear().apply()
        _progress.value = PhoneSyncProgress()
    }
}
