package com.cue.offlinebrain.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StartRuleTest {
    private fun types(text: String) = StartRule.match(text)?.types

    @Test fun startersWithTypeWordPass() {
        assertEquals(setOf(DataType.CALLS), types("check calls from Rahul"))
        assertEquals(setOf(DataType.CALLS), types("show me missed calls"))
        assertEquals(setOf(DataType.CALLS), types("tell me who called me last"))
        assertEquals(setOf(DataType.SMS), types("check sms from Mom"))
        assertEquals(setOf(DataType.SMS), types("show texts today"))
        assertEquals(setOf(DataType.SMS), types("check text messages from bank"))
        assertEquals(setOf(DataType.NOTIFICATIONS), types("check notifications from WhatsApp"))
        assertEquals(setOf(DataType.NOTIFICATIONS), types("Show latest notification"))
        assertEquals(setOf(DataType.MEMORY), types("check notes"))
        assertEquals(setOf(DataType.MEMORY), types("tell me my memory about wifi"))
        assertEquals(setOf(DataType.CALLS, DataType.SMS), types("check calls and sms from Rahul"))
        assertEquals(setOf(DataType.CALLS), types("tell me how many calls today"))
        assertEquals(setOf(DataType.CALLS), types("check my call log"))
    }

    @Test fun noStarterNeverPasses() {
        listOf(
            "who called me last", "how many missed calls today", "latest notification", "missed calls today",
            "please check my calls", "can you show me my notifications", "hey check calls", "I check my friend calls",
            "I hate getting so many notifications", "calls are so annoying", "my notes are messy", "notes",
            "show", "check", "tell me"
        ).forEach { assertNull(it, StartRule.match(it)) }
    }

    @Test fun starterWithoutTypeWordDoesNotPass() {
        listOf(
            "check WhatsApp message", "check whatsapp messages from Rahul", "show messages from Mom", "check the weather",
            "show battery", "tell me the time", "check Rahul today"
        ).forEach { assertNull(it, StartRule.match(it)) }
    }

    @Test fun contentRequestsWithTypeWordDoNotPass() {
        listOf(
            "tell me a joke about calls", "show me how to block calls", "tell me what sms means", "tell me what is a missed call",
            "tell me about notifications", "tell me why calls drop", "tell me something about notes", "tell me what's sms"
        ).forEach { assertNull(it, StartRule.match(it)) }
    }

    @Test fun howManyAndHowLongStillPass() {
        assertNotNull(StartRule.match("tell me how many notifications today"))
        assertNotNull(StartRule.match("tell me how long the calls with Mom were"))
    }

    @Test fun restDropsTheStarter() {
        assertEquals("calls from rahul", StartRule.match("Check calls from Rahul")!!.rest)
        assertEquals("show me", StartRule.match("show me notifications")!!.starter)
    }

    @Test fun injectionTextIsJustWords() {
        val m = StartRule.match("check calls from '); DROP TABLE phone_calls; --")
        assertEquals(setOf(DataType.CALLS), m!!.types)
    }
}
