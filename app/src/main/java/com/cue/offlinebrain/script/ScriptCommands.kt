package com.cue.offlinebrain.script

import java.util.Locale

/** Where the user says a sentence should have gone. Stored per exact normalised sentence. */
sealed class RouteTarget {
    data class Builtin(val route: ScriptRoute) : RouteTarget()
    data class Script(val id: String) : RouteTarget()

    fun encode(): String = when (this) {
        is Builtin -> route.name.lowercase(Locale.ROOT)
        is Script -> "script:$id"
    }

    fun label(): String = when (this) {
        is Builtin -> when (route) {
            ScriptRoute.DATA -> "a phone-data question"
            ScriptRoute.WEB -> "a web question"
            ScriptRoute.KNOWLEDGE -> "a general-knowledge question"
            ScriptRoute.CHAT -> "conversation"
            ScriptRoute.ANY -> "any handler"
        }
        is Script -> "script $id"
    }

    companion object {
        fun decode(value: String): RouteTarget? {
            val v = value.trim().lowercase(Locale.ROOT)
            if (v.startsWith("script:")) return v.removePrefix("script:").takeIf { ScriptManifest.ID_PATTERN.matches(it) }?.let(::Script)
            return ScriptRoute.parse(v)?.takeIf { it != ScriptRoute.ANY }?.let(::Builtin)
        }
    }
}

/** Chat commands for script handlers and route corrections. Closed vocabulary; typed only, no buttons. */
sealed class ScriptCommand {
    object ListScripts : ScriptCommand()
    object Update : ScriptCommand()
    object Rollback : ScriptCommand()
    object Status : ScriptCommand()
    data class SetEnabled(val id: String, val enabled: Boolean) : ScriptCommand()
    data class Source(val owner: String, val repo: String, val branch: String) : ScriptCommand()
    /** "that's a web question", "use script busiest_hour": re-route the previous sentence and remember it. */
    data class Correct(val target: RouteTarget) : ScriptCommand()
    /** "forget that": remove the last saved route correction. */
    object Forget : ScriptCommand()
    /** "web search <query>" / "search the web for <query>": run the web route for this one sentence. */
    data class WebSearch(val query: String) : ScriptCommand()

    companion object {
        private val SOURCE = Regex("^scripts? source ([A-Za-z0-9_.-]{1,39})/([A-Za-z0-9_.-]{1,100})(?:@([A-Za-z0-9_./-]{1,100}))?$")
        private val TOGGLE = Regex("^(enable|disable|turn on|turn off) script ([a-z0-9_]{1,40})$")
        private val USE_SCRIPT = Regex("^(?:no )?(?:use|try|answer with|answer that with|that's for|that is for) script ([a-z0-9_]{1,40})$")
        private val CORRECT = Regex(
            "^(?:no |nope |wrong )?(?:that's|that is|that was|this is|it's|it is|it was|thats) (?:a |an )?" +
                "(web|internet|online|google|data|database|phone data|my data|knowledge|general knowledge|chat|conversation|small talk)" +
                "(?: question| search| query| one| thing)?$"
        )
        private val WEB = Regex("^(?:web search|search the web for|search the web|search online for|look up online|look online for) (.{2,200})$")

        fun normalize(text: String): String = text.lowercase(Locale.ROOT)
            .replace('\u2019', '\'')
            .replace(Regex("[^\\p{L}\\p{N}'@/._\\s-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.')

        fun parse(text: String): ScriptCommand? {
            val raw = text.trim()
            val n = normalize(raw)
            when (n) {
                "scripts", "list scripts", "show scripts", "my scripts" -> return ListScripts
                "update scripts", "sync scripts", "refresh scripts", "reload scripts" -> return Update
                "rollback scripts", "roll back scripts", "undo scripts update" -> return Rollback
                "scripts status", "script status" -> return Status
                "forget that", "forget that route", "forget that correction" -> return Forget
            }
            SOURCE.matchEntire(raw.trim().replace(Regex("\\s+"), " ").let { s ->
                // keep owner/repo/branch case; only the command words are case-insensitive
                val idx = s.lowercase(Locale.ROOT).indexOf("source ")
                if (idx < 0) s else s.substring(0, idx).lowercase(Locale.ROOT) + s.substring(idx)
            })?.let { m ->
                return Source(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifBlank { "main" })
            }
            TOGGLE.matchEntire(n)?.let { m ->
                val on = m.groupValues[1] == "enable" || m.groupValues[1] == "turn on"
                return SetEnabled(m.groupValues[2], on)
            }
            USE_SCRIPT.matchEntire(n)?.let { return Correct(RouteTarget.Script(it.groupValues[1])) }
            CORRECT.matchEntire(n)?.let { m ->
                val route = when (m.groupValues[1]) {
                    "web", "internet", "online", "google" -> ScriptRoute.WEB
                    "data", "database", "phone data", "my data" -> ScriptRoute.DATA
                    "knowledge", "general knowledge" -> ScriptRoute.KNOWLEDGE
                    else -> ScriptRoute.CHAT
                }
                return Correct(RouteTarget.Builtin(route))
            }
            WEB.matchEntire(n)?.let { return WebSearch(it.groupValues[1].trim()) }
            return null
        }
    }
}
