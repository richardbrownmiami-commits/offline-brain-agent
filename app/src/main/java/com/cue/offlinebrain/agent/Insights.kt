package com.cue.offlinebrain.agent

import com.cue.offlinebrain.attention.AttentionClassifier
import com.cue.offlinebrain.attention.AttentionKind
import com.cue.offlinebrain.session.CallKind
import com.cue.offlinebrain.session.SessionEngine
import com.cue.offlinebrain.session.SessionItem
import com.cue.offlinebrain.session.SessionType
import com.cue.offlinebrain.session.SmsGroup
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class InsightLevel { URGENT, ATTENTION, SUGGESTION }

/** One thing the engine noticed in the found data. [rule] names the fixed rule, for the engine log. */
data class Insight(val level: InsightLevel, val rule: String, val english: String, val hinglish: String) {
    fun text(hinglish: Boolean) = if (hinglish) this.hinglish else english
}

/**
 * The "important and suggestions" layer. Fixed rules only (no AI), run over the rows a question already found:
 * - missed calls from a saved contact you haven't called back (3 in 2 hours = urgent), same rule as Needs attention;
 * - bills, payments due and "action required" texts/notifications, using the Needs attention word lists;
 * - money that left your bank account in the last 24 hours;
 * - a reminder or alarm coming up in the next 3 hours;
 * - notes still open after 3 days.
 * Facts (names, amounts, times) are copied from the rows, never made up.
 */
object InsightRules {
    const val HOUR = 3_600_000L
    const val MAX = 3
    private val CHAT_APPS = listOf("whatsapp", "telegram", "messenger", "instagram", "signal", "snapchat")
    private val MONEY_OUT = Regex("\\b(debited|spent|paid|withdrawn|sent)\\b", RegexOption.IGNORE_CASE)
    private val MONEY_IN = Regex("\\b(credited|received|refund(ed)?)\\b", RegexOption.IGNORE_CASE)
    private val AMOUNT = Regex("(?:₹|rs\\.?|inr)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
    private val NUMBER_ONLY = Regex("[+()\\d\\s-]+")

    /**
     * @param items the rows the question found.
     * @param laterCalls every saved call from the oldest recent missed call until now, to see if you called back.
     */
    fun find(items: List<SessionItem>, laterCalls: List<SessionItem>, now: Long, zone: ZoneId): List<Insight> {
        val out = mutableListOf<Insight>()
        out += missedCalls(items, laterCalls, now, zone)
        out += bills(items, now, zone)
        moneyOut(items, now)?.let { out += it }
        out += upcoming(items, now, zone)
        openNotes(items, now)?.let { out += it }
        return out.sortedBy { it.level.ordinal }.take(MAX)
    }

    /** Oldest missed call [find] looks at, so the caller can fetch later calls once. Null: no recent missed call. */
    fun missedSince(items: List<SessionItem>, now: Long): Long? =
        items.filter { it.type == SessionType.CALLS && it.callKind == CallKind.MISSED && it.time >= now - 48 * HOUR }.minOfOrNull { it.time }

    private fun clock(ms: Long, now: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val c = t.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
        return when (t.toLocalDate()) {
            today -> c
            today.minusDays(1) -> "yesterday $c"
            today.plusDays(1) -> "tomorrow $c"
            else -> t.format(DateTimeFormatter.ofPattern("d MMM h:mm a", Locale.ENGLISH))
        }
    }

    private fun day(ms: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))

    private fun missedCalls(items: List<SessionItem>, laterCalls: List<SessionItem>, now: Long, zone: ZoneId): List<Insight> {
        val missed = items.filter { it.type == SessionType.CALLS && it.callKind == CallKind.MISSED && it.time >= now - 48 * HOUR }
        return missed.groupBy { it.who.trim() }.mapNotNull { (who, rows) ->
            // Same rule as Needs attention: only saved contacts, not bare numbers.
            if (who.isBlank() || who.matches(NUMBER_ONLY) || who.equals("unknown", true)) return@mapNotNull null
            val last = rows.maxOf { it.time }
            val spoke = laterCalls.any { c ->
                c.type == SessionType.CALLS && c.who.trim().equals(who, true) && c.time > last &&
                    (c.callKind == CallKind.DIALED || (c.callKind == CallKind.RECEIVED && (c.durationSec ?: 0) > 0))
            }
            if (spoke) return@mapNotNull null
            val n = rows.size
            val burst = rows.count { it.time >= last - 2 * HOUR }
            val t = clock(last, now, zone)
            if (n >= 2) Insight(
                if (burst >= 3) InsightLevel.URGENT else InsightLevel.ATTENTION, "missed_call_no_callback",
                "$who called $n times (last at $t) and you haven't called back. Call back?",
                "$who ne $n baar call kiya (last $t), aapne abhi tak call back nahi kiya. Call back karein?"
            ) else Insight(
                InsightLevel.ATTENTION, "missed_call_no_callback",
                "You missed $who's call at $t and haven't called back yet. Call back?",
                "$who ki call $t pe miss hui, abhi tak call back nahi kiya. Call back karein?"
            )
        }
    }

