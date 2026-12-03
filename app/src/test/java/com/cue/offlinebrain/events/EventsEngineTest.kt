package com.cue.offlinebrain.events

import com.cue.offlinebrain.data.AliasMapEntity
import com.cue.offlinebrain.data.BrainDao
import com.cue.offlinebrain.data.BrainReply
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.ZoneId
import java.time.ZonedDateTime

class EventsEngineTest {

    private val zone = ZoneId.of("UTC")
    // Reference fixed now: Tuesday Nov 24, 2026 at 16:00
    private val fixedNow = ZonedDateTime.of(2026, 11, 24, 16, 0, 0, 0, zone)

    private fun createFakeDao(
        initialAliases: List<AliasMapEntity> = emptyList(),
        columnValues: Map<Pair<String, String>, List<String>> = emptyMap(),
        onInsertAliases: ((List<AliasMapEntity>) -> Unit)? = null
    ): BrainDao {
        val aliasList = initialAliases.toMutableList()
        return Proxy.newProxyInstance(
            BrainDao::class.java.classLoader,
            arrayOf(BrainDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "allAliases" -> aliasList
                "valuesForColumn" -> {
                    val ds = args[0] as String
                    val col = args[1] as String
                    columnValues[ds to col] ?: emptyList<String>()
                }
                "insertAliases" -> {
                    @Suppress("UNCHECKED_CAST")
                    val inserted = args[0] as List<AliasMapEntity>
                    aliasList.addAll(inserted)
                    onInsertAliases?.invoke(inserted)
                    Unit
                }
                "toString" -> "FakeBrainDao"
                "hashCode" -> 1
                "equals" -> false
                else -> null
            }
        } as BrainDao
    }

    private class TestQueryResult(private val rows: List<Map<String, Any?>>) : QueryResult {
        private var index = -1
        override fun moveToFirst(): Boolean {
            index = 0
            return rows.isNotEmpty()
        }
        override fun moveToNext(): Boolean {
            index++
            return index < rows.size
        }
        override fun getInt(columnIndex: Int): Int {
            val row = rows[index]
            return (row.values.elementAt(columnIndex) as? Number)?.toInt() ?: 0
        }
        override fun getLong(columnIndex: Int): Long {
            val row = rows[index]
            return (row.values.elementAt(columnIndex) as? Number)?.toLong() ?: 0L
        }
        override fun getString(columnIndex: Int): String? {
            val row = rows[index]
            return row.values.elementAt(columnIndex)?.toString()
        }
        override fun getColumnIndex(columnName: String): Int {
            if (rows.isEmpty()) return -1
            return rows.first().keys.indexOf(columnName)
        }
        override fun close() {}
    }

    private class TestRunner(
        private val handler: (sql: String, args: Array<out Any?>) -> QueryResult
    ) : DatabaseQueryRunner {
        override fun query(sql: String, args: Array<out Any?>): QueryResult = handler(sql, args)
    }

    private val defaultAliases = listOf(
        AliasMapEntity(1, "texts", "Messages/SMS", "source"),
        AliasMapEntity(2, "text", "Messages/SMS", "source"),
        AliasMapEntity(3, "sms", "Messages/SMS", "source"),
        AliasMapEntity(4, "calls", "Calls", "source"),
        AliasMapEntity(5, "call", "Calls", "source"),
        AliasMapEntity(6, "missed", "Calls", "source"),
        AliasMapEntity(7, "whatsapp", "WhatsApp", "app"),
        AliasMapEntity(8, "youtube", "YouTube", "app")
    )

    private val defaultValues = mapOf(
        ("events" to "sender") to listOf("Rahul", "Mom", "Alice"),
        ("events" to "app") to listOf("WhatsApp", "YouTube", "Messages"),
        ("events" to "source") to listOf("Messages/SMS", "Calls", "Notifications"),
        ("app_activity" to "source") to listOf("Alarm", "Voice", "Listener")
    )

    // ==========================================
    // 8 REQUIRED EXAMPLES THAT MUST PASS
    // ==========================================

