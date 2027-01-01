package com.cue.offlinebrain.agent

import com.cue.offlinebrain.session.CallKind
import com.cue.offlinebrain.session.SessionFilters
import com.cue.offlinebrain.session.SessionType
import com.cue.offlinebrain.session.ShowMode
import com.cue.offlinebrain.session.SmsGroup
import com.cue.offlinebrain.session.TimeWindow
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import java.util.Locale

/**
 * What a data question means, without its exact words. "missed calls today" and "aaj kitne miss call aaye"
 * give the same shape, so they count as the same question. Built only from the filters the fixed rules
 * (or the small question model) already picked.
 *
 * [time] is a relative time ("today", "last 5 h") that is worked out again whenever the question is answered,
 * null for all saved history, or "date:<label>" for a fixed calendar date (counted, but never auto-answered).
 */
data class QuestionShape(
    val types: Set<SessionType> = emptySet(),
    val callKind: CallKind? = null,
    val smsGroup: SmsGroup? = null,
    val sender: String? = null,
    val app: String? = null,
    val words: List<String> = emptyList(),
    val time: String? = null,
    val show: ShowMode = ShowMode.SUMMARY
) {
    /** Only questions with a relative time (or no time) can be answered again by themselves. */
    val autoEligible: Boolean get() = time == null || !time.startsWith(DATE_PREFIX)

    /** Stable text used for counting: same meaning, same key. */
    val key: String get() = listOf(
        types.map { it.name }.sorted().joinToString("+"),
        callKind?.name.orEmpty(), smsGroup?.name.orEmpty(),
        sender?.lowercase(Locale.ROOT).orEmpty(), app?.lowercase(Locale.ROOT).orEmpty(),
        words.map { it.lowercase(Locale.ROOT) }.sorted().joinToString("+"),
        time.orEmpty(), show.name
    ).joinToString("|")

    /** Plain words for the question: "Who: missed calls · from Papa · today". */
    fun label(): String {
        val what = if (types.isEmpty()) "all data" else types.sortedBy { it.ordinal }.joinToString(" + ") { t ->
            when (t) {
                SessionType.CALLS -> (callKind?.let { (if (it == CallKind.DIALED) "outgoing" else it.label.lowercase(Locale.ROOT)) + " " } ?: "") + "calls"
                SessionType.SMS -> (when (smsGroup) {
                    SmsGroup.FINANCIAL -> "bank/payment "; SmsGroup.PROMOTION -> "ad/offer "; SmsGroup.OTP -> "OTP "
                    SmsGroup.CONTACTS -> "personal "; SmsGroup.OTHER -> "other "; null -> ""
                }) + "texts"
                else -> t.label.lowercase(Locale.ROOT)
            }
        }
        val parts = buildList {
            add(what)
            sender?.let { add("from $it") }
            app?.let { add("in $it") }
            if (words.isNotEmpty()) add("about ‘${words.joinToString(" ")}’")
            add(time?.removePrefix(DATE_PREFIX) ?: "all history")
        }.joinToString(" · ")
        val lead = when (show) {
            ShowMode.WHO -> "Who: "; ShowMode.WHEN -> "When: "; ShowMode.LATEST -> "Latest: "; ShowMode.FIRST -> "First: "
            ShowMode.LIST -> "List: "; ShowMode.READ -> "Read: "; else -> ""
        }
        return (lead + parts).replaceFirstChar { it.uppercase() }
    }

    /** The filters to answer this question again now (relative times are worked out from [now]). */
    fun toFilters(now: Long, zone: ZoneId): SessionFilters = SessionFilters(
        types = types, sender = sender, app = app, callKind = callKind, smsGroup = smsGroup, words = words,
        time = time?.let { windowFor(it, now, zone) }, show = show
    )

    fun encode(): String = listOf(
        types.joinToString("+") { it.name }, callKind?.name.orEmpty(), smsGroup?.name.orEmpty(), sender.orEmpty(), app.orEmpty(),
        words.joinToString("\u0001"), time.orEmpty(), show.name
    ).joinToString(",") { b64(it) }

    companion object {
        const val DATE_PREFIX = "date:"
        private val RELATIVE = setOf("today", "yesterday", "day before yesterday", "this morning", "this evening", "last 7 days")
        private val LAST = Regex("^last (\\d+) (h|min|weeks?)$")

        /** COUNT and SUMMARY ask the same thing, so they count as one question (answered as a summary). */
        fun from(f: SessionFilters): QuestionShape = QuestionShape(
            types = f.types, callKind = f.callKind, smsGroup = f.smsGroup, sender = f.sender, app = f.app, words = f.words,
            time = f.time?.let { timeToken(it.label) },
            show = if (f.show == ShowMode.COUNT) ShowMode.SUMMARY else f.show
        )

        fun timeToken(label: String): String? = when {
            label == "all saved history" -> null
            label in RELATIVE || LAST.matches(label) -> label
            else -> DATE_PREFIX + label
        }

        /** Works a relative time out again; a fixed date cannot be, so it gives null (all history is never guessed). */
        fun windowFor(token: String, now: Long, zone: ZoneId): TimeWindow? {
            val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return when (token) {
                "today" -> TimeWindow.today(now, zone)
                "yesterday" -> TimeWindow.yesterday(now, zone)
                "day before yesterday" -> TimeWindow.dayWindow(day.minusDays(2), zone, "day before yesterday")
                "this morning" -> TimeWindow(day.atTime(5, 0).atZone(zone).toInstant().toEpochMilli(), day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), "this morning")
                "this evening" -> TimeWindow(day.atTime(18, 0).atZone(zone).toInstant().toEpochMilli(), now, "this evening")
                "last 7 days" -> TimeWindow.lastHours(now, 24 * 7, "last 7 days")
                else -> LAST.matchEntire(token)?.let { m ->
                    val n = m.groupValues[1].toLong()
                    when (m.groupValues[2]) {
                        "h" -> TimeWindow.lastHours(now, n, token)
                        "min" -> TimeWindow(now - n * 60_000L, now, token)
                        else -> TimeWindow.lastHours(now, n * 24 * 7, token)
                    }
                }
            }
        }

        fun decode(text: String): QuestionShape? = runCatching {
            val p = text.split(",").map { unb64(it) }
            if (p.size < 8) return null
            QuestionShape(
                types = p[0].split("+").filter { it.isNotBlank() }.map { SessionType.valueOf(it) }.toSet(),
                callKind = p[1].ifBlank { null }?.let { CallKind.valueOf(it) },
                smsGroup = p[2].ifBlank { null }?.let { SmsGroup.valueOf(it) },
                sender = p[3].ifBlank { null }, app = p[4].ifBlank { null },
                words = p[5].split("\u0001").filter { it.isNotBlank() },
                time = p[6].ifBlank { null }, show = ShowMode.valueOf(p[7])
            )
        }.getOrNull()

        internal fun b64(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
        internal fun unb64(s: String): String = String(Base64.getDecoder().decode(s), Charsets.UTF_8)
    }
}
