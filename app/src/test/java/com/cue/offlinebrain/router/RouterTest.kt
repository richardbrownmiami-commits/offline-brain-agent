package com.cue.offlinebrain.router

import com.cue.offlinebrain.data.AliasMapEntity
import com.cue.offlinebrain.events.DatasetSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** WP5/WP7: Router decisions on natural questions, negatives that must never query, and actions. */
class RouterTest {
    private val now = ZonedDateTime.of(2026, 11, 24, 16, 0, 0, 0, ZoneId.of("UTC"))
    private val senders = listOf("Rahul", "Priya", "Alice", "Bob", "Mom", "Dad", "Office")
    private val values = mapOf(
        DatasetSpec.EVENTS.name to mapOf(
            "sender" to senders,
            "app" to listOf("WhatsApp", "Telegram", "YouTube", "Amazon", "Instagram", "Messages", "Phone"),
            "source" to listOf("Chat", "Music and media", "Shopping", "Social", "Messages/SMS", "Calls")
        ),
        DatasetSpec.APP_ACTIVITY.name to mapOf(
            "activity" to listOf("alarm_fired", "alarm_failed", "mic_error", "voice_started", "listener_connected", "listener_disconnected", "listener_gap"),
            "source" to listOf("Alarm", "Voice", "Listener", "Command"),
            "status" to listOf("ok", "warning", "error")
        )
    )
    private val aliases = listOf(
        "texts" to "Messages/SMS", "text" to "Messages/SMS", "sms" to "Messages/SMS",
        "calls" to "Calls", "call" to "Calls", "missed" to "Calls"
    ).mapIndexed { i, (a, c) -> AliasMapEntity(i + 1L, a, c, "source") } + listOf(
        "whatsapp" to "com.whatsapp", "telegram" to "org.telegram.messenger", "youtube" to "YouTube",
        "amazon" to "Amazon", "instagram" to "Instagram"
    ).mapIndexed { i, (a, c) -> AliasMapEntity(100 + i + 1L, a, c, "app") }

    private fun decide(text: String) = Router.decide(text, now, "Monday", values, aliases)

    private val naturalEvents = listOf(
            "give me all text from Rahul this week",
            "who messaged me most on WhatsApp last week",
            "when did Mom last call",
            "how many notifications from YouTube today",
            "anything about delivery yesterday",
            "how many texts did I get today",
            "did I get any texts from Priya yesterday",
            "show my WhatsApp messages from today",
            "any missed calls today",
            "who called me yesterday",
            "when did Alice last text",
            "how many calls from Dad this week",
            "show notifications from Amazon this month",
            "latest message from Bob",
            "last text from Office",
            "how many messages from Telegram last 3 days",
            "who texted me most this month",
            "what did Rahul send me yesterday",
            "read my texts from Mom",
            "list calls from Priya last week",
            "show me all notifications from Instagram yesterday",
            "count notifications from WhatsApp this week",
            "first message from Alice today",
            "any notifications from YouTube in the last 2 hours",
            "did Rahul call me today",
            "how many missed calls this week",
            "which app sent me the most notifications this week",
            "texts from Rahul this week",
            "missed calls yesterday",
            "notifications from Amazon today",
            "who sent me the most messages last month",
            "when was my last call from Dad",
            "have I got any messages from Bob this week",
            "show unread notifications",
            "any new texts",
            "how many OTP codes did I get today",
            "what's my latest OTP",
            "tell me my notifications from today",
            "check messages from Priya",
            "give me texts from Office yesterday",
            "when did I last get a text from Alice",
            "were there any calls from Mom yesterday",
            "how many notifications did I get yesterday",
            "show my call history today",
            "anything from WhatsApp in the last 24 hours",
            "latest notification from Telegram"
    )
    private val naturalActivity = listOf(
            "how many mic errors this week",
            "why did the alarm fail yesterday",
            "last time the listener disconnected",
            "when did the listener last connect",
            "how many listener gaps today",
            "any alarm failures this week",
            "show voice errors from yesterday",
            "how many times did the listener disconnect this month",
            "when did the alarm last fail",
            "show app activity errors today",
            "how many sync errors this week",
            "did the backup fail yesterday",
            "list listener disconnects this week",
            "how many crashes today"
    )
    private val negatives = listOf(
            "I hate WhatsApp",
            "I hate getting so many notifications",
            "what is OTP?",
            "my sender name is Rahul",
            "I love Telegram",
            "WhatsApp is down again",
            "notifications are annoying",
            "my mom called me a genius",
            "Rahul is my best friend",
            "what is a missed call",
            "what does SMS mean",
            "how do I turn off notifications",
            "how can I block a sender",
            "how does the notification listener work",
            "should I uninstall Instagram",
            "can I mute WhatsApp groups",
            "tell me a joke about messages",
            "remind me to call Rahul tomorrow",
            "call Mom",
            "text Priya that I'm late",
            "send a message to Bob",
            "open WhatsApp",
            "open YouTube",
            "play music on YouTube",
            "I got a text from Rahul",
            "I missed a call from Dad",
            "my phone keeps buzzing with notifications",
            "my notifications are full of spam",
            "we use Telegram at work",
            "Telegram is better than WhatsApp",
            "messages are piling up",
            "texts make me anxious",
            "calls from strangers are scary",
            "notifications everywhere",
            "what is the meaning of notification",
            "what are push notifications",
            "what is a sender ID",
            "who invented SMS",
            "why is WhatsApp so slow",
            "why do notifications make noise",
            "is Telegram free",
            "does YouTube have ads",
            "can Rahul see my messages",
            "how many languages does WhatsApp support",
            "how many people use Telegram",
            "how much does YouTube Premium cost",
            "which is better WhatsApp or Telegram",
            "what time is it",
            "what's the weather today",
            "any news today",
            "who is Rahul Gandhi",
            "who is Alice in Wonderland",
            "tell me about Amazon",
            "show me how to send a text",
            "I'll call you later",
            "call me when you're free",
            "the delivery guy called",
            "my OTP is not coming",
            "OTP means one time password",
            "the alarm didn't ring",
            "set an alarm for 6",
            "mute notifications from Instagram",
            "delete all texts from Rahul",
            "clear my notifications",
            "what is a listener",
            "what does error 404 mean",
            "how do I fix mic errors",
            "the mic is not working",
            "my alarm failed this morning",
            "why do alarms fail on MIUI",
            "is the listener connected",
            "do you read my messages",
            "are you able to see notifications",
            "can you call Rahul",
            "could you text Mom",
            "WhatsApp",
            "notifications",
            "texts",
            "Rahul",
            "hello",
            "thanks for the messages",
            "good morning Rahul",
            "Mom says hi",
            "Priya sent a funny text",
            "Bob's birthday is tomorrow",
            "Dad is calling",
            "Amazon delivery is late",
            "i wish i had fewer notifications",
            "i don't use telegram",
            "my WhatsApp is not working",
            "I hate spam calls",
            "I get too many OTP messages",
            "explain SMS",
            "define notification",
            "what is the full form of SMS",
            "what is Telegram",
            "who owns WhatsApp",
            "when was YouTube founded",
            "is Rahul coming today",
            "has Priya replied yet"
    )

