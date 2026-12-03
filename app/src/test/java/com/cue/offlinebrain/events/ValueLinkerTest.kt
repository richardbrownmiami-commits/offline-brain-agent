package com.cue.offlinebrain.events

import com.cue.offlinebrain.data.AliasMapEntity
import org.junit.Assert.*
import org.junit.Test

class ValueLinkerTest {

    @Test
    fun editDistanceThresholds() {
        // <= 2 chars: exact only
        assertTrue(ValueLinker.isFuzzyMatch("hi", "hi"))
        assertFalse(ValueLinker.isFuzzyMatch("hi", "ha"))

        // 3-4 chars: dist <= 1
        assertTrue(ValueLinker.isFuzzyMatch("call", "calls")) // dist 1
        assertTrue(ValueLinker.isFuzzyMatch("text", "texts")) // dist 1
        assertFalse(ValueLinker.isFuzzyMatch("call", "talll")) // dist 2

        // >= 5 chars: dist <= 2
        assertTrue(ValueLinker.isFuzzyMatch("whatspp", "whatsapp")) // dist 1
        assertTrue(ValueLinker.isFuzzyMatch("whatsap", "whatsapp")) // dist 1
        assertTrue(ValueLinker.isFuzzyMatch("whtsapp", "whatsapp")) // dist 1
        assertTrue(ValueLinker.isFuzzyMatch("youtub", "youtube")) // dist 1
        assertFalse(ValueLinker.isFuzzyMatch("telegram", "instagram")) // dist > 2
    }

    @Test
    fun aliasResolution() {
        val aliases = listOf(
            AliasMapEntity(1, "texts", "Messages/SMS", "source"),
            AliasMapEntity(2, "sms", "Messages/SMS", "source"),
            AliasMapEntity(3, "calls", "Calls", "source"),
            AliasMapEntity(4, "missed", "Calls", "source"),
            AliasMapEntity(5, "whatsapp", "WhatsApp", "app")
        )

        val linked = ValueLinker.link(
            text = "give me all text from Rahul",
            spec = DatasetSpec.EVENTS,
            columnValues = mapOf("sender" to listOf("Rahul")),
            aliases = aliases
        )

        // "text" should link to source = Messages/SMS
        val sourceLink = linked.firstOrNull { it.column == "source" }
        assertNotNull(sourceLink)
        assertEquals("Messages/SMS", sourceLink!!.canonicalValue)

        // "Rahul" should link to sender = Rahul
        val senderLink = linked.firstOrNull { it.column == "sender" }
        assertNotNull(senderLink)
        assertEquals("Rahul", senderLink!!.canonicalValue)
    }

    @Test
    fun longestMatchFirst() {
        val candidates = mapOf(
            "sender" to listOf("Rahul Sharma", "Rahul")
        )

        val linked = ValueLinker.link(
            text = "show messages from Rahul Sharma",
            spec = DatasetSpec.EVENTS,
            columnValues = candidates,
            aliases = emptyList()
        )

        // Longest match "Rahul Sharma" must take precedence over "Rahul"
        assertEquals(1, linked.size)
        assertEquals("Rahul Sharma", linked[0].canonicalValue)
    }
}
