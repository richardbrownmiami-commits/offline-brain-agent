package com.cue.offlinebrain.script

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** What a script answered. [handled] false means "not mine": the next handler or the built-in reply is used. */
data class ScriptAnswer(val handled: Boolean, val text: String, val filter: String? = null)

sealed class ScriptRunResult {
    data class Answered(val answer: ScriptAnswer, val logs: List<String>) : ScriptRunResult()
    data class Failed(val reason: String, val timedOut: Boolean = false) : ScriptRunResult()
}

/** Runs one script source with the given input. Implementations must sandbox the script. */
interface ScriptEngine {
    val available: Boolean
    fun run(source: String, inputJson: String, host: ScriptHostApi, timeoutMs: Long): ScriptRunResult
}

object ScriptProtocol {
    /**
     * Prelude given to every script. Scripts define `function answer(input)` and return a string,
     * `{text, filter}` or `{handled:false}`. `brain.*` is the only access to the phone.
     */
    const val PRELUDE = """
var brain = (function () {
  function call(name, arg) {
    var r = JSON.parse(__host(name, JSON.stringify(arg === undefined ? null : arg)));
    if (!r.ok) throw new Error(r.error);
    return r.value;
  }
  return {
    query: function (q) { return call('query', q || {}); },
    count: function (q) { var c = Object.assign({}, q || {}); c.count = true; return call('query', c).count; },
    time: function (phrase) { return call('time', String(phrase || '')); },
    now: function () { return call('now', null); },
    fetch: function (url) { return call('fetch', String(url || '')); },
    log: function (msg) { call('log', String(msg)); },
    ago: function (ms) {
      var d = Math.max(0, call('now', null) - ms);
      if (d < 60000) return 'just now';
      if (d < 3600000) return Math.floor(d / 60000) + 'm ago';
      if (d < 86400000) return Math.floor(d / 3600000) + 'h ago';
      return Math.floor(d / 86400000) + 'd ago';
    }
  };
})();
var fetch = undefined, XMLHttpRequest = undefined;
"""

    const val EPILOGUE = """
;(function () {
  if (typeof answer !== 'function') return JSON.stringify({ handled: false, text: '', error: 'script has no answer(input) function' });
  var r = answer(JSON.parse(__input));
  if (r === null || r === undefined || r === false) return JSON.stringify({ handled: false, text: '' });
  if (typeof r === 'string') return JSON.stringify({ handled: r.length > 0, text: r });
  return JSON.stringify({ handled: r.handled !== false && !!r.text, text: String(r.text || ''), filter: r.filter ? String(r.filter) : null });
})();
"""

    private val json = Json { ignoreUnknownKeys = true }

    fun parseResult(result: String?): ScriptAnswer {
        val obj = runCatching { json.parseToJsonElement(result.orEmpty()) as? JsonObject }.getOrNull()
            ?: return ScriptAnswer(false, "")
        val text = (obj["text"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(MAX_TEXT)
        val handled = ((obj["handled"] as? JsonPrimitive)?.booleanOrNull ?: false) && text.isNotBlank()
        val filter = (obj["filter"] as? JsonPrimitive)?.contentOrNull?.take(300)?.takeIf { it.isNotBlank() }
        return ScriptAnswer(handled, text, filter)
    }

    const val MAX_TEXT = 4000
}
