package com.cue.offlinebrain.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import com.cue.offlinebrain.diagnostics.CrashLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/** Extracts the bundled model only after a user taps the microphone; recording resources remain session-scoped. */
class VoskSpeechController(context: Context) {
    private val appContext = context.applicationContext
    fun modelDirectory(): File = File(appContext.filesDir, MODEL_DIRECTORY)

    suspend fun ensureModel(onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val modelDir = modelDirectory()
        if (isValidModel(modelDir)) { onProgress(100); return@withContext modelDir }
        val archive = File(appContext.cacheDir, "$MODEL_DIRECTORY.zip")
        val staging = File(appContext.filesDir, "$MODEL_DIRECTORY.installing")
        try {
            CrashLog.record("VOICE", "preparing bundled Vosk English model")
            onProgress(5)
            archive.delete()
            appContext.assets.open(MODEL_ASSET_NAME).use { input ->
                FileOutputStream(archive).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        onProgress((5 + copied / (768L * 1024L)).toInt().coerceIn(5, 65))
                    }
                    output.fd.sync()
                }
            }
            if (archive.length() < 1_000_000L) throw IllegalStateException("Bundled offline model archive is unexpectedly small")
            staging.deleteRecursively()
            if (!staging.mkdirs()) throw IllegalStateException("Could not create model directory")
            try {
                ZipInputStream(archive.inputStream().buffered()).use { zip ->
                    var entry = zip.nextEntry; val buffer = ByteArray(32 * 1024)
                    while (entry != null) {
                        coroutineContext.ensureActive(); val name = entry.name.replace('\\', '/'); val relative = name.removePrefix("$MODEL_DIRECTORY/")
                        if (relative.isNotBlank() && !relative.startsWith("/") && relative.split('/').none { it == ".." }) {
                            val target = File(staging, relative); val root = staging.canonicalPath + File.separator
                            if (!target.canonicalPath.startsWith(root)) throw IllegalStateException("Unsafe path inside Vosk archive")
                            if (entry.isDirectory) target.mkdirs() else { target.parentFile?.mkdirs(); FileOutputStream(target).use { output -> while (true) { coroutineContext.ensureActive(); val n = zip.read(buffer); if (n < 0) break; output.write(buffer, 0, n) } } }
                        }
                        zip.closeEntry(); entry = zip.nextEntry
                    }
                }
                if (!isValidModel(staging)) throw IllegalStateException("Bundled archive does not contain expected Vosk English model files")
                modelDir.deleteRecursively(); if (!staging.renameTo(modelDir)) throw IllegalStateException("Could not finalize bundled Vosk model")
                onProgress(100); CrashLog.record("VOICE", "bundled Vosk English model installed"); modelDir
            } catch (e: CancellationException) { staging.deleteRecursively(); throw e }
            catch (e: Exception) { staging.deleteRecursively(); CrashLog.record("VOICE", "Vosk model extraction failed", e); throw e }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { CrashLog.record("VOICE", "bundled Vosk model setup failed", e); throw e }
        finally { archive.delete() }
    }

    suspend fun listen(modelDirectory: File, stop: Deferred<Unit>, onStarted: () -> Unit): String = withContext(Dispatchers.IO) {
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val e = SecurityException("Microphone permission is missing. Allow Microphone in app settings, then retry."); CrashLog.record("VOICE", "Vosk microphone permission missing", e); throw e
        }
        var model: Model? = null; var decoder: Recognizer? = null; var audio: AudioRecord? = null
        var focusRequest: AudioFocusRequest? = null; var focusHeld = false
        try {
            val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            focusHeld = if (Build.VERSION.SDK_INT >= 26) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setOnAudioFocusChangeListener { }.build()
                focusRequest = req; manager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else @Suppress("DEPRECATION") (manager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            if (!focusHeld) throw IllegalStateException("Audio focus is unavailable. Stop other audio playback and try again.")
            try {
                model = Model(modelDirectory.absolutePath)
                val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minBuffer <= 0) throw IllegalStateException("Android could not configure the microphone. Check microphone access and retry.")
                val bufferSize = maxOf(minBuffer, SAMPLE_RATE / 5 * 2)
                audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
                if (audio?.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("Microphone recorder did not initialize. Check microphone permission and close other recording apps.")
                decoder = Recognizer(model, SAMPLE_RATE.toFloat())
                audio!!.startRecording()
                if (audio!!.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("Microphone did not start. Check microphone permission and retry.")
                onStarted(); SpeechDiagnostics.record("VOSK", null, "Listening."); CrashLog.record("VOICE", "Vosk microphone recording started")
                // Read 100 ms at a time so the 1.3 s silence stop is accurate.
                val pcm = ByteArray(CHUNK_BYTES); val phrases = mutableListOf<String>(); var lastPartial = ""
                val endpointer = SilenceEndpointer()
                while (!stop.isCompleted) {
                    coroutineContext.ensureActive(); val count = audio!!.read(pcm, 0, pcm.size)
                    if (count < 0 && !stop.isCompleted) throw IllegalStateException("Microphone read failed (code $count). Check microphone permission and close other recording apps.")
                    if (count <= 0) continue
                    var wordsChanged = false
                    if (decoder!!.acceptWaveForm(pcm, count)) {
                        val phrase = parseText(decoder!!.result); if (phrase.isNotBlank()) { phrases += phrase; wordsChanged = true }; lastPartial = ""
                    } else {
                        val partial = parsePartial(decoder!!.partialResult)
                        if (partial != lastPartial) { wordsChanged = partial.isNotBlank(); lastPartial = partial }
                    }
                    if (endpointer.onChunk(SilenceEndpointer.rms(pcm, count), wordsChanged, System.currentTimeMillis())) {
                        CrashLog.record("VOICE", "Vosk stopped after ${SilenceEndpointer.DEFAULT_SILENCE_MS} ms of silence"); break
                    }
                }
                val finalText = parseText(decoder!!.finalResult); if (finalText.isNotBlank()) phrases += finalText
                phrases.joinToString(" ").trim()
            } catch (e: OutOfMemoryError) { CrashLog.record("VOICE", "Vosk model/recognizer/audio allocation ran out of memory", e); throw IllegalStateException("Offline speech needs more memory than is currently available. Close other apps and retry, or use Android speech.", e) }
        } catch (e: CancellationException) { SpeechDiagnostics.record("VOSK", null, "Cancelled."); CrashLog.record("VOICE", "Vosk listening cancelled"); throw e }
        catch (e: OutOfMemoryError) { SpeechDiagnostics.record("VOSK", null, "Error: offline speech needs more memory. Close other apps and retry."); CrashLog.record("VOICE", "Vosk allocation ran out of memory", e); throw IllegalStateException("Offline speech needs more memory than is currently available. Close other apps and retry.", e) }
        catch (e: Exception) { SpeechDiagnostics.record("VOSK", null, "Error: offline speech failed; check model files and microphone permission."); CrashLog.record("VOICE", "Vosk listening failed", e); throw e }
        finally {
            runCatching { audio?.stop() }.onFailure { CrashLog.record("VOICE", "microphone stop failed", it) }
            runCatching { audio?.release() }.onFailure { CrashLog.record("VOICE", "microphone release failed", it) }
            runCatching { decoder?.close() }.onFailure { CrashLog.record("VOICE", "Vosk recognizer release failed", it) }
            runCatching { model?.close() }.onFailure { CrashLog.record("VOICE", "Vosk model release failed", it) }
            try { val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager; if (focusHeld) { if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { manager.abandonAudioFocusRequest(it) } else @Suppress("DEPRECATION") manager.abandonAudioFocus(null) } }
            catch (e: Exception) { CrashLog.record("VOICE", "Vosk audio focus abandon failed", e) }
            CrashLog.record("VOICE", "Vosk recording resources released")
        }
    }
    private fun parseText(json: String): String = runCatching { JSONObject(json).optString("text").trim() }.getOrDefault("")
    private fun parsePartial(json: String): String = runCatching { JSONObject(json).optString("partial").trim() }.getOrDefault("")
    private fun isValidModel(directory: File): Boolean = File(directory, "am/final.mdl").isFile && File(directory, "conf/model.conf").isFile && File(directory, "graph/Gr.fst").isFile
    companion object { private const val SAMPLE_RATE = 16_000; private const val CHUNK_BYTES = SAMPLE_RATE / 10 * 2; private const val MODEL_DIRECTORY = "vosk-model-small-en-us-0.15"; private const val MODEL_ASSET_NAME = "$MODEL_DIRECTORY.zip" }
}
