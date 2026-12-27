package com.cue.offlinebrain.attention

import android.content.Context
import com.cue.offlinebrain.OfflineBrainApplication
import com.cue.offlinebrain.data.AlarmEntity
import com.cue.offlinebrain.data.AttentionDao
import com.cue.offlinebrain.data.AttentionItemEntity
import com.cue.offlinebrain.data.PhoneCallEntity
import com.cue.offlinebrain.data.PhoneSmsEntity
import com.cue.offlinebrain.diagnostics.CrashLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Looks through newly saved SMS, notifications and calls, plus reminders/alarms, and adds
 * "Needs attention" items. Runs when the app opens, after a phone-data sync and every 15 minutes
 * (alarm safety check). Everything stays on the phone; no AI and no network.
 */
object AttentionScanner {
    private const val PREFS = "attention_scan"
    private const val BATCH = 100
    private const val MAX_BATCHES = 20
    private val lock = Mutex()
    private val skippedNotificationCategories = setOf("Calls", "Music and media", "Games", "System")
    private val chatCategories = setOf("Chat", "Social")

    suspend fun run(context: Context, postNotification: Boolean = !AttentionNotifier.appVisible, now: Long = System.currentTimeMillis()) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                try {
                    val app = context.applicationContext as? OfflineBrainApplication ?: return@withLock
                    val dao = app.database.attentionDao()
                    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    var floor = prefs.getLong("floor", 0L)
                    if (floor == 0L) {
                        floor = now - AttentionRules.FIRST_SCAN_LOOKBACK_MS
                        prefs.edit().putLong("floor", floor).apply()
                    }
                    scanSms(dao, prefs, floor)
                    scanNotifications(context, dao, prefs, floor)
                    scanCalls(dao, prefs, floor, now)
                    scanAlarmsThatDidNotRing(dao, floor, now)
                    AttentionNotifier.handleDue(context, dao, now, postNotification)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    CrashLog.record("ATTENTION", "attention scan failed", error)
                }
            }
        }
    }

    private suspend fun scanSms(dao: AttentionDao, prefs: android.content.SharedPreferences, floor: Long) {
        var cursor = maxOf(prefs.getLong("sms", floor), floor)
        repeat(MAX_BATCHES) {
            val rows = dao.inboxSmsFrom(cursor, BATCH)
            rows.forEach { sms ->
                recordMessage(dao, "sms", PhoneSmsEntity.namespaceId(sms.id), sms.name.ifBlank { sms.address }, sms.address, "", sms.body, sms.date, billsOnly = false)
            }
            if (rows.isEmpty()) return
            val last = rows.last().date
            if (last == cursor && rows.size < BATCH) return
            cursor = last
            prefs.edit().putLong("sms", cursor).apply()
            if (rows.size < BATCH) return
        }
    }

    private suspend fun scanNotifications(context: Context, dao: AttentionDao, prefs: android.content.SharedPreferences, floor: Long) {
        var cursor = prefs.getLong("notification_id", 0L)
        repeat(MAX_BATCHES) {
            val rows = dao.notificationsAfterId(cursor, BATCH)
            if (rows.isEmpty()) return
            rows.forEach { n ->
                if (n.postedAt < floor || n.isOngoing || n.packageName == context.packageName) return@forEach
                if (n.category in skippedNotificationCategories) return@forEach
                recordMessage(dao, "notification", "notification:${n.id}", n.title.ifBlank { n.packageName }, n.packageName, n.title, n.text, n.postedAt, billsOnly = n.category in chatCategories)
            }
            cursor = rows.last().id
            prefs.edit().putLong("notification_id", cursor).apply()
            if (rows.size < BATCH) return
        }
    }

    private suspend fun recordMessage(
        dao: AttentionDao, sourceType: String, sourceKey: String, sender: String, address: String,
        title: String, body: String, at: Long, billsOnly: Boolean
    ) {
        val found = AttentionClassifier.detect(title, body, at, billsOnly) ?: return
        val key = AttentionRules.textKey(body.ifBlank { title })
        // The same text saved as an SMS and as its notification counts once.
        if (key.isNotBlank() && dao.countSameText(key, at - AttentionRules.DUPLICATE_WINDOW_MS, at + AttentionRules.DUPLICATE_WINDOW_MS) > 0) return
        dao.insert(
            AttentionItemEntity(
                kind = found.kind.name, status = AttentionStatus.REVIEW, sourceType = sourceType, sourceKey = sourceKey,
                title = found.title, preview = AttentionRules.preview(body.ifBlank { title }), sender = sender.take(120),
                address = address.take(120), matchedWords = found.matched.take(5).joinToString(", "), amount = found.amount,
                payUrl = found.payUrl, textKey = key, dueAt = found.dueAt, eventAt = at, promptAt = at
            )
        )
    }

    private suspend fun scanCalls(dao: AttentionDao, prefs: android.content.SharedPreferences, floor: Long, now: Long) {
        var cursor = maxOf(prefs.getLong("calls", floor), floor)
        repeat(MAX_BATCHES) {
            val rows = dao.callsFrom(cursor, BATCH)
            rows.forEach { call -> recordMissedCall(dao, call, now) }
            if (rows.isEmpty()) return
            val last = rows.last().date
            if (last == cursor && rows.size < BATCH) return
            cursor = last
            prefs.edit().putLong("calls", cursor).apply()
            if (rows.size < BATCH) return
        }
    }

    private suspend fun recordMissedCall(dao: AttentionDao, call: PhoneCallEntity, now: Long) {
        if (!AttentionRules.isMissedCallFromContact(call.type, call.name, call.number)) return
        // Already called them back, or they called again and you answered: nothing to ask.
        if (dao.spokeSince(call.number, call.date) > 0) return
        val sourceKey = PhoneCallEntity.namespaceId(call.id)
        val open = dao.openMissedCall(call.number)
        if (open != null) {
            if (open.sourceKey == sourceKey || call.date <= open.eventAt) return
            val count = open.repeatCount + 1
            dao.update(open.copy(eventAt = call.date, promptAt = call.date, repeatCount = count, preview = "$count missed calls", updatedAt = now, notifiedAt = null))
            return
        }
        dao.insert(
            AttentionItemEntity(
                kind = AttentionKind.MISSED_CALL.name, status = AttentionStatus.WAITING, sourceType = "call", sourceKey = sourceKey,
                title = "Missed call from ${call.name.trim()}", preview = "Missed call", sender = call.name.trim().take(120),
                address = call.number.take(60), eventAt = call.date, promptAt = call.date
            )
        )
    }

    /** One-time alarms whose time passed more than 2 hours ago but which never rang (phone off, app stopped). */
    private suspend fun scanAlarmsThatDidNotRing(dao: AttentionDao, floor: Long, now: Long) {
        dao.missedOneTimeAlarms(floor, now - AttentionRules.GRACE_MS).forEach { alarm ->
            val kind = AttentionRules.scheduledKind(alarm.label) ?: return@forEach
            dao.insert(scheduledItem(alarm, kind, alarm.triggerAt, "It did not ring — the phone may have been off."))
        }
    }

    /** Called when an alarm or reminder rings: ask about it two hours later. */
    suspend fun recordAlarmRang(context: Context, alarm: AlarmEntity, rangAt: Long = System.currentTimeMillis()) {
        try {
            val kind = AttentionRules.scheduledKind(alarm.label) ?: return
            val app = context.applicationContext as? OfflineBrainApplication ?: return
            val dao = app.database.attentionDao()
            val title = AttentionRules.scheduledTitle(alarm.label)
            // A snoozed alarm rings again with the same name: keep one question, moved to the latest ring.
            val open = dao.openScheduledByTitle(title, rangAt - AttentionRules.SAME_SCHEDULE_WINDOW_MS)
            if (open != null) {
                dao.update(open.copy(eventAt = rangAt, promptAt = rangAt + AttentionRules.GRACE_MS, status = AttentionStatus.WAITING, notifiedAt = null, updatedAt = rangAt))
                return
            }
            dao.insert(scheduledItem(alarm, kind, rangAt, "Rang at its time."))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            CrashLog.record("ATTENTION", "could not record alarm for follow-up", error)
        }
    }

    private fun scheduledItem(alarm: AlarmEntity, kind: AttentionKind, at: Long, note: String) = AttentionItemEntity(
        kind = kind.name, status = AttentionStatus.WAITING, sourceType = "alarm",
        sourceKey = "alarm:${alarm.id}@${alarm.triggerAt}", title = AttentionRules.scheduledTitle(alarm.label),
        preview = note, eventAt = at, promptAt = at + AttentionRules.GRACE_MS, alarmId = alarm.id
    )
}
