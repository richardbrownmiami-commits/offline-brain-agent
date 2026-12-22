package com.cue.offlinebrain.router

/** The kinds of saved data the start rule can open. */
enum class DataType(val label: String) {
    CALLS("calls"), SMS("text messages"), NOTIFICATIONS("notifications"), MEMORY("notes")
}

/** A message that passed the start rule: starter word first, then at least one data type word. */
data class StartMatch(val starter: String, val types: Set<DataType>, val rest: String) {
    val memoryOnly: Boolean get() = types == setOf(DataType.MEMORY)
}

/**
 * Stage one of the data search: a message searches saved calls, texts, notifications or notes ONLY when
 *  1. it starts with "check", "show", "show me" or "tell me" (nothing before it, not even "please"), and
 *  2. it names a data type: call/calls/called, sms/text/texts, notification/notifications, note/notes/memory.
 * "message"/"messages" alone is not a type word ("check WhatsApp message" does not search); say "text" or "sms".
 * Everything else goes to normal chat and never queries this data. No AI: fixed word lists only.
 */
object StartRule {
    /** Longest first so "show me" wins over "show". */
    val STARTERS = listOf("tell me", "show me", "check", "show")

    private val TYPE_WORDS: Map<String, DataType> = buildMap {
        listOf("call", "calls", "called", "calllog").forEach { put(it, DataType.CALLS) }
        listOf("sms", "smses", "text", "texts", "texted").forEach { put(it, DataType.SMS) }
        listOf("notification", "notifications", "notif", "notifs").forEach { put(it, DataType.NOTIFICATIONS) }
        listOf("note", "notes", "memory", "memories").forEach { put(it, DataType.MEMORY) }
    }

    /** "tell me a joke about calls", "show me how to block calls", "tell me what sms means": not a data request. */
    private val NOT_DATA_NEXT = setOf("a", "an", "about", "why", "something", "story", "joke", "jokes")
    private val NOT_DATA_PATTERNS = listOf(
        Regex("^how\\s+(?!many\\b|much\\b|long\\b)\\S+"),
        Regex("^what\\s+(is|are|was|does|do)\\b"),
        Regex("^what's\\b|^whats\\b"),
        Regex("\\b(mean|means|meaning|definition)$")
    )

    fun starterOf(normalized: String): String? =
        STARTERS.firstOrNull { normalized == it || normalized.startsWith("$it ") }

    /** Words that name each data type. */
    fun wordsFor(type: DataType): Set<String> = TYPE_WORDS.filterValues { it == type }.keys

    /** True when a starter message is clearly not a data request: "tell me a joke", "show me how to …", "what sms means". */
    fun notDataRequest(normalized: String): Boolean {
        val starter = starterOf(normalized) ?: return true
        val rest = normalized.removePrefix(starter).trim()
        if (rest.isBlank()) return true
        return rest.substringBefore(' ') in NOT_DATA_NEXT || NOT_DATA_PATTERNS.any { it.containsMatchIn(rest) }
    }

    /** Null when the message must not search saved data. */
    fun match(text: String): StartMatch? {
        val normalized = Router.normalize(text)
        val starter = starterOf(normalized) ?: return null
        val rest = normalized.removePrefix(starter).trim()
        if (rest.isBlank()) return null
        val firstWord = rest.substringBefore(' ')
        if (firstWord in NOT_DATA_NEXT || NOT_DATA_PATTERNS.any { it.containsMatchIn(rest) }) return null
        val types = rest.split(' ').mapNotNull { TYPE_WORDS[it] }.toSet()
        if (types.isEmpty()) return null
        return StartMatch(starter, types, rest)
    }
}
