package com.cue.offlinebrain.events

import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.regex.Pattern

data class TimeRange(
    val startMillis: Long,
    val endMillis: Long,
    val label: String
)

data class TimeRangeResult(
    val range: TimeRange?,
    val matchedText: String?,
    val cleanedText: String
)

object TimeRangeParser {

    private val numberWords = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "eleven" to 11, "twelve" to 12, "twenty" to 20, "twenty-four" to 24, "twenty four" to 24
    )

    private val weekdayMap = mapOf(
        "monday" to DayOfWeek.MONDAY, "mon" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY, "tue" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "wed" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "thu" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY, "fri" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY, "sat" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY, "sun" to DayOfWeek.SUNDAY
    )

    /**
     * Parses a time expression from [input], relative to [now] in [zone].
     * [weekStart] can be "Monday" (default) or "rolling".
     */
    fun parse(
        input: String,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
        weekStart: String = "Monday"
    ): TimeRangeResult {
        val zone = now.zone
        val today = now.toLocalDate()
        val lower = input.lowercase(Locale.ROOT)

        // 1. "between X and Y"
        val betweenPattern = Pattern.compile("\\bbetween\\s+([a-z0-9: ]+?)\\s+and\\s+([a-z0-9: ]+)\\b")
        val betweenMatcher = betweenPattern.matcher(lower)
        if (betweenMatcher.find()) {
            val part1 = betweenMatcher.group(1).trim()
            val part2 = betweenMatcher.group(2).trim()
            val start = parseTimePoint(part1, now, isStart = true)
            val end = parseTimePoint(part2, now, isStart = false)
            if (start != null && end != null && start <= end) {
                val matched = betweenMatcher.group(0)
                val range = TimeRange(start, end, formatRange(start, end, zone))
                return TimeRangeResult(range, matched, removeMatched(input, betweenMatcher.start(), betweenMatcher.end()))
            }
        }

        // 2. "since X"
        val sincePattern = Pattern.compile("\\bsince\\s+([a-z0-9: ]+)\\b")
        val sinceMatcher = sincePattern.matcher(lower)
        if (sinceMatcher.find()) {
            val pointStr = sinceMatcher.group(1).trim()
            val start = parseTimePoint(pointStr, now, isStart = true)
            if (start != null && start <= now.toInstant().toEpochMilli()) {
                val end = now.toInstant().toEpochMilli()
                val matched = sinceMatcher.group(0)
                val range = TimeRange(start, end, formatRange(start, end, zone))
                return TimeRangeResult(range, matched, removeMatched(input, sinceMatcher.start(), sinceMatcher.end()))
            }
        }

        // 3. "last N hours / minutes" (rolling)
        val rollingHourPattern = Pattern.compile("\\b(?:last|past)\\s+(\\d+|one|two|three|four|five|six|seven|eight|nine|ten|twelve|twenty-four|twenty four)?\\s*(?:hours?|hrs?)\\b")
        val rollingHourMatcher = rollingHourPattern.matcher(lower)
        if (rollingHourMatcher.find()) {
            val numStr = rollingHourMatcher.group(1)?.trim()
            val count = parseNumber(numStr) ?: 1
            val start = now.minusHours(count.toLong()).toInstant().toEpochMilli()
            val end = now.toInstant().toEpochMilli()
            val matched = rollingHourMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, rollingHourMatcher.start(), rollingHourMatcher.end()))
        }

        val rollingMinPattern = Pattern.compile("\\b(?:last|past)\\s+(\\d+|one|two|three|four|five|six|seven|eight|nine|ten|twelve)?\\s*(?:minutes?|mins?)\\b")
        val rollingMinMatcher = rollingMinPattern.matcher(lower)
        if (rollingMinMatcher.find()) {
            val numStr = rollingMinMatcher.group(1)?.trim()
            val count = parseNumber(numStr) ?: 1
            val start = now.minusMinutes(count.toLong()).toInstant().toEpochMilli()
            val end = now.toInstant().toEpochMilli()
            val matched = rollingMinMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, rollingMinMatcher.start(), rollingMinMatcher.end()))
        }

        // 4. "today" -> today 00:00 -> now
        val todayPattern = Pattern.compile("\\b(?:today)\\b")
        val todayMatcher = todayPattern.matcher(lower)
        if (todayMatcher.find()) {
            val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = now.toInstant().toEpochMilli()
            val matched = todayMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, todayMatcher.start(), todayMatcher.end()))
        }

        // 5. "yesterday" -> yesterday 00:00 -> today 00:00
        val yesterdayPattern = Pattern.compile("\\b(?:yesterday)\\b")
        val yesterdayMatcher = yesterdayPattern.matcher(lower)
        if (yesterdayMatcher.find()) {
            val start = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val matched = yesterdayMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, yesterdayMatcher.start(), yesterdayMatcher.end()))
        }

        // 6. "last N days" -> (today - N days) 00:00 -> now
        val lastNDaysPattern = Pattern.compile("\\b(?:last|past)\\s+(\\d+|one|two|three|four|five|six|seven|eight|nine|ten|twelve|twenty|twenty-four)?\\s*days?\\b")
        val lastNDaysMatcher = lastNDaysPattern.matcher(lower)
        if (lastNDaysMatcher.find()) {
            val numStr = lastNDaysMatcher.group(1)?.trim()
            val count = parseNumber(numStr) ?: 1
            val start = today.minusDays(count.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = now.toInstant().toEpochMilli()
            val matched = lastNDaysMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, lastNDaysMatcher.start(), lastNDaysMatcher.end()))
        }

        // 7. "last week" = same weekday 7 days ago 00:00 -> now
        val lastWeekPattern = Pattern.compile("\\b(?:last|past)\\s+week\\b")
        val lastWeekMatcher = lastWeekPattern.matcher(lower)
        if (lastWeekMatcher.find()) {
            val start = today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = now.toInstant().toEpochMilli()
            val matched = lastWeekMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, lastWeekMatcher.start(), lastWeekMatcher.end()))
        }

        // 8. "this week" = Monday 00:00 -> now (or rolling 7 days)
        val thisWeekPattern = Pattern.compile("\\b(?:this\\s+week)\\b")
        val thisWeekMatcher = thisWeekPattern.matcher(lower)
        if (thisWeekMatcher.find()) {
            val start = if (weekStart.equals("rolling", ignoreCase = true)) {
                today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
            } else {
                today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant().toEpochMilli()
            }
            val end = now.toInstant().toEpochMilli()
            val matched = thisWeekMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, thisWeekMatcher.start(), thisWeekMatcher.end()))
        }

        // 9. "last month" = same date previous month 00:00 -> now, clamping to month's last day
        val lastMonthPattern = Pattern.compile("\\b(?:last|past)\\s+month\\b")
        val lastMonthMatcher = lastMonthPattern.matcher(lower)
        if (lastMonthMatcher.find()) {
            val start = today.minusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = now.toInstant().toEpochMilli()
            val matched = lastMonthMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, lastMonthMatcher.start(), lastMonthMatcher.end()))
        }

        // 10. "this month" = 1st 00:00 -> now
        val thisMonthPattern = Pattern.compile("\\b(?:this\\s+month)\\b")
        val thisMonthMatcher = thisMonthPattern.matcher(lower)
        if (thisMonthMatcher.find()) {
            val start = today.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = now.toInstant().toEpochMilli()
            val matched = thisMonthMatcher.group(0)
            val range = TimeRange(start, end, formatRange(start, end, zone))
            return TimeRangeResult(range, matched, removeMatched(input, thisMonthMatcher.start(), thisMonthMatcher.end()))
        }

        // 11. Weekday names: most recent occurrence
        val weekdayPattern = Pattern.compile("\\b(?:on\\s+|last\\s+|this\\s+)?(monday|mon|tuesday|tue|wednesday|wed|thursday|thu|friday|fri|saturday|sat|sunday|sun)\\b")
        val weekdayMatcher = weekdayPattern.matcher(lower)
        if (weekdayMatcher.find()) {
            val name = weekdayMatcher.group(1)
            val targetDay = weekdayMap[name]
            if (targetDay != null) {
                val matched = weekdayMatcher.group(0)
                val targetDate = if (today.dayOfWeek == targetDay) {
                    today
                } else {
                    today.with(TemporalAdjusters.previous(targetDay))
                }
                val start = targetDate.atStartOfDay(zone).toInstant().toEpochMilli()
                val end = if (targetDate == today) {
                    now.toInstant().toEpochMilli()
                } else {
                    targetDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                }
                val range = TimeRange(start, end, formatRange(start, end, zone))
                return TimeRangeResult(range, matched, removeMatched(input, weekdayMatcher.start(), weekdayMatcher.end()))
            }
        }

        return TimeRangeResult(null, null, input)
    }

    private fun parseNumber(s: String?): Int? {
        if (s.isNullOrBlank()) return null
        s.toIntOrNull()?.let { return it }
        return numberWords[s.lowercase()]
    }

    private fun parseTimePoint(s: String, now: ZonedDateTime, isStart: Boolean): Long? {
        val zone = now.zone
        val today = now.toLocalDate()
        val text = s.trim().lowercase()

        if (text == "now") return now.toInstant().toEpochMilli()
        if (text == "today") return if (isStart) today.atStartOfDay(zone).toInstant().toEpochMilli() else now.toInstant().toEpochMilli()
        if (text == "yesterday") {
            val yDate = today.minusDays(1)
            return if (isStart) yDate.atStartOfDay(zone).toInstant().toEpochMilli() else today.atStartOfDay(zone).toInstant().toEpochMilli()
        }

        val weekday = weekdayMap[text.removePrefix("last ").removePrefix("on ").trim()]
        if (weekday != null) {
            val d = if (today.dayOfWeek == weekday) today else today.with(TemporalAdjusters.previous(weekday))
            return if (isStart) d.atStartOfDay(zone).toInstant().toEpochMilli() else d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        }

        // Time format HH:mm or HH:mm am/pm or h am/pm
        val timePattern = Pattern.compile("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?")
        val tm = timePattern.matcher(text)
        if (tm.matches()) {
            var hour = tm.group(1).toInt()
            val min = tm.group(2)?.toInt() ?: 0
            val ampm = tm.group(3)
            if (ampm != null) {
                if (ampm == "pm" && hour < 12) hour += 12
                if (ampm == "am" && hour == 12) hour = 0
            }
            val time = LocalTime.of(hour.coerceIn(0, 23), min.coerceIn(0, 59))
            var dateTime = today.atTime(time).atZone(zone)
            if (dateTime.isAfter(now)) {
                // If it is later today than now, it might refer to yesterday
                dateTime = dateTime.minusDays(1)
            }
            return dateTime.toInstant().toEpochMilli()
        }

        // Relative: e.g. "2 hours ago"
        val agoPattern = Pattern.compile("(\\d+|one|two|three|four|five|six|seven|eight|nine|ten|twelve)\\s*(hours?|hrs?|minutes?|mins?)\\s+ago")
        val agoMatcher = agoPattern.matcher(text)
        if (agoMatcher.matches()) {
            val count = parseNumber(agoMatcher.group(1)) ?: 1
            val unit = agoMatcher.group(2)
            val dt = if (unit.startsWith("h")) now.minusHours(count.toLong()) else now.minusMinutes(count.toLong())
            return dt.toInstant().toEpochMilli()
        }

        return null
    }

    private fun removeMatched(input: String, start: Int, end: Int): String {
        val before = input.substring(0, start).trimEnd()
        val after = input.substring(end).trimStart()
        return if (before.isEmpty()) after else if (after.isEmpty()) before else "$before $after"
    }

    fun formatRange(startMillis: Long, endMillis: Long, zone: ZoneId): String {
        val start = Instant.ofEpochMilli(startMillis).atZone(zone)
        val end = Instant.ofEpochMilli(endMillis).atZone(zone)
        val dayFmt = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

        return if (start.toLocalDate() == end.toLocalDate()) {
            "${start.format(dayFmt)} ${start.format(timeFmt)} – ${end.format(timeFmt)}"
        } else {
            "${start.format(dayFmt)} ${start.format(timeFmt)} – ${end.format(dayFmt)} ${end.format(timeFmt)}"
        }
    }
}
