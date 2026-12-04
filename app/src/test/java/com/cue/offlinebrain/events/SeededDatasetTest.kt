package com.cue.offlinebrain.events

import com.cue.offlinebrain.data.BrainReply
import com.cue.offlinebrain.testdb.SqliteTestDb
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

/**
 * WP7: generated questions over a seeded, real SQLite database (schema = Room export + real migration).
 * Every answer the engine gives is compared with an independently written reference SQL query.
 */
class SeededDatasetTest {

    data class App(val name: String, val pkg: String, val category: String)

    companion object {
        val zone: ZoneId = ZoneId.of("UTC")
        val now: ZonedDateTime = ZonedDateTime.of(2026, 11, 24, 16, 0, 0, 0, zone) // Tuesday
        val apps = listOf(
            App("WhatsApp", "com.whatsapp", "Chat"),
            App("Telegram", "org.telegram.messenger", "Chat"),
            App("YouTube", "com.google.android.youtube", "Music and media"),
            App("Amazon", "in.amazon.mShop.android.shopping", "Shopping"),
            App("Instagram", "com.instagram.android", "Social")
        )
        val senders = listOf("Rahul", "Priya", "Alice", "Bob", "Mom", "Dad", "Office")
        val topics = listOf("Your delivery is out today", "Meeting moved to 5", "Payment received", "Party tonight at 9",
            "Your OTP is 482913", "New video uploaded", "Order shipped", "Call me back")
        val activitySources = mapOf(
            "Alarm" to listOf("alarm_fired", "alarm_failed"),
            "Voice" to listOf("mic_error", "voice_started"),
            "Listener" to listOf("listener_connected", "listener_disconnected", "listener_gap"),
            "Command" to listOf("command_run")
        )
        val statuses = listOf("ok", "warning", "error")
        val timeWords = listOf("", "today", "yesterday", "this week", "last week", "last 3 days", "last 7 days",
            "this month", "last month", "last 24 hours", "last 2 hours")

        lateinit var db: SqliteTestDb
        private val metrics = linkedMapOf<String, IntArray>() // name -> [passed, total]

        @BeforeClass @JvmStatic fun seed() {
            db = SqliteTestDb.createV6()
            val rnd = Random(42)
            val nowMs = now.toInstant().toEpochMilli()
            val span = 45L * 24 * 3600 * 1000
            db.transaction {
                apps.forEach { db.exec("INSERT OR IGNORE INTO alias_map (alias, canonical, category) VALUES (?, ?, 'app')", it.pkg, it.name) }
                listOf("youtube" to "YouTube", "amazon" to "Amazon", "instagram" to "Instagram").forEach { (a, c) ->
                    db.exec("INSERT OR IGNORE INTO alias_map (alias, canonical, category) VALUES (?, ?, 'app')", a, c)
                }
                repeat(1500) { n ->
                    val app = apps[rnd.nextInt(apps.size)]
                    db.exec(
                        "INSERT INTO notifications (packageName, title, text, postedAt, category, dedupeKey) VALUES (?, ?, ?, ?, ?, 'seed-$n')",
                        app.pkg, senders[rnd.nextInt(senders.size)], topics[rnd.nextInt(topics.size)], nowMs - rnd.nextLong(span), app.category
                    )
                }
                repeat(300) { i ->
                    val named = rnd.nextInt(10) > 1
                    val s = senders[rnd.nextInt(senders.size)]
                    db.exec("INSERT INTO phone_sms (id, address, name, body, date, type) VALUES (?, ?, ?, ?, ?, ?)",
                        i + 1L, "+9198000000${s.length}${i % 7}", if (named) s else "", topics[rnd.nextInt(topics.size)], nowMs - rnd.nextLong(span), 1 + rnd.nextInt(2))
                }
                repeat(300) { i ->
                    val s = senders[rnd.nextInt(senders.size)]
                    val type = 1 + rnd.nextInt(3)
                    db.exec("INSERT INTO phone_calls (id, number, name, date, type, duration) VALUES (?, ?, ?, ?, ?, ?)",
                        i + 1L, "+9197000000${i % 9}", s, nowMs - rnd.nextLong(span), type, if (type == 3) 0 else 10 + rnd.nextInt(600))
                }
                repeat(300) {
                    val source = activitySources.keys.elementAt(rnd.nextInt(activitySources.size))
                    val activity = activitySources.getValue(source).let { it[rnd.nextInt(it.size)] }
                    db.exec("INSERT INTO activity_events (time, activity, source, status, detail) VALUES (?, ?, ?, ?, ?)",
                        nowMs - rnd.nextLong(span), activity, source, statuses[rnd.nextInt(statuses.size)], "detail for $activity")
                }
                // Value index the same way EventValueIndexer does: distinct values of each linkable column.
                for (col in listOf("sender", "app", "source")) {
                    db.exec("INSERT OR IGNORE INTO event_values (dataset, `column`, value, count, lastSeen) " +
                        "SELECT 'events', '$col', $col, COUNT(*), MAX(time) FROM events WHERE $col IS NOT NULL AND $col != '' GROUP BY $col")
                }
            }
        }

        @AfterClass @JvmStatic fun report() {
            println("=== WP7 seeded-dataset metrics ===")
            var p = 0; var t = 0
            metrics.forEach { (name, v) -> println("METRIC $name: ${v[0]}/${v[1]}"); p += v[0]; t += v[1] }
            println("METRIC generated_total: $p/$t (${"%.2f".format(if (t == 0) 0.0 else 100.0 * p / t)}%)")
            db.close()
        }

        private fun record(name: String, ok: Boolean) {
            val v = metrics.getOrPut(name) { intArrayOf(0, 0) }
            if (ok) v[0]++
            v[1]++
        }
    }

