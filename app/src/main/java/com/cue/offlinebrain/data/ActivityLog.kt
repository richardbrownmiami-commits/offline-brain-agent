package com.cue.offlinebrain.data

import com.cue.offlinebrain.OfflineBrainApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object ActivityLog {
    private var appInstance: OfflineBrainApplication? = null
    private val scope = CoroutineScope(Dispatchers.IO)
    private val recentMediaUpdates = mutableMapOf<String, Long>()

    fun init(app: OfflineBrainApplication) {
        appInstance = app
    }

    fun log(
        activity: String,
        source: String,
        status: String,
        detail: String,
        packageName: String = "",
        isOngoing: Boolean = false,
        isGap: Boolean = false,
        gapStart: Long = 0L,
        gapEnd: Long = 0L
    ) {
        val now = System.currentTimeMillis()
        if (isOngoing && packageName.isNotBlank()) {
            val last = recentMediaUpdates[packageName] ?: 0L
            if (now - last < 60_000L) {
                return // Aggregate repeated media/ongoing updates into one summary row per package per minute
            }
            recentMediaUpdates[packageName] = now
        }

        val app = appInstance ?: return
        scope.launch {
            runCatching {
                app.database.dao().insertActivityEvent(
                    ActivityEventEntity(
                        time = now,
                        activity = activity,
                        source = source,
                        status = status,
                        detail = detail,
                        packageName = packageName,
                        isOngoing = isOngoing,
                        isGap = isGap,
                        gapStart = gapStart,
                        gapEnd = gapEnd
                    )
                )
            }
        }
    }
}
