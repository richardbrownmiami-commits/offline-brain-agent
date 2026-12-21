package com.cue.offlinebrain.router

import com.cue.offlinebrain.selftest.SelfTestCases
import com.cue.offlinebrain.selftest.SelfTestGroup
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every self-test question about calls, texts and notifications agrees with the start rule. */
class StartRuleSelfTestTest {
    private val groups = setOf(SelfTestGroup.CALLS, SelfTestGroup.SMS, SelfTestGroup.NOTIFICATIONS, SelfTestGroup.MIXED, SelfTestGroup.NOT_DATA, SelfTestGroup.CHAT)

    @Test fun selfTestCasesFollowTheStartRule() {
        val wrong = SelfTestCases.all.filter { it.group in groups && it.expect.searchesData != null }
            .filter { (StartRule.match(it.question) != null) != it.expect.searchesData }
            .map { "${it.id}: ${it.question} (expects search=${it.expect.searchesData})" }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun noOrdinarySentencePassesTheStartRule() {
        val leaked = SelfTestCases.all.filter { it.group == SelfTestGroup.NOT_DATA }.filter { StartRule.match(it.question) != null }
        assertTrue(leaked.joinToString { it.question }, leaked.isEmpty())
    }
}
