package com.cue.offlinebrain.voice

/** Turns a chat answer into words worth saying: drops emoji, bullets and symbols; hidden OTPs say "hidden". */
object SpeechText {
    fun clean(text: String): String {
        var s = text.take(2_500)
        s = s.replace(Regex("[\\u2022\\u25CF*]{3,}"), " hidden ")
        s = s.replace(Regex("[•●▪·|]+"), ", ")
        s = s.replace(Regex("[\\p{So}\\p{Sk}\\p{Cs}\\uFE0F\\u200D]"), " ")
        s = s.replace(Regex("[#_*`~<>\\[\\]{}]"), " ")
        s = s.replace(Regex("\\s*,\\s*(,\\s*)+"), ", ")
        s = s.replace(Regex("[ \\t]+"), " ").replace(Regex("\\s*\\n\\s*"), ". ")
        s = s.replace(Regex("\\.\\s*\\.(\\s*\\.)*"), ".").replace(Regex("^[\\s,.]+"), "")
        return s.trim()
    }
}