    private fun engine() = EventsQueryEngine(db.dao(), db.runner) { now }

    private fun ask(q: String): String = runBlocking {
        val reply = engine().handle(q, showFilterLine = true, weekStart = "Monday", force = true)
        (reply as? BrainReply.Text)?.text ?: "<${reply?.javaClass?.simpleName}>"
    }

    private fun range(timeWords: String): Pair<String, Array<Any?>> {
        if (timeWords.isBlank()) return "" to emptyArray()
        val r = TimeRangeParser.parse("x $timeWords", now, "Monday").range ?: error("time words not parsed: $timeWords")
        return " AND time >= ? AND time <= ?" to arrayOf(r.startMillis, r.endMillis)
    }

    private fun numberIn(text: String, prefix: String): Int? =
        Regex("${Regex.escape(prefix)} (\\d+)").find(text)?.groupValues?.get(1)?.toInt()

    private fun countOf(text: String, noun: String): Int = when {
        text.startsWith("No $noun found") -> 0
        else -> numberIn(text, "Found") ?: -1
    }

    private fun runGenerated(name: String, cases: List<Triple<String, String, Array<Any?>>>, check: (String, String, Array<Any?>) -> Boolean) {
        val failures = mutableListOf<String>()
        for ((q, sql, args) in cases) {
            val answer = ask(q)
            val ok = runCatching { check(answer, sql, args) }.getOrDefault(false)
            record(name, ok)
            if (!ok) failures += "$q -> $answer"
        }
        failures.take(15).forEach { println("FAIL[$name] $it") }
        assertTrue("$name: ${failures.size}/${cases.size} failed, e.g. ${failures.take(3)}", failures.size * 50 <= cases.size)
    }

    @Test fun countNotificationsByApp() {
        val cases = apps.flatMap { app -> timeWords.map { tw ->
            val (t, a) = range(tw)
            Triple("how many notifications from ${app.name} $tw".trim(),
                "SELECT COUNT(*) FROM events WHERE (app = ? OR app LIKE ?)$t", arrayOf<Any?>(null, "%${app.name.lowercase()}%", *a))
        } }
        runGenerated("count_by_app", cases) { answer, sql, args ->
            val canonical = db.string("SELECT canonical FROM alias_map WHERE alias = ? AND category = 'app'", (args[1] as String).trim('%')) ?: ""
            countOf(answer, "notifications").toLong() == db.long(sql, canonical, *args.drop(1).toTypedArray())
        }
    }

    @Test fun countTextsAndCallsBySender() {
        val cases = mutableListOf<Triple<String, String, Array<Any?>>>()
        for (s in senders) for (tw in timeWords) {
            val (t, a) = range(tw)
            cases += Triple("how many texts from $s $tw".trim(),
                "SELECT COUNT(*) FROM events WHERE (source = 'Messages/SMS' OR app = 'Messages') AND sender = ?$t", arrayOf<Any?>(s, *a))
            cases += Triple("how many calls from $s $tw".trim(),
                "SELECT COUNT(*) FROM events WHERE source = 'Calls' AND sender = ?$t", arrayOf<Any?>(s, *a))
        }
        runGenerated("count_by_sender", cases) { answer, sql, args ->
            val noun = if (sql.contains("Calls")) "calls" else "texts"
            countOf(answer, noun).toLong() == db.long(sql, *args)
        }
    }

    @Test fun mostFrequentSenderPerApp() {
        val cases = apps.flatMap { app -> timeWords.map { tw ->
            val (t, a) = range(tw)
            Triple("who messaged me most on ${app.name} $tw".trim(),
                "SELECT sender, COUNT(*) AS c FROM events WHERE app LIKE ?$t GROUP BY sender ORDER BY c DESC LIMIT 1",
                arrayOf<Any?>("%${app.name.lowercase()}%", *a))
        } }
        runGenerated("most_by_app", cases) { answer, sql, args ->
            val ref = db.rows(sql, *args).rows.firstOrNull()
            if (ref == null) answer.startsWith("No matching items found")
            else {
                val n = Regex("with (\\d+) messages").find(answer)?.groupValues?.get(1)?.toLong()
                n == (ref[1] as Number).toLong()
            }
        }
    }

