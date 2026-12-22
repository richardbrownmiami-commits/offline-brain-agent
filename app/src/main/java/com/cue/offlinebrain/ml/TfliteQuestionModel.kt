package com.cue.offlinebrain.ml

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The small on-device question model (app/src/main/assets/question_model.tflite, about 0.6 MB, trained by
 * ml/train.py on made-up sentences). Runs fully offline with TensorFlow Lite on armeabi-v7a. It only labels
 * the words of a question (data type, sender, app, time, words to find); it never writes answers or SQL.
 */
class TfliteQuestionModel private constructor(private val interpreter: Interpreter) : QuestionModelRunner {
    companion object {
        const val ASSET = "question_model.tflite"

        fun load(context: Context): TfliteQuestionModel? = runCatching {
            val bytes = context.assets.open(ASSET).use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            buffer.put(bytes); buffer.rewind()
            TfliteQuestionModel(Interpreter(buffer, Interpreter.Options().setNumThreads(2)))
        }.onFailure { com.cue.offlinebrain.diagnostics.CrashLog.record("QMODEL", "question model failed to load", it) }.getOrNull()
    }

    @Synchronized
    override fun run(ids: IntArray, feats: FloatArray): RawOutputs {
        val n = QuestionTokenizer.MAX_LEN
        val f = QuestionTokenizer.N_FEATURES
        val inputs = mapOf<String, Any>(
            "ids" to arrayOf(ids),
            "feats" to arrayOf(Array(n) { j -> FloatArray(f) { k -> feats[j * f + k] } })
        )
        val intent = arrayOf(FloatArray(QuestionLabels.INTENTS.size))
        val show = arrayOf(FloatArray(QuestionLabels.SHOWS.size))
        val call = arrayOf(FloatArray(QuestionLabels.CALLKINDS.size))
        val sms = arrayOf(FloatArray(QuestionLabels.SMSGROUPS.size))
        val tags = arrayOf(Array(n) { FloatArray(QuestionLabels.TAGS.size) })
        val outputs = mapOf<String, Any>("intent" to intent, "show" to show, "call" to call, "sms" to sms, "tags" to tags)
        interpreter.runSignature(inputs, outputs, "serving_default")
        return RawOutputs(intent[0], show[0], call[0], sms[0], tags[0])
    }
}
