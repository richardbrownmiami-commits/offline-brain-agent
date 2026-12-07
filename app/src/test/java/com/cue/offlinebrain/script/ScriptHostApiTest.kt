package com.cue.offlinebrain.script

import com.cue.offlinebrain.testdb.SqliteTestDb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** WP8: the host API scripts use. Real SQLite (Room schema + migration), read-only, bound parameters. */
class ScriptHostApiTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 11, 24, 16, 0, 0, 0, zone) // Tuesday
    private lateinit var db: SqliteTestDb
    private val handler = ScriptHandler("t", "t.js", 1, "a".repeat(64), "", ScriptMode.FALLBACK, setOf(ScriptRoute.ANY), MatchRule(), false, 0)

    private fun ms(day: Int, hour: Int) = ZonedDateTime.of(2026, 11, day, hour, 15, 0, 0, zone).toInstant().toEpochMilli()

    @Before fun seed() {
        db = SqliteTestDb.createV6()
        db.exec("INSERT OR IGNORE INTO alias_map (alias, canonical, category) VALUES ('com.whatsapp', 'WhatsApp', 'app')")
        var n = 0
        fun notif(sender: String, text: String, at: Long) = db.exec(
            "INSERT INTO notifications (packageName, title, text, postedAt, category, dedupeKey) VALUES ('com.whatsapp', ?, ?, ?, 'Chat', ?)",
            sender, text, at, "k${n++}"
        )
        notif("Rahul", "Party at 9", ms(24, 9)); notif("Rahul", "Bring cake", ms(24, 9)); notif("Mom", "Call me", ms(23, 21))
        notif("Priya", "Your OTP is 482913", ms(20, 9)); notif("Rahul", "Old news", ms(2, 13))
        db.exec("INSERT INTO phone_sms (id, address, name, body, date, type) VALUES (1, '+911', 'Mom', 'Secret plans', ?, 1)", ms(24, 10))
        db.exec("INSERT INTO phone_calls (id, number, name, date, type, duration) VALUES (1, '+912', 'Dad', ?, 3, 0)", ms(24, 11))
    }

    @After fun close() = db.close()

    private fun api(network: Boolean = false, web: WebFetcher? = null, deadline: Long = Long.MAX_VALUE, clock: () -> Long = { 0L }) =
        ScriptHostApi(db.runner, handler.copy(network = network), { now }, "Monday", web, deadline, clock)

    private fun ok(result: String): kotlinx.serialization.json.JsonElement {
        val obj = Json.parseToJsonElement(result).jsonObject
        assertTrue("expected ok: $result", obj["ok"]!!.jsonPrimitive.boolean)
        return obj["value"]!!
    }

    private fun err(result: String): String {
        val obj = Json.parseToJsonElement(result).jsonObject
        assertFalse("expected error: $result", obj["ok"]!!.jsonPrimitive.boolean)
        return obj["error"]!!.jsonPrimitive.content
    }

    @Test fun countWithWhereAndTimePhrase() {
        val v = ok(api().call("query", """{"dataset":"events","where":{"sender":"Rahul"},"time":"this week","count":true}""")).jsonObject
        assertEquals(2L, v["count"]!!.jsonPrimitive.long)
        assertTrue(v["range"]!!.jsonPrimitive.content.isNotBlank())
        val all = ok(api().call("query", """{"where":{"sender":["Rahul","Mom"]},"count":true}""")).jsonObject
        assertEquals(5L, all["count"]!!.jsonPrimitive.long) // 3 Rahul + Mom notification + Mom SMS
    }

    @Test fun rowsAreNewestFirstAndPrivateBodiesHidden() {
        val rows = ok(api().call("query", """{"limit":3}""")).jsonObject["rows"]!!.jsonArray
        assertEquals(3, rows.size)
        assertEquals("Dad", rows[0].jsonObject["sender"]!!.jsonPrimitive.content)
        val sms = rows.first { it.jsonObject["source"]!!.jsonPrimitive.content == "Messages/SMS" }.jsonObject
        assertEquals("(hidden; ask to read)", sms["data"]!!.jsonPrimitive.content)
        val read = ok(api().call("query", """{"where":{"source":"Messages/SMS"},"read":true}""")).jsonObject["rows"]!!.jsonArray
        assertEquals("Secret plans", read[0].jsonObject["data"]!!.jsonPrimitive.content)
        val otp = ok(api().call("query", """{"contains":"OTP","read":true}""")).jsonObject["rows"]!!.jsonArray
        assertFalse("OTP digits always hidden", otp[0].jsonObject["data"]!!.jsonPrimitive.content.contains("482913"))
    }

    @Test fun groupBySenderAndHourInDeviceZone() {
        val senders = ok(api().call("query", """{"groupBy":"sender","limit":2}""")).jsonObject["groups"]!!.jsonArray
        assertEquals("Rahul", senders[0].jsonObject["value"]!!.jsonPrimitive.content)
        assertEquals(3L, senders[0].jsonObject["count"]!!.jsonPrimitive.long)
        val hours = ok(api().call("query", """{"groupBy":"hour"}""")).jsonObject["groups"]!!.jsonArray
        assertEquals("09:00", hours[0].jsonObject["value"]!!.jsonPrimitive.content)
        assertEquals(3L, hours[0].jsonObject["count"]!!.jsonPrimitive.long)
        val days = ok(api().call("query", """{"groupBy":"weekday","limit":1}""")).jsonObject["groups"]!!.jsonArray
        assertEquals("Tuesday", days[0].jsonObject["value"]!!.jsonPrimitive.content)
    }

    @Test fun rejectsUnknownColumnsAndInjection() {
        assertTrue(err(api().call("query", """{"where":{"sender; DROP TABLE notifications":"x"}}""")).contains("unknown column"))
        assertTrue(err(api().call("query", """{"groupBy":"data"}""")).contains("cannot group"))
        assertTrue(err(api().call("query", """{"dataset":"sqlite_master"}""")).contains("unknown dataset"))
        assertTrue(err(api().call("query", """{"contains":{"app":"x"}}""")).contains("not a text column"))
        val v = ok(api().call("query", """{"where":{"sender":"x' OR '1'='1"},"count":true}""")).jsonObject
        assertEquals(0L, v["count"]!!.jsonPrimitive.long)
        assertTrue(db.long("SELECT COUNT(*) FROM notifications") == 5L)
        assertTrue("only SELECTs ran", db.executedSql.all { it.trimStart().startsWith("SELECT") })
        assertTrue("values are bound, never inlined", db.executedSql.none { "Rahul" in it || "OR '1'='1" in it })
    }

    @Test fun networkOnlyWhenDeclared() {
        val web = WebFetcher { url -> "fetched $url" }
        assertTrue(err(api(network = false, web = web).call("fetch", "\"https://example.com\"")).contains("not allowed"))
        assertTrue(err(api(network = true, web = null).call("fetch", "\"https://example.com\"")).contains("not allowed"))
        assertTrue(err(api(network = true, web = web).call("fetch", "\"http://example.com\"")).contains("https"))
        assertEquals("fetched https://example.com", ok(api(network = true, web = web).call("fetch", "\"https://example.com\"")).jsonPrimitive.content)
    }

    @Test fun limitsCallsAndTime() {
        val a = api()
        repeat(ScriptHostApi.MAX_CALLS) { ok(a.call("now", "null")) }
        assertTrue(err(a.call("now", "null")).contains("too many"))
        var t = 0L
        val timed = api(deadline = 100, clock = { t })
        ok(timed.call("now", "null"))
        t = 101
        assertTrue(err(timed.call("now", "null")).contains("time limit"))
        assertTrue(err(api().call("rm", "null")).contains("unknown host function"))
    }

    @Test fun timePhraseUsesChatParser() {
        val v = ok(api().call("time", "\"yesterday\"")).jsonObject
        assertEquals(ZonedDateTime.of(2026, 11, 23, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), v["from"]!!.jsonPrimitive.long)
        assertEquals(kotlinx.serialization.json.JsonNull, ok(api().call("time", "\"banana\"")))
    }

    @Test fun resultProtocol() {
        assertEquals(ScriptAnswer(true, "hi", null), ScriptProtocol.parseResult("""{"handled":true,"text":"hi"}"""))
        assertEquals(ScriptAnswer(true, "hi", "f"), ScriptProtocol.parseResult("""{"handled":true,"text":"hi","filter":"f"}"""))
        assertFalse(ScriptProtocol.parseResult("""{"handled":true,"text":"  "}""").handled)
        assertFalse(ScriptProtocol.parseResult("""{"handled":false,"text":"x"}""").handled)
        assertFalse(ScriptProtocol.parseResult("not json").handled)
        assertFalse(ScriptProtocol.parseResult(null).handled)
        assertTrue(ScriptProtocol.parseResult("""{"handled":true,"text":"${"x".repeat(5000)}"}""").text.length <= ScriptProtocol.MAX_TEXT)
    }
}
