package com.cue.offlinebrain.agent

import com.cue.offlinebrain.session.CallKind
import com.cue.offlinebrain.session.SessionFilters
import com.cue.offlinebrain.session.SessionItem
import com.cue.offlinebrain.session.SessionParser
import com.cue.offlinebrain.session.SessionType
import com.cue.offlinebrain.session.ShowMode
import com.cue.offlinebrain.session.SmsGroup
import com.cue.offlinebrain.session.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class AgentEngineTest {
    private val zone = ZoneId.of("UTC")
    private val now = 1_800_000_000_000L
    private val h = TimeWindow.HOUR
    private val names = listOf("Dad", "Mom", "Rahul Sharma")
    private val apps = listOf("WhatsApp", "SMS", "Phone")
    private fun open(text: String) = SessionParser.apply(text, SessionFilters(), now, zone, names, apps).filters

    // ---- Question meaning ----
    @Test fun sameMeaningSameKey() {
        val a = QuestionShape.from(open("check missed calls today"))
        val b = QuestionShape.from(open("show me how many missed calls today"))
        assertEquals(a.key, b.key)
        assertEquals("Missed calls · today", a.label())
    }

    @Test fun differentPersonDifferentKey() {
        assertFalse(QuestionShape.from(open("check calls from dad")).key == QuestionShape.from(open("check calls from mom")).key)
    }

    @Test fun encodeDecodeAndRebuildTime() {
        val s = QuestionShape.from(open("show texts from rahul in the last 5 hours"))
        val back = QuestionShape.decode(s.encode())!!
        assertEquals(s, back)
        val later = now + 10 * h
        val f = back.toFilters(later, zone)
        assertEquals(later - 5 * h, f.time!!.from)
        assertEquals("Rahul Sharma", f.sender)
    }

    @Test fun fixedDateIsCountedButNotAutoAnswered() {
        val s = QuestionShape.from(open("check sms 22 dec"))
        assertTrue(s.time!!.startsWith(QuestionShape.DATE_PREFIX))
        assertFalse(s.autoEligible)
        assertTrue(QuestionShape.from(open("check sms")).autoEligible)
    }

    // ---- Counts and usual questions ----
    @Test fun tenAsksMakeAUsualQuestion() {
        val store = MemoryTextStore()
        val stats = QuestionStats(store)
        val s = QuestionShape.from(open("check missed calls today"))
        repeat(9) { stats.record(s, now + it) }
        assertTrue(stats.habits(now + 100).isEmpty())
        assertEquals(10, stats.record(s, now + 50))
        assertEquals(1, stats.habits(now + 100).size)
        // Saved and read back.
        val again = QuestionStats(store)
        assertEquals(10, again.habits(now + 100).first().count)
    }

    @Test fun oldAsksStopCountingAndResetClears() {
        val stats = QuestionStats(MemoryTextStore())
        val s = QuestionShape.from(open("check notifications"))
        repeat(10) { stats.record(s, now + it) }
        assertTrue(stats.habits(now + 31L * 24 * h).isEmpty())
        assertEquals(10, stats.all(now).first().first.total)
        stats.reset()
        assertTrue(stats.all(now).isEmpty())
    }

    @Test fun topThreeMostAskedFirst() {
        val stats = QuestionStats(MemoryTextStore())
        listOf("check calls" to 12, "check sms" to 15, "check notes" to 10, "check notifications" to 11, "check alarms" to 3).forEach { (q, n) ->
            val s = QuestionShape.from(open(q)); repeat(n) { stats.record(s, now + it) }
        }
        val top = stats.habits(now + 100)
        assertEquals(listOf(setOf(SessionType.SMS), setOf(SessionType.CALLS), setOf(SessionType.NOTIFICATIONS)), top.map { it.shape.types })
    }

    @Test fun engineLogKeepsNewest() {
        val store = MemoryTextStore()
        val log = EngineLog(store, max = 3)
        repeat(5) { log.add(EngineLogEntry(now + it, "q$it\twith tab", "u", "rules", it, "none", "reply\nline", 5)) }
        val e = EngineLog(store, max = 3).entries()
        assertEquals(listOf("q4\twith tab", "q3\twith tab", "q2\twith tab"), e.map { it.question })
        assertEquals("reply\nline", e.first().reply)
    }

    // ---- Important and suggestions ----
    private fun missed(who: String, ago: Long) = SessionItem(SessionType.CALLS, now - ago, who, "Phone", "", callKind = CallKind.MISSED)

    @Test fun threeMissedCallsNoCallbackIsUrgent() {
        val items = listOf(missed("Dad", 10 * 60_000L), missed("Dad", 40 * 60_000L), missed("Dad", 70 * 60_000L))
        val found = InsightRules.find(items, items, now, zone)
        assertEquals(InsightLevel.URGENT, found.first().level)
        assertTrue(found.first().english.startsWith("Dad called 3 times"))
        val text = AnswerComposer.compose("You got 3 missed calls.", found, hinglish = false)
        assertTrue(text.startsWith("🚨 Dad called 3 times"))
        assertTrue(AnswerComposer.compose("x", found, hinglish = true).contains("Dad ne 3 baar call kiya"))
    }

    @Test fun calledBackMeansNothingToSay() {
        val items = listOf(missed("Mom", 2 * h))
        val later = items + SessionItem(SessionType.CALLS, now - h, "Mom", "Phone", "", callKind = CallKind.DIALED, durationSec = 30)
        assertTrue(InsightRules.find(items, later, now, zone).isEmpty())
    }

    @Test fun bareNumbersAreNotFlagged() {
        val items = listOf(missed("+91 98765 43210", h))
        assertTrue(InsightRules.find(items, items, now, zone).isEmpty())
    }

    @Test fun billGoesUnderNeedsAttention() {
        val bill = SessionItem(SessionType.SMS, now - h, "AD-JIOPAY-S", "SMS", "Your mobile bill of Rs 499 is generated. Amount due Rs 499. Pay by 31/12/2027", smsGroup = SmsGroup.FINANCIAL)
        val found = InsightRules.find(listOf(bill), emptyList(), now, zone)
        assertEquals(1, found.size)
        assertEquals("bill_due", found.first().rule)
        val text = AnswerComposer.compose("You got 1 text.", found, hinglish = false)
        assertTrue(text, text.contains("⚠ Needs attention:\n• Bill or payment from JIOPAY"))
    }

    @Test fun otpAndAdsAreIgnored() {
        val rows = listOf(
            SessionItem(SessionType.SMS, now - h, "VM-HDFCBK", "SMS", "123456 is your OTP. Do not share.", smsGroup = SmsGroup.OTP),
            SessionItem(SessionType.SMS, now - h, "VM-OFFERS", "SMS", "Limited time offer! Electricity bill cashback, shop now", smsGroup = SmsGroup.PROMOTION)
        )
        assertTrue(InsightRules.find(rows, emptyList(), now, zone).isEmpty())
    }

    @Test fun moneyOutAndComingUpAreSuggestions() {
        val rows = listOf(
            SessionItem(SessionType.SMS, now - h, "HDFCBK", "SMS", "Rs 1,200 debited from a/c XX12 via UPI", smsGroup = SmsGroup.FINANCIAL),
            SessionItem(SessionType.SMS, now - 2 * h, "HDFCBK", "SMS", "Rs 300 spent on card XX12", smsGroup = SmsGroup.FINANCIAL),
            SessionItem(SessionType.REMINDERS, now + h, "", "Reminder", "Take medicine")
        )
        val found = InsightRules.find(rows, emptyList(), now, zone)
        assertTrue(found.all { it.level == InsightLevel.SUGGESTION })
        assertNotNull(found.firstOrNull { it.english.startsWith("₹1,500 left your account in 2 payments") })
        assertNotNull(found.firstOrNull { it.english.contains("“Take medicine”") })
        assertTrue(AnswerComposer.compose("a", found, false).contains("💡 Suggestion:"))
    }

    @Test fun nothingImportantKeepsAnswerAsIs() {
        val rows = listOf(SessionItem(SessionType.NOTIFICATIONS, now - h, "Rahul Sharma", "WhatsApp", "See you tomorrow"))
        assertEquals("answer", AnswerComposer.compose("answer", InsightRules.find(rows, emptyList(), now, zone), false))
    }

    @Test fun countModeCountsAsSummary() {
        assertEquals(ShowMode.SUMMARY, QuestionShape.from(SessionFilters(types = setOf(SessionType.CALLS), show = ShowMode.COUNT)).show)
    }
}
