package com.cue.offlinebrain.data

import com.cue.offlinebrain.testdb.SqliteTestDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs the real MIGRATION_6_7 on a real SQLite database built from the version 6 schema. */
class MigrationSixToSevenTest {
    private val expectedColumns = listOf(
        "id", "kind", "status", "sourceType", "sourceKey", "title", "preview", "sender", "address", "matchedWords",
        "amount", "payUrl", "textKey", "dueAt", "eventAt", "promptAt", "alarmId", "repeatCount", "createdAt",
        "updatedAt", "resolvedAt", "notifiedAt"
    )

    @Test fun addsAttentionTableAndKeepsExistingRows() {
        SqliteTestDb.createV6().use { db ->
            db.exec("INSERT INTO messages (role, text, timestamp) VALUES ('user', 'keep me', 1)")
            db.exec("INSERT INTO notes (text, done, updatedAt) VALUES ('my note', 0, 1)")
            BrainDatabase.MIGRATION_6_7.migrate(db.supportDb())
            assertTrue("attention_items" in db.tableNames())
            assertEquals(expectedColumns, db.columnsOf("attention_items"))
            assertEquals(1L, db.long("SELECT COUNT(*) FROM messages"))
            assertEquals(1L, db.long("SELECT COUNT(*) FROM notes"))
            val indexes = db.rows("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'attention_items'").rows.map { it[0] as String }.toSet()
            assertTrue(indexes.containsAll(setOf(
                "index_attention_items_sourceKey", "index_attention_items_status",
                "index_attention_items_promptAt", "index_attention_items_textKey"
            )))
        }
    }

    @Test fun sameSourceIsStoredOnce() {
        SqliteTestDb.createV6().use { db ->
            BrainDatabase.MIGRATION_6_7.migrate(db.supportDb())
            val insert = "INSERT OR IGNORE INTO attention_items (kind, status, sourceType, sourceKey, title, preview, sender, address, matchedWords, amount, payUrl, textKey, eventAt, promptAt, repeatCount, createdAt, updatedAt) VALUES ('BILL','REVIEW','sms','sms:1','t','','','','','','','',1,1,1,1,1)"
            db.exec(insert); db.exec(insert)
            assertEquals(1L, db.long("SELECT COUNT(*) FROM attention_items"))
        }
    }

    @Test fun rerunIsSafe() {
        SqliteTestDb.createV6().use { db ->
            BrainDatabase.MIGRATION_6_7.migrate(db.supportDb())
            BrainDatabase.MIGRATION_6_7.migrate(db.supportDb())
            assertEquals(expectedColumns, db.columnsOf("attention_items"))
        }
    }
}
