package com.cue.offlinebrain.script

import com.cue.offlinebrain.events.DatabaseQueryRunner
import com.cue.offlinebrain.events.QueryResult
import com.cue.offlinebrain.router.Router
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime

/** WP8: verified sync, atomic install, rollback, enable/disable, and handler fall-through. */
class ScriptSyncAndHandlersTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = ZonedDateTime.of(2026, 11, 24, 16, 0, 0, 0, ZoneId.of("UTC"))

    /** A fake GitHub: path under scripts/ -> bytes. */
    private class FakeRepo : RawFetcher {
        val files = mutableMapOf<String, ByteArray>()
        val requested = mutableListOf<String>()
        var offline = false
        override fun get(url: String, maxBytes: Int): ByteArray {
            requested += url
            if (offline) throw IOException("no connection")
            val path = url.substringAfter("/scripts/")
            return files[path] ?: throw IOException("HTTP 404 for $path")
        }
        fun put(vararg scripts: Triple<String, String, String>) { // id, source, extra manifest json
            files.clear()
            val handlers = scripts.joinToString(",") { (id, src, extra) ->
                files["$id.js"] = src.toByteArray()
                """{"id":"$id","file":"$id.js","sha256":"${ScriptStore.sha256(src.toByteArray())}","routes":["data"],"match":{"anyWords":["calls"]}$extra}"""
            }
            files["manifest.json"] = """{"version":1,"handlers":[$handlers]}""".toByteArray()
        }
    }

    /** Engine stand-in: the "source" names a canned behaviour. */
    private class FakeEngine : ScriptEngine {
        override var available = true
        val ran = mutableListOf<String>()
        override fun run(source: String, inputJson: String, host: ScriptHostApi, timeoutMs: Long): ScriptRunResult {
            ran += source
            return when (source) {
                "pass" -> ScriptRunResult.Answered(ScriptAnswer(false, ""), emptyList())
                "crash" -> ScriptRunResult.Failed("TypeError: x is undefined")
                "hang" -> ScriptRunResult.Failed("took longer than 3.0 s and was stopped", timedOut = true)
                "echo" -> {
                    val text = Json.parseToJsonElement(inputJson).jsonObject["text"]!!.jsonPrimitive.content
                    ScriptRunResult.Answered(ScriptAnswer(true, "echo: $text", "f"), emptyList())
                }
                else -> ScriptRunResult.Answered(ScriptAnswer(true, source), emptyList())
            }
        }
    }

    private val emptyRunner = object : DatabaseQueryRunner {
        override fun query(sql: String, args: Array<out Any?>): QueryResult = error("no db in this test")
    }

    private fun setup(): Triple<ScriptHandlers, FakeRepo, FakeEngine> {
        val repo = FakeRepo()
        val engine = FakeEngine()
        val events = mutableListOf<String>()
        val handlers = ScriptHandlers(ScriptStore(tmp.newFolder("scripts")), engine, { emptyRunner }, null, repo, { now },
            onEvent = { a, s, d -> events += "$a/$s/$d" }, clock = { 1_000L })
        return Triple(handlers, repo, engine)
    }

    private fun evidence(text: String) = Router.collectEvidence(text, now, "Monday", emptyMap(), emptyList())

    @Test fun syncInstallsVerifiedSetAndReportsUpToDate() {
        val (h, repo, _) = setup()
        assertFalse("no auto sync before the user opts in", h.shouldAutoSync())
        repo.put(Triple("a", "A", ""), Triple("b", "B", ""))
        assertTrue(h.sync().startsWith("Scripts updated"))
        assertEquals(listOf("a", "b"), h.manifest()!!.handlers.map { it.id })
        assertTrue(repo.requested.all { it.startsWith("https://raw.githubusercontent.com/richardbrownmiami-commits/offline-brain-agent/main/scripts/") })
        assertTrue(h.sync().startsWith("Scripts are already up to date"))
        assertTrue(h.store.state().autoSync)
    }

    @Test fun hashMismatchInstallsNothing() {
        val (h, repo, _) = setup()
        repo.put(Triple("a", "A", ""))
        h.sync()
        repo.put(Triple("a", "A2", ""))
        repo.files["a.js"] = "tampered".toByteArray()
        val msg = h.sync()
        assertTrue(msg, msg.contains("does not match its sha256"))
        assertEquals("A", h.store.source(h.manifest()!!.handler("a")!!))
        assertTrue(h.statusText().contains("Last error"))
    }

    @Test fun offlineAndInvalidManifestKeepInstalledSet() {
        val (h, repo, _) = setup()
        repo.put(Triple("a", "A", ""))
        h.sync()
        repo.offline = true
        assertTrue(h.sync().contains("no connection"))
        repo.offline = false
        repo.files["manifest.json"] = """{"handlers":[{"id":"../../x","file":"x.js","sha256":"${"a".repeat(64)}"}]}""".toByteArray()
        assertTrue(h.sync().contains("invalid id"))
        assertEquals(listOf("a"), h.manifest()!!.handlers.map { it.id })
    }

    @Test fun rollbackSwapsSets() {
        val (h, repo, _) = setup()
        assertTrue(h.rollback().startsWith("There is no earlier"))
        repo.put(Triple("a", "A", "")); h.sync()
        repo.put(Triple("b", "B", "")); h.sync()
        assertEquals("b", h.manifest()!!.handlers.single().id)
        assertTrue(h.rollback().startsWith("Rolled back"))
        assertEquals("a", h.manifest()!!.handlers.single().id)
        assertTrue(h.rollback().startsWith("Rolled back"))
        assertEquals("b", h.manifest()!!.handlers.single().id)
    }

    @Test fun locallyModifiedFileIsRefused() {
        val (h, repo, engine) = setup()
        repo.put(Triple("a", "A", "")); h.sync()
        val file = tmp.root.walkTopDown().first { it.name == "a.js" && it.parentFile.name == "current" }
        file.writeText("evil")
        val handler = h.manifest()!!.handler("a")!!
        assertNull(h.store.source(handler))
        assertNull(h.tryHandlers(listOf(handler), evidence("how many calls"), ScriptRoute.DATA, "Monday", true))
        assertTrue(engine.ran.isEmpty())
    }

    @Test fun handlersFallThroughAndFormatFilterAndRoute() {
        val (h, repo, engine) = setup()
        repo.put(Triple("p1", "pass", ",\"priority\":3"), Triple("c1", "crash", ",\"priority\":2"), Triple("e1", "echo", ""))
        h.sync()
        val e = evidence("how many calls today")
        val candidates = h.candidates(e, ScriptRoute.DATA, ScriptMode.FALLBACK)
        val out = h.tryHandlers(candidates, e, ScriptRoute.DATA, "Monday", showFilterLine = true)
        assertNotNull(out)
        assertEquals("e1", out!!.handler.id)
        assertEquals("echo: how many calls today\nFilter: f\nRoute: script e1 v1", out.text)
        assertEquals("the first answer wins", "echo", engine.ran.last())
        assertTrue("a crashing script is skipped", "crash" in engine.ran)
        val plain = h.tryHandlers(candidates, e, ScriptRoute.DATA, "Monday", showFilterLine = false)
        assertEquals("echo: how many calls today", plain!!.text)
    }

    @Test fun disableEnableAndUnavailableRuntime() {
        val (h, repo, engine) = setup()
        repo.put(Triple("a", "A", "")); h.sync()
        val e = evidence("how many calls")
        assertTrue(h.setEnabled("a", false).startsWith("Script a is off"))
        assertTrue(h.candidates(e, ScriptRoute.DATA, ScriptMode.FALLBACK).isEmpty())
        assertTrue(h.listText().contains("disabled"))
        assertTrue(h.setEnabled("a", true).startsWith("Script a is on"))
        assertEquals(1, h.candidates(e, ScriptRoute.DATA, ScriptMode.FALLBACK).size)
        assertTrue(h.setEnabled("zzz", false).startsWith("There is no installed script"))
        engine.available = false
        assertNull(h.tryHandlers(h.candidates(e, ScriptRoute.DATA, ScriptMode.FALLBACK), e, ScriptRoute.DATA, "Monday", true))
        assertTrue(h.statusText().contains("not available"))
    }

    @Test fun stuckScriptIsTurnedOff() {
        val (h, repo, _) = setup()
        repo.put(Triple("stuck", "hang", ",\"priority\":5"), Triple("ok1", "fine", ""))
        h.sync()
        val e = evidence("how many calls")
        val out = h.tryHandlers(h.candidates(e, ScriptRoute.DATA, ScriptMode.FALLBACK), e, ScriptRoute.DATA, "Monday", false)
        assertEquals("fine", out!!.text)
        assertTrue("stuck" in h.disabled())
        assertEquals(listOf("ok1"), h.candidates(e, ScriptRoute.DATA, ScriptMode.FALLBACK).map { it.id })
    }

    @Test fun sourceCanBeChanged() {
        val (h, repo, _) = setup()
        h.setSource(ScriptSourceRef("me", "repo", "dev"))
        repo.put(Triple("a", "A", "")); h.sync()
        assertTrue(repo.requested.first().startsWith("https://raw.githubusercontent.com/me/repo/dev/scripts/"))
    }

    @Test fun inputJsonCarriesEvidence() {
        val (h, _, _) = setup()
        val obj = Json.parseToJsonElement(h.inputJson(evidence("how many calls yesterday"), ScriptRoute.DATA)).jsonObject
        assertEquals("how many calls yesterday", obj["text"]!!.jsonPrimitive.content)
        assertEquals("data", obj["route"]!!.jsonPrimitive.content)
        assertTrue(obj["time"].toString().contains("from"))
        assertTrue(obj["operators"].toString().contains("count"))
    }
}
