package com.cue.offlinebrain.script

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** WP8: typed chat commands for scripts and route corrections (closed vocabulary, no buttons). */
class ScriptCommandsTest {
    @Test fun managementCommands() {
        assertEquals(ScriptCommand.ListScripts, ScriptCommand.parse("scripts"))
        assertEquals(ScriptCommand.ListScripts, ScriptCommand.parse("Show scripts"))
        assertEquals(ScriptCommand.Update, ScriptCommand.parse("update scripts"))
        assertEquals(ScriptCommand.Update, ScriptCommand.parse("Sync scripts."))
        assertEquals(ScriptCommand.Rollback, ScriptCommand.parse("rollback scripts"))
        assertEquals(ScriptCommand.Status, ScriptCommand.parse("scripts status"))
        assertEquals(ScriptCommand.Forget, ScriptCommand.parse("forget that"))
        assertEquals(ScriptCommand.SetEnabled("busiest_hour", false), ScriptCommand.parse("disable script busiest_hour"))
        assertEquals(ScriptCommand.SetEnabled("busiest_hour", true), ScriptCommand.parse("Enable script busiest_hour"))
    }

    @Test fun sourceKeepsCase() {
        assertEquals(ScriptCommand.Source("Richard-B", "Offline.Brain", "main"), ScriptCommand.parse("scripts source Richard-B/Offline.Brain"))
        assertEquals(ScriptCommand.Source("me", "repo", "feat/wp8-quickjs-scripts"), ScriptCommand.parse("Scripts source me/repo@feat/wp8-quickjs-scripts"))
        assertNull(ScriptCommand.parse("scripts source not a repo"))
    }

    @Test fun routeCorrections() {
        assertEquals(ScriptCommand.Correct(RouteTarget.Builtin(ScriptRoute.WEB)), ScriptCommand.parse("that's a web question"))
        assertEquals(ScriptCommand.Correct(RouteTarget.Builtin(ScriptRoute.WEB)), ScriptCommand.parse("No, that was an internet search"))
        assertEquals(ScriptCommand.Correct(RouteTarget.Builtin(ScriptRoute.DATA)), ScriptCommand.parse("it's a data question"))
        assertEquals(ScriptCommand.Correct(RouteTarget.Builtin(ScriptRoute.DATA)), ScriptCommand.parse("that is my data"))
        assertEquals(ScriptCommand.Correct(RouteTarget.Builtin(ScriptRoute.KNOWLEDGE)), ScriptCommand.parse("that's general knowledge"))
        assertEquals(ScriptCommand.Correct(RouteTarget.Builtin(ScriptRoute.CHAT)), ScriptCommand.parse("that was just conversation".replace("just ", "")))
        assertEquals(ScriptCommand.Correct(RouteTarget.Script("busiest_hour")), ScriptCommand.parse("use script busiest_hour"))
        assertEquals(ScriptCommand.WebSearch("price of gold today"), ScriptCommand.parse("web search price of gold today"))
        assertEquals(ScriptCommand.WebSearch("ada lovelace"), ScriptCommand.parse("Search the web for Ada Lovelace"))
    }

    @Test fun ordinarySentencesAreNotCommands() {
        listOf(
            "that's a nice photo", "it was a good day", "I hate scripts", "who called me last", "update",
            "show me my texts", "forget it", "what is a web question", "search youtube for songs", "that's data from rahul"
        ).forEach { assertNull(it, ScriptCommand.parse(it)) }
    }

    @Test fun routeTargetEncoding() {
        listOf(RouteTarget.Builtin(ScriptRoute.WEB), RouteTarget.Builtin(ScriptRoute.DATA), RouteTarget.Script("x_1")).forEach {
            assertEquals(it, RouteTarget.decode(it.encode()))
        }
        assertNull(RouteTarget.decode("script:../evil"))
        assertNull(RouteTarget.decode("any"))
        assertNull(RouteTarget.decode("nonsense"))
    }
}
