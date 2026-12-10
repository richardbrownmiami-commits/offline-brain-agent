package com.cue.offlinebrain.selftest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SelfTestSuiteTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    @Test fun questionSetIsLargeAndIdsAreUnique() {
        val cases = SelfTestCases.all
        assertTrue("expected at least 200 questions, got ${cases.size}", cases.size >= 200)
        assertEquals(cases.size, cases.map { it.id }.toSet().size)
        SelfTestGroup.values().forEach { g -> assertTrue("no questions for $g", cases.any { it.group == g }) }
        assertTrue(cases.count { it.group == SelfTestGroup.NOT_DATA } >= 30)
    }

    /** The expected answers in the question list must match the made-up data, at any time of day. */
    @Test fun fixtureFactsMatchExpectedAnswers() {
        listOf(0 to 31, 9 to 0, 15 to 45, 23 to 58).forEach { (h, m) ->
            val now = ZonedDateTime.of(2026, 3, 29, h, m, 0, 0, zone)
            val f = SelfTestFixture(now)
            val todayStart = now.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
            val nowMs = now.toInstant().toEpochMilli()
            val today = { t: Long -> t in todayStart..nowMs }
            val callsToday = f.calls.filter { today(it.date) }
            assertEquals(5, callsToday.size)
            assertEquals(3, callsToday.count { it.type == SelfTestFixture.MISSED })
            assertEquals("Amit", f.calls.filter { it.type != SelfTestFixture.OUTGOING }.maxByOrNull { it.date }!!.name)
            assertEquals("Priya", f.calls.filter { it.type == SelfTestFixture.OUTGOING }.maxByOrNull { it.date }!!.name)
            assertEquals("Mom", f.calls.maxByOrNull { it.duration }!!.name)
            assertEquals(4, f.sms.count { today(it.date) && it.type == SelfTestFixture.SMS_INBOX })
            assertEquals("Call me when free", f.sms.filter { it.name == "Mom" }.maxByOrNull { it.date }!!.body)
            assertTrue(f.sms.maxByOrNull { it.date }!!.body.contains("482913"))
            assertEquals(2, f.notifications.count { today(it.postedAt) && it.packageName == f.youtube.packageName })
            assertEquals(3, f.notifications.count { today(it.postedAt) && it.packageName == f.whatsapp.packageName })
            assertEquals(3, f.notifications.count { it.isUnread })
            assertEquals("Check the document", f.notifications.maxByOrNull { it.postedAt }!!.text)
            assertEquals(f.calls.size + f.sms.size + f.notifications.size + f.activity.size,
                (f.calls.map { it.date } + f.sms.map { it.date } + f.notifications.map { it.postedAt } + f.activity.map { it.time }).count { it <= nowMs })
        }
    }

    @Test fun graderPassesAndFailsAsExpected() {
        val case = SelfTestCase("T-1", SelfTestGroup.CALLS, "who called me last",
            Expect(all = listOf("Amit"), none = listOf("Priya"), searchesData = true), "fix")
        assertEquals(Verdict.PASS, SelfTestGrader.grade(case, Observation("Amit called 5 min ago.\nFilter: calls", true, false, false)).verdict)
        val wrong = SelfTestGrader.grade(case, Observation("Priya, Amit", true, false, false))
        assertEquals(Verdict.WRONG, wrong.verdict)
        assertTrue(wrong.reasons.any { "Priya" in it })
        assertEquals(Verdict.NOT_UNDERSTOOD, SelfTestGrader.grade(case, Observation("I don't know how to handle that yet.", false, false, false)).verdict)
        assertEquals(Verdict.CRASH, SelfTestGrader.grade(case, Observation("", false, false, false, error = "boom")).verdict)

        val trick = SelfTestCase("T-2", SelfTestGroup.NOT_DATA, "I hate WhatsApp", Expect(none = listOf("Filter:"), searchesData = false, acts = false), "fix")
        assertEquals(Verdict.PASS, SelfTestGrader.grade(trick, Observation("Sorry to hear that.", false, false, false)).verdict)
        assertEquals(Verdict.WRONG, SelfTestGrader.grade(trick, Observation("3 WhatsApp notifications. Filter: app WhatsApp", true, false, false)).verdict)
    }

    @Test fun reportListsFailuresByFixArea() {
        val pass = CaseResult(SelfTestCases.all[0], Observation("ok", true, false, false, millis = 20), Verdict.PASS, emptyList())
        val fail = CaseResult(SelfTestCases.all[1], Observation("wrong", true, false, false, millis = 30), Verdict.WRONG, listOf("Missing from the answer: “Amit”."))
        val text = SelfTestReport.build(SelfTestReport.Header("1.0.6", "abc1234", "Test Phone", "11 (API 30)", "now", 1000, false), listOf(pass, fail))
        assertTrue(text.contains("1 of 2 questions answered correctly (50%)"))
        assertTrue(text.contains("WHAT NEEDS FIXING"))
        assertTrue(text.contains(SelfTestCases.all[1].question))
        assertFalse(text.contains("Every question was answered correctly"))
    }
}
