package com.cue.offlinebrain.router

import java.util.Locale

/** One dataset concept label read from the JSON annotation file `router/concepts.json`. */
data class Concept(val word: String, val dataset: String, val label: String)

/**
 * Dataset concept labels used as Router evidence. Loaded from a bundled JSON annotation file so the
 * vocabulary is data, not code. A concept word on its own never routes a sentence to data.
 */
class ConceptLexicon(concepts: List<Concept>) {
    private val byWord: Map<String, List<Concept>> = concepts.groupBy { it.word.lowercase(Locale.ROOT) }

    val size: Int get() = byWord.size

    fun lookup(word: String): List<Concept> = byWord[word.lowercase(Locale.ROOT)].orEmpty()

    fun isConceptWord(word: String): Boolean = byWord.containsKey(word.lowercase(Locale.ROOT))

    companion object {
        private val OBJECT = Regex(
            "\\{\\s*\"word\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"dataset\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"label\"\\s*:\\s*\"([^\"]+)\"\\s*\\}"
        )

        /** Minimal parser for the annotation file's fixed shape; avoids org.json so JVM tests can load it. */
        fun parse(json: String): ConceptLexicon = ConceptLexicon(
            OBJECT.findAll(json).map { m ->
                Concept(m.groupValues[1].trim(), m.groupValues[2].trim(), m.groupValues[3].trim())
            }.toList()
        )

        val default: ConceptLexicon by lazy {
            val text = ConceptLexicon::class.java.getResourceAsStream("/router/concepts.json")
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                .orEmpty()
            parse(text)
        }
    }
}
