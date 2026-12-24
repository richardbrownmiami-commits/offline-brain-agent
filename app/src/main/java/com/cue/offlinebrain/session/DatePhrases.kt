package com.cue.offlinebrain.session

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Calendar dates typed in chat: "22 december", "22dec", "dec 22", "27 feb 2025", "february", "febuery",
 * "from 22 dec till now", "from 22 dec to 28 feb", "between 1 jan and 5 jan", "since 3 march".
 *
 * Rules (fixed, no AI):
 *  - No year typed = the current year. A year typed (2025, or 25 after "day month") = that year.
 *  - A single day = that whole day. A month name alone = that whole month.
 *  - "from X till/until/to Y" = from the start of X to the end of Y ("now" / "today" = up to now).
 *  - "from X" or "since X" alone = from X up to now.
 *  - In a range where neither side has a year and the start would come after the end
 *    ("from 22 dec till 28 feb"), the start is moved back one year.
 */
object DatePhrases {
    private val MONTHS: Map<String, Int> = buildMap {
        fun m(n: Int, vararg forms: String) = forms.forEach { put(it, n) }
        m(1, "jan", "january", "janury", "januray", "janu")
        m(2, "feb", "february", "febuary", "febuery", "febrary", "febraury", "feburary", "febr")
        m(3, "mar", "march")
        m(4, "apr", "april", "aprl", "aprail")
        m(5, "may")
        m(6, "jun", "june")
        m(7, "jul", "july")
        m(8, "aug", "august", "agust", "augst")
        m(9, "sep", "sept", "september", "septmber", "setember")
        m(10, "oct", "october", "octber", "octobar")
        m(11, "nov", "november", "novmber", "novembar")
        m(12, "dec", "december", "decmber", "decmeber", "decembar", "decembr", "dicember")
    }
    /** Long month names; a word within 2 letters of one of these (and starting the same) also counts. */
    private val LONG_NAMES = mapOf(
        "january" to 1, "february" to 2, "august" to 8, "september" to 9, "october" to 10, "november" to 11, "december" to 12
    )
    /** Short words that are a month only next to a day number ("may 5"), never on their own ("may I see"). */
    private val NEEDS_DAY = setOf("may", "mar", "jun", "jul", "sep", "oct", "dec", "jan", "feb", "apr", "aug", "nov", "sept")

    fun month(word: String): Int? {
        MONTHS[word]?.let { return it }
        if (word.length < 5) return null
        return LONG_NAMES.entries.firstOrNull { (name, _) -> word.take(3) == name.take(3) && distance(word, name) <= 2 }?.value
    }

    /** One date point: a single day, or a whole month. [yearTyped] false means the current year was assumed. */
    private data class Point(val start: LocalDate, val endInclusive: LocalDate, val yearTyped: Boolean, val wholeMonth: Boolean)

    /** A found date phrase and the text with it removed. */
    data class Found(val window: TimeWindow, val rest: String)

    private const val SUFFIX = "(?:st|nd|rd|th)?"
    // "22 dec", "22nd of december 2025", "22dec", "22 dec 25"
    private val DAY_MONTH = Regex("\\b(\\d{1,2})$SUFFIX ?(?:of )?([a-z]{3,10})(?: ?(\\d{4}|'\\d{2}|\\d{2}))?\\b")
    // "dec 22", "december 22nd 2025", "dec22"
    private val MONTH_DAY = Regex("\\b([a-z]{3,10}) ?(\\d{1,2})$SUFFIX(?: (\\d{4}))?\\b")
    // "february", "feb 2025"
    private val MONTH_ONLY = Regex("\\b([a-z]{4,10})(?: (\\d{4}))?\\b")
    private val NOW_WORDS = setOf("now", "today", "present", "date", "till date", "this moment")

    /** Splits "22dec" / "dec22" so the patterns see "22 dec" / "dec 22". Only when the letters are a month. */
    private fun splitGlued(s: String): String =
        s.replace(Regex("\\b(\\d{1,2})(st|nd|rd|th)?([a-z]{3,10})\\b")) { m -> if (month(m.groupValues[3]) != null) "${m.groupValues[1]} ${m.groupValues[3]}" else m.value }
            .replace(Regex("\\b([a-z]{3,10})(\\d{1,2})\\b")) { m -> if (month(m.groupValues[1]) != null) "${m.groupValues[1]} ${m.groupValues[2]}" else m.value }

    private fun year(raw: String?, today: LocalDate): Int? {
        if (raw.isNullOrBlank()) return null
        val digits = raw.trimStart('\'')
        val n = digits.toIntOrNull() ?: return null
        return if (digits.length == 2) 2000 + n else n.takeIf { it in 1990..2100 }
    }

    private fun day(y: Int, m: Int, d: Int): LocalDate? = runCatching { LocalDate.of(y, m, d) }.getOrNull()

