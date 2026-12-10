package com.cue.offlinebrain.selftest

import com.cue.offlinebrain.data.ActivityEventEntity
import com.cue.offlinebrain.data.AlarmEntity
import com.cue.offlinebrain.data.NoteEntity
import com.cue.offlinebrain.data.NotificationEntity
import com.cue.offlinebrain.data.PhoneCallEntity
import com.cue.offlinebrain.data.PhoneSmsEntity
import java.time.Duration
import java.time.ZonedDateTime

/**
 * Made-up phone data for the question self-test. Nothing here is real. Times are placed relative to the moment
 * the test runs, so "today", "yesterday" and "last 7 days" always hold the same items:
 *  - "today" items sit between midnight and now (in order), so they are always today;
 *  - "yesterday" items sit at fixed hours yesterday;
 *  - older items sit 2, 3, 10 or 12 days ago.
 *
 * Facts the questions rely on (keep in sync with [SelfTestCases]):
 *  Calls today (oldest first): Mom incoming 5 min, Rahul missed, Rahul missed, Priya outgoing 2 min, Amit missed.
 *    -> 5 calls today, 3 missed (Rahul 2, Amit 1), 1 outgoing (Priya), last caller = Amit, last call I made = Priya.
 *  Calls yesterday: Mom outgoing 10 min (longest call), Priya incoming 45 s. 10 days ago: Rahul incoming.
 *  SMS today: Mom "Did you eat lunch?", Rahul "Party at 9 tonight", Mom "Call me when free", sent to Priya
 *    "Running late", AMAZON OTP 482913 (latest SMS). Yesterday: HDFC bank debit Rs 5,200, BlueDart parcel AWB 77881.
 *    12 days ago: Mom "Happy birthday beta". Unread SMS: Mom's two from today.
 *  Notifications today: YouTube "New video from TechGuru", WhatsApp Rahul "Are you coming?", WhatsApp Rahul
 *    "Bring snacks", WhatsApp Priya "Meeting moved to 5", YouTube "Live now: Cricket highlights",
 *    Telegram Amit "Check the document" (latest). Yesterday: YouTube "Your weekly mix is ready",
 *    Amazon "Your package is out for delivery". 2 days ago: Instagram "priya_k liked your photo".
 *    3 days ago: WhatsApp Rahul "ok see you". Unread notifications: Rahul's two from today and Amit's Telegram.
 *  App log: alarm_failed yesterday 07:00 (exact-alarm permission off), alarm_fired today, mic_error today and
 *    2 days ago (microphone busy), listener_disconnected yesterday 22:00, listener_connected today.
 *  Alarms: "Wake up" tomorrow 06:30 (on), "Gym" every day 07:00 (on), "Old meeting" (off).
 *  Notes: car parked on level 2 spot B14; wifi password sunshine123; buy milk and eggs; Rahul's birthday 14 March.
 */
class SelfTestFixture(val now: ZonedDateTime) {
    private val todayStart: ZonedDateTime = now.toLocalDate().atStartOfDay(now.zone)
    private val yesterdayStart: ZonedDateTime = todayStart.minusDays(1)
    private val sinceMidnight: Long = Duration.between(todayStart, now).toMillis().coerceAtLeast(10_000L)

    /** A moment today: fraction 0.0 = just after midnight, 1.0 = now. */
    fun today(fraction: Double): Long = todayStart.toInstant().toEpochMilli() + 1_000L + ((sinceMidnight - 2_000L) * fraction).toLong()
    fun yesterday(hour: Int, minute: Int = 0): Long = yesterdayStart.plusHours(hour.toLong()).plusMinutes(minute.toLong()).toInstant().toEpochMilli()
    fun daysAgo(days: Long, hour: Int = 12): Long = todayStart.minusDays(days).plusHours(hour.toLong()).toInstant().toEpochMilli()
    fun tomorrow(hour: Int, minute: Int = 0): Long = todayStart.plusDays(1).plusHours(hour.toLong()).plusMinutes(minute.toLong()).toInstant().toEpochMilli()

    /** Test starts very close to midnight: "today" holds only a few minutes and some answers can look odd. */
    val nearMidnight: Boolean get() = sinceMidnight < Duration.ofMinutes(30).toMillis()

    data class App(val packageName: String, val label: String, val category: String)
    val whatsapp = App("com.whatsapp", "WhatsApp", "Chat")
    val telegram = App("org.telegram.messenger", "Telegram", "Chat")
    val youtube = App("com.google.android.youtube", "YouTube", "Music and media")
    val amazon = App("in.amazon.mShop.android.shopping", "Amazon", "Shopping")
    val instagram = App("com.instagram.android", "Instagram", "Social")
    val apps = listOf(whatsapp, telegram, youtube, amazon, instagram)

