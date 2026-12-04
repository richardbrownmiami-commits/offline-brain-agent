package com.cue.offlinebrain.events

import com.cue.offlinebrain.data.BrainReply
import com.cue.offlinebrain.testdb.SqliteTestDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** WP7: SMS/notification de-duplication through the real events view, and 100k-row query timing. */
class DedupeAndScaleTest {
    private val now = ZonedDateTime.of(2026, 11, 24, 16, 0, 0, 0, ZoneId.of("UTC"))
    private val nowMs = now.toInstant().toEpochMilli()

    @Test fun smsNotificationCopyIsHiddenWithinTwoMinutes() {
        SqliteTestDb.createV6().use { db ->
            db.exec("INSERT INTO phone_sms (id, address, name, body, date, type) VALUES (1, '+919800000001', 'Rahul', 'Your OTP is 1234', ?, 1)", nowMs)
            // Same sender and text, 90 s later, from the SMS app: hidden.
            db.exec("INSERT INTO notifications (dedupeKey, packageName, title, text, postedAt, category) VALUES (lower(hex(randomblob(8))), 'com.google.android.apps.messaging', 'Rahul', 'Your OTP is 1234', ?, 'Messages/SMS')", nowMs + 90_000)
            // Same text 5 minutes later: kept (outside the window).
            db.exec("INSERT INTO notifications (dedupeKey, packageName, title, text, postedAt, category) VALUES (lower(hex(randomblob(8))), 'com.google.android.apps.messaging', 'Rahul', 'Your OTP is 1234', ?, 'Messages/SMS')", nowMs + 300_000)
            // WhatsApp with identical text: chat apps stay notification-only, never hidden.
            db.exec("INSERT INTO notifications (dedupeKey, packageName, title, text, postedAt, category) VALUES (lower(hex(randomblob(8))), 'com.whatsapp', 'Rahul', 'Your OTP is 1234', ?, 'Chat')", nowMs + 30_000)
            assertEquals(3L, db.long("SELECT COUNT(*) FROM events WHERE data = 'Your OTP is 1234'"))
            assertEquals(1L, db.long("SELECT COUNT(*) FROM events WHERE data = 'Your OTP is 1234' AND source = 'Messages/SMS' AND time BETWEEN ? AND ?", nowMs, nowMs + 120_000))
            assertEquals(1L, db.long("SELECT COUNT(*) FROM events WHERE data = 'Your OTP is 1234' AND source = 'Chat'"))
        }
    }

    @Test fun differentSenderIsNotDeduplicated() {
        SqliteTestDb.createV6().use { db ->
            db.exec("INSERT INTO phone_sms (id, address, name, body, date, type) VALUES (1, '+919800000001', 'Rahul', 'hello', ?, 1)", nowMs)
            db.exec("INSERT INTO notifications (dedupeKey, packageName, title, text, postedAt, category) VALUES (lower(hex(randomblob(8))), 'com.google.android.apps.messaging', 'Priya', 'hello', ?, 'Messages/SMS')", nowMs + 10_000)
            assertEquals(2L, db.long("SELECT COUNT(*) FROM events WHERE data = 'hello'"))
        }
    }

    @Test fun hundredThousandRowsQueryTiming() {
        SqliteTestDb.createV6().use { db ->
            val apps = listOf("com.whatsapp", "org.telegram.messenger", "com.google.android.youtube", "in.amazon.mShop.android.shopping")
            val senders = listOf("Rahul", "Priya", "Alice", "Bob", "Mom", "Dad", "Office", "Bank")
            val insertStart = System.nanoTime()
            db.transaction {
                db.conn.prepareStatement("INSERT INTO notifications (packageName, title, text, postedAt, category, dedupeKey) VALUES (?, ?, ?, ?, ?, ?)").use { st ->
                    for (i in 0 until 100_000) {
                        st.setString(1, apps[i % apps.size]); st.setString(2, senders[i % senders.size])
                        st.setString(3, "message $i about ${if (i % 50 == 0) "delivery" else "other"}")
                        st.setLong(4, nowMs - (i.toLong() * 37_000L)); st.setString(5, if (i % 4 == 0) "Chat" else "Other")
                        st.setString(6, "scale-$i")
                        st.addBatch()
                        if (i % 5_000 == 4_999) st.executeBatch()
                    }
                    st.executeBatch()
                }
            }
            println("METRIC insert_100k_ms: ${(System.nanoTime() - insertStart) / 1_000_000}")
            assertEquals(100_000L, db.long("SELECT COUNT(*) FROM notifications"))
            val engine = EventsQueryEngine(db.dao(), db.runner) { now }
            val questions = listOf(
                "how many notifications from WhatsApp this week",
                "who messaged me most on WhatsApp last month",
                "anything about delivery yesterday",
                "when did Rahul last message",
                "show notifications from Bob today"
            )
            for (q in questions) {
                val t0 = System.nanoTime()
                val reply = runBlocking { engine.handle(q, force = true) }
                val ms = (System.nanoTime() - t0) / 1_000_000
                println("METRIC query_100k_ms[$q]: $ms")
                assertTrue("$q -> $reply", reply is BrainReply.Text)
                assertTrue("$q took $ms ms on JVM SQLite", ms < 3_000)
            }
        }
    }
}
