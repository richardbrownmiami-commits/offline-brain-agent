package com.cue.offlinebrain.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * One "Needs attention" item: a bill/action candidate from an SMS or notification, a missed call from a
 * saved contact, or a reminder/alarm to confirm. It points at its source by [sourceKey] (for example
 * "sms:123") and keeps only a short [preview], so it stays understandable if the source is removed.
 * Items are never deleted automatically; Done and Dismiss only change [status].
 */
@Entity(
    tableName = "attention_items",
    indices = [Index(value = ["sourceKey"], unique = true), Index("status"), Index("promptAt"), Index("textKey")]
)
data class AttentionItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val status: String,
    val sourceType: String,
    val sourceKey: String,
    val title: String,
    val preview: String = "",
    val sender: String = "",
    val address: String = "",
    val matchedWords: String = "",
    val amount: String = "",
    val payUrl: String = "",
    val textKey: String = "",
    val dueAt: Long? = null,
    val eventAt: Long,
    val promptAt: Long,
    val alarmId: Long? = null,
    val repeatCount: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val resolvedAt: Long? = null,
    val notifiedAt: Long? = null
)

@Dao
interface AttentionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(item: AttentionItemEntity): Long
    @Update suspend fun update(item: AttentionItemEntity)
    @Query("SELECT * FROM attention_items WHERE id = :id LIMIT 1") suspend fun get(id: Long): AttentionItemEntity?
    @Query("SELECT * FROM attention_items WHERE status IN ('REVIEW','PENDING','WAITING','SNOOZED') ORDER BY promptAt DESC LIMIT 200")
    suspend fun openItems(): List<AttentionItemEntity>
    @Query("SELECT * FROM attention_items ORDER BY CASE WHEN status IN ('REVIEW','PENDING','WAITING','SNOOZED') THEN 0 ELSE 1 END, COALESCE(resolvedAt, promptAt) DESC LIMIT 400")
    fun observeAll(): Flow<List<AttentionItemEntity>>
    @Query("SELECT COUNT(*) FROM attention_items WHERE textKey = :key AND textKey != '' AND eventAt BETWEEN :from AND :to")
    suspend fun countSameText(key: String, from: Long, to: Long): Int
    @Query("SELECT * FROM attention_items WHERE kind IN ('REMINDER','ALARM') AND title = :title AND status IN ('WAITING','SNOOZED') AND eventAt >= :since ORDER BY eventAt DESC LIMIT 1")
    suspend fun openScheduledByTitle(title: String, since: Long): AttentionItemEntity?
    @Query("SELECT * FROM attention_items WHERE kind = 'MISSED_CALL' AND address = :address AND status IN ('WAITING','SNOOZED') ORDER BY eventAt DESC LIMIT 1")
    suspend fun openMissedCall(address: String): AttentionItemEntity?
    @Query("SELECT * FROM attention_items WHERE status IN ('REVIEW','WAITING','SNOOZED') AND promptAt <= :now AND notifiedAt IS NULL ORDER BY promptAt LIMIT 50")
    suspend fun dueUnnotified(now: Long): List<AttentionItemEntity>
    @Query("UPDATE attention_items SET notifiedAt = :now WHERE id IN (:ids)") suspend fun markNotified(ids: List<Long>, now: Long)

    // Fixed read-only lookups into the saved phone data (no free-form SQL).
    @Query("SELECT * FROM phone_sms WHERE deletedAt IS NULL AND type = 1 AND date >= :after ORDER BY date, id LIMIT :limit")
    suspend fun inboxSmsFrom(after: Long, limit: Int): List<PhoneSmsEntity>
    @Query("SELECT * FROM notifications WHERE deletedAt IS NULL AND id > :afterId ORDER BY id LIMIT :limit")
    suspend fun notificationsAfterId(afterId: Long, limit: Int): List<NotificationEntity>
    @Query("SELECT * FROM phone_calls WHERE deletedAt IS NULL AND date >= :after ORDER BY date, id LIMIT :limit")
    suspend fun callsFrom(after: Long, limit: Int): List<PhoneCallEntity>
    @Query("SELECT COUNT(*) FROM phone_calls WHERE deletedAt IS NULL AND number = :number AND date > :after AND (type = 2 OR (type = 1 AND duration > 0))")
    suspend fun spokeSince(number: String, after: Long): Int
    @Query("SELECT * FROM alarms WHERE enabled = 1 AND cron IS NULL AND triggerAt BETWEEN :from AND :to ORDER BY triggerAt LIMIT 100")
    suspend fun missedOneTimeAlarms(from: Long, to: Long): List<AlarmEntity>
}
