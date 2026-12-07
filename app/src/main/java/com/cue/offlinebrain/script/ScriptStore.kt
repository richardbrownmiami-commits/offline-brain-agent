package com.cue.offlinebrain.script

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.security.MessageDigest

data class ScriptSourceRef(val owner: String, val repo: String, val branch: String) {
    val label: String get() = "$owner/$repo@$branch"
    fun rawUrl(path: String): String = "https://raw.githubusercontent.com/$owner/$repo/$branch/scripts/$path"

    companion object {
        val DEFAULT = ScriptSourceRef("richardbrownmiami-commits", "offline-brain-agent", "main")
    }
}

data class ScriptState(
    val source: ScriptSourceRef = ScriptSourceRef.DEFAULT,
    val disabled: Set<String> = emptySet(),
    val lastSyncAt: Long = 0L,
    val lastError: String = "",
    /** True once the user has typed "update scripts"; only then does app open check for updates. */
    val autoSync: Boolean = false
)

/**
 * Installed handlers live in app-private storage: `scripts/current` (manifest + .js files) and
 * `scripts/previous` (the set before the last update, for "rollback scripts").
 */
class ScriptStore(private val root: File) {
    private val current = File(root, "current")
    private val previous = File(root, "previous")
    private val staging = File(root, "staging")
    private val stateFile = File(root, "state.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var cachedManifest: Pair<Long, ScriptManifest?>? = null

    fun manifest(): ScriptManifest? {
        val file = File(current, MANIFEST)
        if (!file.isFile) return null
        val stamp = file.lastModified() xor file.length()
        cachedManifest?.let { (s, m) -> if (s == stamp) return m }
        val parsed = runCatching { ScriptManifest.parse(file.readText()) }.getOrNull()
        cachedManifest = stamp to parsed
        return parsed
    }

    /** Script source, re-verified against the manifest hash on every load. */
    fun source(handler: ScriptHandler): String? {
        val file = File(current, handler.file)
        if (!file.isFile || file.length() > ScriptManifest.MAX_SCRIPT_BYTES) return null
        val bytes = file.readBytes()
        if (sha256(bytes) != handler.sha256) return null
        return bytes.toString(Charsets.UTF_8)
    }

    fun state(): ScriptState {
        if (!stateFile.isFile) return ScriptState()
        val obj = runCatching { json.parseToJsonElement(stateFile.readText()) as? JsonObject }.getOrNull() ?: return ScriptState()
        fun s(k: String) = (obj[k] as? JsonPrimitive)?.contentOrNull
        val source = ScriptSourceRef(s("owner") ?: ScriptSourceRef.DEFAULT.owner, s("repo") ?: ScriptSourceRef.DEFAULT.repo, s("branch") ?: ScriptSourceRef.DEFAULT.branch)
        val disabled = (obj["disabled"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()
        return ScriptState(source, disabled, (obj["lastSyncAt"] as? JsonPrimitive)?.longOrNull ?: 0L, s("lastError").orEmpty(), s("autoSync") == "true")
    }

    fun saveState(state: ScriptState) {
        root.mkdirs()
        val text = buildJsonObject {
            put("owner", state.source.owner); put("repo", state.source.repo); put("branch", state.source.branch)
            putJsonArray("disabled") { state.disabled.sorted().forEach { add(JsonPrimitive(it)) } }
            put("lastSyncAt", state.lastSyncAt); put("lastError", state.lastError); put("autoSync", state.autoSync.toString())
        }.toString()
        val tmp = File(root, "state.json.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(stateFile)) { stateFile.delete(); tmp.renameTo(stateFile) }
    }

    fun update(transform: (ScriptState) -> ScriptState): ScriptState = synchronized(this) {
        val next = transform(state()); saveState(next); next
    }

    /** Installs a verified set: current becomes previous, the new set becomes current. */
    fun install(manifestText: String, files: Map<String, ByteArray>) = synchronized(this) {
        staging.deleteRecursively(); staging.mkdirs()
        files.forEach { (name, bytes) -> File(staging, name).writeBytes(bytes) }
        File(staging, MANIFEST).writeText(manifestText)
        previous.deleteRecursively()
        if (current.exists() && !current.renameTo(previous)) throw IllegalStateException("could not keep the previous scripts")
        if (!staging.renameTo(current)) {
            previous.renameTo(current)
            throw IllegalStateException("could not install the new scripts")
        }
        cachedManifest = null
    }

    fun hasPrevious(): Boolean = File(previous, MANIFEST).isFile

    /** Swaps current and previous. Returns false when there is nothing to roll back to. */
    fun rollback(): Boolean = synchronized(this) {
        if (!hasPrevious()) return false
        val swap = File(root, "swap")
        swap.deleteRecursively()
        if (current.exists() && !current.renameTo(swap)) return false
        if (!previous.renameTo(current)) { swap.renameTo(current); return false }
        swap.renameTo(previous)
        cachedManifest = null
        true
    }

    companion object {
        const val MANIFEST = "manifest.json"
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
