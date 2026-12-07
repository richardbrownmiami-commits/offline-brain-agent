package com.cue.offlinebrain.script

import com.cue.offlinebrain.events.DatabaseQueryRunner
import com.cue.offlinebrain.router.Evidence
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.ZonedDateTime
import java.util.Locale

data class ScriptOutcome(val handler: ScriptHandler, val text: String)

/** Coordinates installed script handlers: choosing, running, chat commands and syncing. */
class ScriptHandlers(
    val store: ScriptStore,
    private val engine: ScriptEngine,
    private val runner: () -> DatabaseQueryRunner,
    private val web: WebFetcher?,
    private val raw: RawFetcher,
    private val now: () -> ZonedDateTime,
    private val onEvent: (activity: String, status: String, detail: String) -> Unit = { _, _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis
) {
    fun manifest(): ScriptManifest? = store.manifest()
    fun disabled(): Set<String> = store.state().disabled

    fun candidates(evidence: Evidence, route: ScriptRoute, mode: ScriptMode): List<ScriptHandler> =
        ScriptSelector.candidates(manifest(), disabled(), evidence, route, mode)

    fun forRoute(evidence: Evidence, route: ScriptRoute): List<ScriptHandler> =
        ScriptSelector.forRoute(manifest(), disabled(), evidence, route)

    fun inputJson(e: Evidence, route: ScriptRoute): String = buildJsonObject {
        put("text", e.original)
        put("body", e.body)
        put("form", e.form.name.lowercase(Locale.ROOT))
        put("questionWord", e.questionWord)
        put("route", route.name.lowercase(Locale.ROOT))
        put("personal", e.personalReference)
        putJsonArray("words") { e.body.split(' ').filter { it.isNotBlank() }.forEach { add(JsonPrimitive(it)) } }
        putJsonArray("operators") { e.operators.forEach { add(JsonPrimitive(it.name.lowercase(Locale.ROOT))) } }
        putJsonArray("concepts") { e.concepts.map { it.label }.distinct().forEach { add(JsonPrimitive(it)) } }
        val range = e.timeRange
        if (range == null) put("time", JsonNull) else putJsonObject("time") {
            put("from", range.startMillis); put("to", range.endMillis); put("label", range.label)
        }
        putJsonArray("values") {
            e.linkedValues.forEach { (dataset, lv) ->
                add(buildJsonObject {
                    put("dataset", dataset); put("column", lv.column); put("value", lv.canonicalValue); put("matched", lv.matchedText)
                })
            }
        }
    }.toString()

    /** Tries handlers in order; the first that answers wins. Failures are logged and skipped. */
    fun tryHandlers(handlers: List<ScriptHandler>, evidence: Evidence, route: ScriptRoute, weekStart: String, showFilterLine: Boolean): ScriptOutcome? {
        if (handlers.isEmpty() || !engine.available) return null
        for (handler in handlers.take(MAX_TRIES)) {
            val source = store.source(handler)
            if (source == null) {
                onEvent("script_failed", "error", "${handler.id}: file missing or does not match its sha256")
                continue
            }
            val host = ScriptHostApi(
                runner = runner(), handler = handler, now = now, weekStart = weekStart,
                web = if (handler.network) web else null, deadlineAtMillis = clock() + TIMEOUT_MS
            )
            when (val result = engine.run(source, inputJson(evidence, route), host, TIMEOUT_MS)) {
                is ScriptRunResult.Failed -> {
                    onEvent("script_failed", "error", "${handler.id} v${handler.version}: ${result.reason}")
                    if (result.timedOut) {
                        // A script that never returns is turned off until the user re-enables or updates it.
                        store.update { it.copy(disabled = it.disabled + handler.id) }
                        onEvent("script_disabled", "warning", "${handler.id}: timed out")
                    }
                }
                is ScriptRunResult.Answered -> if (result.answer.handled) {
                    onEvent("script_answered", "ok", "${handler.id} v${handler.version}")
                    return ScriptOutcome(handler, format(handler, result.answer, showFilterLine))
                }
            }
        }
        return null
    }

    private fun format(handler: ScriptHandler, answer: ScriptAnswer, showFilterLine: Boolean): String = buildString {
        append(answer.text.trim())
        if (showFilterLine) {
            answer.filter?.let { append("\nFilter: ").append(it) }
            append("\nRoute: script ").append(handler.id).append(" v").append(handler.version)
        }
    }

    fun listText(): String {
        val m = manifest()
        val state = store.state()
        if (m == null || m.handlers.isEmpty()) {
            return "No scripts installed. Type ‘update scripts’ to download them from ${state.source.label}."
        }
        return buildString {
            append("Installed scripts (${m.handlers.size}) from ${state.source.label}:")
            m.handlers.sortedBy { it.id }.forEach { h ->
                append("\n• ").append(h.id).append(" v").append(h.version)
                append(" · ").append(h.mode.name.lowercase(Locale.ROOT))
                append(" · ").append(h.routes.joinToString("/") { it.name.lowercase(Locale.ROOT) })
                if (h.network) append(" · web")
                if (h.id in state.disabled) append(" · disabled")
                if (h.description.isNotBlank()) append("\n  ").append(h.description)
            }
            append("\nType ‘disable script <id>’, ‘update scripts’ or ‘rollback scripts’.")
        }
    }

    fun statusText(): String {
        val s = store.state()
        val m = manifest()
        return buildString {
            append("Scripts: ").append(m?.handlers?.size ?: 0).append(" installed, runtime ")
            append(if (engine.available) "QuickJS ready" else "not available")
            append("\nSource: ").append(s.source.label)
            append("\nLast update: ").append(if (s.lastSyncAt == 0L) "never" else java.text.DateFormat.getDateTimeInstance().format(s.lastSyncAt))
            if (s.lastError.isNotBlank()) append("\nLast error: ").append(s.lastError)
            if (s.disabled.isNotEmpty()) append("\nDisabled: ").append(s.disabled.sorted().joinToString(", "))
            append("\nRollback available: ").append(if (store.hasPrevious()) "yes" else "no")
        }
    }

    fun sync(): String = when (val r = ScriptSync(store, raw, clock).sync()) {
        is SyncResult.Updated -> {
            onEvent("scripts_updated", "ok", "${r.handlers.size} handlers, changed: ${r.changed.joinToString(",")}")
            "Scripts updated from ${store.state().source.label}: ${r.handlers.size} installed" +
                (if (r.changed.isNotEmpty()) ", new or changed: ${r.changed.joinToString(", ")}." else ".") +
                " They work right away. Type ‘scripts’ to see them."
        }
        is SyncResult.UpToDate -> "Scripts are already up to date (${r.handlers.size} installed)."
        is SyncResult.Failed -> {
            onEvent("scripts_update_failed", "error", r.reason)
            "I couldn't update scripts: ${r.reason}. The installed scripts were left unchanged."
        }
    }

    /** On app open: only after the user opted in with "update scripts", at most every 6 hours. */
    fun shouldAutoSync(): Boolean {
        val s = store.state()
        return s.autoSync && clock() - s.lastSyncAt >= AUTO_SYNC_INTERVAL_MS
    }

    fun rollback(): String = if (store.rollback()) {
        onEvent("scripts_rolled_back", "ok", "")
        "Rolled back to the previous scripts (${manifest()?.handlers?.size ?: 0} installed)."
    } else "There is no earlier script set to roll back to."

    fun setEnabled(id: String, enabled: Boolean): String {
        if (manifest()?.handler(id) == null) return "There is no installed script called $id. Type ‘scripts’ to see them."
        store.update { s -> s.copy(disabled = if (enabled) s.disabled - id else s.disabled + id) }
        return if (enabled) "Script $id is on again." else "Script $id is off. Type ‘enable script $id’ to turn it back on."
    }

    fun setSource(ref: ScriptSourceRef): String {
        store.update { it.copy(source = ref) }
        return "Scripts will come from ${ref.label}. Type ‘update scripts’ to download them now."
    }

    companion object {
        const val TIMEOUT_MS = 3_000L
        const val MAX_TRIES = 3
        const val AUTO_SYNC_INTERVAL_MS = 6L * 60 * 60 * 1000
    }
}
