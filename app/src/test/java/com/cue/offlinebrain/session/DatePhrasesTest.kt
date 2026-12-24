package com.cue.offlinebrain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class DatePhrasesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    /** "Now" for every test: 24 Dec 2026, 6 pm. */
    private val now = LocalDateTime.of(2026, 12, 24, 18, 0).atZone(zone).toInstant().toEpochMilli()
    private val names = listOf("Rahul Sharma", "Mom", "Mark")
    private val apps = listOf("WhatsApp", "SMS", "Phone")

    private fun start(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun end(y: Int, m: Int, d: Int) = start(y, m, d) + 86_400_000L - 1
    private fun parse(text: String) = SessionParser.apply(text, SessionFilters(), now, zone, names, apps)
    private fun window(text: String) = parse(text).filters.time

    @Test fun dayAndMonthMeansThatDayThisYear() {
        for (t in listOf("check calls 22 december", "check calls 22 dec", "check calls 22dec", "check calls dec 22",
                "check calls 22nd december", "check calls 22 decmeber", "check calls on 22-dec")) {
            val w = window(t)
            assertNotNull(t, w)
            assertEquals(t, start(2026, 12, 22), w!!.from)
            assertEquals(t, end(2026, 12, 22), w.to)
        }
    }

    @Test fun yearTypedMeansThatYear() {
        assertEquals(start(2025, 2, 27), window("check texts 27 feb 2025")!!.from)
        assertEquals(start(2025, 2, 27), window("check texts 27 feb 25")!!.from)
        assertEquals(start(2024, 12, 22), window("check texts december 22 2024")!!.from)
    }

    @Test fun monthAloneMeansWholeMonth() {
        for (t in listOf("check notifications february", "check notifications febuery", "check notifications in febuary")) {
            val w = window(t)!!
            assertEquals(t, start(2026, 2, 1), w.from)
            assertEquals(t, end(2026, 2, 28), w.to)
        }
        assertEquals(start(2025, 3, 1), window("check calls march 2025")!!.from)
    }

    @Test fun fromTillNow() {
        val w = window("check calls from 22 dec till now")!!
        assertEquals(start(2026, 12, 22), w.from)
        assertEquals(now, w.to)
        assertEquals(start(2026, 12, 1), window("show texts since 1 dec")!!.from)
        assertEquals(now, window("show texts from 1 dec to today")!!.to)
    }

    @Test fun fromTillDate() {
        val w = window("check notifications from 1 dec till 20 dec")!!
        assertEquals(start(2026, 12, 1), w.from)
        assertEquals(end(2026, 12, 20), w.to)
        val b = window("check calls between 1 jan and 5 jan")!!
        assertEquals(start(2026, 1, 1), b.from)
        assertEquals(end(2026, 1, 5), b.to)
    }

    @Test fun rangeAcrossNewYearMovesStartBack() {
        // Typed on 24 Dec 2026 with no years: 22 Dec comes before 28 Feb, so it is 22 Dec 2025 → 28 Feb 2026.
        val w = window("check calls from 22 dec till 28 feb")!!
        assertEquals(start(2025, 12, 22), w.from)
        assertEquals(end(2026, 2, 28), w.to)
        val y = window("check calls from 22 dec 2025 till 28 feb 2026")!!
        assertEquals(start(2025, 12, 22), y.from)
        assertEquals(end(2026, 2, 28), y.to)
    }

    @Test fun twoDatesWithoutJoinTakesTheFirst() {
        val w = window("check calls 22 dec 27 feb")!!
        assertEquals(start(2026, 12, 22), w.from)
    }

    @Test fun dateDoesNotEatTheSender() {
        val f = parse("check texts from mom on 22 dec").filters
        assertEquals("Mom", f.sender)
        assertEquals(start(2026, 12, 22), f.time!!.from)
        val g = parse("check calls from mark").filters
        assertEquals("Mark", g.sender)
        assertNull(g.time)
    }

    @Test fun notADate() {
        assertNull(window("check notes about may"))
        assertNull(window("check calls"))
        assertNull(window("check notifications 12 messages"))
        assertNull(DatePhrases.find(" check 31 feb ", now, zone))
    }
}
