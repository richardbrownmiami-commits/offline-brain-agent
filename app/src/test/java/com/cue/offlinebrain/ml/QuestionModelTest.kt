package com.cue.offlinebrain.ml

import com.cue.offlinebrain.session.CallKind
import com.cue.offlinebrain.session.SessionFilters
import com.cue.offlinebrain.session.SessionType
import com.cue.offlinebrain.session.ShowMode
import com.cue.offlinebrain.session.SmsGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class QuestionModelTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2026, 12, 22, 15, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun tokenizerMatchesPythonTraining() {
        // Values printed by ml/qu_common.py — the phone must split and number words exactly like the training did.
        assertEquals(listOf("check", "if", "rahul", "rang", "me"), QuestionTokenizer.tokenize("check if rahul rang me"))
        assertEquals(listOf(6472, 7495, 7846, 4292, 40), QuestionTokenizer.tokenize("check if rahul rang me").map(QuestionTokenizer::tokenId))
        assertEquals(listOf(4477, 40, 72, 950, 2505), QuestionTokenizer.tokenize("Show me WhatsApp from Mom!").map(QuestionTokenizer::tokenId))
        assertEquals(listOf("otp", "4521", "नमस", "त"), QuestionTokenizer.tokenize("otp 4521 नमस्ते"))
        assertEquals(listOf(6315, 212, 4894, 5056), QuestionTokenizer.tokenize("otp 4521 नमस्ते").map(QuestionTokenizer::tokenId))
        assertEquals(listOf(7846, 7363, 6575), QuestionTokenizer.tokenize("rahul's calls").map(QuestionTokenizer::tokenId))
    }

    @Test fun encodeMarksSavedNamesAppsAndNumbers() {
        val e = QuestionTokenizer.encode("show neha sharma on whatsapp last 2 hours", listOf("Neha Sharma"), listOf("WhatsApp"))
        assertEquals(1f, e.feats[1 * 3]); assertEquals(1f, e.feats[2 * 3]); assertEquals(1f, e.feats[4 * 3 + 1]); assertEquals(1f, e.feats[6 * 3 + 2])
        assertEquals(0, e.ids[8])
    }

    @Test fun spansJoinTaggedWords() {
        val toks = listOf("check", "neha", "sharma", "on", "google", "pay")
        val tags = listOf("O", "B-SENDER", "I-SENDER", "O", "B-APP", "I-APP")
        assertEquals(listOf("neha sharma"), QuestionDecoder.spans(toks, tags, "SENDER"))
        assertEquals(listOf("google pay"), QuestionDecoder.spans(toks, tags, "APP"))
    }

    /** A fake model that answers fixed scores, so the app logic can be tested without the phone's TensorFlow Lite. */
    private fun fake(intent: String, tags: Map<Int, String>, show: String = "default", call: String = "none", sms: String = "none") = QuestionModelRunner { _, _ ->
        fun oneHot(labels: List<String>, v: String) = FloatArray(labels.size) { if (labels[it] == v) 0.95f else 0.05f / labels.size }
        RawOutputs(oneHot(QuestionLabels.INTENTS, intent), oneHot(QuestionLabels.SHOWS, show), oneHot(QuestionLabels.CALLKINDS, call),
            oneHot(QuestionLabels.SMSGROUPS, sms), Array(QuestionTokenizer.MAX_LEN) { oneHot(QuestionLabels.TAGS, tags[it] ?: "O") })
    }

    @Test fun guessOpensCallsFromNameAndTime() {
        val qu = QuestionUnderstanding(fake("calls", mapOf(2 to "B-SENDER", 5 to "B-TIME", 6 to "I-TIME"), show = "default"))
        val g = qu.guess("check if rahul rang me this morning", listOf("Rahul"), emptyList())!!
        assertEquals("calls", g.intent); assertEquals("rahul", g.sender); assertEquals("this morning", g.time)
        val m = ModelFilters.merge(g, SessionFilters(), SessionFilters(), now, zone, listOf("Rahul Verma"), emptyList())
        assertEquals(setOf(SessionType.CALLS), m.filters.types)
        assertEquals("Rahul Verma", m.filters.sender)
        assertEquals("this morning", m.filters.time?.label)
        assertTrue(m.added.isNotEmpty())
    }

    @Test fun rulesWinOverModel() {
        val g = ModelGuess("sms", 0.9f, "count", 0.9f, "none", 0.9f, "otp", 0.9f, sender = "amit", app = null, words = emptyList(), time = "today")
        val ruled = SessionFilters(types = setOf(SessionType.SMS), sender = "Priya", show = ShowMode.READ)
        val m = ModelFilters.merge(g, SessionFilters(), ruled, now, zone, emptyList(), emptyList())
        assertEquals("Priya", m.filters.sender)       // rules set a sender: kept
        assertEquals(ShowMode.READ, m.filters.show)   // rules set show: kept
        assertEquals(SmsGroup.OTP, m.filters.smsGroup) // rules left this empty: model fills it
        assertNotNull(m.filters.time)
    }

    @Test fun lowScoresAreIgnored() {
        val g = ModelGuess("followup", 0.9f, "count", 0.3f, "missed", 0.4f, "none", 0.9f, null, null, emptyList(), null)
        val base = SessionFilters(types = setOf(SessionType.CALLS))
        val m = ModelFilters.merge(g, base, base, now, zone, emptyList(), emptyList())
        assertEquals(base, m.filters); assertTrue(m.added.isEmpty())
    }

    @Test fun followUpCallKindKeepsCalls() {
        val g = ModelGuess("followup", 0.9f, "default", 0.9f, "missed", 0.9f, "none", 0.9f, null, null, emptyList(), null)
        val base = SessionFilters(types = setOf(SessionType.CALLS))
        assertEquals(CallKind.MISSED, ModelFilters.merge(g, base, base, now, zone, emptyList(), emptyList()).filters.callKind)
    }

    @Test fun newTimeWords() {
        assertEquals("yesterday evening", ModelFilters.parseTime("yesterday evening", now, zone)?.label)
        assertEquals("last night", ModelFilters.parseTime("last night", now, zone)?.label)
        assertEquals("since this morning", ModelFilters.parseTime("since morning", now, zone)?.label)
        assertEquals("last 2 h", ModelFilters.parseTime("2 hours ago", now, zone)?.label)
        assertEquals("yesterday", ModelFilters.parseTime("yesterday", now, zone)?.label)
        assertNull(ModelFilters.parseTime("till now", now, zone))
    }

    @Test fun noModelMeansNoGuess() {
        assertNull(QuestionUnderstanding(null).guess("check if rahul rang me", emptyList(), emptyList()))
    }
}
