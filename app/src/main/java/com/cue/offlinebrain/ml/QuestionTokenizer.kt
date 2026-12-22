package com.cue.offlinebrain.ml

import java.util.Locale

/** Label lists of the question model. Must match ml/qu_common.py exactly (same order). */
object QuestionLabels {
    val INTENTS = listOf("none", "followup", "notifications", "sms", "calls", "alarms", "reminders", "notes")
    val SHOWS = listOf("default", "summary", "list", "read", "count", "who", "when", "latest", "first")
    val CALLKINDS = listOf("none", "missed", "received", "dialed", "rejected")
    val SMSGROUPS = listOf("none", "financial", "promotion", "otp", "contacts")
    val TAGS = listOf("O", "B-SENDER", "I-SENDER", "B-APP", "I-APP", "B-WORD", "I-WORD", "B-TIME", "I-TIME")
}

/** Turns a sentence into the model's input numbers. Must match ml/qu_common.py exactly. */
object QuestionTokenizer {
    const val MAX_LEN = 24
    const val BUCKETS = 8000
    const val N_FEATURES = 3
    private val TOKEN = Regex("[\\p{L}\\p{N}]+")

    fun tokenize(text: String): List<String> = TOKEN.findAll(text.lowercase(Locale.ROOT)).map { it.value }.toList()

    fun fnv1a(token: String): Long {
        var h = 0x811C9DC5L
        for (b in token.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xFF)
            h = (h * 0x01000193L) and 0xFFFFFFFFL
        }
        return h
    }

    fun tokenId(token: String): Int = (fnv1a(token) % BUCKETS).toInt() + 1

    /** Input numbers: token ids (0 = empty) and per word [is a saved contact name, is a saved app name, is a number]. */
    class Encoded(val tokens: List<String>, val ids: IntArray, val feats: FloatArray)

    fun encode(text: String, knownNames: Collection<String>, knownApps: Collection<String>): Encoded {
        val tokens = tokenize(text).take(MAX_LEN)
        val nameWords = knownNames.flatMap { tokenize(it) }.toSet()
        val appWords = knownApps.flatMap { tokenize(it) }.toSet()
        val ids = IntArray(MAX_LEN)
        val feats = FloatArray(MAX_LEN * N_FEATURES)
        tokens.forEachIndexed { j, t ->
            ids[j] = tokenId(t)
            feats[j * N_FEATURES] = if (t in nameWords) 1f else 0f
            feats[j * N_FEATURES + 1] = if (t in appWords) 1f else 0f
            feats[j * N_FEATURES + 2] = if (t.all { it.isDigit() }) 1f else 0f
        }
        return Encoded(tokens, ids, feats)
    }
}
