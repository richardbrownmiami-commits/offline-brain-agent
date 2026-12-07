package com.cue.offlinebrain.script

import com.cue.offlinebrain.data.AliasMapEntity
import com.cue.offlinebrain.events.DatasetSpec
import com.cue.offlinebrain.router.Router
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** WP8: manifest validation, evidence matching, and the scripts shipped in /scripts. */
class ScriptManifestAndSelectorTest {
    private val sha = "a".repeat(64)
    private val now = ZonedDateTime.of(2026, 11, 24, 16, 0, 0, 0, ZoneId.of("UTC"))
    private val values = mapOf(
        DatasetSpec.EVENTS.name to mapOf(
            "sender" to listOf("Rahul", "Mom"),
            "app" to listOf("WhatsApp", "YouTube"),
            "source" to listOf("Chat", "Messages/SMS", "Calls")
        )
    )
    private val aliases = listOf(AliasMapEntity(1, "whatsapp", "com.whatsapp", "app"), AliasMapEntity(2, "calls", "Calls", "source"))

    private fun evidence(text: String) = Router.collectEvidence(text, now, "Monday", values, aliases)

    private fun handler(id: String, mode: String = "fallback", routes: String = "[\"data\"]", match: String = "{}", priority: Int = 0) =
        """{"id":"$id","file":"$id.js","sha256":"$sha","mode":"$mode","routes":$routes,"match":$match,"priority":$priority}"""

    private fun manifest(vararg handlers: String) = ScriptManifest.parse("""{"version":1,"handlers":[${handlers.joinToString(",")}]}""")

    private fun assertRejected(json: String, reasonPart: String) {
        try {
            ScriptManifest.parse(json); fail("expected rejection: $reasonPart")
        } catch (e: IllegalArgumentException) {
            assertTrue("'${e.message}' should mention '$reasonPart'", e.message.orEmpty().contains(reasonPart))
        }
    }

    @Test fun parsesDefaults() {
        val m = manifest("""{"id":"a_b","file":"a_b.js","sha256":"$sha"}""")
        val h = m.handlers.single()
        assertEquals(ScriptMode.FALLBACK, h.mode)
        assertEquals(setOf(ScriptRoute.ANY), h.routes)
        assertFalse(h.network)
        assertTrue(h.match.isEmpty)
        assertEquals(1, h.version)
    }

    @Test fun rejectsUnsafeManifests() {
        assertRejected("""[]""", "not a JSON object")
        assertRejected("""{"handlers":[{"id":"../x","file":"x.js","sha256":"$sha"}]}""", "invalid id")
        assertRejected("""{"handlers":[{"id":"x","file":"../x.js","sha256":"$sha"}]}""", "invalid file")
        assertRejected("""{"handlers":[{"id":"x","file":"x.sh","sha256":"$sha"}]}""", "invalid file")
        assertRejected("""{"handlers":[{"id":"x","file":"x.js"}]}""", "sha256")
        assertRejected("""{"handlers":[{"id":"x","file":"x.js","sha256":"$sha","mode":"always"}]}""", "unknown mode")
        assertRejected("""{"handlers":[${handler("x")},${handler("x")}]}""", "duplicate")
        assertRejected("""{"handlers":[{"id":"x","file":"x.js","sha256":"$sha","match":{"anyWords":["drop; table"]}}]}""", "invalid word")
        assertRejected("""{"handlers":[{"id":"x","file":"x.js","sha256":"$sha","routes":["sms"]}]}""", "unknown route")
        val many = (1..51).joinToString(",") { handler("h$it") }
        assertRejected("""{"handlers":[$many]}""", "more than 50")
    }

    @Test fun emptyMatchNeverRunsAutomatically() {
        val m = manifest(handler("manual", routes = "[\"any\"]"))
        assertTrue(ScriptSelector.candidates(m, emptySet(), evidence("how many calls today"), ScriptRoute.DATA, ScriptMode.FALLBACK).isEmpty())
    }

