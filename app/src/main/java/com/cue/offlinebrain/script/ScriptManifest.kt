package com.cue.offlinebrain.script

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.util.Locale

/** When a script handler is tried: before the built-in handlers, or only after they could not answer. */
enum class ScriptMode { FIRST, FALLBACK }

/** Router outcomes a handler can serve. WEB is reached only through a typed route correction. */
enum class ScriptRoute { DATA, CHAT, KNOWLEDGE, WEB, ANY;
    companion object {
        fun parse(value: String): ScriptRoute? = entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
    }
}

/**
 * Evidence conditions a sentence must meet before a handler is tried automatically. Every non-empty
 * condition must hold. A handler with no conditions never runs automatically; it runs only when the
 * user routes a sentence to it ("use script <id>").
 */
data class MatchRule(
    val allWords: List<String> = emptyList(),
    val anyWords: List<String> = emptyList(),
    val noneWords: List<String> = emptyList(),
    val forms: Set<String> = emptySet(),
    val questionWords: Set<String> = emptySet(),
    val operators: Set<String> = emptySet(),
    val concepts: Set<String> = emptySet()
) {
    val isEmpty: Boolean get() = allWords.isEmpty() && anyWords.isEmpty() && forms.isEmpty() &&
        questionWords.isEmpty() && operators.isEmpty() && concepts.isEmpty()
}

data class ScriptHandler(
    val id: String,
    val file: String,
    val version: Int,
    val sha256: String,
    val description: String,
    val mode: ScriptMode,
    val routes: Set<ScriptRoute>,
    val match: MatchRule,
    val network: Boolean,
    val priority: Int
)

data class ScriptManifest(val version: Int, val handlers: List<ScriptHandler>) {
    fun handler(id: String): ScriptHandler? = handlers.firstOrNull { it.id == id }

    companion object {
        const val MAX_MANIFEST_BYTES = 64 * 1024
        const val MAX_SCRIPT_BYTES = 128 * 1024
        const val MAX_HANDLERS = 50
        private const val MAX_WORDS = 40
        val ID_PATTERN = Regex("^[a-z0-9_]{1,40}$")
        val FILE_PATTERN = Regex("^[a-z0-9_]{1,40}\\.js$")
        private val SHA_PATTERN = Regex("^[0-9a-f]{64}$")
        private val WORD_PATTERN = Regex("^[\\p{L}\\p{N}_' ]{1,40}$")
        private val json = Json { ignoreUnknownKeys = true; isLenient = false }

        /** Parses and validates a manifest. Throws [IllegalArgumentException] with a readable reason. */
        fun parse(text: String): ScriptManifest {
            require(text.toByteArray(Charsets.UTF_8).size <= MAX_MANIFEST_BYTES) { "manifest is larger than 64 KB" }
            val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
                ?: throw IllegalArgumentException("manifest is not a JSON object")
            val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: 1
            val list = root["handlers"] as? JsonArray ?: throw IllegalArgumentException("manifest has no handlers array")
            require(list.size <= MAX_HANDLERS) { "manifest lists more than $MAX_HANDLERS handlers" }
            val handlers = list.mapIndexed { index, element ->
                val obj = element as? JsonObject ?: throw IllegalArgumentException("handler #${index + 1} is not an object")
                parseHandler(obj, index)
            }
            val dupes = handlers.groupBy { it.id }.filterValues { it.size > 1 }.keys
            require(dupes.isEmpty()) { "duplicate handler id: ${dupes.first()}" }
            return ScriptManifest(version, handlers)
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.words(key: String): List<String> {
            val arr = this[key] as? JsonArray ?: return emptyList()
            require(arr.size <= MAX_WORDS) { "'$key' has more than $MAX_WORDS entries" }
            return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase(Locale.ROOT)?.trim() }
                .filter { it.isNotBlank() }
                .onEach { require(WORD_PATTERN.matches(it)) { "'$key' contains an invalid word: $it" } }
        }

        private fun parseHandler(obj: JsonObject, index: Int): ScriptHandler {
            val id = obj.str("id")?.trim().orEmpty()
            require(ID_PATTERN.matches(id)) { "handler #${index + 1} has an invalid id (use a-z, 0-9, _)" }
            val file = obj.str("file")?.trim().orEmpty()
            require(FILE_PATTERN.matches(file)) { "handler $id has an invalid file name (use a-z, 0-9, _ and .js)" }
            val sha = obj.str("sha256")?.trim()?.lowercase(Locale.ROOT).orEmpty()
            require(SHA_PATTERN.matches(sha)) { "handler $id needs a sha256 of its file" }
            val mode = when (obj.str("mode")?.lowercase(Locale.ROOT)) {
                null, "", "fallback" -> ScriptMode.FALLBACK
                "first" -> ScriptMode.FIRST
                else -> throw IllegalArgumentException("handler $id has an unknown mode")
            }
            val routes = (obj["routes"] as? JsonArray)?.map { el ->
                val name = (el as? JsonPrimitive)?.contentOrNull.orEmpty()
                ScriptRoute.parse(name) ?: throw IllegalArgumentException("handler $id has an unknown route '$name'")
            }?.toSet()?.ifEmpty { null } ?: setOf(ScriptRoute.ANY)
            val m = obj["match"] as? JsonObject ?: JsonObject(emptyMap())
            val match = MatchRule(
                allWords = m.words("allWords"),
                anyWords = m.words("anyWords"),
                noneWords = m.words("noneWords"),
                forms = m.words("forms").map { it.uppercase(Locale.ROOT) }.toSet(),
                questionWords = m.words("questionWords").toSet(),
                operators = m.words("operators").map { it.uppercase(Locale.ROOT) }.toSet(),
                concepts = m.words("concepts").toSet()
            )
            return ScriptHandler(
                id = id,
                file = file,
                version = (obj["version"] as? JsonPrimitive)?.intOrNull ?: 1,
                sha256 = sha,
                description = obj.str("description")?.take(200).orEmpty(),
                mode = mode,
                routes = routes,
                match = match,
                network = (obj["network"] as? JsonPrimitive)?.booleanOrNull ?: false,
                priority = ((obj["priority"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(-100, 100)
            )
        }
    }
}
