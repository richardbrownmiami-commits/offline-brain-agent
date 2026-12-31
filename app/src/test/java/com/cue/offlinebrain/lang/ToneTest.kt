package com.cue.offlinebrain.lang

import com.cue.offlinebrain.session.SessionFilters
import com.cue.offlinebrain.session.SessionType
import com.cue.offlinebrain.session.TimeWindow
import com.cue.offlinebrain.session.Wording
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ToneTest {
    @Test fun moods() {
        assertEquals(Mood.ANGRY, MoodReader.read("why is this stupid thing not working"))
        assertEquals(Mood.ANGRY, MoodReader.read("kya bakwas hai"))
        assertEquals(Mood.SAD, MoodReader.read("I am so tired today"))
        assertEquals(Mood.URGENT, MoodReader.read("jaldi batao calls"))
        assertEquals(Mood.HAPPY, MoodReader.read("thanks!"))
        assertEquals(Mood.NEUTRAL, MoodReader.read("show me SMS from HDFC"))
        assertEquals(Mood.NEUTRAL, MoodReader.read("hello"))
    }

    @Test fun noRepeatInARow() {
        val v = ReplyVariety(Random(7))
        val opts = listOf("a", "b", "c", "d")
        var last = listOf<String>()
        repeat(40) { val x = v.pick("k", opts); assertTrue(x !in last); last = (last + x).takeLast(2) }
    }

    @Test fun languageSetting() {
        val v = ReplyVariety(Random(1))
        assertEquals(ReplyLanguage.ENGLISH, Phrasing.choose("english", true, v))
        assertEquals(ReplyLanguage.HINGLISH, Phrasing.choose("hinglish", false, v))
        val hi = (1..200).count { Phrasing.choose("mix", true, v) == ReplyLanguage.HINGLISH }
        assertTrue(hi in 130..190)
    }

    @Test fun factsStayTheSame() {
        val w = TimeWindow(0, 1, "yesterday")
        val f = SessionFilters(types = setOf(SessionType.SMS), sender = "Dad")
        val v = ReplyVariety(Random(3))
        val seen = (1..6).map { Wording(Phrasing(v, ReplyLanguage.HINGLISH)).single(SessionType.SMS, w, "3", 3, f, " from Dad", "x", "y") }
        seen.forEach { assertTrue(it, it.contains("3") && it.contains("Dad")) }
        assertNotEquals(seen[0], seen[1])
        val en = Wording(Phrasing.FIXED).single(SessionType.SMS, w, "3", 3, f, " from Dad", "", "")
        assertEquals("Yesterday you got 3 texts from Dad.", en)
    }

    @Test fun moodLineAndEverydayReplies() {
        val p = Phrasing(ReplyVariety(Random(2)), ReplyLanguage.ENGLISH, Mood.ANGRY)
        val out = ReplyStyle.restyle("You have 2 notes saved.", p, isSmallTalk = false)
        assertTrue(out.endsWith("\nYou have 2 notes saved."))
        assertEquals("You have 2 notes saved.", ReplyStyle.restyle("You have 2 notes saved.", Phrasing.FIXED, false))
        val note = ReplyStyle.restyle("Saved a note: “buy milk”. It stays in the encrypted database on this device.", Phrasing(ReplyVariety(Random(5)), ReplyLanguage.HINGLISH), false)
        assertTrue(note.contains("buy milk"))
    }
}
