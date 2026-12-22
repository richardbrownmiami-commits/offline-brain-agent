package com.cue.offlinebrain.router

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartRuleNotDataTest {
    @Test fun chatIsNotData() {
        listOf("tell me a joke", "show me how to cook rice", "tell me what otp means", "hello", "tell me").forEach { assertTrue(it, StartRule.notDataRequest(it)) }
    }
    @Test fun starterQuestionsMayBeData() {
        listOf("tell me who rang me this morning", "check if rahul rang me", "show me what mom sent on whatsapp").forEach { assertFalse(it, StartRule.notDataRequest(it)) }
    }
}
