package com.cue.offlinebrain.ml

/** Raw scores from the model, one row per head. */
class RawOutputs(
    val intent: FloatArray,
    val show: FloatArray,
    val call: FloatArray,
    val sms: FloatArray,
    /** MAX_LEN rows of TAGS scores. */
    val tags: Array<FloatArray>
)

/** Runs the model. The app uses [TfliteQuestionModel]; tests use a fake. */
fun interface QuestionModelRunner {
    fun run(ids: IntArray, feats: FloatArray): RawOutputs
}

/** What the model thinks the sentence asks for. It only names filters; the app's fixed search does the rest. */
data class ModelGuess(
    val intent: String,
    val intentScore: Float,
    val show: String,
    val showScore: Float,
    val callKind: String,
    val callScore: Float,
    val smsGroup: String,
    val smsScore: Float,
    val sender: String?,
    val app: String?,
    val words: List<String>,
    val time: String?
) {
    val isData: Boolean get() = intent != "none"
}

object QuestionDecoder {
    private fun best(scores: FloatArray, labels: List<String>): Pair<String, Float> {
        var k = 0
        for (i in scores.indices) if (scores[i] > scores[k]) k = i
        return labels[k] to scores[k]
    }

    /** Joins B-/I- tagged words into phrases: "B-SENDER neha I-SENDER sharma" -> "neha sharma". */
    fun spans(tokens: List<String>, tags: List<String>, kind: String): List<String> {
        val out = mutableListOf<String>()
        var cur = mutableListOf<String>()
        tokens.forEachIndexed { i, t ->
            val g = tags.getOrElse(i) { "O" }
            when {
                g == "B-$kind" -> { if (cur.isNotEmpty()) out += cur.joinToString(" "); cur = mutableListOf(t) }
                g == "I-$kind" -> cur += t       // a stray I- starts a phrase too
                else -> { if (cur.isNotEmpty()) out += cur.joinToString(" "); cur = mutableListOf() }
            }
        }
        if (cur.isNotEmpty()) out += cur.joinToString(" ")
        return out
    }

    fun decode(tokens: List<String>, raw: RawOutputs): ModelGuess {
        val (intent, iS) = best(raw.intent, QuestionLabels.INTENTS)
        val (show, sS) = best(raw.show, QuestionLabels.SHOWS)
        val (call, cS) = best(raw.call, QuestionLabels.CALLKINDS)
        val (sms, mS) = best(raw.sms, QuestionLabels.SMSGROUPS)
        val tags = tokens.indices.map { best(raw.tags[it], QuestionLabels.TAGS).first }
        return ModelGuess(
            intent, iS, show, sS, call, cS, sms, mS,
            sender = spans(tokens, tags, "SENDER").firstOrNull(),
            app = spans(tokens, tags, "APP").firstOrNull(),
            words = spans(tokens, tags, "WORD"),
            time = spans(tokens, tags, "TIME").firstOrNull()
        )
    }
}

/** Sentence in, guess out. Null when there is no model or the sentence has no words. */
class QuestionUnderstanding(private val runner: QuestionModelRunner?) {
    val available: Boolean get() = runner != null

    fun guess(text: String, knownNames: Collection<String>, knownApps: Collection<String>): ModelGuess? {
        val r = runner ?: return null
        val enc = QuestionTokenizer.encode(text, knownNames, knownApps)
        if (enc.tokens.isEmpty()) return null
        return runCatching { QuestionDecoder.decode(enc.tokens, r.run(enc.ids, enc.feats)) }.getOrNull()
    }
}
