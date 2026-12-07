package com.cue.offlinebrain.script

import com.cue.offlinebrain.router.Evidence

/** Picks the script handlers a sentence may go to, from evidence only. Pure; no I/O. */
object ScriptSelector {
    fun tokens(body: String): List<String> = body.split(' ').filter { it.isNotBlank() }

    private fun containsPhrase(tokens: List<String>, phrase: String): Boolean {
        val parts = tokens(phrase)
        if (parts.isEmpty()) return false
        if (parts.size == 1) return parts[0] in tokens
        for (i in 0..(tokens.size - parts.size)) {
            if (parts.indices.all { tokens[i + it] == parts[it] }) return true
        }
        return false
    }

    fun matches(rule: MatchRule, e: Evidence): Boolean {
        if (rule.isEmpty) return false
        val t = tokens(e.body)
        if (rule.allWords.any { !containsPhrase(t, it) }) return false
        if (rule.anyWords.isNotEmpty() && rule.anyWords.none { containsPhrase(t, it) }) return false
        if (rule.noneWords.any { containsPhrase(t, it) }) return false
        if (rule.forms.isNotEmpty() && e.form.name !in rule.forms) return false
        if (rule.questionWords.isNotEmpty() && (e.questionWord ?: "") !in rule.questionWords) return false
        if (rule.operators.isNotEmpty() && e.operators.none { it.name in rule.operators }) return false
        if (rule.concepts.isNotEmpty() && e.concepts.none { it.label in rule.concepts || it.word in rule.concepts }) return false
        return true
    }

    fun servesRoute(handler: ScriptHandler, route: ScriptRoute): Boolean =
        ScriptRoute.ANY in handler.routes || route in handler.routes

    /** Handlers to try automatically for this sentence, best first. */
    fun candidates(
        manifest: ScriptManifest?,
        disabled: Set<String>,
        evidence: Evidence,
        route: ScriptRoute,
        mode: ScriptMode
    ): List<ScriptHandler> {
        if (manifest == null) return emptyList()
        return manifest.handlers
            .filter { it.id !in disabled && it.mode == mode && servesRoute(it, route) && matches(it.match, evidence) }
            .sortedWith(compareByDescending<ScriptHandler> { it.priority }.thenBy { it.id })
    }

    /** Handlers for an explicitly chosen route (the user typed "that's a web question"), best first. */
    fun forRoute(manifest: ScriptManifest?, disabled: Set<String>, evidence: Evidence, route: ScriptRoute): List<ScriptHandler> {
        if (manifest == null) return emptyList()
        val serving = manifest.handlers.filter { it.id !in disabled && servesRoute(it, route) && ScriptRoute.ANY !in it.routes }
        val matched = serving.filter { matches(it.match, evidence) }
        val rest = serving.filter { it !in matched }
        return (matched + rest).sortedWith(compareByDescending<ScriptHandler> { it in matched }.thenByDescending { it.priority }.thenBy { it.id })
    }
}
