package com.cue.offlinebrain.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.cue.offlinebrain.diagnostics.CrashLog
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Offline natural voice (Piper "lessac" English, low quality = 16 kHz, int8, about 18 MB) run by sherpa-onnx.
 * Loaded the first time an answer is spoken and freed again after [IDLE_RELEASE_MS] without use,
 * so it does not hold memory on a low-RAM phone. Returns false on any problem so the caller can fall
 * back to Android's own voice.
 */
object PiperSpeech {
    private const val DIR = "piper"
    private const val MODEL = "en_US-lessac-low.onnx"
    private const val IDLE_RELEASE_MS = 90_000L
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var engine: OfflineTts? = null
    private var phonemizerReady = false
    private var releaseJob: Job? = null
    @Volatile var lastError: String = "none"
        private set

    fun bundled(context: Context): Boolean =
        runCatching { context.assets.list(DIR)?.contains(MODEL) == true }.getOrDefault(false)

    private fun load(context: Context): OfflineTts {
        engine?.let { return it }
        val app = context.applicationContext
        if (!phonemizerReady) { piperPhonemizeInitialize(app); phonemizerReady = true }
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(model = "$DIR/$MODEL", tokens = "$DIR/tokens.txt"),
                numThreads = 4, debug = false, provider = "cpu"
            )
        )
        val started = System.currentTimeMillis()
        return OfflineTts(assetManager = app.assets, config = config).also {
            engine = it
            CrashLog.record("VOICE", "Piper voice loaded in ${System.currentTimeMillis() - started} ms (sample rate ${it.sampleRate()})")
        }
    }

    /** Speaks [text] and waits until it has finished playing. */
    suspend fun speak(context: Context, text: String, attributes: AudioAttributes): Boolean = withContext(Dispatchers.IO) {
        val spoken = SpeechText.clean(text)
        if (spoken.isBlank()) return@withContext true
        if (!bundled(context)) { lastError = "voice file missing"; return@withContext false }
        val job = coroutineContext[Job]
        lock.withLock {
            releaseJob?.cancel()
            var track: AudioTrack? = null
            try {
                val tts = load(context)
                val voice = tts.lang().ifBlank { "en-us" }
                val result = piperPhonemizeText(spoken, voice) ?: throw IllegalStateException("could not turn the text into sounds")
                val phonemes = try { Array(result.numSentences) { i -> result.getPhonemes(i) } } finally { result.close() }
                if (phonemes.isEmpty()) return@withLock true
                val rate = tts.sampleRate()
                val minBytes = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
                track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(maxOf(minBytes, rate * 4 * 8)) // up to 8 s queued, so making the next sentence never waits for playback
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                val player = track!!
                player.play()
                var frames = 0L
                val started = System.currentTimeMillis()
                tts.generateWithConfigAndCallback("", GenerationConfig(speed = 1.0f, sid = 0).apply { phonemeCodepoints = phonemes }) { samples ->
                    if (job?.isActive == false) 0 else {
                        player.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING); frames += samples.size; 1
                    }
                }
                CrashLog.record("VOICE", "Piper made ${frames * 1000 / rate} ms of speech in ${System.currentTimeMillis() - started} ms")
                // Wait for the queued sound to finish playing.
                val deadline = System.currentTimeMillis() + frames * 1000 / rate + 3_000
                while (job?.isActive != false && player.playbackHeadPosition < frames && System.currentTimeMillis() < deadline) Thread.sleep(40)
                job?.isActive != false
            } catch (e: Throwable) {
                lastError = (e.message ?: e.javaClass.simpleName).take(200)
                CrashLog.record("VOICE", "Piper voice failed; using Android voice", e)
                if (e is OutOfMemoryError || e is UnsatisfiedLinkError) runCatching { engine?.release() }.also { engine = null }
                false
            } finally {
                runCatching { track?.pause(); track?.flush(); track?.release() }
                releaseJob = scope.launch {
                    delay(IDLE_RELEASE_MS)
                    lock.withLock { runCatching { engine?.release() }; engine = null; CrashLog.record("VOICE", "Piper voice freed after idle") }
                }
            }
        }
    }
}