    @Test fun matchesWordsPhrasesOperatorsAndConcepts() {
        val rule = MatchRule(anyWords = listOf("what time", "which day"), noneWords = listOf("who"), operators = setOf("MOST"))
        assertTrue(ScriptSelector.matches(rule, evidence("what time do I get the most notifications")))
        assertTrue(ScriptSelector.matches(rule, evidence("which day do I get most calls")))
        assertFalse("operator missing", ScriptSelector.matches(rule, evidence("what time is it")))
        assertFalse("none word", ScriptSelector.matches(rule, evidence("who messaged me most at what time")))
        assertFalse("phrase is word-bounded", ScriptSelector.matches(MatchRule(anyWords = listOf("time")), evidence("sometimes i get most texts")))
        assertTrue(ScriptSelector.matches(MatchRule(concepts = setOf("calls"), questionWords = setOf("how")), evidence("how many calls today")))
        assertFalse(ScriptSelector.matches(MatchRule(concepts = setOf("calls"), questionWords = setOf("who")), evidence("how many calls today")))
    }

    @Test fun candidatesRespectModeRouteDisabledAndPriority() {
        val match = """{"anyWords":["calls"]}"""
        val m = manifest(
            handler("low", match = match, priority = 1),
            handler("high", match = match, priority = 9),
            handler("first_one", mode = "first", match = match),
            handler("chat_only", routes = "[\"chat\"]", match = match),
            handler("off", match = match, priority = 50)
        )
        val e = evidence("how many calls today")
        assertEquals(listOf("high", "low"), ScriptSelector.candidates(m, setOf("off"), e, ScriptRoute.DATA, ScriptMode.FALLBACK).map { it.id })
        assertEquals(listOf("first_one"), ScriptSelector.candidates(m, setOf("off"), e, ScriptRoute.DATA, ScriptMode.FIRST).map { it.id })
        assertEquals(listOf("chat_only"), ScriptSelector.candidates(m, setOf("off"), e, ScriptRoute.CHAT, ScriptMode.FALLBACK).map { it.id })
        assertTrue(ScriptSelector.candidates(null, emptySet(), e, ScriptRoute.DATA, ScriptMode.FALLBACK).isEmpty())
    }

    @Test fun forRouteNeedsAnExplicitRouteNotAny() {
        val m = manifest(handler("web", routes = "[\"web\"]"), handler("generic", routes = "[\"any\"]", match = """{"anyWords":["weather"]}"""))
        assertEquals(listOf("web"), ScriptSelector.forRoute(m, emptySet(), evidence("weather in pune"), ScriptRoute.WEB).map { it.id })
        assertTrue(ScriptSelector.forRoute(m, setOf("web"), evidence("weather in pune"), ScriptRoute.WEB).isEmpty())
    }

    @Test fun shippedScriptsManifestIsValidAndHashesMatch() {
        val dir = listOf(File("../scripts"), File("scripts")).firstOrNull { File(it, "manifest.json").isFile }
            ?: return fail("scripts/manifest.json not found")
        val m = ScriptManifest.parse(File(dir, "manifest.json").readText())
        assertTrue(m.handlers.isNotEmpty())
        m.handlers.forEach { h ->
            val file = File(dir, h.file)
            assertTrue("${h.file} exists", file.isFile)
            assertTrue("${h.file} under 128 KB", file.length() <= ScriptManifest.MAX_SCRIPT_BYTES)
            assertEquals("${h.id} sha256", h.sha256, ScriptStore.sha256(file.readBytes()))
        }
        val busiest = m.handler("busiest_hour")!!
        assertEquals(ScriptMode.FIRST, busiest.mode)
        assertTrue(ScriptSelector.matches(busiest.match, evidence("what time do I get the most notifications")))
        assertTrue(ScriptSelector.matches(busiest.match, evidence("which day do I get most calls")))
        assertFalse("sender questions stay with the engine", ScriptSelector.matches(busiest.match, evidence("who messaged me most on WhatsApp last week")))
        assertFalse(ScriptSelector.matches(busiest.match, evidence("who called me most in the last hour")))
        assertFalse(ScriptSelector.matches(busiest.match, evidence("how many notifications from YouTube today")))
        val web = m.handler("web_search")!!
        assertTrue(web.network)
        assertEquals(setOf(ScriptRoute.WEB), web.routes)
        assertNull(m.handler("missing"))
    }
}
