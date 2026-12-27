package com.cue.offlinebrain.attention

import java.security.MessageDigest
import java.util.Locale

/** Timing and matching rules for the "Needs attention" page. Pure Kotlin so they are unit-tested. */
object AttentionRules {
    /** A reminder or alarm is asked about two hours after its time. */
    const val GRACE_MS = 2L * 60 * 60 * 1000
    /** "Later" asks again one hour later. */
    const val LATER_MS = 60L * 60 * 1000
    /** The first scan looks back three days, so old history does not flood the page. */
    const val FIRST_SCAN_LOOKBACK_MS = 3L * 24 * 60 * 60 * 1000
    /** The same text arriving as an SMS and as a notification within 10 minutes counts once. */
    const val DUPLICATE_WINDOW_MS = 10L * 60 * 1000
    /** A second alarm with the same name within 6 hours (for example a snooze) updates the same question. */
    const val SAME_SCHEDULE_WINDOW_MS = 6L * 60 * 60 * 1000

    const val CALL_INCOMING = 1
    const val CALL_OUTGOING = 2
    const val CALL_MISSED = 3

    private val genericAlarmLabels = setOf("alarm", "wake up", "wakeup", "wake me up", "test alarm")

    /** Reminders always; named alarms too; plain wake-up alarms and diagnostic test alarms never. */
    fun scheduledKind(label: String): AttentionKind? {
        val l = label.trim().lowercase(Locale.ROOT)
        if (l.isBlank() || l.startsWith("diagnostic")) return null
        if (l == "reminder" || l.startsWith("reminder:")) {
            val rest = l.removePrefix("reminder").removePrefix(":").trim()
            return if (rest.startsWith("diagnostic")) null else AttentionKind.REMINDER
        }
        return if (l in genericAlarmLabels) null else AttentionKind.ALARM
    }

    fun scheduledTitle(label: String): String =
        label.trim().removePrefix("Reminder:").removePrefix("reminder:").trim().ifBlank { "Reminder" }.take(180)

    /** A missed call from a saved contact: the stored name is a real name, not just the number. */
    fun isMissedCallFromContact(type: Int, name: String, number: String): Boolean {
        if (type != CALL_MISSED) return false
        val n = name.trim()
        if (n.isBlank() || n.equals("unknown", true) || n.equals("unknown caller", true) || n.equals("private number", true)) return false
        if (n == number.trim()) return false
        return !n.matches(Regex("[+()\\d\\s-]+"))
    }

    /** True when a later outgoing call, or an answered incoming call, already reached that person. */
    fun spokeAfter(type: Int, duration: Long): Boolean = type == CALL_OUTGOING || (type == CALL_INCOMING && duration > 0)

    /** Hash of the message text, used only to spot the same message saved twice (SMS + its notification). */
    fun textKey(text: String): String {
        val norm = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().take(400)
        if (norm.isBlank()) return ""
        return MessageDigest.getInstance("SHA-256").digest(norm.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }

    /** Short preview kept with the item, so it stays understandable even if the original text is later removed. */
    fun preview(text: String): String {
        val one = text.replace(Regex("\\s+"), " ").trim()
        return if (one.length <= 240) one else one.take(239).trimEnd() + "…"
    }

    fun isVisible(status: String, promptAt: Long, now: Long): Boolean =
        status == AttentionStatus.REVIEW || status == AttentionStatus.PENDING ||
            ((status == AttentionStatus.WAITING || status == AttentionStatus.SNOOZED) && promptAt <= now)

    fun isWaitingLater(status: String, promptAt: Long, now: Long): Boolean =
        (status == AttentionStatus.WAITING || status == AttentionStatus.SNOOZED) && promptAt > now

    fun question(kind: String, title: String, sender: String): String = when (kind) {
        AttentionKind.REMINDER.name -> "Did you do this? $title"
        AttentionKind.ALARM.name -> "Alarm \"$title\" — did you do it?"
        AttentionKind.MISSED_CALL.name -> "Did you call ${sender.ifBlank { "them" }} back?"
        AttentionKind.BILL.name -> "Bill or payment from ${sender.ifBlank { "unknown sender" }}"
        else -> "Action from ${sender.ifBlank { "unknown sender" }}"
    }
}
