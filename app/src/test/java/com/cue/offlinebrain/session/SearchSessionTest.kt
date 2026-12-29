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
        val midnight = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(midnight, f.time!!.from)
        assertEquals(now, f.time!!.to)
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
        assertTrue(text, text.contains("You have 3 notifications saved"))
        assertTrue(text, text.contains("2 from WhatsApp"))
    }

    @Test fun typedTimeStillLimits() = runBlocking {
        val text = engine.answer(open("check notifications last 5 hours").filters, now)
        assertTrue(text, text.contains("you got 2 notifications"))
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
        assertTrue(text, text.contains("You have 1 alarm set"))
    }

    @Test fun fullSummaryGroups() = runBlocking {
        val text = engine.fullSummary(TimeWindow.lastHours(now, 5, "last 5 hours"))
        assertTrue(text, text.contains("Notifications: 2"))
        assertTrue(text, text.contains("Financial: 1"))
        assertTrue(text, text.contains("Missed: 1"))
        assertTrue(text, text.contains("Received: 1"))
        assertTrue(text, text.contains("Alarms: 1"))
    }

    // ---- Answer layout (plain sentence first, details behind ⓘ) ----

    @Test fun answerTextHasNoFiltersOrHelp() = runBlocking {
        val r = engine.reply(open("check sms").filters, now)
        assertFalse(r.text, r.text.contains("🔎"))
        assertFalse(r.text, r.text.contains("Type to narrow"))
        assertTrue(r.info, r.info.contains("🔎 Searched: sms · all saved history"))
        assertTrue(r.info, r.info.contains("Type to narrow"))
        assertTrue(r.text, r.text.startsWith("You have 2 texts saved: 1 from banks or payments and 1 from people."))
    }

    @Test fun answerShowsNewestExamples() = runBlocking {
        val many = (1..8).map { SessionItem(SessionType.SMS, now - it * h, "Mom", "SMS", "message $it", smsGroup = SmsGroup.CONTACTS) }
        val e = SessionEngine(object : SessionData {
            override suspend fun items(type: SessionType, from: Long, to: Long) = many.filter { it.type == type && it.time in from..to }
        }, zone)
        val r = e.reply(open("check sms").filters, now)
        assertTrue(r.text, r.text.contains("Newest 5:"))
        assertTrue(r.text, r.text.contains("message 1"))
        assertTrue(r.text, r.text.contains("message 5"))
        assertFalse(r.text, r.text.contains("message 6"))
    }

    @Test fun realTotalWhenListIsCapped() = runBlocking {
        val capped = (1..3).map { SessionItem(SessionType.CALLS, now - it * h, "Mom", "Phone", "", callKind = CallKind.MISSED) }
        val e = SessionEngine(object : SessionData {
            override suspend fun items(type: SessionType, from: Long, to: Long) = capped.filter { it.type == type }
            override val rowLimit = 3
            override suspend fun total(type: SessionType, from: Long, to: Long) = 7412
        }, zone)
        val r = e.reply(open("check calls").filters, now)
        assertTrue(r.text, r.text.startsWith("You have 7,412 calls saved"))
        // With a filter the database can't count, say "more than".
        val m = e.reply(open("check calls from mom").filters, now)
        assertTrue(m.text, m.text.contains("more than 3"))
    }

    @Test fun emptyAnswerGivesReason() = runBlocking {
        val e = SessionEngine(object : SessionData {
            override suspend fun items(type: SessionType, from: Long, to: Long) = emptyList<SessionItem>()
            override suspend fun emptyReason(type: SessionType, window: TimeWindow) = "Notification access is off."
        }, zone)
        val r = e.reply(open("check today notification").filters, now)
        assertTrue(r.text, r.text.startsWith("No notifications today."))
        assertTrue(r.text, r.text.contains("Notification access is off."))
    }

    @Test fun fromBankMeansBankTexts() {
        var f = open("check for sms").filters
        f = follow(f, "from bank").filters
        assertEquals(SmsGroup.FINANCIAL, f.smsGroup)
        assertNull(f.sender)
        // "from mom" next: a person replaces the bank filter.
        f = follow(f, "from mom").filters
        assertEquals("Mom", f.sender)
        assertNull(f.smsGroup)
    }

    @Test fun switchingTypeDropsOldPerson() {
        var f = open("check for sms").filters
        f = follow(f, "from mom").filters
        assertEquals("Mom", f.sender)
        f = follow(f, "how much notification i have").filters
        assertEquals(setOf(SessionType.NOTIFICATIONS), f.types)
        assertNull(f.sender)
        assertEquals(ShowMode.COUNT, f.show)
        // Typed together, the person stays.
        val g = follow(open("check sms from mom").filters, "notifications from rahul").filters
        assertEquals("Rahul Sharma", g.sender)
    }

    @Test fun loanAdsAreAds() {
        assertEquals(SmsGroup.PROMOTION, SmsGrouper.group("AD-HDFCBN-P", "", "Rs.75000 Online. Anytime. Claim your pre-approved HDFC Bank Personal Loan now"))
        assertEquals(SmsGroup.FINANCIAL, SmsGrouper.group("JD-HDFCBK-S", "", "Sent Rs.345.00 From HDFC Bank A/C *2692 To Daily needs store"))
    }

    @Test fun missedCallHasNoLengthAndBlankNumberIsUnknown() = runBlocking {
        val calls = listOf(
            SessionItem(SessionType.CALLS, now - h, "", "Phone", "", callKind = CallKind.MISSED, durationSec = 27),
            SessionItem(SessionType.CALLS, now - 2 * h, "Mom", "Phone", "", callKind = CallKind.RECEIVED, durationSec = 125)
        )
        val e = SessionEngine(object : SessionData {
            override suspend fun items(type: SessionType, from: Long, to: Long) = calls.filter { it.type == type }
        }, zone)
        val r = e.reply(open("check calls").filters, now)
        assertTrue(r.text, r.text.contains("Unknown number · Missed"))
        assertFalse(r.text, r.text.contains("27s"))
        assertTrue(r.text, r.text.contains("2m 5s"))
        assertEquals("HDFCBN", SessionEngine.readableWho(SessionItem(SessionType.SMS, 0, "AD-HDFCBN-P", "SMS", "")))
    }

    @Test fun onDeckPhrases() {
        listOf("what on deck", "What's on deck?", "whats on deck", "what is on the deck", "what needs my attention", "anything pending")
            .forEach { assertTrue(it, com.cue.offlinebrain.attention.OnDeck.matches(it)) }
        listOf("check calls", "hi", "deck the halls", "what is a deck").forEach { assertFalse(it, com.cue.offlinebrain.attention.OnDeck.matches(it)) }
    }
}
