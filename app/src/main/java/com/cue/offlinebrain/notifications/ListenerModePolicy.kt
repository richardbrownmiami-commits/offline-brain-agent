package com.cue.offlinebrain.notifications

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.cue.offlinebrain.data.ActivityLog
import com.cue.offlinebrain.diagnostics.CrashLog

enum class ListenerMode(val storageValue: String, val label: String) {
    ALWAYS_CONNECTED("always", "Always connected"),
    ON_DEMAND("on_demand", "On-demand");

    companion object {
        fun parse(value: String?): ListenerMode = entries.firstOrNull { it.storageValue == value } ?: ALWAYS_CONNECTED
    }
}

/** Pure policy: the user's choice, then the battery-saver fallback (switch or battery below 15 percent). */
object ListenerModePolicy {
    const val LOW_BATTERY_PERCENT = 15

    data class Effective(val mode: ListenerMode, val reason: String)

    fun effective(userMode: ListenerMode, batteryPercent: Int?, batterySaverSwitch: Boolean): Effective = when {
        userMode == ListenerMode.ON_DEMAND -> Effective(ListenerMode.ON_DEMAND, "user setting")
        batterySaverSwitch -> Effective(ListenerMode.ON_DEMAND, "battery-saver switch")
        batteryPercent != null && batteryPercent in 0 until LOW_BATTERY_PERCENT ->
            Effective(ListenerMode.ON_DEMAND, "battery below $LOW_BATTERY_PERCENT%")
        else -> Effective(ListenerMode.ALWAYS_CONNECTED, "user setting")
    }

    /** "2h 13m", "45s" — used in ActivityLog uptime and gap rows. */
    fun formatDuration(millis: Long): String {
        val totalSeconds = (millis.coerceAtLeast(0L) / 1000L)
        val days = totalSeconds / 86_400L
        val hours = (totalSeconds % 86_400L) / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }
}

/** Android side of the listener mode: mirrors settings into SharedPreferences so the service can read them synchronously. */
object ListenerModeState {
    private const val PREFS = "listener_mode"
    private const val KEY_MODE = "mode"
    private const val KEY_SAVER = "battery_saver_switch"
    private const val KEY_LAST_EFFECTIVE = "last_effective"

    fun saveUserChoice(context: Context, mode: ListenerMode, batterySaverSwitch: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, mode.storageValue)
            .putBoolean(KEY_SAVER, batterySaverSwitch)
            .apply()
        effective(context)
    }

    fun userMode(context: Context): ListenerMode = ListenerMode.parse(
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null)
    )

    fun batteryPercent(context: Context): Int? = try {
        val intent: Intent? = context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level >= 0 && scale > 0) (level * 100) / scale else null
    } catch (error: Exception) {
        CrashLog.record("NOTIFICATIONS", "battery level unavailable for listener mode", error)
        null
    }

    /** Computes the effective mode and logs a change of mode or reason to ActivityLog. */
    fun effective(context: Context): ListenerModePolicy.Effective {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val result = ListenerModePolicy.effective(userMode(context), batteryPercent(context), prefs.getBoolean(KEY_SAVER, false))
        val key = "${result.mode.storageValue}|${result.reason}"
        if (prefs.getString(KEY_LAST_EFFECTIVE, null) != key) {
            prefs.edit().putString(KEY_LAST_EFFECTIVE, key).apply()
            ActivityLog.log("listener_mode_changed", ActivityLog.SOURCE_LISTENER, ActivityLog.STATUS_OK,
                "Notification capture: ${result.mode.label} (${result.reason})")
        }
        return result
    }

    fun alwaysConnected(context: Context): Boolean = effective(context).mode == ListenerMode.ALWAYS_CONNECTED
}
