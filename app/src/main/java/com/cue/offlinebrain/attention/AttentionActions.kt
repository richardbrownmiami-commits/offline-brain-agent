package com.cue.offlinebrain.attention

import android.content.Context
import com.cue.offlinebrain.OfflineBrainApplication
import com.cue.offlinebrain.alarm.AlarmScheduler
import com.cue.offlinebrain.data.AlarmEntity
import com.cue.offlinebrain.data.AttentionItemEntity
import com.cue.offlinebrain.diagnostics.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Button actions on the Needs attention page. Nothing is deleted; each action only changes the status. */
class AttentionActions(private val context: Context) {
    private val app get() = context.applicationContext as OfflineBrainApplication
    private val dao get() = app.database.attentionDao()

    /** Approve a bill/action candidate: it becomes a to-do that stays until you mark it done. */
    suspend fun approve(item: AttentionItemEntity) = set(item, AttentionStatus.PENDING, resolved = false)
    suspend fun dismiss(item: AttentionItemEntity) = finish(item, AttentionStatus.DISMISSED)
    suspend fun done(item: AttentionItemEntity) = finish(item, AttentionStatus.DONE)

    /** Later: ask again in one hour. */
    suspend fun later(item: AttentionItemEntity, now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        dao.update(item.copy(status = AttentionStatus.SNOOZED, promptAt = now + AttentionRules.LATER_MS, notifiedAt = null, updatedAt = now))
    }

    /** Not done: sets a new reminder at [newTime] (chosen and confirmed by you). Returns an error message or null. */
    suspend fun reschedule(item: AttentionItemEntity, newTime: Long): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (newTime <= now) return@withContext "Choose a time in the future."
        val label = "Reminder: ${item.title}".take(180)
        val id = app.database.dao().addAlarm(AlarmEntity(label = label, triggerAt = newTime))
        if (!AlarmScheduler.schedule(context, AlarmEntity(id = id, label = label, triggerAt = newTime))) {
            app.database.dao().deleteAlarm(id)
            return@withContext "Android did not accept the new reminder. Check exact-alarm access in Settings → Permissions."
        }
        retireMissedAlarm(item)
        dao.update(item.copy(status = AttentionStatus.RESCHEDULED, resolvedAt = now, updatedAt = now, preview = "New reminder set"))
        CrashLog.record("ATTENTION", "item ${item.id} rescheduled as alarm $id")
        null
    }

    private suspend fun finish(item: AttentionItemEntity, status: String) = withContext(Dispatchers.IO) {
        retireMissedAlarm(item)
        set(item, status, resolved = true)
    }

    private suspend fun set(item: AttentionItemEntity, status: String, resolved: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.update(item.copy(status = status, resolvedAt = if (resolved) now else null, updatedAt = now))
    }

    /** A one-time alarm that never rang (phone was off) is switched off once you answer, so it is not asked again. */
    private suspend fun retireMissedAlarm(item: AttentionItemEntity) {
        val id = item.alarmId ?: return
        val alarm = app.database.dao().getAlarm(id) ?: return
        if (alarm.cron == null && alarm.enabled && alarm.triggerAt < System.currentTimeMillis()) {
            app.database.dao().disableAlarm(id)
        }
    }
}
