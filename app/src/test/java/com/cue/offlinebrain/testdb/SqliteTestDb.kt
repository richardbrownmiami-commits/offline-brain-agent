package com.cue.offlinebrain.testdb

import androidx.sqlite.db.SupportSQLiteDatabase
import com.cue.offlinebrain.data.AliasMapEntity
import com.cue.offlinebrain.data.BrainDao
import com.cue.offlinebrain.data.BrainDatabase
import com.cue.offlinebrain.events.DatabaseQueryRunner
import com.cue.offlinebrain.events.QueryResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement

/**
 * Real SQLite (xerial JDBC) database for JVM unit tests. The schema is built from the exported Room
 * schema (app/schemas/.../6.json) minus the tables MIGRATION_5_6 creates, then the real migration runs,
 * so tests exercise the same views, triggers and FTS table the app ships.
 */
class SqliteTestDb private constructor() : AutoCloseable {
    val conn: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")

    private fun bind(st: PreparedStatement, args: Array<out Any?>) {
        args.forEachIndexed { i, v ->
            when (v) {
                null -> st.setObject(i + 1, null)
                is Int -> st.setInt(i + 1, v)
                is Long -> st.setLong(i + 1, v)
                is Double -> st.setDouble(i + 1, v)
                is Boolean -> st.setInt(i + 1, if (v) 1 else 0)
                else -> st.setString(i + 1, v.toString())
            }
        }
    }

    fun exec(sql: String, vararg args: Any?) {
        if (args.isEmpty()) conn.createStatement().use { it.execute(sql) }
        else conn.prepareStatement(sql).use { bind(it, args); it.execute() }
    }

    data class Rows(val columns: List<String>, val rows: List<List<Any?>>)

    fun rows(sql: String, vararg args: Any?): Rows = conn.prepareStatement(sql).use { st ->
        bind(st, args)
        st.executeQuery().use { rs ->
            val md = rs.metaData
            val cols = (1..md.columnCount).map { md.getColumnLabel(it) }
            val out = mutableListOf<List<Any?>>()
            while (rs.next()) out += (1..md.columnCount).map { rs.getObject(it) }
            Rows(cols, out)
        }
    }

    fun long(sql: String, vararg args: Any?): Long = (rows(sql, *args).rows.firstOrNull()?.firstOrNull() as? Number)?.toLong() ?: 0L
    fun string(sql: String, vararg args: Any?): String? = rows(sql, *args).rows.firstOrNull()?.firstOrNull()?.toString()

    fun <T> transaction(block: () -> T): T {
        conn.autoCommit = false
        try { val r = block(); conn.commit(); return r } finally { conn.autoCommit = true }
    }

    /** Every SQL string the engine ran, for asserting read-only, parameterised queries. */
    val executedSql = mutableListOf<String>()

    val runner: DatabaseQueryRunner = object : DatabaseQueryRunner {
        override fun query(sql: String, args: Array<out Any?>): QueryResult {
            executedSql += sql
            val r = rows(sql, *args)
            return MaterializedResult(r.columns, r.rows)
        }
    }

    private class MaterializedResult(private val columns: List<String>, private val data: List<List<Any?>>) : QueryResult {
        private var index = -1
        override fun moveToFirst(): Boolean { index = 0; return data.isNotEmpty() }
        override fun moveToNext(): Boolean { index++; return index < data.size }
        override fun getInt(columnIndex: Int): Int = (data[index][columnIndex] as? Number)?.toInt() ?: 0
        override fun getLong(columnIndex: Int): Long = (data[index][columnIndex] as? Number)?.toLong() ?: 0L
        override fun getString(columnIndex: Int): String? = data[index][columnIndex]?.toString()
        override fun getColumnIndex(columnName: String): Int = columns.indexOf(columnName)
        override fun close() = Unit
    }