    val calls: List<PhoneCallEntity> = listOf(
        PhoneCallEntity(1, "+919800000001", "Mom", today(0.20), INCOMING, 300),
        PhoneCallEntity(2, "+919800000002", "Rahul", today(0.50), MISSED, 0),
        PhoneCallEntity(3, "+919800000002", "Rahul", today(0.70), MISSED, 0),
        PhoneCallEntity(4, "+919800000003", "Priya", today(0.80), OUTGOING, 120),
        PhoneCallEntity(5, "+919800000004", "Amit", today(0.90), MISSED, 0),
        PhoneCallEntity(6, "+919800000001", "Mom", yesterday(10), OUTGOING, 600),
        PhoneCallEntity(7, "+919800000003", "Priya", yesterday(18), INCOMING, 45),
        PhoneCallEntity(8, "+919800000002", "Rahul", daysAgo(10), INCOMING, 90)
    )

    val sms: List<PhoneSmsEntity> = listOf(
        PhoneSmsEntity(1, "+919800000001", "Mom", "Did you eat lunch?", today(0.30), SMS_INBOX, isUnread = true),
        PhoneSmsEntity(2, "+919800000002", "Rahul", "Party at 9 tonight", today(0.40), SMS_INBOX),
        PhoneSmsEntity(3, "+919800000001", "Mom", "Call me when free", today(0.60), SMS_INBOX, isUnread = true),
        PhoneSmsEntity(4, "+919800000003", "Priya", "Running late", today(0.75), SMS_SENT),
        PhoneSmsEntity(5, "VM-AMAZON", "", "Your OTP is 482913. Do not share it with anyone.", today(0.85), SMS_INBOX),
        PhoneSmsEntity(6, "AX-HDFCBK", "", "Rs 5,200 debited from a/c XX1234 by card. Avl bal Rs 12,000", yesterday(9), SMS_INBOX),
        PhoneSmsEntity(7, "BLUEDART", "", "Your parcel AWB 77881 will be delivered today", yesterday(14), SMS_INBOX),
        PhoneSmsEntity(8, "+919800000001", "Mom", "Happy birthday beta", daysAgo(12), SMS_INBOX)
    )

    val notifications: List<NotificationEntity> = listOf(
        note(youtube, "YouTube", "New video from TechGuru", today(0.25)),
        note(whatsapp, "Rahul", "Are you coming?", today(0.35), unread = true),
        note(whatsapp, "Rahul", "Bring snacks", today(0.45), unread = true),
        note(whatsapp, "Priya", "Meeting moved to 5", today(0.55)),
        note(youtube, "YouTube", "Live now: Cricket highlights", today(0.65)),
        note(telegram, "Amit", "Check the document", today(0.95), unread = true),
        note(youtube, "YouTube", "Your weekly mix is ready", yesterday(8)),
        note(amazon, "Amazon", "Your package is out for delivery", yesterday(11)),
        note(instagram, "Instagram", "priya_k liked your photo", daysAgo(2)),
        note(whatsapp, "Rahul", "ok see you", daysAgo(3))
    )

    val activity: List<ActivityEventEntity> = listOf(
        ActivityEventEntity(time = today(0.05), activity = "listener_connected", source = "Listener", status = "ok", detail = "Notification listener connected"),
        ActivityEventEntity(time = today(0.10), activity = "alarm_fired", source = "Alarm", status = "ok", detail = "Alarm Gym rang"),
        ActivityEventEntity(time = today(0.15), activity = "mic_error", source = "Voice", status = "error", detail = "Microphone busy"),
        ActivityEventEntity(time = yesterday(7), activity = "alarm_failed", source = "Alarm", status = "error", detail = "Exact alarm permission off"),
        ActivityEventEntity(time = yesterday(22), activity = "listener_disconnected", source = "Listener", status = "warning", detail = "Notification listener disconnected"),
        ActivityEventEntity(time = daysAgo(2), activity = "mic_error", source = "Voice", status = "error", detail = "Microphone busy")
    )

    val alarms: List<AlarmEntity> = listOf(
        AlarmEntity(label = "Reminder: Wake up", triggerAt = tomorrow(6, 30)),
        AlarmEntity(label = "Reminder: Gym", triggerAt = tomorrow(7, 0), cron = "0 7 * * *"),
        AlarmEntity(label = "Reminder: Old meeting", triggerAt = daysAgo(5, 15), enabled = false)
    )

    val notes: List<NoteEntity> = listOf(
        NoteEntity(text = "my car is parked on level 2 spot B14", updatedAt = today(0.12)),
        NoteEntity(text = "wifi password is sunshine123", updatedAt = daysAgo(3)),
        NoteEntity(text = "buy milk and eggs", updatedAt = yesterday(19)),
        NoteEntity(text = "Rahul's birthday is on 14 March", updatedAt = daysAgo(10))
    )

    private var nextKey = 0
    private fun note(app: App, title: String, text: String, at: Long, unread: Boolean = false) = NotificationEntity(
        packageName = app.packageName, title = title, text = text, postedAt = at, category = app.category,
        dedupeKey = "selftest-${nextKey++}", textHash = "selftest-$nextKey",
        isUnread = unread, readAt = if (unread) null else at
    )

    companion object {
        // android.provider.CallLog.Calls types
        const val INCOMING = 1
        const val OUTGOING = 2
        const val MISSED = 3
        // android.provider.Telephony.Sms types
        const val SMS_INBOX = 1
        const val SMS_SENT = 2
    }
}
