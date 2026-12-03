package com.cue.offlinebrain.events

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class TimeRangeParserTest {

    private val zone = ZoneId.of("UTC")

    @Test
    fun tuesday4pmLastWeekRange() {
        // Tuesday, Nov 24, 2026, 16:00 (4:00 PM)
        val now = ZonedDateTime.of(2026, 11, 24, 16, 0, 0, 0, zone)
        val res = TimeRangeParser.parse("who messaged me most on WhatsApp last week", now)

        assertNotNull(res.range)
        val range = res.range!!

        // Expected: same weekday 7 days ago 00:00 -> now (Tuesday 4 pm: last Tuesday 00:00 -> now)
        val expectedStart = ZonedDateTime.of(2026, 11, 17, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        val expectedEnd = now.toInstant().toEpochMilli()

        assertEquals(expectedStart, range.startMillis)
        assertEquals(expectedEnd, range.endMillis)
        assertTrue(res.cleanedText.contains("who messaged me most on WhatsApp"))
        assertFalse(res.cleanedText.contains("last week"))
    }

    @Test
    fun monthEndClampingStandardYear() {
        // March 31, 2026 -> last month clamps to Feb 28
        val now = ZonedDateTime.of(2026, 3, 31, 12, 0, 0, 0, zone)
        val res = TimeRangeParser.parse("show notifications from last month", now)

        assertNotNull(res.range)
        val range = res.range!!

        val expectedStart = ZonedDateTime.of(2026, 2, 28, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        val expectedEnd = now.toInstant().toEpochMilli()

        assertEquals(expectedStart, range.startMillis)
        assertEquals(expectedEnd, range.endMillis)
    }

    @Test
    fun monthEndClampingLeapYear() {
        // March 31, 2024 (leap year) -> last month clamps to Feb 29
        val now = ZonedDateTime.of(2024, 3, 31, 12, 0, 0, 0, zone)
        val res = TimeRangeParser.parse("show notifications from last month", now)

        assertNotNull(res.range)
        val range = res.range!!

        val expectedStart = ZonedDateTime.of(2024, 2, 29, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        val expectedEnd = now.toInstant().toEpochMilli()

        assertEquals(expectedStart, range.startMillis)
        assertEquals(expectedEnd, range.endMillis)
    }

    @Test
    fun thisWeekMondayVsRolling() {
        // Wednesday, Dec 2, 2026, 10:00
        val now = ZonedDateTime.of(2026, 12, 2, 10, 0, 0, 0, zone)

        // Monday weekStart (default): Monday Nov 30 00:00 -> now
        val mondayRes = TimeRangeParser.parse("give me all text from Rahul this week", now, weekStart = "Monday")
        assertNotNull(mondayRes.range)
        val expectedMondayStart = ZonedDateTime.of(2026, 11, 30, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedMondayStart, mondayRes.range!!.startMillis)
        assertEquals(now.toInstant().toEpochMilli(), mondayRes.range!!.endMillis)

        // Rolling weekStart: 7 days ago Nov 25 00:00 -> now
        val rollingRes = TimeRangeParser.parse("give me all text from Rahul this week", now, weekStart = "rolling")
        assertNotNull(rollingRes.range)
        val expectedRollingStart = ZonedDateTime.of(2026, 11, 25, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedRollingStart, rollingRes.range!!.startMillis)
        assertEquals(now.toInstant().toEpochMilli(), rollingRes.range!!.endMillis)
    }

    @Test
    fun todayAndYesterday() {
        val now = ZonedDateTime.of(2026, 12, 2, 14, 30, 0, 0, zone)

        // Today: today 00:00 -> now
        val todayRes = TimeRangeParser.parse("how many notifications from YouTube today", now)
        assertNotNull(todayRes.range)
        val expTodayStart = ZonedDateTime.of(2026, 12, 2, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expTodayStart, todayRes.range!!.startMillis)
        assertEquals(now.toInstant().toEpochMilli(), todayRes.range!!.endMillis)

        // Yesterday: yesterday 00:00 -> today 00:00
        val yestRes = TimeRangeParser.parse("anything about delivery yesterday", now)
        assertNotNull(yestRes.range)
        val expYestStart = ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        val expYestEnd = ZonedDateTime.of(2026, 12, 2, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expYestStart, yestRes.range!!.startMillis)
        assertEquals(expYestEnd, yestRes.range!!.endMillis)
    }

    @Test
    fun rollingHoursAndMinutes() {
        val now = ZonedDateTime.of(2026, 12, 2, 14, 30, 0, 0, zone)

        val hRes = TimeRangeParser.parse("check messages in last 3 hours", now)
        assertNotNull(hRes.range)
        val expHourStart = now.minusHours(3).toInstant().toEpochMilli()
        assertEquals(expHourStart, hRes.range!!.startMillis)
        assertEquals(now.toInstant().toEpochMilli(), hRes.range!!.endMillis)

        val mRes = TimeRangeParser.parse("check notifications in past 20 minutes", now)
        assertNotNull(mRes.range)
        val expMinStart = now.minusMinutes(20).toInstant().toEpochMilli()
        assertEquals(expMinStart, mRes.range!!.startMillis)
        assertEquals(now.toInstant().toEpochMilli(), mRes.range!!.endMillis)
    }

    @Test
    fun dstSafeCalculation() {
        // In London, spring forward DST transition occurred on Sunday, Mar 29, 2026
        val londonZone = ZoneId.of("Europe/London")
        val postDst = ZonedDateTime.of(2026, 3, 30, 10, 0, 0, 0, londonZone) // Monday after DST

        val res = TimeRangeParser.parse("check notifications in last 2 days", postDst)
        assertNotNull(res.range)

        // Starting point should be Saturday 00:00:00 in London zone
        val expectedStart = LocalDate.of(2026, 3, 28).atStartOfDay(londonZone).toInstant().toEpochMilli()
        assertEquals(expectedStart, res.range!!.startMillis)
    }
}
