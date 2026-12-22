package com.cue.offlinebrain.ml

import com.cue.offlinebrain.session.CallKind
import com.cue.offlinebrain.session.SessionFilters
import com.cue.offlinebrain.session.SessionParser
import com.cue.offlinebrain.session.SessionType
import com.cue.offlinebrain.session.ShowMode
import com.cue.offlinebrain.session.SmsGroup
import com.cue.offlinebrain.session.TimeWindow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Turns a [ModelGuess] into search filters. The fixed word rules always win: the model only fills a filter the
 * rules left unchanged. Scores below the thresholds are ignored.
 */
object ModelFilters {
    /** Lowest score at which a message with no data word may OPEN a search. */
    const val OPEN_SCORE = 0.85f
    /** Lowest score for using one head (show, call kind, SMS group) or for a follow-up. */
    const val USE_SCORE = 0.6f

    fun typeOf(intent: String): SessionType? = when (intent) {
        "notifications" -> SessionType.NOTIFICATIONS
        "sms" -> SessionType.SMS
        "calls" -> SessionType.CALLS
        "alarms" -> SessionType.ALARMS
        "reminders" -> SessionType.REMINDERS
        "notes" -> SessionType.NOTES
        else -> null
    }

    private fun showOf(s: String): ShowMode? = when (s) {
        "summary" -> ShowMode.SUMMARY; "list" -> ShowMode.LIST; "read" -> ShowMode.READ; "count" -> ShowMode.COUNT
        "who" -> ShowMode.WHO; "when" -> ShowMode.WHEN; "latest" -> ShowMode.LATEST; "first" -> ShowMode.FIRST
        else -> null
    }

    private fun callOf(s: String): CallKind? = when (s) {
        "missed" -> CallKind.MISSED; "received" -> CallKind.RECEIVED; "dialed" -> CallKind.DIALED; "rejected" -> CallKind.REJECTED
        else -> null
    }

    private fun smsOf(s: String): SmsGroup? = when (s) {
        "financial" -> SmsGroup.FINANCIAL; "promotion" -> SmsGroup.PROMOTION; "otp" -> SmsGroup.OTP; "contacts" -> SmsGroup.CONTACTS
        else -> null
    }

    /** Time words the session rules don't know yet: "yesterday evening", "last night", "since morning", "2 hours ago". */
    fun parseTime(text: String, now: Long, zone: ZoneId): TimeWindow? {
        val t = " " + SessionParser.normalize(text) + " "
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun at(day: LocalDate, h: Int) = day.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
        fun part(day: LocalDate, label: String, from: Int, to: Int) = TimeWindow(at(day, from), minOf(if (to == 24) at(day.plusDays(1), 0) else at(day, to), now), label)
        val yday = today.minusDays(1)
        Regex(" (\\d+|an|a|one|two|three|four|five|six) (hours?|hrs?|minutes?|mins?) ago ").find(t)?.let { m ->
            val n = mapOf("an" to 1L, "a" to 1L, "one" to 1L, "two" to 2L, "three" to 3L, "four" to 4L, "five" to 5L, "six" to 6L)[m.groupValues[1]] ?: m.groupValues[1].toLong()
            return if (m.groupValues[2].startsWith("h")) TimeWindow.lastHours(now, n, "last $n h") else TimeWindow(now - n * 60_000L, now, "last $n min")
        }
        return when {
            " day before yesterday " in t -> TimeWindow.dayWindow(today.minusDays(2), zone, "day before yesterday")
            " yesterday morning " in t -> part(yday, "yesterday morning", 5, 12)
            " yesterday afternoon " in t -> part(yday, "yesterday afternoon", 12, 17)
            " yesterday evening " in t -> part(yday, "yesterday evening", 17, 21)
            " yesterday night " in t || " last night " in t -> TimeWindow(at(yday, 20), minOf(at(today, 6), now), "last night")
            " this afternoon " in t -> part(today, "this afternoon", 12, 17)
            " since morning " in t -> TimeWindow(at(today, 5), now, "since this morning")
            " since yesterday " in t -> TimeWindow(at(yday, 0), now, "since yesterday")
            " till now " in t -> null
            else -> SessionParser.apply(text, SessionFilters(), now, zone, emptyList(), emptyList()).filters.time
        }
    }

    /** Result: the filters, and a plain line of what the model added (empty when it added nothing). */
    data class Merge(val filters: SessionFilters, val added: List<String>)

    /**
     * [base] = filters before this message (empty for a new search), [ruled] = after the fixed rules read it.
     * The model fills only what the rules did not change.
     */
    fun merge(g: ModelGuess, base: SessionFilters, ruled: SessionFilters, now: Long, zone: ZoneId, names: List<String>, apps: List<String>): Merge {
        var f = ruled
        val added = mutableListOf<String>()
        typeOf(g.intent)?.let { t -> if (ruled.types == base.types && t !in ruled.types) { f = f.copy(types = setOf(t)); added += t.label.lowercase() } }
        if (g.showScore >= USE_SCORE) showOf(g.show)?.let { s -> if (ruled.show == base.show && s != ruled.show) { f = f.copy(show = s); added += "show: ${s.name.lowercase()}" } }
        if (g.callScore >= USE_SCORE) callOf(g.callKind)?.let { k -> if (ruled.callKind == base.callKind && k != ruled.callKind) { f = f.copy(callKind = k); added += k.label.lowercase() } }
        if (g.smsScore >= USE_SCORE) smsOf(g.smsGroup)?.let { s -> if (ruled.smsGroup == base.smsGroup && s != ruled.smsGroup) { f = f.copy(smsGroup = s); added += s.label.lowercase() } }
        g.sender?.let { v -> if (ruled.sender == base.sender) { val n = SessionParser.bestMatch(v, names) ?: v; f = f.copy(sender = n); added += "from $n" } }
        g.app?.let { v -> if (ruled.app == base.app) { val a = SessionParser.bestMatch(v, apps) ?: v; f = f.copy(app = a); added += "in $a" } }
        val newWords = g.words.filter { w -> w !in f.words && w != g.sender && w != g.app }
        if (newWords.isNotEmpty()) { f = f.copy(words = f.words + newWords); added += "about ‘${newWords.joinToString(" ")}’" }
        g.time?.let { v -> if (ruled.time == base.time) parseTime(v, now, zone)?.let { w -> f = f.copy(time = w); added += w.label } }
        // A call kind means calls; an SMS group means SMS (same as the rules).
        if (f.callKind != null && f.types.isEmpty()) f = f.copy(types = setOf(SessionType.CALLS))
        if (f.smsGroup != null && f.types.isEmpty()) f = f.copy(types = setOf(SessionType.SMS))
        return Merge(f, added)
    }
}
