package com.cue.offlinebrain.session

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class SearchSessionTest {
    private val zone = ZoneId.of("UTC")
    private val now = 1_800_000_000_000L
    private val h = TimeWindow.HOUR
    private val names = listOf("Rahul Sharma", "Mom", "Priya")
    private val apps = listOf("WhatsApp", "Gmail", "SMS", "Phone")

    private fun open(text: String) = SessionParser.apply(text, SessionFilters(), now, zone, names, apps)
    private fun follow(f: SessionFilters, text: String) = SessionParser.apply(text, f, now, zone, names, apps)

    private val rows = listOf(
        SessionItem(SessionType.NOTIFICATIONS, now - 1 * h, "Rahul Sharma", "WhatsApp", "Are you coming?"),
        SessionItem(SessionType.NOTIFICATIONS, now - 2 * h, "Gmail", "Gmail", "Invoice ready"),
        SessionItem(SessionType.NOTIFICATIONS, now - 30 * h, "Rahul Sharma", "WhatsApp", "Old one"),
        SessionItem(SessionType.SMS, now - 1 * h, "HDFCBK", "SMS", "Rs 500 debited from a/c", smsGroup = SmsGrouper.group("VM-HDFCBK", "", "Rs 500 debited from a/c")),
        SessionItem(SessionType.SMS, now - 3 * h, "Rahul Sharma", "SMS", "Call me", smsGroup = SmsGroup.CONTACTS),
        SessionItem(SessionType.CALLS, now - 2 * h, "Mom", "Phone", "", callKind = CallKind.MISSED),
        SessionItem(SessionType.CALLS, now - 4 * h, "Rahul Sharma", "Phone", "", callKind = CallKind.RECEIVED, durationSec = 125),
        SessionItem(SessionType.ALARMS, now + 10 * h, "", "Alarm", "Wake up"),
    )
    private val data = object : SessionData {
        override suspend fun items(type: SessionType, from: Long, to: Long) = rows.filter { it.type == type && it.time in from..to }
    }
    private val engine = SessionEngine(data, zone)

    @Test fun opensWithTypeAndDefaultTime() {
        val f = open("check notifications").filters
        assertEquals(setOf(SessionType.NOTIFICATIONS), f.types)
        assertNull(f.time)
    }

    @Test fun fromAndAppAndTime() {
        val f = open("show me notifications from rahul in whatsapp last 2 days").filters
        assertEquals("Rahul Sharma", f.sender)
        assertEquals("WhatsApp", f.app)
        assertEquals(now - 48 * h, f.time!!.from)
    }

    @Test fun followUpsNarrowAndReplace() {
        var f = open("check notifications").filters
        f = follow(f, "from rahul").filters
        assertEquals("Rahul Sharma", f.sender)
        f = follow(f, "in whatsapp").filters
        assertEquals("WhatsApp", f.app)
        f = follow(f, "anyone").filters
        assertNull(f.sender)
        f = follow(f, "sms").filters
        assertEquals(setOf(SessionType.SMS), f.types)
        f = follow(f, "today").filters
        assertEquals(now - 24 * h, f.time!!.from)
    }

    @Test fun callWordsMeanCalls() {
        val f = open("check missed calls").filters
        assertEquals(CallKind.MISSED, f.callKind)
        assertEquals(setOf(SessionType.CALLS), f.types)
        val g = follow(SessionFilters(types = setOf(SessionType.NOTIFICATIONS)), "missed").filters
        assertEquals(CallKind.MISSED, g.callKind)
    }

    @Test fun moreTurnsPage() {
        val f = follow(SessionFilters(show = ShowMode.LIST), "more")
        assertTrue(f.recognized)
        assertEquals(1, f.filters.page)
    }

    @Test fun unknownWordsAreNotRecognized() {
        val u = follow(SessionFilters(), "hello how are you")
        assertFalse(u.recognized)
    }

    @Test fun smsGroups() {
        assertEquals(SmsGroup.FINANCIAL, SmsGrouper.group("VM-HDFCBK", "", "Rs 500 debited from a/c XX12"))
        assertEquals(SmsGroup.OTP, SmsGrouper.group("VM-AMAZON", "", "123456 is your OTP"))
        assertEquals(SmsGroup.PROMOTION, SmsGrouper.group("VM-MYNTRA", "", "Big sale! 50% discount today"))
        assertEquals(SmsGroup.CONTACTS, SmsGrouper.group("+919999999999", "Rahul", "see you"))
    }

    @Test fun answerWithNoTimeSearchesAllHistory() = runBlocking {
        val text = engine.answer(open("check notifications").filters, now)
        assertTrue(text, text.contains("all saved history"))
        assertTrue(text, text.contains("3 found"))
        assertTrue(text, text.contains("WhatsApp 2"))
    }

    @Test fun typedTimeStillLimits() = runBlocking {
        val text = engine.answer(open("check notifications last 5 hours").filters, now)
        assertTrue(text, text.contains("2 found"))
    }

    @Test fun calendarDateInSession() = runBlocking {
        val day = java.time.Instant.ofEpochMilli(now - 30 * h).atZone(zone).toLocalDate()
        val words = "${day.dayOfMonth} ${day.month.name.lowercase().take(3)}"
        val f = open("check notifications from rahul on $words").filters
        assertEquals("Rahul Sharma", f.sender)
        val text = engine.answer(f, now)
        assertTrue(text, text.contains("Old one"))
        assertFalse(text, text.contains("Are you coming"))
    }

    @Test fun hintsNameNoTestPerson() {
        assertFalse(SessionEngine.HINTS.contains("rahul", ignoreCase = true))
    }

    @Test fun latestWidensWhenEmpty() = runBlocking {
        val text = engine.answer(open("tell me the latest notification in whatsapp").filters.copy(time = null), now)
        assertTrue(text, text.contains("Are you coming"))
    }

    @Test fun upcomingAlarmShownByDefault() = runBlocking {
        val text = engine.answer(open("check alarms").filters, now)
        assertTrue(text, text.contains("Alarms: 1"))
    }

    @Test fun fullSummaryGroups() = runBlocking {
        val text = engine.fullSummary(TimeWindow.lastHours(now, 5, "last 5 hours"))
        assertTrue(text, text.contains("Notifications: 2"))
        assertTrue(text, text.contains("Financial: 1"))
        assertTrue(text, text.contains("Missed: 1"))
        assertTrue(text, text.contains("Received: 1"))
        assertTrue(text, text.contains("Alarms: 1"))
    }
}
