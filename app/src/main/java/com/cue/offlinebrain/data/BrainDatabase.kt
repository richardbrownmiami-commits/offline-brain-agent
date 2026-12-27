package com.cue.offlinebrain.data

import android.content.Context
import android.util.Base64
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.sqlcipher.database.SQLiteDatabase
import net.sqlcipher.database.SupportFactory
import java.security.SecureRandom

@Database(
    entities = [
        MessageEntity::class, AlarmEntity::class, NoteEntity::class, NotificationEntity::class, FaqEntity::class,
        AutomationRuleEntity::class, MacroEntity::class, ClipboardEntryEntity::class, WorkerCacheEntity::class,
        ActivityEventEntity::class, PhoneSmsEntity::class, PhoneCallEntity::class, EventValueEntity::class, AliasMapEntity::class, EventFtsEntity::class,
        AttentionItemEntity::class
    ],
    views = [
        EventView::class,
        AppActivityView::class
    ],
    version = 7,
    exportSchema = true
)
abstract class BrainDatabase : RoomDatabase() {
    abstract fun dao(): BrainDao
    abstract fun attentionDao(): AttentionDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `automation_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `triggerPhrase` TEXT NOT NULL, `actionText` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_rules_triggerPhrase` ON `automation_rules` (`triggerPhrase`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `macros` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `steps` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_macros_updatedAt` ON `macros` (`updatedAt`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `clipboard_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `text` TEXT NOT NULL, `copiedAt` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_clipboard_history_copiedAt` ON `clipboard_history` (`copiedAt`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `worker_cache` (`key` TEXT NOT NULL, `content` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notifications` ADD COLUMN `dedupeKey` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `notifications` ADD COLUMN `textHash` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `notifications` ADD COLUMN `category` TEXT NOT NULL DEFAULT 'Other'")
                db.execSQL("ALTER TABLE `notifications` ADD COLUMN `isOngoing` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `notifications` ADD COLUMN `groupName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `notifications` ADD COLUMN `isRead` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `notifications` SET `dedupeKey` = 'legacy-' || `id`, `textHash` = 'legacy-' || `id`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_category` ON `notifications` (`category`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_notifications_dedupeKey_textHash` ON `notifications` (`dedupeKey`, `textHash`)")
            }
        }

        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `replyJson` TEXT DEFAULT NULL")
                db.execSQL("""
                    UPDATE `notifications` SET `category` = 'Calls'
                    WHERE lower(`packageName`) IN (
                        'com.android.server.telecom', 'com.android.phone',
                        'com.android.incallui', 'com.android.dialer'
                    ) AND `category` IN ('System', 'Other')
                """.trimIndent())
                db.execSQL("""
                    UPDATE `notifications` SET `category` = 'System'
                    WHERE (lower(`packageName`) LIKE 'com.xiaomi.%' OR lower(`packageName`) LIKE 'com.miui.%')
                      AND `category` = 'Other'
                """.trimIndent())
            }
        }

        
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `activity_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `time` INTEGER NOT NULL,
                        `activity` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `detail` TEXT NOT NULL,
                        `packageName` TEXT NOT NULL DEFAULT '',
                        `isOngoing` INTEGER NOT NULL DEFAULT 0,
                        `isGap` INTEGER NOT NULL DEFAULT 0,
                        `gapStart` INTEGER NOT NULL DEFAULT 0,
                        `gapEnd` INTEGER NOT NULL DEFAULT 0,
                        `isUnread` INTEGER NOT NULL DEFAULT 1,
                        `deletedAt` INTEGER DEFAULT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_events_time` ON `activity_events` (`time`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_events_source` ON `activity_events` (`source`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_activity_events_status` ON `activity_events` (`status`)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `phone_sms` (
                        `id` INTEGER PRIMARY KEY NOT NULL,
                        `address` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `body` TEXT NOT NULL,
                        `date` INTEGER NOT NULL,
                        `type` INTEGER NOT NULL,
                        `isUnread` INTEGER NOT NULL DEFAULT 0,
                        `deletedAt` INTEGER DEFAULT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_phone_sms_date` ON `phone_sms` (`date`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_phone_sms_address` ON `phone_sms` (`address`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_phone_sms_name` ON `phone_sms` (`name`)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `phone_calls` (
                        `id` INTEGER PRIMARY KEY NOT NULL,
                        `number` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `date` INTEGER NOT NULL,
                        `type` INTEGER NOT NULL,
                        `duration` INTEGER NOT NULL,
                        `isUnread` INTEGER NOT NULL DEFAULT 0,
                        `deletedAt` INTEGER DEFAULT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_phone_calls_date` ON `phone_calls` (`date`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_phone_calls_number` ON `phone_calls` (`number`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_phone_calls_name` ON `phone_calls` (`name`)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `event_values` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `dataset` TEXT NOT NULL,
                        `column` TEXT NOT NULL,
                        `value` TEXT NOT NULL,
                        `count` INTEGER NOT NULL DEFAULT 1,
                        `lastSeen` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_event_values_dataset_column_value` ON `event_values` (`dataset`, `column`, `value`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_event_values_value` ON `event_values` (`value`)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `alias_map` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `alias` TEXT NOT NULL,
                        `canonical` TEXT NOT NULL,
                        `category` TEXT NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_alias_map_alias_category` ON `alias_map` (`alias`, `category`)")

                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `events_fts` USING FTS4(`data` TEXT NOT NULL, `detail` TEXT NOT NULL)")

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `trg_notifications_fts_insert` AFTER INSERT ON `notifications`
                    BEGIN
                        INSERT INTO `events_fts` (rowid, data, detail) VALUES (new.id, new.text, new.title);
                    END;
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `trg_notifications_fts_delete` AFTER DELETE ON `notifications`
                    BEGIN
                        DELETE FROM `events_fts` WHERE rowid = old.id;
                    END;
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `trg_notifications_event_values_insert` AFTER INSERT ON `notifications`
                    BEGIN
                        INSERT INTO `event_values` (`dataset`, `column`, `value`, `count`, `lastSeen`)
                        VALUES ('events', 'source', new.category, 1, new.postedAt)
                        ON CONFLICT(`dataset`, `column`, `value`) DO UPDATE SET `count` = `count` + 1, `lastSeen` = new.postedAt;

                        INSERT INTO `event_values` (`dataset`, `column`, `value`, `count`, `lastSeen`)
                        VALUES ('events', 'app', new.packageName, 1, new.postedAt)
                        ON CONFLICT(`dataset`, `column`, `value`) DO UPDATE SET `count` = `count` + 1, `lastSeen` = new.postedAt;

                        INSERT INTO `event_values` (`dataset`, `column`, `value`, `count`, `lastSeen`)
                        VALUES ('events', 'sender', new.title, 1, new.postedAt)
                        ON CONFLICT(`dataset`, `column`, `value`) DO UPDATE SET `count` = `count` + 1, `lastSeen` = new.postedAt;
                    END;
                """.trimIndent())

                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS `trg_activity_events_event_values_insert` AFTER INSERT ON `activity_events`
                    BEGIN
                        INSERT INTO `event_values` (`dataset`, `column`, `value`, `count`, `lastSeen`)
                        VALUES ('app_activity', 'activity', new.activity, 1, new.time)
                        ON CONFLICT(`dataset`, `column`, `value`) DO UPDATE SET `count` = `count` + 1, `lastSeen` = new.time;

                        INSERT INTO `event_values` (`dataset`, `column`, `value`, `count`, `lastSeen`)
                        VALUES ('app_activity', 'source', new.source, 1, new.time)
                        ON CONFLICT(`dataset`, `column`, `value`) DO UPDATE SET `count` = `count` + 1, `lastSeen` = new.time;

                        INSERT INTO `event_values` (`dataset`, `column`, `value`, `count`, `lastSeen`)
                        VALUES ('app_activity', 'status', new.status, 1, new.time)
                        ON CONFLICT(`dataset`, `column`, `value`) DO UPDATE SET `count` = `count` + 1, `lastSeen` = new.time;
                    END;
                """.trimIndent())

                db.execSQL("""
                    INSERT OR IGNORE INTO `alias_map` (`alias`, `canonical`, `category`) VALUES
                    ('texts', 'Messages/SMS', 'source'),
                    ('text', 'Messages/SMS', 'source'),
                    ('sms', 'Messages/SMS', 'source'),
                    ('calls', 'Calls', 'source'),
                    ('call', 'Calls', 'source'),
                    ('missed', 'Calls', 'source'),
                    ('whatsapp', 'com.whatsapp', 'app'),
                    ('telegram', 'org.telegram.messenger', 'app'),
                    ('messages', 'com.google.android.apps.messages', 'app'),
                    ('gmail', 'com.google.android.gm', 'app');
                """.trimIndent())

                db.execSQL("""
                    CREATE VIEW IF NOT EXISTS `events` AS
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
                """.trimIndent())

                db.execSQL("""
                    CREATE VIEW IF NOT EXISTS `app_activity` AS
                    SELECT
                        time AS time,
                        activity AS activity,
                        source AS source,
                        status AS status,
                        detail AS detail
                    FROM activity_events
                    WHERE deletedAt IS NULL
                """.trimIndent())
            }
        }

        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE `notifications_v5` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `packageName` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `text` TEXT NOT NULL,
                        `postedAt` INTEGER NOT NULL,
                        `dedupeKey` TEXT NOT NULL DEFAULT '',
                        `textHash` TEXT NOT NULL DEFAULT '',
                        `category` TEXT NOT NULL DEFAULT 'Other',
                        `isOngoing` INTEGER NOT NULL DEFAULT 0,
                        `groupName` TEXT NOT NULL DEFAULT '',
                        `isUnread` INTEGER NOT NULL DEFAULT 1,
                        `readAt` INTEGER DEFAULT NULL,
                        `deletedAt` INTEGER DEFAULT NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO `notifications_v5`
                        (`id`, `packageName`, `title`, `text`, `postedAt`, `dedupeKey`, `textHash`, `category`, `isOngoing`, `groupName`, `isUnread`, `readAt`, `deletedAt`)
                    SELECT `id`, `packageName`, `title`, `text`, `postedAt`, `dedupeKey`, `textHash`, `category`, `isOngoing`, `groupName`, 0, `postedAt`, NULL
                    FROM `notifications`
                """.trimIndent())
                db.execSQL("DROP TABLE `notifications`")
                db.execSQL("ALTER TABLE `notifications_v5` RENAME TO `notifications`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_postedAt` ON `notifications` (`postedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_packageName` ON `notifications` (`packageName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_category` ON `notifications` (`category`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_notifications_dedupeKey_textHash` ON `notifications` (`dedupeKey`, `textHash`)")
            }
        }

        /** Adds the "Needs attention" table. Additive only: no existing table or row changes. */
        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `attention_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `sourceType` TEXT NOT NULL,
                        `sourceKey` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `preview` TEXT NOT NULL,
                        `sender` TEXT NOT NULL,
                        `address` TEXT NOT NULL,
                        `matchedWords` TEXT NOT NULL,
                        `amount` TEXT NOT NULL,
                        `payUrl` TEXT NOT NULL,
                        `textKey` TEXT NOT NULL,
                        `dueAt` INTEGER,
                        `eventAt` INTEGER NOT NULL,
                        `promptAt` INTEGER NOT NULL,
                        `alarmId` INTEGER,
                        `repeatCount` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `resolvedAt` INTEGER,
                        `notifiedAt` INTEGER
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_attention_items_sourceKey` ON `attention_items` (`sourceKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_attention_items_status` ON `attention_items` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_attention_items_promptAt` ON `attention_items` (`promptAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_attention_items_textKey` ON `attention_items` (`textKey`)")
            }
        }

        @Volatile private var instance: BrainDatabase? = null
        fun get(context: Context): BrainDatabase = instance ?: synchronized(this) {
            instance ?: build(context.applicationContext).also { instance = it }
        }

        private fun build(context: Context): BrainDatabase {
            SQLiteDatabase.loadLibs(context)
            val savedPassphrase = KeystoreSecretStore.get(context, "sqlcipher_passphrase")
                ?: KeystoreSecretStore.migrateLegacy(context, "brain_db_key", "passphrase", "sqlcipher_passphrase")
            val passphrase = savedPassphrase ?: Base64.encodeToString(ByteArray(32).also(SecureRandom()::nextBytes), Base64.NO_WRAP)
                .also { KeystoreSecretStore.put(context, "sqlcipher_passphrase", it) }
            val factory = SupportFactory(passphrase.toByteArray(Charsets.UTF_8))
            return Room.databaseBuilder(context, BrainDatabase::class.java, "offline_brain.db")
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_1_2)
                .addMigrations(MIGRATION_2_3)
                .addMigrations(MIGRATION_3_4)
                .addMigrations(MIGRATION_4_5)
                .addMigrations(MIGRATION_5_6)
                .addMigrations(MIGRATION_6_7)
                .fallbackToDestructiveMigration(false)
                .build()
        }
    }
}