    @Test fun latestTimeBySender() {
        val fmt = DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a", Locale.US)
        val cases = mutableListOf<Triple<String, String, Array<Any?>>>()
        for (s in senders) for (kind in listOf("call", "text")) for (tw in listOf("", "today", "this week", "this month")) {
            val (t, a) = range(tw)
            val src = if (kind == "call") "source = 'Calls'" else "(source = 'Messages/SMS' OR app = 'Messages')"
            cases += Triple("when did $s last $kind $tw".trim(), "SELECT MAX(time) FROM events WHERE $src AND sender = ?$t", arrayOf<Any?>(s, *a))
        }
        runGenerated("latest_by_sender", cases) { answer, sql, args ->
            val max = db.rows(sql, *args).rows.firstOrNull()?.firstOrNull() as? Number
            if (max == null) answer.startsWith("No matching events found")
            else answer.contains(fmt.format(Instant.ofEpochMilli(max.toLong()).atZone(zone)))
        }
    }

    @Test fun listRowsByAppAndSender() {
        val cases = mutableListOf<Triple<String, String, Array<Any?>>>()
        for (app in apps) for (tw in timeWords) {
            val (t, a) = range(tw)
            cases += Triple("show ${app.name} notifications $tw".trim(), "SELECT COUNT(*) FROM events WHERE app LIKE ?$t",
                arrayOf<Any?>("%${app.name.lowercase()}%", *a))
        }
        for (s in senders) for (tw in timeWords) {
            val (t, a) = range(tw)
            cases += Triple("give me all texts from $s $tw".trim(),
                "SELECT COUNT(*) FROM events WHERE (source = 'Messages/SMS' OR app = 'Messages') AND sender = ?$t", arrayOf<Any?>(s, *a))
        }
        runGenerated("rows", cases) { answer, sql, args ->
            val expected = db.long(sql, *args)
            if (expected == 0L) answer.startsWith("No events found")
            else Regex("Found (\\d+) items?").find(answer)?.groupValues?.get(1)?.toLong() == expected
        }
    }

    @Test fun countActivityBySourceAndStatus() {
        val cases = mutableListOf<Triple<String, String, Array<Any?>>>()
        for (source in listOf("Alarm", "Voice", "Listener")) for ((word, status) in listOf("errors" to "error", "warnings" to "warning")) for (tw in timeWords) {
            val (t, a) = range(tw)
            cases += Triple("how many $source $word $tw".trim(),
                "SELECT COUNT(*) FROM app_activity WHERE source = ? AND status = ?$t", arrayOf<Any?>(source, status, *a))
        }
        runGenerated("activity_count", cases) { answer, sql, args ->
            countOf(answer, "activity events").toLong() == db.long(sql, *args)
        }
    }

    @Test fun everyGeneratedQueryIsReadOnlyAndParameterised() {
        db.executedSql.clear()
        ask("how many texts from Rahul this week")
        ask("who messaged me most on WhatsApp last week")
        ask("anything about delivery yesterday")
        assertTrue(db.executedSql.isNotEmpty())
        for (sql in db.executedSql) {
            assertTrue(sql, sql.trimStart().startsWith("SELECT"))
            assertFalse("values must be bound, not inlined: $sql", sql.contains("Rahul") || sql.contains("delivery"))
        }
    }

    @Test fun injectionStringsAreBoundAndHarmless() {
        val before = db.long("SELECT COUNT(*) FROM notifications")
        val attacks = listOf(
            "how many texts from Robert'); DROP TABLE notifications;-- today",
            "anything about '; DELETE FROM phone_sms; -- yesterday",
            "show notifications from \" OR 1=1 -- this week",
            "give me all texts from x' UNION SELECT name FROM sqlite_master -- today",
            "anything about %' OR '1'='1 today"
        )
        db.exec("INSERT INTO notifications (packageName, title, text, postedAt, category, dedupeKey) VALUES (?, ?, ?, ?, ?, 'inject-1')",
            "com.whatsapp", "O'Brien\"; DROP TABLE x;--", "it's 50% off", now.toInstant().toEpochMilli() - 1000, "Chat")
        for (q in attacks) ask(q)
        val stored = ask("anything about 50% off today")
        assertEquals(before + 1, db.long("SELECT COUNT(*) FROM notifications"))
        assertTrue(db.long("SELECT COUNT(*) FROM phone_sms") > 0)
        assertTrue(stored, stored.contains("Found"))
        db.exec("DELETE FROM notifications WHERE title LIKE 'O''Brien%'")
    }

    @Test fun answersStateTheExactRangeUsed() {
        val a = ask("how many notifications from YouTube yesterday")
        assertTrue(a, a.contains("Mon, Nov 23"))
        val b = ask("how many notifications from YouTube")
        assertTrue(b, b.contains("all saved history"))
    }

    @Test fun pagingStopsAtTwoHundredRows() = runBlocking {
        val e = engine()
        var reply = (e.handle("show WhatsApp notifications last month", force = true) as BrainReply.Text).text
        var pages = 1
        while (reply.contains("Reply 'more'") && pages < 40) {
            reply = (e.handle("more") as BrainReply.Text).text
            pages++
        }
        assertTrue("pages=$pages", pages <= 20)
    }
}
