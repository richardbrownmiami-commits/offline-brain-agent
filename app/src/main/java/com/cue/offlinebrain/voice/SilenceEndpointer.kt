package com.cue.offlinebrain.voice

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Decides when Vosk should stop listening: after the user has spoken and then been quiet for [silenceMs]
 * (1.3 s by default). Pure Kotlin so it can be unit-tested without a phone.
 *
 * The countdown only starts once Vosk has recognised at least one word, so a door bang alone never ends it.
 * After that, the 1.3 s restarts whenever Vosk's words change or the sound is clearly louder than the
 * background noise. The background level is learned from the quietest moments, so a fan or traffic does
 * not keep it listening. Before any word, it waits (the chat screen's 12-second limit still applies).
 */
class SilenceEndpointer(
    private val silenceMs: Long = DEFAULT_SILENCE_MS,
    private val minSpeechRms: Double = 350.0,
    private val speechOverNoise: Double = 2.5
) {
    private var noiseFloor = -1.0
    private var heardSpeech = false
    private var lastSpeechAt = 0L

    val speechHeard: Boolean get() = heardSpeech

    /**
     * Feed one chunk of audio. [rms] is its loudness (see [rms]), [wordsChanged] true when Vosk's text changed.
     * Returns true when listening should stop now.
     */
    fun onChunk(rms: Double, wordsChanged: Boolean, nowMs: Long): Boolean {
        noiseFloor = when {
            noiseFloor < 0 -> rms
            rms < noiseFloor -> noiseFloor * 0.7 + rms * 0.3
            else -> noiseFloor * 0.995 + rms * 0.005
        }
        val loud = rms >= max(minSpeechRms, noiseFloor * speechOverNoise)
        if (wordsChanged) heardSpeech = true
        if (loud || wordsChanged) {
            lastSpeechAt = nowMs
            return false
        }
        return heardSpeech && nowMs - lastSpeechAt >= silenceMs
    }

    companion object {
        const val DEFAULT_SILENCE_MS = 1_300L

        /** Loudness of 16-bit little-endian mono PCM. */
        fun rms(pcm: ByteArray, count: Int): Double {
            val samples = count / 2
            if (samples <= 0) return 0.0
            var sum = 0.0
            var i = 0
            while (i + 1 < samples * 2) {
                val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toDouble()
                sum += s * s
                i += 2
            }
            return sqrt(sum / samples)
        }
    }
}
