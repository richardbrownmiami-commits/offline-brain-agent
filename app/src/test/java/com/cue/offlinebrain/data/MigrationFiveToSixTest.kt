package com.cue.offlinebrain.data

import com.cue.offlinebrain.testdb.SqliteTestDb
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs the real MIGRATION_5_6 on a real SQLite database built from the exported Room schema. */
class MigrationFiveToSixTest {

    @Test fun migrationCreatesEveryV6TableViewAndColumn() {
        SqliteTestDb.createV6().use { db ->
            val schema = SqliteTestDb.schema6()
            val tables = db.tableNames()
            for (entity in schema["entities"]!!.jsonArray) {
                val e = entity.jsonObject
                val name = e["tableName"]!!.jsonPrimitive.content
                assertTrue("missing table $name after migration", name in tables)
                val expected = e["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }.toSet()
                val actual = db.columnsOf(name).toSet()
                assertEquals("columns of $name", expected, actual)
            }
            val views = db.viewNames()
            schema["views"]?.jsonArray?.forEach { v ->
                val name = v.jsonObject["viewName"]!!.jsonPrimitive.content
                assertTrue("missing view $name", name in views)
            }
            assertTrue(db.triggerNames().containsAll(setOf("trg_notifications_fts_insert", "trg_notifications_event_values_insert")))
        }
    }

    @Test fun existingRowsSurviveAndAppearInEventsView() {
        SqliteTestDb.createV5().use { db ->
            db.exec(
                "INSERT INTO notifications (packageName, title, text, postedAt, category) VALUES (?, ?, ?, ?, ?)",
                "com.whatsapp", "Rahul", "see you at 5", 1_000L, "Chat"
            )
            db.exec("INSERT INTO messages (role, text, timestamp) VALUES ('user', 'keep me', 1)")
            com.cue.offlinebrain.data.BrainDatabase.MIGRATION_5_6.migrate(db.supportDb())
            assertEquals(1L, db.long("SELECT COUNT(*) FROM notifications"))
            assertEquals(1L, db.long("SELECT COUNT(*) FROM messages"))
            assertEquals("Rahul", db.string("SELECT sender FROM events WHERE data = 'see you at 5'"))
            // Default aliases seeded by the migration.
            assertEquals("Messages/SMS", db.string("SELECT canonical FROM alias_map WHERE alias = 'texts' AND category = 'source'"))
        }
    }

    @Test fun migrationIsIdempotentOnRerun() {
        SqliteTestDb.createV6().use { db ->
            // All statements use IF NOT EXISTS / OR IGNORE, so a retried migration must not fail.
            com.cue.offlinebrain.data.BrainDatabase.MIGRATION_5_6.migrate(db.supportDb())
            assertEquals(1L, db.long("SELECT COUNT(*) FROM alias_map WHERE alias = 'texts' AND category = 'source'"))
        }
    }
}