    @Test
    fun example1_giveMeAllTextFromSenderThisWeek() = runBlocking {
        var capturedSql = ""
        val runner = TestRunner { sql, args ->
            capturedSql = sql
            if (sql.startsWith("SELECT COUNT(*)")) {
                TestQueryResult(listOf(mapOf("count" to 1)))
            } else {
                TestQueryResult(listOf(
                    mapOf(
                        "time" to (fixedNow.toInstant().toEpochMilli() - 3600000),
                        "app" to "Messages",
                        "source" to "Messages/SMS",
                        "sender" to "Rahul",
                        "data" to "Meeting at 5 pm, verification code 987654"
                    )
                ))
            }
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val reply = engine.handle("give me all text from Rahul this week", showFilterLine = true)
        assertNotNull(reply)
        assertTrue(reply is BrainReply.Text)
        val text = (reply as BrainReply.Text).text

        assertTrue(capturedSql.contains("events"))
        assertTrue(text.contains("Rahul"))
        // Explicit read should display body with OTP masked
        assertTrue(text.contains("Meeting at 5 pm"))
        assertTrue(text.contains("digits hidden"))
        assertTrue(text.contains("Filter:"))
    }

    @Test
    fun example2_whoMessagedMeMostOnWhatsAppLastWeek() = runBlocking {
        var capturedSql = ""
        val runner = TestRunner { sql, args ->
            capturedSql = sql
            TestQueryResult(listOf(mapOf("sender" to "Rahul", "cnt" to 42)))
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val reply = engine.handle("who messaged me most on WhatsApp last week", showFilterLine = true)
        assertNotNull(reply)
        assertTrue(reply is BrainReply.Text)
        val text = (reply as BrainReply.Text).text

        assertTrue(capturedSql.contains("GROUP BY"))
        assertTrue(text.contains("Rahul messaged you most on WhatsApp with 42 messages"))
    }

    @Test
    fun example3_whenDidContactLastCall() = runBlocking {
        var capturedSql = ""
        val callTime = fixedNow.toInstant().toEpochMilli() - 7200000 // 2h ago
        val runner = TestRunner { sql, args ->
            capturedSql = sql
            TestQueryResult(listOf(mapOf("time" to callTime, "source" to "Calls")))
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val reply = engine.handle("when did Rahul last call", showFilterLine = true)
        assertNotNull(reply)
        assertTrue(reply is BrainReply.Text)
        val text = (reply as BrainReply.Text).text

        assertTrue(capturedSql.contains("ORDER BY time DESC LIMIT 1"))
        assertTrue(text.contains("Rahul last occurred 2h ago"))
    }

    @Test
    fun example4_howManyNotificationsFromYouTubeToday() = runBlocking {
        var capturedSql = ""
        val runner = TestRunner { sql, args ->
            capturedSql = sql
            TestQueryResult(listOf(mapOf("count" to 7)))
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val reply = engine.handle("how many notifications from YouTube today", showFilterLine = true)
        assertNotNull(reply)
        assertTrue(reply is BrainReply.Text)
        val text = (reply as BrainReply.Text).text

        assertTrue(capturedSql.contains("SELECT COUNT(*)"))
        assertTrue(text.contains("Found 7 notifications"))
    }

    @Test
    fun example5_anythingAboutDeliveryYesterday() = runBlocking {
        var capturedSql = ""
        val runner = TestRunner { sql, args ->
            capturedSql = sql
            if (sql.startsWith("SELECT COUNT(*)")) {
                TestQueryResult(listOf(mapOf("count" to 1)))
            } else {
                TestQueryResult(listOf(
                    mapOf(
                        "time" to (fixedNow.toInstant().toEpochMilli() - 86400000),
                        "app" to "Amazon",
                        "source" to "Notifications",
                        "sender" to "Amazon",
                        "data" to "Your delivery has arrived at front door"
                    )
                ))
            }
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val reply = engine.handle("anything about delivery yesterday", showFilterLine = true)
        assertNotNull(reply)
        assertTrue(reply is BrainReply.Text)
        val text = (reply as BrainReply.Text).text

        assertTrue(capturedSql.contains("events"))
        assertTrue(text.contains("Found 1 item"))
        assertTrue(text.contains("Amazon"))
    }

    @Test
    fun example6_howManyMicErrorsThisWeek() = runBlocking {
        var capturedSql = ""
        val runner = TestRunner { sql, args ->
            capturedSql = sql
            TestQueryResult(listOf(mapOf("count" to 3)))
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val reply = engine.handle("how many mic errors this week", showFilterLine = true)
        assertNotNull(reply)
        assertTrue(reply is BrainReply.Text)
        val text = (reply as BrainReply.Text).text

        assertTrue(capturedSql.contains("app_activity"))
        assertTrue(text.contains("Found 3 activity events"))
    }

    @Test
    fun example7_whyDidTheAlarmFailYesterday() = runBlocking {
        var capturedSql = ""
        val runner = TestRunner { sql, args ->
            capturedSql = sql
            if (sql.startsWith("SELECT COUNT(*)")) {
                TestQueryResult(listOf(mapOf("count" to 1)))
            } else {
                TestQueryResult(listOf(
                    mapOf(
                        "time" to (fixedNow.toInstant().toEpochMilli() - 86400000),
                        "activity" to "Alarm scheduled",
                        "source" to "Alarm",
                        "status" to "error",
                        "detail" to "Android did not grant exact alarm permission"
                    )
                ))
            }
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val reply = engine.handle("why did the alarm fail yesterday", showFilterLine = true)
        assertNotNull(reply)
        assertTrue(reply is BrainReply.Text)
        val text = (reply as BrainReply.Text).text

        assertTrue(capturedSql.contains("app_activity"))
        assertTrue(text.contains("Android did not grant exact alarm permission"))
    }

    @Test
    fun example8_lastTimeTheListenerDisconnected() = runBlocking {
        var capturedSql = ""
        val discTime = fixedNow.toInstant().toEpochMilli() - 14400000 // 4h ago
        val runner = TestRunner { sql, args ->
            capturedSql = sql
            TestQueryResult(listOf(mapOf("time" to discTime, "source" to "Listener")))
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val reply = engine.handle("last time the listener disconnected", showFilterLine = true)
        assertNotNull(reply)
        assertTrue(reply is BrainReply.Text)
        val text = (reply as BrainReply.Text).text

        assertTrue(capturedSql.contains("app_activity"))
        assertTrue(text.contains("last occurred 4h ago"))
    }

    // ==========================================
    // 100 NEGATIVE SENTENCES THAT MUST NOT QUERY
    // ==========================================

    @Test
    fun hundredNegativeSentencesMustNotQuery() {
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, TestRunner { _, _ -> TestQueryResult(emptyList()) }, { fixedNow })

        val negativeSentences = listOf(
            // First-person statements with app / source / sender words
            "I hate WhatsApp",
            "I hate getting so many notifications",
            "I love YouTube music",
            "I like sending text messages",
            "I don't use Telegram anymore",
            "I prefer phone calls over texting",
            "I was talking to Rahul yesterday",
            "I missed my morning alarm",
            "I received an OTP earlier",
            "I just woke up",
            "I have so many unread messages",
            "I want to delete WhatsApp",
            "I think Telegram is better",
            "I am waiting for a phone call",
            "I don't like receiving notifications",
            "I will call Rahul tomorrow",
            "I am going to check YouTube later",
            "I need to fix my microphone",
            "I forgot my password",
            "I sent an SMS to Alice",
            "my sender name is Rahul",
            "my favorite app is YouTube",
            "my phone has too many notifications",
            "my WhatsApp is lagging",
            "my alarm went off late",
            "my microphone is not working",
            "my mother called me today",
            "my sister messaged me on Telegram",
            "my battery is dying",
            "my friend Rahul sent me a video",
            "we should chat on WhatsApp",
            "we had a long phone call",
            "our notifications are too loud",
            "we are going to Rahul's house",
            "I'm tired of notifications",
            "I'm using WhatsApp Web",
            "I'm waiting for a package delivery",
            "I've received too many spam texts",
            "I've got three missed calls",
            "I'll text you when I get home",
            "I'd rather use Signal than Telegram",
            "I'd love to watch that YouTube video",

            // Definition questions
            "what is OTP?",
            "what is WhatsApp?",
            "what is Telegram?",
            "what is an SMS?",
            "what is a notification?",
            "what is an alarm?",
            "what is voice recognition?",
            "what is Room database?",
            "what is SQLCipher?",
            "what are notifications?",
            "what are text messages?",
            "what does OTP mean?",
            "what does SMS mean?",
            "what does missed call mean?",
            "how does an alarm work?",
            "how does WhatsApp work?",
            "how does voice recognition work?",
            "how does SMS delivery work?",

            // Small talk & greetings
            "hi",
            "hello",
            "hey",
            "help",
            "who are you",
            "what can you do",

            // General statements and musings
            "WhatsApp is an instant messaging app",
            "YouTube has millions of videos",
            "Notifications can be very distracting",
            "Telegrams were used before modern phones",
            "Rahul is a common name in India",
            "Alarms help people wake up on time",
            "Delivery trucks are on the road",
            "Mic errors can be caused by hardware failure",
            "Phone calls are better than texts",
            "Spam calls are annoying",
            "Battery saver mode helps save battery",
            "Offline brains are interesting",
            "Artificial intelligence is growing fast",
            "Good morning my friend",
            "Good night see you tomorrow",
            "Thanks for your help",
            "Thank you very much",
            "You are welcome",
            "Awesome job on this project",
            "This sounds great",
            "No problem at all",
            "See you later",
            "Have a nice day",
            "Nice to meet you",
            "Let's get started",
            "Everything looks good",
            "That is completely fine",
            "Never mind about that",
            "Just checking in",
            "Testing one two three",
            "Kotlin is a great language",
            "Android development is fun",
            "Jetpack Compose is modern",
            "Room database is an abstraction over SQLite"
        )

        assertEquals(100, negativeSentences.size)

        for (sentence in negativeSentences) {
            val isCandidate = engine.isQueryCandidate(sentence)
            assertFalse("Sentence should NOT be a query candidate: \"$sentence\"", isCandidate)
        }
    }

    // ==========================================
    // AMBIGUITY AND CLARIFICATION TEST
    // ==========================================

    @Test
    fun ambiguityTriggersNumberedClarificationAndResolves() = runBlocking {
        var insertedAlias: AliasMapEntity? = null
        val dao = createFakeDao(
            initialAliases = emptyList(),
            columnValues = mapOf(
                ("events" to "sender") to listOf("Delivery"),
                ("events" to "app") to listOf("Delivery")
            ),
            onInsertAliases = { list -> insertedAlias = list.firstOrNull() }
        )
        val runner = TestRunner { sql, _ ->
            if (sql.startsWith("SELECT COUNT(*)")) {
                TestQueryResult(listOf(mapOf("count" to 1)))
            } else {
                TestQueryResult(listOf(mapOf("time" to fixedNow.toInstant().toEpochMilli(), "data" to "Order #123")))
            }
        }
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        // 1. Ambiguous query
        val reply1 = engine.handle("show notifications from Delivery today")
        assertNotNull(reply1)
        val text1 = (reply1 as BrainReply.Text).text
        assertTrue(text1.contains("I found more than one match for \"delivery\""))
        assertTrue(text1.contains("1."))
        assertTrue(text1.contains("2."))

        // 2. Reply with choice "1"
        val reply2 = engine.handle("1")
        assertNotNull(reply2)
        assertNotNull(insertedAlias)
        assertEquals("delivery", insertedAlias!!.alias)
    }

    // ==========================================
    // FILTER LINE TEST
    // ==========================================

    @Test
    fun filterLineSettingRespected() = runBlocking {
        val runner = TestRunner { _, _ -> TestQueryResult(listOf(mapOf("count" to 5))) }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val withFilter = engine.handle("how many notifications from YouTube today", showFilterLine = true)
        assertTrue((withFilter as BrainReply.Text).text.contains("Filter:"))

        val withoutFilter = engine.handle("how many notifications from YouTube today", showFilterLine = false)
        assertFalse((withoutFilter as BrainReply.Text).text.contains("Filter:"))
    }

    // ==========================================
    // PAGING TEST
    // ==========================================

    @Test
    fun pagingShowsNextItems() = runBlocking {
        val rows = (1..15).map { idx ->
            mapOf(
                "time" to (fixedNow.toInstant().toEpochMilli() - idx * 60000),
                "app" to "YouTube",
                "source" to "Notifications",
                "sender" to "Channel $idx",
                "data" to "Video $idx"
            )
        }
        val runner = TestRunner { sql, args ->
            if (sql.startsWith("SELECT COUNT(*)")) {
                TestQueryResult(listOf(mapOf("count" to 15)))
            } else {
                val offset = (args.getOrNull(args.size - 1) as? Number)?.toInt() ?: 0
                val paged = rows.drop(offset).take(10)
                TestQueryResult(paged)
            }
        }
        val dao = createFakeDao(defaultAliases, defaultValues)
        val engine = EventsQueryEngine(dao, runner, { fixedNow })

        val page1 = engine.handle("show all notifications from YouTube today")
        assertNotNull(page1)
        val text1 = (page1 as BrainReply.Text).text
        assertTrue(text1.contains("Showing 10 of 15. Reply 'more' for next items."))

        val page2 = engine.handle("more")
        assertNotNull(page2)
        val text2 = (page2 as BrainReply.Text).text
        assertTrue(text2.contains("Channel 11"))
    }
}
