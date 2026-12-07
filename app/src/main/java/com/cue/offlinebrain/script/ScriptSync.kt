package com.cue.offlinebrain.script

/** Downloads raw files (GET). Returns bytes or throws with a readable message. */
fun interface RawFetcher {
    fun get(url: String, maxBytes: Int): ByteArray
}

sealed class SyncResult {
    data class Updated(val handlers: List<ScriptHandler>, val changed: List<String>) : SyncResult()
    data class UpToDate(val handlers: List<ScriptHandler>) : SyncResult()
    data class Failed(val reason: String) : SyncResult()
}

/**
 * Pulls `scripts/manifest.json` and every listed file from the configured GitHub repo, verifies each
 * file's SHA-256 against the manifest, and installs the set only when everything checks out.
 */
class ScriptSync(private val store: ScriptStore, private val fetcher: RawFetcher, private val clock: () -> Long = System::currentTimeMillis) {
    fun sync(): SyncResult {
        val state = store.state()
        val result = try {
            val manifestBytes = fetcher.get(state.source.rawUrl(ScriptStore.MANIFEST), ScriptManifest.MAX_MANIFEST_BYTES)
            val manifestText = manifestBytes.toString(Charsets.UTF_8)
            val manifest = ScriptManifest.parse(manifestText)
            val installed = store.manifest()
            val sameSet = installed != null && installed.handlers.map { it.id to it.sha256 }.toSet() == manifest.handlers.map { it.id to it.sha256 }.toSet()
            if (sameSet) {
                SyncResult.UpToDate(manifest.handlers)
            } else {
                val files = linkedMapOf<String, ByteArray>()
                for (h in manifest.handlers) {
                    val bytes = fetcher.get(state.source.rawUrl(h.file), ScriptManifest.MAX_SCRIPT_BYTES)
                    if (bytes.size > ScriptManifest.MAX_SCRIPT_BYTES) throw IllegalArgumentException("${h.file} is larger than 128 KB")
                    if (ScriptStore.sha256(bytes) != h.sha256) throw IllegalArgumentException("${h.file} does not match its sha256 in the manifest; nothing was installed")
                    files[h.file] = bytes
                }
                store.install(manifestText, files)
                val before = installed?.handlers?.associate { it.id to it.sha256 }.orEmpty()
                val changed = manifest.handlers.filter { before[it.id] != it.sha256 }.map { it.id }
                SyncResult.Updated(manifest.handlers, changed)
            }
        } catch (e: Exception) {
            SyncResult.Failed((e.message ?: e.javaClass.simpleName).take(200))
        }
        store.update {
            when (result) {
                is SyncResult.Failed -> it.copy(lastError = result.reason, autoSync = true)
                else -> it.copy(lastSyncAt = clock(), lastError = "", autoSync = true)
            }
        }
        return result
    }
}
