package com.cue.offlinebrain.agent

/** Where the engine keeps its counts and log. The app uses encrypted storage; tests use memory. */
interface TextStore {
    fun read(): String?
    fun write(value: String)
}

class MemoryTextStore(private var value: String? = null) : TextStore {
    override fun read(): String? = value
    override fun write(value: String) { this.value = value }
}

/**
 * Counts how often each question (by meaning, see [QuestionShape]) is asked. A question asked [threshold] times
 * in the last [windowDays] days is a "usual question": the app answers it by itself when it opens.
 * Counts are never cleared by the app; only "Reset question counts" (typed YES) clears them.
 */
class QuestionStats(private val store: TextStore, val threshold: Int = 10, val windowDays: Int = 30) {
    data class Entry(val shape: QuestionShape, val times: List<Long>, val total: Int) {
        fun recent(now: Long, windowMs: Long) = times.count { it >= now - windowMs }
    }
    data class Habit(val shape: QuestionShape, val count: Int)

    private val windowMs get() = windowDays * 24L * 3_600_000L
    private var entries: MutableMap<String, Entry>? = null
    private var greetedAt = 0L

    @Synchronized private fun load(): MutableMap<String, Entry> {
        entries?.let { return it }
        val map = LinkedHashMap<String, Entry>()
        store.read()?.lineSequence()?.forEach { line ->
            val p = line.split('\t')
            when {
                p.size == 2 && p[0] == "G" -> greetedAt = p[1].toLongOrNull() ?: 0L
                p.size == 4 && p[0] == "Q" -> QuestionShape.decode(p[1])?.let { s ->
                    map[s.key] = Entry(s, p[3].split(' ').mapNotNull { it.toLongOrNull() }, p[2].toIntOrNull() ?: 0)
                }
            }
        }
        entries = map
        return map
    }

    @Synchronized private fun save() {
        val map = entries ?: return
        store.write(buildString {
            append("G\t").append(greetedAt).append('\n')
            map.values.forEach { e -> append("Q\t").append(e.shape.encode()).append('\t').append(e.total).append('\t').append(e.times.joinToString(" ")).append('\n') }
        })
    }

    /** Adds one ask. Returns how many times it was asked in the last [windowDays] days, this one included. */
    @Synchronized fun record(shape: QuestionShape, now: Long): Int {
        val map = load()
        val old = map[shape.key]
        // Ask times older than the window no longer count; only they are dropped. The all-time total stays.
        val times = ((old?.times ?: emptyList()).filter { it >= now - windowMs } + now).takeLast(500)
        map[shape.key] = Entry(shape, times, (old?.total ?: 0) + 1)
        save()
        return times.size
    }

    /** Usual questions, most asked first, at most [limit]. */
    @Synchronized fun habits(now: Long, limit: Int = 3): List<Habit> = load().values
        .filter { it.shape.autoEligible }
        .map { Habit(it.shape, it.recent(now, windowMs)) }
        .filter { it.count >= threshold }
        .sortedByDescending { it.count }
        .take(limit)

    /** Every counted question, most asked in the window first. */
    @Synchronized fun all(now: Long): List<Pair<Entry, Int>> = load().values.map { it to it.recent(now, windowMs) }
        .sortedWith(compareByDescending<Pair<Entry, Int>> { it.second }.thenByDescending { it.first.total })

    @Synchronized fun lastGreetedAt(): Long { load(); return greetedAt }
    @Synchronized fun markGreeted(now: Long) { load(); greetedAt = now; save() }

    @Synchronized fun reset() {
        entries = LinkedHashMap()
        greetedAt = 0L
        save()
    }
}

/** One line of the engine log: how one message was understood and answered. */
data class EngineLogEntry(
    val at: Long,
    val question: String,
    val understood: String,
    val source: String,
    val found: Int,
    val rules: String,
    val reply: String,
    val millis: Long,
    val askedTimes: Int = 0
)

/** The engine log: the newest [max] answers, so you can see how the app understood and answered each question. */
class EngineLog(private val store: TextStore, val max: Int = 300) {
    private var rows: ArrayDeque<EngineLogEntry>? = null

    @Synchronized private fun load(): ArrayDeque<EngineLogEntry> {
        rows?.let { return it }
        val list = ArrayDeque<EngineLogEntry>()
        store.read()?.lineSequence()?.forEach { line ->
            val p = line.split('\t')
            if (p.size >= 8) runCatching {
                list.addLast(EngineLogEntry(p[0].toLong(), QuestionShape.unb64(p[1]), QuestionShape.unb64(p[2]), QuestionShape.unb64(p[3]),
                    p[4].toInt(), QuestionShape.unb64(p[5]), QuestionShape.unb64(p[6]), p[7].toLong(), p.getOrNull(8)?.toIntOrNull() ?: 0))
            }
        }
        rows = list
        return list
    }

    @Synchronized fun add(entry: EngineLogEntry) {
        val list = load()
        list.addLast(entry.copy(question = entry.question.take(300), reply = entry.reply.take(600), understood = entry.understood.take(300)))
        while (list.size > max) list.removeFirst()
        store.write(list.joinToString("\n") { e ->
            listOf(e.at.toString(), QuestionShape.b64(e.question), QuestionShape.b64(e.understood), QuestionShape.b64(e.source), e.found.toString(),
                QuestionShape.b64(e.rules), QuestionShape.b64(e.reply), e.millis.toString(), e.askedTimes.toString()).joinToString("\t")
        })
    }

    /** Newest first. */
    @Synchronized fun entries(): List<EngineLogEntry> = load().toList().asReversed()

    @Synchronized fun clear() { rows = ArrayDeque(); store.write("") }
}
