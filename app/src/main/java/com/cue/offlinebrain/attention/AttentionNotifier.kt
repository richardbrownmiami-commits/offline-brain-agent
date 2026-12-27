package com.cue.offlinebrain.attention

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.cue.offlinebrain.MainActivity
import com.cue.offlinebrain.R
import com.cue.offlinebrain.data.AttentionDao
import com.cue.offlinebrain.data.AttentionItemEntity
import com.cue.offlinebrain.diagnostics.CrashLog
import kotlinx.coroutines.flow.MutableStateFlow

/** One quiet phone notification when new items need attention. Tapping it opens the Needs attention page. */
object AttentionNotifier {
    const val EXTRA_OPEN = "open_route"
    const val ROUTE = "attention"
    private const val CHANNEL_ID = "needs_attention"
    private const val NOTIFICATION_ID = 7_400

    /** True while the app is on screen: then items are shown in the app instead of a notification. */
    @Volatile var appVisible: Boolean = false

    /** Set when the app is opened from the notification; the app then opens the Needs attention page. */
    val pendingRoute = MutableStateFlow<String?>(null)

    fun handleOpenIntent(intent: Intent?) {
        if (intent?.getStringExtra(EXTRA_OPEN) == ROUTE) pendingRoute.value = ROUTE
    }

    suspend fun handleDue(context: Context, dao: AttentionDao, now: Long, post: Boolean) {
        val due = dao.dueUnnotified(now)
        if (due.isEmpty()) return
        if (post) show(context, due)
        dao.markNotified(due.map { it.id }, now)
    }

    private fun show(context: Context, items: List<AttentionItemEntity>) {
        try {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Needs attention", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Bills, missed calls and reminders to confirm"
                }
            )
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_OPEN, ROUTE)
            val pending = PendingIntent.getActivity(context, NOTIFICATION_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val style = Notification.InboxStyle()
            items.take(5).forEach { style.addLine(AttentionRules.question(it.kind, it.title, it.sender)) }
            if (items.size > 5) style.setSummaryText("+${items.size - 5} more")
            val title = if (items.size == 1) "1 thing needs your attention" else "${items.size} things need your attention"
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(AttentionRules.question(items.first().kind, items.first().title, items.first().sender))
                .setStyle(style)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
        } catch (error: Exception) {
            CrashLog.record("ATTENTION", "attention notification failed", error)
        }
    }
}
