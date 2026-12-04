package com.cue.offlinebrain.events

import com.cue.offlinebrain.data.AliasMapEntity
import java.util.Locale

data class LinkedValue(
    val column: String,
    val matchedText: String,
    val canonicalValue: String,
    val isAlias: Boolean = false,
    val startIndex: Int = -1,
    val endIndex: Int = -1
)

object ValueLinker {

    fun editDistance(s1: String, s2: String): Int {
        val dp = IntArray(s2.length + 1) { it }
        for (i in 1..s1.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..s2.length) {
                val temp = dp[j]
                dp[j] = if (s1[i - 1] == s2[j - 1]) prev else 1 + minOf(prev, dp[j], dp[j - 1])
                prev = temp
            }
        }
        return dp[s2.length]
    }

    fun isFuzzyMatch(token: String, candidate: String): Boolean {
        val t = token.lowercase(Locale.ROOT).trim()
        val c = candidate.lowercase(Locale.ROOT).trim()
        if (t == c) return true
        val minLen = minOf(t.length, c.length)
        if (minLen <= 2) return false
        val dist = editDistance(t, c)
        return if (minLen < 5) dist <= 1 else dist <= 2
    }

    /**
     * Finds all matching columns and values for [token] across all value-linkable columns in [spec].
     * If an alias exists in [aliases] for this token, only that alias match is returned.
     */
    fun findAllMatches(
        token: String,
        spec: DatasetSpec,
        columnValues: Map<String, List<String>>,
        aliases: List<AliasMapEntity>
    ): List<LinkedValue> {
        val t = token.lowercase(Locale.ROOT).trim()
        if (t.isBlank() || isStopword(t)) return emptyList()

        val results = mutableListOf<LinkedValue>()

        // 1. Check aliases for this spec
        for (col in spec.columns) {
            if (!col.valueLinkable) continue
            val cat = col.aliasCategory ?: col.name
            val aliasMatches = aliases.filter { it.category.equals(cat, ignoreCase = true) && isFuzzyMatch(t, it.alias) }
            for (am in aliasMatches) {
                results.add(
                    LinkedValue(
                        column = col.name,
                        matchedText = t,
                        canonicalValue = am.canonical,
                        isAlias = true
                    )
                )
            }
        }
        if (results.isNotEmpty()) {
            return results
        }

        // 2. Check candidate values across all linkable columns in spec
        // An exact (case-insensitive) value beats fuzzy neighbours: "alice" is Alice, not Voice.
        val exact = spec.columns.filter { it.valueLinkable }.flatMap { col ->
            columnValues[col.name].orEmpty().filter { it.equals(t, ignoreCase = true) }
                .map { LinkedValue(column = col.name, matchedText = t, canonicalValue = it, isAlias = false) }
        }
        if (exact.isNotEmpty()) return exact

        for (col in spec.columns) {
            if (!col.valueLinkable) continue
            val candidates = columnValues[col.name].orEmpty()
            for (cand in candidates) {
                if (isFuzzyMatch(t, cand)) {
                    results.add(
                        LinkedValue(
                            column = col.name,
                            matchedText = t,
                            canonicalValue = cand,
                            isAlias = false
                        )
                    )
                }
            }
        }
        return results
    }

    /**
     * Finds linked values in [text] for [spec], using column values from [columnValues]
     * and aliases from [aliases]. Longest matches take precedence.
     */
    fun link(
        text: String,
        spec: DatasetSpec,
        columnValues: Map<String, List<String>>,
        aliases: List<AliasMapEntity>
    ): List<LinkedValue> {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()

        val results = mutableListOf<LinkedValue>()
        val matchedWordIndices = mutableSetOf<Int>()

        // Try n-grams from max size (4) down to 1 (longest match first)
        val maxN = minOf(4, words.size)
        for (n in maxN downTo 1) {
            for (i in 0..(words.size - n)) {
                val range = i until (i + n)
                if (range.any { it in matchedWordIndices }) continue

                val ngram = words.subList(i, i + n).joinToString(" ").lowercase(Locale.ROOT).trim()
                if (ngram.isBlank() || isStopword(ngram)) continue

                var bestMatch: LinkedValue? = null

                // 1. Check aliases for relevant categories
                for (col in spec.columns) {
                    if (!col.valueLinkable) continue
                    val cat = col.aliasCategory ?: col.name
                    val aliasMatch = aliases.firstOrNull { it.category.equals(cat, ignoreCase = true) && isFuzzyMatch(ngram, it.alias) }
                    if (aliasMatch != null) {
                        bestMatch = LinkedValue(
                            column = col.name,
                            matchedText = ngram,
                            canonicalValue = aliasMatch.canonical,
                            isAlias = true
                        )
                        break
                    }
                }

                // 2. Check candidate values per column
                if (bestMatch == null) {
                    for (col in spec.columns) {
                        if (!col.valueLinkable) continue
                        val exact = columnValues[col.name].orEmpty().firstOrNull { it.equals(ngram, ignoreCase = true) }
                        if (exact != null) {
                            bestMatch = LinkedValue(column = col.name, matchedText = ngram, canonicalValue = exact, isAlias = false)
                            break
                        }
                    }
                }
                if (bestMatch == null) {
                    for (col in spec.columns) {
                        if (!col.valueLinkable) continue
                        val candidates = columnValues[col.name].orEmpty()
                        val matchedCandidate = candidates.firstOrNull { isFuzzyMatch(ngram, it) }
                        if (matchedCandidate != null) {
                            bestMatch = LinkedValue(
                                column = col.name,
                                matchedText = ngram,
                                canonicalValue = matchedCandidate,
                                isAlias = false
                            )
                            break
                        }
                    }
                }

                if (bestMatch != null) {
                    results.add(bestMatch)
                    matchedWordIndices.addAll(range)
                }
            }
        }

        return results
    }

    private val STOPWORDS = setOf(
        "the", "a", "an", "is", "are", "was", "were", "of", "in", "to", "for",
        "from", "with", "about", "me", "my", "any", "all", "on", "at", "did",
        "do", "does", "get", "got", "received", "there", "have", "has", "had",
        "give", "show", "read", "list", "who", "when", "what", "which", "how",
        "messaged", "texted", "called", "sent"
    )

    fun isStopword(word: String): Boolean = word.lowercase(Locale.ROOT).trim() in STOPWORDS
}
