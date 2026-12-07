package com.cue.offlinebrain.script

import android.content.Context
import com.cue.offlinebrain.data.ActivityLog
import com.cue.offlinebrain.data.BrainDatabase
import com.cue.offlinebrain.events.RoomDatabaseQueryRunner
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Android wiring for script handlers: app-private files, QuickJS, OkHttp GET and the Room reader. */
object ScriptRuntime {
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private fun getBytes(url: String, maxBytes: Int): ByteArray {
        if (!url.startsWith("https://", ignoreCase = true)) throw IOException("only https is allowed")
        val request = Request.Builder().url(url).get().header("User-Agent", "OfflineBrainAgent-scripts").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for ${url.substringAfterLast('/')}")
            val body = response.body ?: throw IOException("empty response")
            val stream = body.byteStream()
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > maxBytes) throw IOException("${url.substringAfterLast('/')} is larger than ${maxBytes / 1024} KB")
            }
            return out.toByteArray()
        }
    }

    fun create(context: Context, db: BrainDatabase): ScriptHandlers = ScriptHandlers(
        store = ScriptStore(java.io.File(context.filesDir, "scripts")),
        engine = QuickJsScriptEngine(),
        runner = { RoomDatabaseQueryRunner(db) },
        web = WebFetcher { url -> getBytes(url, ScriptHostApi.MAX_FETCH_CHARS).toString(Charsets.UTF_8) },
        raw = RawFetcher { url, max -> getBytes(url, max) },
        now = { ZonedDateTime.now(ZoneId.systemDefault()) },
        onEvent = { activity, status, detail -> ActivityLog.log(activity, ActivityLog.SOURCE_SCRIPT, status, detail) }
    )
}
