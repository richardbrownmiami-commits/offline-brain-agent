package com.cue.offlinebrain.script

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * WP8: runs scripts/tools/test_scripts.js with Node (present on the CI runner). It executes every shipped
 * handler with the exact PRELUDE/EPILOGUE from ScriptEngine.kt against a fake host and checks the hashes.
 * Skipped where Node isn't installed; QuickJS itself runs only on the phone.
 */
class ShippedScriptsJsTest {
    @Test fun shippedScriptsPassTheirChecks() {
        val script = listOf(File("../scripts/tools/test_scripts.js"), File("scripts/tools/test_scripts.js")).firstOrNull { it.isFile }
        assumeTrue("scripts/tools/test_scripts.js not found", script != null)
        val node = runCatching {
            ProcessBuilder("node", "--version").redirectErrorStream(true).start().also { it.waitFor(10, TimeUnit.SECONDS) }.exitValue() == 0
        }.getOrDefault(false)
        assumeTrue("node is not installed", node)
        val process = ProcessBuilder("node", script!!.absolutePath).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor(60, TimeUnit.SECONDS)
        println(output)
        assertEquals("script checks failed:\n$output", 0, process.exitValue())
    }
}
