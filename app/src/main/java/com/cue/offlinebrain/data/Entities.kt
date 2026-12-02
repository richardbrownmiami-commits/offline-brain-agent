package com.cue.offlinebrain.data

import androidx.room.ColumnInfo
import androidx.room.DatabaseView
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "messages", indices = [Index("timestamp")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "NULL") val replyJson: String? = null
)

@Entity(tableName = "alarms")
data class AlarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val triggerAt: Long,
    val cron: String? = null,
    val enabled: Boolean = true
)

@Entity(tableName = "notes", indices = [Index("updatedAt")])
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val done: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "notifications", indices = [Index("postedAt"), Index("packageName"), Index("category"), Index(value = ["dedupeKey", "textHash"], unique = true)])
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val title: String,
    val text: String,
    val postedAt: Long,
    @ColumnInfo(defaultValue = "''") val dedupeKey: String = "",
    @ColumnInfo(defaultValue = "''") val textHash: String = "",
    @ColumnInfo(defaultValue = "'Other'") val category: String = "Other",
    @ColumnInfo(defaultValue = "0") val isOngoing: Boolean = false,
    @ColumnInfo(defaultValue = "''") val groupName: String = "",
    @ColumnInfo(defaultValue = "1") val isUnread: Boolean = true,
    @ColumnInfo(defaultValue = "NULL") val readAt: Long? = null,
    @ColumnInfo(defaultValue = "NULL") val deletedAt: Long? = null
)

data class NotificationCategoryCount(val category: String, val count: Int)

@Fts4
@Entity(tableName = "faqs")
data class FaqEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int = 0,
    val question: String,
    val answer: String,
    val phrases: String = ""
)

@Entity(tableName = "automation_rules", indices = [Index("triggerPhrase")])
data class AutomationRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val triggerPhrase: String,
    val actionText: String,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "macros", indices = [Index("updatedAt")])
data class MacroEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** One explicitly entered, user-reviewable command per line. */
    val steps: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "clipboard_history", indices = [Index("copiedAt")])
data class ClipboardEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val copiedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "worker_cache")
data class WorkerCacheEntity(
    @PrimaryKey val key: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)


@Entity(
    tableName = "activity_events",
    indices = [Index("time"), Index("source"), Index("status")]
)
data class ActivityEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long,
    val activity: String,
    val source: String,
    val status: String,
    val detail: String,
    @ColumnInfo(defaultValue = "''") val packageName: String = "",
    @ColumnInfo(defaultValue = "0") val isOngoing: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isGap: Boolean = false,
    @ColumnInfo(defaultValue = "0") val gapStart: Long = 0L,
    @ColumnInfo(defaultValue = "0") val gapEnd: Long = 0L,
    @ColumnInfo(defaultValue = "1") val isUnread: Boolean = true,
    @ColumnInfo(defaultValue = "NULL") val deletedAt: Long? = null
)

@Entity(
    tableName = "phone_sms",
    indices = [Index("date"), Index("address"), Index("name")]
)
data class PhoneSmsEntity(
    @PrimaryKey val id: Long,
    val address: String,
    val name: String,
    val body: String,
    val date: Long,
    val type: Int,
    @ColumnInfo(defaultValue = "0") val isUnread: Boolean = false,
    @ColumnInfo(defaultValue = "NULL") val deletedAt: Long? = null
) {
    val namespacedId: String get() = "sms:$id"

    companion object {
        fun namespaceId(id: Long): String = "sms:$id"
    }
}

@Entity(
    tableName = "phone_calls",
    indices = [Index("date"), Index("number"), Index("name")]
)
data class PhoneCallEntity(
    @PrimaryKey val id: Long,
    val number: String,
    val name: String,
    val date: Long,
    val type: Int,
    val duration: Long,
    @ColumnInfo(defaultValue = "0") val isUnread: Boolean = false,
    @ColumnInfo(defaultValue = "NULL") val deletedAt: Long? = null
) {
    val namespacedId: String get() = "call:$id"

    companion object {
        fun namespaceId(id: Long): String = "call:$id"
    }
}

@Entity(
    tableName = "event_values",
    indices = [
        Index(value = ["dataset", "column", "value"], unique = true),
        Index("value")
    ]
)
data class EventValueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dataset: String,
    @ColumnInfo(name = "column") val column: String,
    val value: String,
    @ColumnInfo(defaultValue = "1") val count: Int = 1,
    @ColumnInfo(defaultValue = "0") val lastSeen: Long = 0L
)

@Entity(
    tableName = "alias_map",
    indices = [
        Index(value = ["alias", "category"], unique = true)
    ]
)
data class AliasMapEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val alias: String,
    val canonical: String,
    val category: String
)


@Fts4
@Entity(tableName = "events_fts")
data class EventFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int = 0,
    val data: String = "",
    val detail: String = ""
)

@DatabaseView(
    viewName = "events",
    value = """
        SELECT
            postedAt AS time,
            COALESCE((SELECT canonical FROM alias_map WHERE category = 'app' AND alias = notifications.packageName LIMIT 1), notifications.packageName) AS app,
            category AS source,
            text AS data,
            title AS sender
        FROM notifications
        WHERE deletedAt IS NULL
          AND NOT (
              (notifications.category IN ('Messages/SMS', 'Messages (SMS)', 'Messages') OR notifications.packageName IN ('com.google.android.apps.messaging', 'com.google.android.apps.messages', 'com.android.mms', 'com.samsung.android.messaging'))
              AND EXISTS (
                  SELECT 1 FROM phone_sms
                  WHERE phone_sms.deletedAt IS NULL
                    AND abs(phone_sms.date - notifications.postedAt) <= 120000
                    AND phone_sms.body = notifications.text
                    AND (
                        phone_sms.name = notifications.title
                        OR phone_sms.address = notifications.title
                        OR notifications.title LIKE '%' || phone_sms.address || '%'
                        OR phone_sms.address LIKE '%' || notifications.title || '%'
                    )
              )
          )
        UNION ALL
        SELECT
            date AS time,
            'Messages' AS app,
            'Messages/SMS' AS source,
            body AS data,
            CASE WHEN name IS NOT NULL AND name != '' THEN name ELSE address END AS sender
        FROM phone_sms
        WHERE deletedAt IS NULL
        UNION ALL
        SELECT
            date AS time,
            'Phone' AS app,
            'Calls' AS source,
            CASE WHEN duration > 0 THEN 'duration=' || duration || 's' ELSE type END AS data,
            CASE WHEN name IS NOT NULL AND name != '' THEN name ELSE number END AS sender
        FROM phone_calls
        WHERE deletedAt IS NULL
        UNION ALL
        SELECT
            time AS time,
            CASE
                WHEN packageName IS NOT NULL AND packageName != '' THEN
                    COALESCE((SELECT canonical FROM alias_map WHERE category = 'app' AND alias = activity_events.packageName LIMIT 1), packageName)
                ELSE 'Offline Brain'
            END AS app,
            source AS source,
            detail AS data,
            activity AS sender
        FROM activity_events
        WHERE deletedAt IS NULL AND source IN ('Alarm', 'Voice', 'Command')
    """
)
data class EventView(
    val time: Long,
    val app: String,
    val source: String,
    val data: String,
    val sender: String
)

@DatabaseView(
    viewName = "app_activity",
    value = """
        SELECT
            time AS time,
            activity AS activity,
            source AS source,
            status AS status,
            detail AS detail
        FROM activity_events
        WHERE deletedAt IS NULL
    """
)
data class AppActivityView(
    val time: Long,
    val activity: String,
    val source: String,
    val status: String,
    val detail: String
)