    @Test fun naturalQuestionsRouteToTheRightDataset() {
        assertEquals(60, naturalEvents.size + naturalActivity.size)
        val misses = mutableListOf<String>()
        naturalEvents.forEach { q -> val d = decide(q); if (d !is RouteDecision.Data || d.dataset != DatasetSpec.EVENTS.name) misses += "$q -> $d" }
        naturalActivity.forEach { q -> val d = decide(q); if (d !is RouteDecision.Data || d.dataset != DatasetSpec.APP_ACTIVITY.name) misses += "$q -> $d" }
        val accuracy = 100.0 * (60 - misses.size) / 60
        println("METRIC natural_accuracy: ${60 - misses.size}/60 (${"%.1f".format(accuracy)}%)")
        misses.forEach { println("MISS natural: ${it.take(160)}") }
        assertTrue("natural accuracy ${"%.1f".format(accuracy)}% below 95%: $misses", misses.size <= 3)
    }

    @Test fun hundredNegativesNeverQuery() {
        assertEquals(100, negatives.size)
        val falseQueries = negatives.filter { decide(it) is RouteDecision.Data }
        val rate = falseQueries.size.toDouble()
        println("METRIC false_query_rate: ${falseQueries.size}/100 (${"%.1f".format(rate)}%)")
        falseQueries.forEach { println("FALSE QUERY: $it") }
        assertTrue("false-query rate $rate% above 2%: $falseQueries", falseQueries.size <= 2)
    }

    @Test fun specExamplesRouteAsDocumented() {
        assertTrue(decide("what is OTP?") is RouteDecision.Knowledge)
        assertTrue(decide("how does the notification listener work") is RouteDecision.Knowledge)
        assertTrue(decide("I hate WhatsApp") is RouteDecision.Chat)
        assertTrue(decide("my sender name is Rahul") is RouteDecision.Chat)
        assertTrue(decide("notifications") is RouteDecision.Chat) // a single concept word never routes to data
        assertTrue(decide("WhatsApp") is RouteDecision.Chat)
        assertEquals("call", (decide("call Mom") as RouteDecision.Action).operationId)
        assertEquals("open_app", (decide("open WhatsApp") as RouteDecision.Action).operationId)
        assertEquals("notification_manage", (decide("delete all texts from Rahul") as RouteDecision.Action).operationId)
        assertTrue(decide("open") is RouteDecision.Ask) // missing required argument
        assertTrue(decide("call") is RouteDecision.Ask)
    }

    @Test fun leadInsAndPunctuationDoNotChangeTheDecision() {
        val a = decide("how many texts from Rahul today")
        val b = decide("Please, can you tell me: how many texts from Rahul today?")
        assertTrue(a is RouteDecision.Data && b is RouteDecision.Data)
    }

    @Test fun conceptLexiconLoadsFromJsonAnnotationFile() {
        val lex = ConceptLexicon.default
        assertTrue(lex.isConceptWord("texts"))
        assertEquals("app_activity", lex.lookup("listener").single().dataset)
        assertTrue(!lex.isConceptWord("whatsapp")) // app names are stored values/aliases, not concepts
    }
}