    private fun bills(items: List<SessionItem>, now: Long, zone: ZoneId): List<Insight> {
        val startToday = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val seen = mutableSetOf<String>()
        return items.asSequence()
            .filter { (it.type == SessionType.SMS || it.type == SessionType.NOTIFICATIONS) && it.time >= now - 7 * 24 * HOUR && it.smsGroup != SmsGroup.OTP }
            .mapNotNull { item ->
                val chat = item.type == SessionType.NOTIFICATIONS && CHAT_APPS.any { item.app.contains(it, true) }
                val d = AttentionClassifier.detect(item.who, item.text, item.time, billsOnly = chat, zone = zone) ?: return@mapNotNull null
                if (d.dueAt != null && d.dueAt < startToday) return@mapNotNull null          // already past
                if (d.dueAt == null && item.time < now - 3 * 24 * HOUR) return@mapNotNull null // old, no date
                val who = SessionEngine.readableWho(item).ifBlank { item.app }
                if (!seen.add("$who|${d.amount}")) return@mapNotNull null
                val amount = if (d.amount.isNotBlank()) " (${d.amount})" else ""
                if (d.kind == AttentionKind.BILL) {
                    val soon = d.dueAt != null && d.dueAt < startToday + 2 * 24 * HOUR
                    val dueEn = d.dueAt?.let { " — due ${day(it, zone)}" } ?: ""
                    val dueHi = d.dueAt?.let { " — ${day(it, zone)} tak bharna hai" } ?: ""
                    Insight(if (soon) InsightLevel.URGENT else InsightLevel.ATTENTION, "bill_due",
                        "Bill or payment from $who$amount$dueEn.", "$who ka bill/payment$amount$dueHi.")
                } else {
                    val preview = item.text.replace(Regex("\\s+"), " ").trim().let { if (it.length > 60) it.take(60).trimEnd() + "…" else it }
                    Insight(InsightLevel.ATTENTION, "action_needed",
                        "$who says you need to act: “$preview”", "$who ke hisaab se kuch karna hai: “$preview”")
                }
            }.take(2).toList()
    }

    private fun moneyOut(items: List<SessionItem>, now: Long): Insight? {
        val rows = items.filter {
            it.type == SessionType.SMS && it.smsGroup == SmsGroup.FINANCIAL && it.time >= now - 24 * HOUR &&
                MONEY_OUT.containsMatchIn(it.text) && !MONEY_IN.containsMatchIn(it.text) && AMOUNT.containsMatchIn(it.text)
        }
        if (rows.isEmpty()) return null
        val amounts = rows.mapNotNull { AMOUNT.find(it.text)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() }
        val total = String.format(Locale.ENGLISH, "%,.0f", amounts.sum())
        val n = rows.size
        return Insight(InsightLevel.SUGGESTION, "money_left_account",
            "₹$total left your account in $n payment${if (n == 1) "" else "s"} in the last 24 h. Check ${if (n == 1) "it's" else "they're all"} yours.",
            "Pichle 24 ghante mein $n payment se ₹$total account se gaye. Check kar lo sab aapke hi hain.")
    }

    private fun upcoming(items: List<SessionItem>, now: Long, zone: ZoneId): List<Insight> =
        items.filter { (it.type == SessionType.ALARMS || it.type == SessionType.REMINDERS) && it.time in (now + 1)..(now + 3 * HOUR) && !it.text.endsWith("(off)") }
            .sortedBy { it.time }.take(1).map {
                val what = if (it.type == SessionType.REMINDERS) "reminder" else "alarm"
                val name = it.text.ifBlank { what }
                Insight(InsightLevel.SUGGESTION, "coming_up",
                    "Coming up: $what “$name” at ${clock(it.time, now, zone)}.",
                    "Aane wala $what: “$name”, ${clock(it.time, now, zone)} baje.")
            }

    private fun openNotes(items: List<SessionItem>, now: Long): Insight? {
        val open = items.count { it.type == SessionType.NOTES && !it.text.endsWith("(done)") && it.time < now - 3 * 24 * HOUR }
        if (open == 0) return null
        return Insight(InsightLevel.SUGGESTION, "old_open_notes",
            "$open note${if (open == 1) " is" else "s are"} still open after 3+ days. Mark ${if (open == 1) "it" else "them"} done if finished.",
            "$open note 3 din se zyada se khule hain. Ho gaye ho to done mark kar do.")
    }
}

/** Puts the natural answer and the insights together: urgent first, then the answer, then attention and suggestions. */
object AnswerComposer {
    fun compose(answer: String, insights: List<Insight>, hinglish: Boolean): String {
        if (insights.isEmpty()) return answer
        val urgent = insights.filter { it.level == InsightLevel.URGENT }
        val attention = insights.filter { it.level == InsightLevel.ATTENTION }
        val suggest = insights.filter { it.level == InsightLevel.SUGGESTION }
        return buildString {
            urgent.forEach { append("🚨 ").append(it.text(hinglish)).append('\n') }
            if (urgent.isNotEmpty()) append('\n')
            append(answer)
            if (attention.isNotEmpty()) {
                append("\n\n").append(if (hinglish) "⚠ Dhyan dein:" else "⚠ Needs attention:")
                attention.forEach { append("\n• ").append(it.text(hinglish)) }
            }
            if (suggest.isNotEmpty()) {
                append("\n\n").append(if (hinglish) "💡 Sujhav:" else "💡 Suggestion:")
                suggest.forEach { append("\n• ").append(it.text(hinglish)) }
            }
        }
    }
}