    /** BrainDao stand-in backed by the real tables for the methods the events engine uses. */
    fun dao(): BrainDao = Proxy.newProxyInstance(BrainDao::class.java.classLoader, arrayOf(BrainDao::class.java)) { _, method, args ->
        when (method.name) {
            "allAliases" -> rows("SELECT id, alias, canonical, category FROM alias_map").rows.map {
                AliasMapEntity((it[0] as Number).toLong(), it[1] as String, it[2] as String, it[3] as String)
            }
            "valuesForColumn" -> rows(
                "SELECT value FROM event_values WHERE dataset = ? AND `column` = ? ORDER BY count DESC LIMIT 500",
                args[0], args[1]
            ).rows.map { it[0] as String }
            "insertAliases" -> {
                @Suppress("UNCHECKED_CAST")
                (args[0] as List<AliasMapEntity>).forEach {
                    exec("INSERT OR REPLACE INTO alias_map (alias, canonical, category) VALUES (?, ?, ?)", it.alias, it.canonical, it.category)
                }
                Unit
            }
            "toString" -> "JdbcBrainDao"
            "hashCode" -> 7
            "equals" -> false
            else -> throw UnsupportedOperationException("JdbcBrainDao.${method.name}")
        }
    } as BrainDao

    fun supportDb(): SupportSQLiteDatabase = Proxy.newProxyInstance(
        SupportSQLiteDatabase::class.java.classLoader, arrayOf(SupportSQLiteDatabase::class.java)
    ) { _, method, args ->
        when (method.name) {
            "execSQL" -> {
                if (args.size == 1) exec(args[0] as String)
                else exec(args[0] as String, *(args[1] as Array<*>))
                Unit
            }
            "toString" -> "JdbcSupportDb"
            "hashCode" -> 11
            "equals" -> false
            else -> throw UnsupportedOperationException("SupportSQLiteDatabase.${method.name} not used by migrations")
        }
    } as SupportSQLiteDatabase

    fun tableNames(): Set<String> = rows("SELECT name FROM sqlite_master WHERE type IN ('table')").rows.map { it[0] as String }.toSet()
    fun viewNames(): Set<String> = rows("SELECT name FROM sqlite_master WHERE type = 'view'").rows.map { it[0] as String }.toSet()
    fun triggerNames(): Set<String> = rows("SELECT name FROM sqlite_master WHERE type = 'trigger'").rows.map { it[0] as String }.toSet()
    fun columnsOf(table: String): List<String> = rows("PRAGMA table_info(`$table`)").rows.map { it[1] as String }

    override fun close() = conn.close()

    companion object {
        /** Tables MIGRATION_5_6 creates; everything else in the v6 export existed at v5. */
        val V6_ONLY_TABLES = setOf("activity_events", "phone_sms", "phone_calls", "event_values", "alias_map", "events_fts")

        fun schema6(): JsonObject {
            val candidates = listOf(
                File("schemas/com.cue.offlinebrain.data.BrainDatabase/6.json"),
                File("app/schemas/com.cue.offlinebrain.data.BrainDatabase/6.json")
            )
            val file = candidates.firstOrNull { it.exists() } ?: error("Room schema 6.json not found from ${File(".").absolutePath}")
            return Json.parseToJsonElement(file.readText()).jsonObject["database"]!!.jsonObject
        }

        fun createV5(): SqliteTestDb {
            val db = SqliteTestDb()
            val schema = schema6()
            for (entity in schema["entities"]!!.jsonArray) {
                val e = entity.jsonObject
                val table = e["tableName"]!!.jsonPrimitive.content
                if (table in V6_ONLY_TABLES) continue
                db.exec(e["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e["indices"]?.jsonArray?.forEach { idx ->
                    db.exec(idx.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            return db
        }

        fun createV6(): SqliteTestDb {
            val db = createV5()
            BrainDatabase.MIGRATION_5_6.migrate(db.supportDb())
            return db
        }
    }
}
