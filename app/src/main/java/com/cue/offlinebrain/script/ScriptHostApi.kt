package com.cue.offlinebrain.script

import com.cue.offlinebrain.events.DatabaseQueryRunner
import com.cue.offlinebrain.events.DatasetSpec
import com.cue.offlinebrain.events.TimeRangeParser
import com.cue.offlinebrain.notifications.NotificationPrivacyFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** GET-only web access for handlers that declare "network": true. */
fun interface WebFetcher {
    fun get(url: String): String
}

class ScriptHostException(message: String) : RuntimeException(message)

/**
 * The only door from a script to the phone. Every database read is a SELECT the host builds from
 * whitelisted dataset columns with bound parameters; scripts never write SQL and cannot write data.
 * Each host call answers `{"ok":true,"value":...}` or `{"ok":false,"error":"..."}` as JSON text.
 */
class ScriptHostApi(
    private val runner: DatabaseQueryRunner,
    private val handler: ScriptHandler,
    private val now: () -> ZonedDateTime,
    private val weekStart: String = "Monday",
    private val web: WebFetcher? = null,
    private val deadlineAtMillis: Long = Long.MAX_VALUE,
    private val clock: () -> Long = System::currentTimeMillis
) {
    var calls: Int = 0
        private set
    val logs = mutableListOf<String>()

    fun call(name: String, argJson: String): String = try {
        calls++
        if (calls > MAX_CALLS) throw ScriptHostException("too many host calls (limit $MAX_CALLS)")
        if (clock() > deadlineAtMillis) throw ScriptHostException("time limit reached")
        if (argJson.length > MAX_ARG_CHARS) throw ScriptHostException("argument too large")
        val arg = if (argJson.isBlank()) JsonNull else json.parseToJsonElement(argJson)
        val value: JsonElement = when (name) {
            "query" -> query(arg as? JsonObject ?: throw ScriptHostException("query needs an object"))
            "time" -> time((arg as? JsonPrimitive)?.contentOrNull.orEmpty())
            "now" -> JsonPrimitive(now().toInstant().toEpochMilli())
            "fetch" -> fetch((arg as? JsonPrimitive)?.contentOrNull.orEmpty())
            "log" -> { if (logs.size < 50) logs += ((arg as? JsonPrimitive)?.contentOrNull ?: arg.toString()).take(300); JsonNull }
            else -> throw ScriptHostException("unknown host function '$name'")
        }
        buildJsonObject { put("ok", true); put("value", value) }.toString()
    } catch (e: ScriptHostException) {
        error(e.message ?: "error")
    } catch (e: IllegalArgumentException) {
        error(e.message ?: "invalid argument")
    } catch (e: Exception) {
        error("${e.javaClass.simpleName}: ${e.message ?: ""}".take(200))
    }

    private fun error(message: String) = buildJsonObject { put("ok", false); put("error", message) }.toString()

    private fun time(phrase: String): JsonElement {
        if (phrase.isBlank()) return JsonNull
        val range = TimeRangeParser.parse(phrase.take(200), now(), weekStart).range ?: return JsonNull
        return buildJsonObject {
            put("from", range.startMillis); put("to", range.endMillis); put("label", range.label)
        }
    }

    private fun fetch(url: String): JsonElement {
        val fetcher = web ?: throw ScriptHostException("this script is not allowed to use the network")
        if (!handler.network) throw ScriptHostException("this script is not allowed to use the network")
        if (!url.startsWith("https://", ignoreCase = true) || url.length > 2000) throw ScriptHostException("only https URLs are allowed")
        return JsonPrimitive(fetcher.get(url).take(MAX_FETCH_CHARS))
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun query(q: JsonObject): JsonElement {
        val spec = DatasetSpec.ALL.firstOrNull { it.name == (q.str("dataset") ?: DatasetSpec.EVENTS.name) }
            ?: throw ScriptHostException("unknown dataset (use events or app_activity)")
        val where = mutableListOf<String>()
        val args = mutableListOf<Any?>()

        // Time window: explicit millis, or a time phrase parsed by the same TimeRangeParser as chat.
        var label: String? = null
        val timePhrase = q.str("time")
        if (!timePhrase.isNullOrBlank()) {
            val range = TimeRangeParser.parse(timePhrase.take(200), now(), weekStart).range
                ?: throw ScriptHostException("could not read the time phrase '$timePhrase'")
            where += "${spec.timeColumn} >= ? AND ${spec.timeColumn} <= ?"; args += range.startMillis; args += range.endMillis
            label = range.label
        } else {
            (q["from"] as? JsonPrimitive)?.longOrNull?.let { where += "${spec.timeColumn} >= ?"; args += it }
            (q["to"] as? JsonPrimitive)?.longOrNull?.let { where += "${spec.timeColumn} <= ?"; args += it }
        }

        // Equality / IN filters on whitelisted, non-time columns.
        (q["where"] as? JsonObject)?.forEach { (column, value) ->
            val col = spec.columns.firstOrNull { it.name == column && !it.isTime }
                ?: throw ScriptHostException("unknown column '$column' in ${spec.name}")
            val values = when (value) {
                is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                is JsonPrimitive -> listOfNotNull(value.contentOrNull)
                else -> emptyList()
            }.take(20)
            if (values.isEmpty()) return@forEach
            where += if (values.size == 1) "${col.name} = ?" else "${col.name} IN (${values.joinToString(",") { "?" }})"
            args.addAll(values)
        }

        // Text search on the text and sender columns.
        val textColumns = spec.columns.filter { it.isFts || it.isSender }.map { it.name }
        when (val contains = q["contains"]) {
            is JsonPrimitive -> contains.contentOrNull?.takeIf { it.isNotBlank() }?.let { term ->
                where += "(" + textColumns.joinToString(" OR ") { "$it LIKE ?" } + ")"
                textColumns.forEach { _ -> args += "%${term.take(100)}%" }
            }
            is JsonObject -> contains.forEach { (column, v) ->
                if (column !in textColumns) throw ScriptHostException("'$column' is not a text column")
                val term = (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
                where += "$column LIKE ?"; args += "%${term.take(100)}%"
            }
            else -> Unit
        }

        val whereSql = if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")
        val limit = ((q["limit"] as? JsonPrimitive)?.intOrNull ?: 20).coerceIn(1, MAX_ROWS)
        val offset = ((q["offset"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, 10_000)
        val read = (q["read"] as? JsonPrimitive)?.booleanOrNull ?: false

        if ((q["count"] as? JsonPrimitive)?.booleanOrNull == true) {
            var count = 0L
            runner.query("SELECT COUNT(*) FROM ${spec.viewName}$whereSql", args.toTypedArray()).use { if (it.moveToFirst()) count = it.getLong(0) }
            return buildJsonObject { put("count", count); label?.let { put("range", it) } }
        }

        q.str("groupBy")?.let { group ->
            return when (group) {
                "hour", "weekday", "date" -> bucketByTime(spec, whereSql, args, group, limit, label)
                else -> {
                    val col = spec.columns.firstOrNull { it.name == group && !it.isTime && !it.isFts }
                        ?: throw ScriptHostException("cannot group by '$group'")
                    val sql = "SELECT ${col.name}, COUNT(*) AS cnt FROM ${spec.viewName}$whereSql GROUP BY ${col.name} ORDER BY cnt DESC LIMIT ?"
                    val groups = buildJsonArray {
                        runner.query(sql, (args + limit).toTypedArray()).use { c ->
                            while (c.moveToNext()) add(buildJsonObject { put("value", c.getString(0)); put("count", c.getLong(1)) })
                        }
                    }
                    buildJsonObject { put("groups", groups); label?.let { put("range", it) } }
                }
            }
        }

        val order = if (q.str("order")?.lowercase(Locale.ROOT) == "asc") "ASC" else "DESC"
        val columns = spec.columns.map { it.name }
        val sql = "SELECT ${columns.joinToString(", ")} FROM ${spec.viewName}$whereSql ORDER BY ${spec.timeColumn} $order LIMIT ? OFFSET ?"
        val rows = buildJsonArray {
            runner.query(sql, (args + limit + offset).toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    add(buildJsonObject {
                        val source = if ("source" in columns) c.getString(columns.indexOf("source")).orEmpty() else ""
                        columns.forEachIndexed { i, name ->
                            val col = spec.columns[i]
                            when {
                                col.isTime -> put(name, c.getLong(i))
                                col.isFts -> put(name, body(c.getString(i).orEmpty(), source, read))
                                else -> put(name, c.getString(i))
                            }
                        }
                    })
                }
            }
        }
        return buildJsonObject { put("rows", rows); label?.let { put("range", it) } }
    }

    /** SMS and call bodies stay hidden unless the script asks to read them; OTP digits are always hidden. */
    private fun body(raw: String, source: String, read: Boolean): String = when {
        !read && source in PRIVATE_SOURCES -> "(hidden; ask to read)"
        else -> NotificationPrivacyFormatter.maskOtpCodes(raw).take(500)
    }

    /** Hour / weekday / date buckets in the device zone with java.time, so DST days stay correct. */
    private fun bucketByTime(spec: DatasetSpec, whereSql: String, args: List<Any?>, group: String, limit: Int, label: String?): JsonElement {
        val zone = now().zone
        val counts = linkedMapOf<String, Long>()
        val sql = "SELECT ${spec.timeColumn} FROM ${spec.viewName}$whereSql LIMIT ?"
        runner.query(sql, (args + MAX_BUCKET_ROWS).toTypedArray()).use { c ->
            while (c.moveToNext()) {
                val t = Instant.ofEpochMilli(c.getLong(0)).atZone(zone)
                val key = when (group) {
                    "hour" -> "%02d:00".format(t.hour)
                    "weekday" -> t.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
                    else -> t.toLocalDate().toString()
                }
                counts[key] = (counts[key] ?: 0L) + 1
            }
        }
        val groups = buildJsonArray {
            counts.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
                .take(limit).forEach { (k, v) -> add(buildJsonObject { put("value", k); put("count", v) }) }
        }
        return buildJsonObject { put("groups", groups); label?.let { put("range", it) } }
    }

    companion object {
        const val MAX_CALLS = 50
        const val MAX_ROWS = 200
        const val MAX_BUCKET_ROWS = 100_000
        const val MAX_ARG_CHARS = 8_000
        const val MAX_FETCH_CHARS = 256 * 1024
        private val PRIVATE_SOURCES = setOf("Calls", "Messages/SMS")
        private val json = Json { ignoreUnknownKeys = true }
    }
}
