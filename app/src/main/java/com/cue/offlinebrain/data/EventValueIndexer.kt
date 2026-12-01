package com.cue.offlinebrain.data

import android.content.Context
import com.cue.offlinebrain.notifications.PackageLabelResolver

object EventValueIndexer {
    suspend fun indexNotification(dao: BrainDao, context: Context, notification: NotificationEntity) {
        val appLabel = PackageLabelResolver.label(context, notification.packageName)
        if (appLabel.isNotBlank()) {
            dao.upsertEventValue("events", "app", appLabel, notification.postedAt)
        }
        if (notification.packageName.isNotBlank() && notification.packageName != appLabel) {
            dao.upsertEventValue("events", "app", notification.packageName, notification.postedAt)
        }
        if (notification.category.isNotBlank()) {
            dao.upsertEventValue("events", "source", notification.category, notification.postedAt)
        }
        if (notification.title.isNotBlank()) {
            dao.upsertEventValue("events", "sender", notification.title, notification.postedAt)
        }
    }

    suspend fun indexActivity(dao: BrainDao, event: ActivityEventEntity) {
        if (event.activity.isNotBlank()) {
            dao.upsertEventValue("app_activity", "activity", event.activity, event.time)
        }
        if (event.source.isNotBlank()) {
            dao.upsertEventValue("app_activity", "source", event.source, event.time)
        }
        if (event.status.isNotBlank()) {
            dao.upsertEventValue("app_activity", "status", event.status, event.time)
        }
        if (event.source in listOf("Alarm", "Voice", "Command")) {
            val app = event.packageName.ifBlank { "Offline Brain" }
            dao.upsertEventValue("events", "app", app, event.time)
            dao.upsertEventValue("events", "source", event.source, event.time)
            if (event.activity.isNotBlank()) {
                dao.upsertEventValue("events", "sender", event.activity, event.time)
            }
        }
    }

    suspend fun indexSms(dao: BrainDao, sms: PhoneSmsEntity) {
        dao.upsertEventValue("events", "app", "Messages", sms.date)
        dao.upsertEventValue("events", "source", "Messages/SMS", sms.date)
        val sender = sms.name.ifBlank { sms.address }
        if (sender.isNotBlank()) {
            dao.upsertEventValue("events", "sender", sender, sms.date)
        }
    }

    suspend fun indexCall(dao: BrainDao, call: PhoneCallEntity) {
        dao.upsertEventValue("events", "app", "Phone", call.date)
        dao.upsertEventValue("events", "source", "Calls", call.date)
        val sender = call.name.ifBlank { call.number }
        if (sender.isNotBlank()) {
            dao.upsertEventValue("events", "sender", sender, call.date)
        }
    }
}
