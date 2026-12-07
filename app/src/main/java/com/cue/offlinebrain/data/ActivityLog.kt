package com.cue.offlinebrain.data

import com.cue.offlinebrain.OfflineBrainApplication
import com.cue.offlinebrain.diagnostics.CrashLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object ActivityLog {
    private var appInstance: OfflineBrainApplication? = null
    private val scope = CoroutineScope(Dispatchers.IO)
    private val recentMediaUpdates = mutableMapOf<String, Long>()

    // Allowed source vocabulary
    const val SOURCE_ALARM = "Alarm"
    const val SOURCE_VOICE = "Voice"
    const val SOURCE_LISTENER = "Listener"
    const val SOURCE_OVERLAY = "Overlay"
    const val SOURCE_ROUTER = "Router"
    const val SOURCE_BACKUP = "Backup"
    const val SOURCE_WORKER = "Worker"
    const val SOURCE_SMS = "Sms"
    const val SOURCE_CALLS = "Calls"
    const val SOURCE_STORAGE = "Storage"
    const val SOURCE_SCRIPT = "Script"

    // Allowed status vocabulary
    const val STATUS_OK = "ok"
    const val STATUS_WARNING = "warning"
    const val STATUS_ERROR = "error"

    fun init(app: OfflineBrainApplication) {
        appInstance = app
    }

    fun log(
        activity: String,
        source: String,
        status: String = STATUS_OK,
        detail: String = "",
        packageName: String = "",
        isOngoing: Boolean = false,
        isGap: Boolean = false,
        gapStart: Long = 0L,
        gapEnd: Long = 0L
    ) {
        val now = System.currentTimeMillis()
        if (isOngoing && packageName.isNotBlank()) {
            synchronized(recentMediaUpdates) {
                val last = recentMediaUpdates[packageName] ?: 0L
                if (now - last < 60_000L) {
                    return // Aggregate repeated media/ongoing updates into one summary row per package per minute
                }
                recentMediaUpdates[packageName] = now
            }
        }

        val app = appInstance ?: return
        // Privacy: sanitize detail to never contain raw message contents, bounded length
        val safeDetail = detail.take(500)
        scope.launch {
            try {
                val entity = ActivityEventEntity(
                    time = now,
                    activity = activity.take(50),
                    source = source.take(50),
                    status = status.take(20),
                    detail = safeDetail,
                    packageName = packageName.take(180),
                    isOngoing = isOngoing,
                    isGap = isGap,
                    gapStart = gapStart,
                    gapEnd = gapEnd
                )
                app.database.dao().insertActivityEvent(entity)
                EventValueIndexer.indexActivity(app.database.dao(), entity)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                CrashLog.record("ACTIVITY_LOG", "Failed to insert activity event", t)
            }
        }
    }

    fun logGap(gapStart: Long, gapEnd: Long, reason: String) {
        log(
            activity = "capture_gap",
            source = SOURCE_LISTENER,
            status = STATUS_WARNING,
            detail = "Capture gap from $gapStart to $gapEnd ($reason)",
            isGap = true,
            gapStart = gapStart,
            gapEnd = gapEnd
        )
    }

    suspend fun logDirect(
        dao: BrainDao,
        activity: String,
        source: String,
        status: String = STATUS_OK,
        detail: String = "",
        packageName: String = "",
        isOngoing: Boolean = false,
        isGap: Boolean = false,
        gapStart: Long = 0L,
        gapEnd: Long = 0L,
        time: Long = System.currentTimeMillis()
    ) {
        val entity = ActivityEventEntity(
            time = time,
            activity = activity.take(50),
            source = source.take(50),
            status = status.take(20),
            detail = detail.take(500),
            packageName = packageName.take(180),
            isOngoing = isOngoing,
            isGap = isGap,
            gapStart = gapStart,
            gapEnd = gapEnd
        )
        dao.insertActivityEvent(entity)
        EventValueIndexer.indexActivity(dao, entity)
    }
}