    /** Reads one date point at the start of [text] (already trimmed). Returns the point and how many characters it used. */
    private fun pointAt(text: String, today: LocalDate): Pair<Point, Int>? {
        DAY_MONTH.find(text)?.takeIf { it.range.first == 0 }?.let { m ->
            val mon = month(m.groupValues[2]) ?: return@let
            var yRaw = m.groupValues[3].ifBlank { null }
            var used = m.range.last + 1
            // "22 dec 27 feb": a 2-digit number followed by a month is the next day, not a year.
            // "22 dec 27 feb": a 2-digit number followed by a month is the next day, not a year; so is "22 dec 10 am".
            if (yRaw != null && yRaw.length == 2) {
                val after = text.substring(used).trim().substringBefore(' ')
                if (month(after) != null || after in setOf("am", "pm", "a", "p", "oclock", "o'clock", "h", "hrs", "hours", "times")) {
                    yRaw = null; used = m.groups[2]!!.range.last + 1
                }
            }
            val y = year(yRaw, today)
            val d = day(y ?: today.year, mon, m.groupValues[1].toInt()) ?: return null
            return Point(d, d, y != null, false) to used
        }
        MONTH_DAY.find(text)?.takeIf { it.range.first == 0 }?.let { m ->
            val mon = month(m.groupValues[1]) ?: return@let
            val y = year(m.groupValues[3].ifBlank { null }, today)
            val d = day(y ?: today.year, mon, m.groupValues[2].toInt()) ?: return null
            return Point(d, d, y != null, false) to (m.range.last + 1)
        }
        MONTH_ONLY.find(text)?.takeIf { it.range.first == 0 }?.let { m ->
            val word = m.groupValues[1]
            if (word in NEEDS_DAY && m.groupValues[2].isBlank()) return@let
            val mon = month(word) ?: return@let
            val y = year(m.groupValues[2].ifBlank { null }, today)
            val ym = YearMonth.of(y ?: today.year, mon)
            return Point(ym.atDay(1), ym.atEndOfMonth(), y != null, true) to (m.range.last + 1)
        }
        return null
    }

    private val FMT_DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val FMT_MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
    private fun label(p: Point) = if (p.wholeMonth) p.start.format(FMT_MONTH) else p.start.format(FMT_DAY)
    private fun startMs(d: LocalDate, zone: ZoneId) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun endMs(d: LocalDate, zone: ZoneId) = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1

    private val RANGE_START = Regex(" (?:from|since|between|starting) ")
    private val RANGE_JOIN = Regex("^(?:till|until|untill|upto|up to|to|and|through|thru|-)\\b ?")
    private val LEAD = Regex(" (?:on|in|of|for|during|at|dated) $")

    /**
     * Finds the first date phrase in [s] (normalized, padded with spaces). Null when [s] has none.
     */
    fun find(s: String, now: Long, zone: ZoneId): Found? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val text = splitGlued(s)
        // Try every word start; the first one that reads as a date wins.
        var i = 0
        while (i < text.length) {
            if (i == 0 || text[i - 1] == ' ') {
                val tail = text.substring(i)
                val got = pointAt(tail, today)
                if (got != null) return build(text, i, got.first, got.second, today, now, zone)
            }
            i++
        }
        return null
    }

    private fun build(text: String, at: Int, p1In: Point, used: Int, today: LocalDate, now: Long, zone: ZoneId): Found {
        var cutStart = at
        var cutEnd = at + used
        val before = text.substring(0, at)
        val rangeLead = RANGE_START.findAll(before).lastOrNull()?.takeIf { it.range.last + 1 == at }
        var p1 = p1In
        var window: TimeWindow

        // Second point: "… till 28 feb", "… to now", "… and 5 jan".
        val after = text.substring(cutEnd).trimStart()
        val skipped = text.length - cutEnd - after.length
        val join = RANGE_JOIN.find(after)
        var p2: Point? = null
        var toNow = false
        if (join != null) {
            val rest2 = after.substring(join.range.last + 1).trimStart()
            val pad = after.length - rest2.length
            val nowWord = NOW_WORDS.firstOrNull { rest2 == it || rest2.startsWith("$it ") }
            val second = if (nowWord == null) pointAt(rest2, today) else null
            when {
                nowWord != null -> { toNow = true; cutEnd += skipped + pad + nowWord.length }
                second != null -> { p2 = second.first; cutEnd += skipped + pad + second.second }
            }
        }
        if (p2 != null) {
            if (!p1.yearTyped && p1.start.isAfter(p2.endInclusive)) {
                p1 = p1.copy(start = p1.start.minusYears(1), endInclusive = p1.endInclusive.minusYears(1))
            }
            window = TimeWindow(startMs(p1.start, zone), endMs(p2.endInclusive, zone), "${label(p1)} – ${label(p2)}")
            if (rangeLead != null) cutStart = rangeLead.range.first
        } else if (toNow || rangeLead != null) {
            if (!p1.yearTyped && startMs(p1.start, zone) > now) p1 = p1.copy(start = p1.start.minusYears(1), endInclusive = p1.endInclusive.minusYears(1))
            window = TimeWindow(startMs(p1.start, zone), now, "${label(p1)} – now")
            if (rangeLead != null) cutStart = rangeLead.range.first
        } else {
            window = TimeWindow(startMs(p1.start, zone), endMs(p1.endInclusive, zone), label(p1))
            LEAD.find(before)?.let { cutStart = it.range.first }
        }
        val rest = (text.substring(0, cutStart) + " " + text.substring(cutEnd)).replace(Regex("\\s+"), " ")
        return Found(window, " " + rest.trim() + " ")
    }

    private fun distance(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) { val t = dp[j]; dp[j] = if (a[i - 1] == b[j - 1]) prev else 1 + minOf(prev, dp[j], dp[j - 1]); prev = t }
        }
        return dp[b.length]
    }
}
