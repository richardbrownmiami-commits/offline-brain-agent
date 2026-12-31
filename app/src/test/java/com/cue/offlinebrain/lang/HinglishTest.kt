package com.cue.offlinebrain.lang

import com.cue.offlinebrain.session.CallKind
import com.cue.offlinebrain.session.SessionFilters
import com.cue.offlinebrain.session.SessionParser
import com.cue.offlinebrain.session.SessionType
import com.cue.offlinebrain.session.ShowMode
import com.cue.offlinebrain.session.SmsGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class HinglishTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun parse(q: String) = SessionParser.apply(Hinglish.toEnglish(q).text, SessionFilters(), System.currentTimeMillis(), zone, listOf("Dad", "Mom", "Rahul"), listOf("WhatsApp"))

    @Test fun showVerbsBecomeEnglishStarters() {
        assertEquals("show me today sms", Hinglish.toEnglish("aaj ke messages dikhao").text)
        assertTrue(Hinglish.toEnglish("kal kisne call kiya").text.startsWith("tell me "))
        assertTrue(Hinglish.toEnglish("pichle 5 ghante ke calls batao").text.startsWith("show me "))
    }

    @Test fun filtersAreUnderstood() {
        val a = parse("aaj kitne missed call aaye").filters
        assertEquals(setOf(SessionType.CALLS), a.types); assertEquals(CallKind.MISSED, a.callKind); assertEquals(ShowMode.COUNT, a.show)
        assertEquals("today", a.time?.label?.take(5))
        assertEquals(SmsGroup.FINANCIAL, parse("bank ka sms dikhao").filters.smsGroup)
        assertEquals("WhatsApp", parse("whatsapp ke message dikhao").filters.app)
        assertEquals(CallKind.DIALED, parse("maine kal kisko call kiya").filters.callKind)
        assertEquals("day before yesterday", parse("parso ke notification dikhao").filters.time?.label)
    }

    @Test fun familyWordsFindContacts() {
        assertEquals("Dad", parse("papa ka missed call dikhao").filters.sender)
        assertEquals("Mom", parse("mummy se sms aaya kya").filters.sender)
        assertEquals(ShowMode.WHEN, parse("Dad ne kab call kiya tha").filters.show)
    }

    @Test fun noteTextIsKeptAsWritten() {
        assertEquals("remember car level 2 pe hai", Hinglish.toEnglish("yaad rakhna car level 2 pe hai").text)
    }

    @Test fun smallTalk() {
        assertEquals("hello", Hinglish.toEnglish("Namaste ji").text)
        assertEquals("how are you", Hinglish.toEnglish("kaise ho?").text)
        assertEquals("thank you", Hinglish.toEnglish("shukriya").text)
    }

    @Test fun englishIsLeftAlone() {
        for (q in listOf("check today notification", "show me sms from bank", "hi", "set alarm for 7 am", "tell me who called me", "Rahul ka"))
            if (q != "Rahul ka") assertEquals(q, Hinglish.toEnglish(q).text)
        assertFalse(Hinglish.looksHinglish("show me calls from Kalpana"))
    }
}
