package com.cue.offlinebrain.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.cue.offlinebrain.accessibility.DeviceActions
import com.cue.offlinebrain.alarm.AlarmScheduler
import com.cue.offlinebrain.alarm.SystemClockAlarmMirror
import com.cue.offlinebrain.diagnostics.CrashLog
import com.cue.offlinebrain.device.DeviceStatusProvider
import com.cue.offlinebrain.device.VolumeCommand
import com.cue.offlinebrain.device.VolumeCommandParser
import com.cue.offlinebrain.engine.IntentEngine
import com.cue.offlinebrain.engine.CompoundCommandParser
import com.cue.offlinebrain.engine.InstalledCommandApp
import com.cue.offlinebrain.engine.SmallTalkRouter
import com.cue.offlinebrain.net.PublicSkills
import com.cue.offlinebrain.notifications.BrainNotificationListener
import com.cue.offlinebrain.notifications.NotificationAccessState
import com.cue.offlinebrain.notifications.NotificationPrivacyFormatter
import com.cue.offlinebrain.events.EventsQueryEngine
import com.cue.offlinebrain.notifications.NotificationQueryParser
import com.cue.offlinebrain.notifications.PackageLabelResolver
import com.cue.offlinebrain.notifications.NotificationReplyRegistry
import com.cue.offlinebrain.summary.DocumentSummary
import com.cue.offlinebrain.summary.ExtractiveSummarizer
import com.cue.offlinebrain.summary.DocumentKind
import com.cue.offlinebrain.summary.ResumeDocumentParser
import com.cue.offlinebrain.voice.VoiceSpeechOutput
import com.cue.offlinebrain.router.StartRule
import com.cue.offlinebrain.router.StartMatch
import com.cue.offlinebrain.router.DataType
import com.cue.offlinebrain.router.QueryOperator
import com.cue.offlinebrain.router.RouteDecision
import com.cue.offlinebrain.router.Router
import com.cue.offlinebrain.router.Evidence
import com.cue.offlinebrain.script.RouteTarget
import com.cue.offlinebrain.script.ScriptCommand
import com.cue.offlinebrain.script.ScriptHandlers
import com.cue.offlinebrain.script.ScriptMode
import com.cue.offlinebrain.script.ScriptRoute
import com.cue.offlinebrain.script.ScriptRuntime
import com.cue.offlinebrain.script.ScriptSourceRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.cue.offlinebrain.attention.OnDeck
import com.cue.offlinebrain.lang.Hinglish
import com.cue.offlinebrain.lang.MoodReader
import com.cue.offlinebrain.lang.Phrasing
import com.cue.offlinebrain.lang.ReplyVariety
import com.cue.offlinebrain.lang.ReplyStyle
import com.cue.offlinebrain.session.CallKind
import com.cue.offlinebrain.session.SessionData
import com.cue.offlinebrain.session.SessionEngine
import com.cue.offlinebrain.session.SessionFilters
import com.cue.offlinebrain.session.SessionItem
import com.cue.offlinebrain.session.SessionParser
import com.cue.offlinebrain.session.SessionType
import com.cue.offlinebrain.session.SessionWords
import com.cue.offlinebrain.session.SmsGrouper
import com.cue.offlinebrain.session.TimeWindow
import kotlinx.coroutines.withContext
import java.util.Locale
import java.io.IOException

/**
 * @param sandbox true only for the Diagnostics question self-test: the repository then answers from its own
 *   (fake, in-memory) database and never rings alarms, opens apps, changes volume, goes online, runs add-on
 *   scripts, speaks, or writes to the real settings and activity log. Real chat always uses sandbox = false.
 * @param prefsOverride fixed settings for the self-test, so its answers don't depend on the user's settings.
 */
class BrainRepository(
    private val context: Context,
    private val db: BrainDatabase,
    val settings: SettingsStore,
    val eventsEngine: EventsQueryEngine = EventsQueryEngine(db),
    private val sandbox: Boolean = false,
    private val prefsOverride: AppSettings? = null
) {
    val messages: Flow<List<MessageEntity>> = db.dao().observeLatestMessages()
    val notes: Flow<List<NoteEntity>> = db.dao().observeNotes()
    private val engine = IntentEngine()
    private val smallTalkRouter = SmallTalkRouter()
    private val publicSkills = PublicSkills()
    private val documents = DocumentSummary(context)
    private val summarizer = ExtractiveSummarizer()
    private val resumeParser = ResumeDocumentParser()
    @Volatile private var launcherAppCache: Pair<Long, List<InstalledCommandApp>>? = null
    @Volatile private var lastNotificationContext: NotificationFollowUpContext? = null
    private val READ_ONLY_STATUS_REQUESTS = setOf(
        DeviceStatusProvider.Request.SUMMARY, DeviceStatusProvider.Request.STORAGE, DeviceStatusProvider.Request.RAM,
        DeviceStatusProvider.Request.BATTERY, DeviceStatusProvider.Request.CHARGING, DeviceStatusProvider.Request.NETWORK,
        DeviceStatusProvider.Request.VOLUME, DeviceStatusProvider.Request.BRIGHTNESS, DeviceStatusProvider.Request.PHONE_MODEL,
        DeviceStatusProvider.Request.ANDROID_VERSION, DeviceStatusProvider.Request.UPTIME, DeviceStatusProvider.Request.TEMPERATURE,
        DeviceStatusProvider.Request.INSTALLED_APPS, DeviceStatusProvider.Request.NETWORK_OPERATOR, DeviceStatusProvider.Request.IP_ADDRESS
    )
    private val EXPLICIT_LOOKUP = Regex("(?i)^\\s*(?:who\\s+(?:is|was)|tell\\s+me\\s+about|define|explain|wikipedia|wiki)\\b")
    private val commandCandidate = Regex("(?i)^\\s*(?:open|launch|start|search|find|look\\s+for|type|write|tap|click|press|scroll|go\\s+back|go\\s+home|go\\s+to|back|home|call|play|send)\\b")

    private enum class NotificationFollowUpKind { WHY, MORE, DETAILS, AGAIN, READ_IT, REPLY_TO_LAST, MARK_THAT_UNREAD, DELETE_THOSE }

    private data class NotificationFollowUpContext(
        val query: NotificationQueryParser.Query,
        val category: String?,
        val resultCount: Int,
        val latestAt: Long?,
        val appName: String?,
        val resultIds: List<Long> = emptyList(),
        val latestNotificationId: Long? = null
    )

    private suspend fun currentPrefs(): AppSettings = prefsOverride ?: settings.settings.first()

    private suspend fun rememberContext(intent: String, city: String = "", alarmRequest: String = "") {
        if (!sandbox) settings.rememberContext(intent, city, alarmRequest)
    }

    private fun log(activity: String, source: String, status: String, detail: String) {
        if (!sandbox) ActivityLog.log(activity, source, status, detail)
    }

    /** Online lookups are skipped in the self-test so it stays offline, fast and repeatable. */
    private inline fun online(what: String, fetch: () -> String): String =
        if (sandbox) "$SELF_TEST_SKIPPED online $what lookup (the self-test stays offline)." else fetch()

    private fun scheduleAlarm(alarm: AlarmEntity): Boolean = if (sandbox) true else AlarmScheduler.schedule(context, alarm)

    suspend fun seedFaqs() {
        db.dao().seedFaqs(listOf(
            FaqEntity(1, "What can you do?", "I can answer simple help questions, fetch weather, headlines, currency rates and Wikipedia summaries, create exact alarms, save notes, and—if you enable Accessibility—perform basic taps and app launches. I use rules stored on the phone.", "help skills capabilities"),
            FaqEntity(2, "Are my messages sent to an AI service?", "Your chat messages stay in the encrypted database on this device. Online lookups go only to the public service you requested.", "privacy offline"),
            FaqEntity(3, "How do I use screen actions?", "Open Settings → Permissions checklist → Accessibility, enable Offline Brain Agent, then ask for a tap or app launch. Android will show that the service can observe screen content.", "accessibility tap open app"),
            FaqEntity(4, "How do I set an alarm?", "Try: ‘set an alarm for 7:30 am tomorrow’ or ‘remind me in 10 minutes’. Exact alarms are scheduled by Android AlarmManager.", "alarm reminder"),
            FaqEntity(5, "Can you summarize a PDF?", "Tap the attachment button to choose a PDF. Text pages and scanned pages can be summarized with source sentences.", "pdf summary document")
        ))
    }

    /** QuickJS script handlers synced from GitHub; created on first use. */
    val scripts: ScriptHandlers by lazy { ScriptRuntime.create(context, db) }
    /** The last sentence the router handled, for "that's a web question" corrections. */
    @Volatile private var lastRoutedSentence: String? = null
    /** The last route correction saved in this session, for "forget that". */
    @Volatile private var lastSavedRouteKey: String? = null

    @Volatile private var pendingDelete: BrainReply.NotificationDeleteConfirmation? = null
    @Volatile private var pendingDatasetChoice: String? = null
    @Volatile private var lastChatDelete: Pair<List<Long>, Long>? = null

    /** Remembers recent wordings so the same question does not get the same words twice in a row. */
    private val variety = ReplyVariety()

    // ---- Automation agent: question counts, engine log, important/suggestion layer ----------------------------
    private val questionStats by lazy {
        com.cue.offlinebrain.agent.QuestionStats(if (sandbox) com.cue.offlinebrain.agent.MemoryTextStore() else KeystoreTextStore(context, "agent_question_stats"))
    }
    private val engineLog by lazy {
        com.cue.offlinebrain.agent.EngineLog(if (sandbox) com.cue.offlinebrain.agent.MemoryTextStore() else KeystoreTextStore(context, "agent_engine_log"))
    }
    /** What the engine did for the message being handled, for the engine log. */
    private data class EngineNote(val understood: String, val source: String, val found: Int, val rules: String, val askedTimes: Int)
    @Volatile private var engineNote: EngineNote? = null

    /** Adds the important / suggestion lines to a search answer (never in the self-test, never on page 2+). */
    private suspend fun withInsights(answer: com.cue.offlinebrain.session.SessionAnswer, filters: SessionFilters, now: Long): Pair<String, List<com.cue.offlinebrain.agent.Insight>> {
        if (sandbox || filters.page > 0 || answer.items.isEmpty()) return answer.text to emptyList()
        val zone = java.time.ZoneId.systemDefault()
        val insights = runCatching {
            val since = com.cue.offlinebrain.agent.InsightRules.missedSince(answer.items, now)
            val later = if (since != null) sessionData.items(SessionType.CALLS, since, now) else emptyList()
            com.cue.offlinebrain.agent.InsightRules.find(answer.items, later, now, zone)
        }.onFailure { CrashLog.record("AGENT", "insight rules failed", it) }.getOrDefault(emptyList())
        return com.cue.offlinebrain.agent.AnswerComposer.compose(answer.text, insights, sessionEngine.phrasing.hinglish) to insights
    }

    /** Counts the question by meaning and notes what the engine did. Returns the new count (last 30 days). */
    private fun recordQuestion(filters: SessionFilters, now: Long, source: String, found: Int, insights: List<com.cue.offlinebrain.agent.Insight>): Int {
        if (sandbox) return 0
        val shape = com.cue.offlinebrain.agent.QuestionShape.from(filters)
        val times = if (filters.page == 0) runCatching { questionStats.record(shape, now) }
            .onFailure { CrashLog.record("AGENT", "question count failed", it) }.getOrDefault(0) else 0
        engineNote = EngineNote(shape.label(), source, found, insights.joinToString(", ") { "${it.level.name.lowercase()}:${it.rule}" }.ifBlank { "none" }, times)
        return times
    }

    private fun usualNote(times: Int): String =
        if (times >= questionStats.threshold) "⭐ You asked this $times times in ${questionStats.windowDays} days, so it's one of your usual questions: I'll answer it by myself when you open the app (Settings → Questions about your data → Automation agent).\n"
        else if (times > 0) "Asked $times time${if (times == 1) "" else "s"} in ${questionStats.windowDays} days (at ${questionStats.threshold} it becomes a usual question I answer when you open the app).\n"
        else ""

    /**
     * App opened: greet and answer the usual questions (asked 10+ times in 30 days, top 3) with fresh data.
     * At most once every 30 minutes. Never opens a search session. Null: nothing to say.
     */
    suspend fun habitGreeting(now: Long = System.currentTimeMillis()): BrainReply.Text? = withContext(Dispatchers.IO) {
        if (sandbox) return@withContext null
        val prefs = currentPrefs()
        if (!prefs.habitAutoAnswer) return@withContext null
        val started = System.currentTimeMillis()
        val habits = runCatching {
            if (now - questionStats.lastGreetedAt() < 30 * 60_000L) emptyList() else questionStats.habits(now, 3)
        }.onFailure { CrashLog.record("AGENT", "usual questions could not be read", it) }.getOrDefault(emptyList())
        if (habits.isEmpty()) return@withContext null
        runCatching { questionStats.markGreeted(now) }
        val zone = java.time.ZoneId.systemDefault()
        val phrasing = Phrasing(variety, Phrasing.choose(prefs.replyLanguage, false, variety))
        sessionEngine.phrasing = phrasing
        val hour = java.time.Instant.ofEpochMilli(now).atZone(zone).hour
        val hello = when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Hi" }
        val head = if (phrasing.hinglish) phrasing.pick("habit.head", listOf(""), listOf("$hello! Aapke roz ke sawaalon ke jawab:", "$hello! Ye raha jo aap aksar poochte ho:"))
            else phrasing.pick("habit.head", listOf("$hello! Here's what you usually ask:", "$hello! Your usual questions, answered:", "$hello! I checked your usual questions:"))
        val rules = mutableListOf<String>()
        val parts = habits.map { h ->
            val f = h.shape.toFilters(now, zone)
            val answer = sessionEngine.reply(f, now)
            val (text, insights) = withInsights(answer, f, now)
            rules += insights.map { "${it.level.name.lowercase()}:${it.rule}" }
            "▸ ${h.shape.label()}\n$text"
        }
        val reply = "$head\n\n" + parts.joinToString("\n\n")
        runCatching {
            engineLog.add(com.cue.offlinebrain.agent.EngineLogEntry(now, "(app opened)", habits.joinToString(" ; ") { "${it.shape.label()} ×${it.count}" }, "usual questions",
                habits.size, rules.joinToString(", ").ifBlank { "none" }, reply, System.currentTimeMillis() - started))
        }
        BrainReply.Text(reply, "I answered these by myself because you asked each one ${questionStats.threshold} or more times in the last ${questionStats.windowDays} days. " +
            "Turn this off, see the counts or reset them in Settings → Questions about your data → Automation agent.")
    }

    /** Settings: every counted question, most asked first: "Missed calls · today — 12 times in 30 days ⭐". */
    suspend fun questionCountLines(): List<String> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        runCatching { questionStats.all(now) }.getOrDefault(emptyList()).map { (e, recent) ->
            "${e.shape.label()} — $recent time${if (recent == 1) "" else "s"} in ${questionStats.windowDays} days (${e.total} in all)" +
                if (recent >= questionStats.threshold && e.shape.autoEligible) " ⭐ usual" else ""
        }
    }

    /** Settings: the engine log, newest first. */
    suspend fun engineLogEntries(): List<com.cue.offlinebrain.agent.EngineLogEntry> = withContext(Dispatchers.IO) {
        runCatching { engineLog.entries() }.getOrDefault(emptyList())
    }

    /** Settings → Reset question counts, only after typed YES. The engine log is kept. */
    suspend fun resetQuestionCounts() = withContext(Dispatchers.IO) { questionStats.reset() }

    /**
     * Front door for one chat message. Hinglish is first turned into the English the fixed rules know; the answer is
     * then worded in English or Hinglish (Settings → reply language), varied, and opened with a line that matches
     * the user's mood. The self-test always gets the fixed English wording.
     */
    suspend fun handle(text: String, onStep: (String) -> Unit = {}): BrainReply {
        val original = text.trim()
        if (original.isBlank() || sandbox) {
            sessionEngine.phrasing = Phrasing.FIXED
            return handleMessage(original, onStep)
        }
        val prefs = currentPrefs()
        val taught = LearnedPhraseMatcher.firstMatch(original, prefs.learnedPhrases) != null ||
            withContext(Dispatchers.IO) { runCatching { db.dao().enabledAutomationRules() }.getOrDefault(emptyList()) }
                .any { LearnedPhraseMatcher.normalize(it.triggerPhrase) == LearnedPhraseMatcher.normalize(original) }
        // Your own taught phrases and note text ("remember …") are never rewritten.
        val hinglish = if (taught || Regex("(?i)^(please\\s+)?(remember|note|todo|to-do|task)\\b").containsMatchIn(original)) Hinglish.Result(original, Hinglish.looksHinglish(original))
            else Hinglish.toEnglish(original)
        val phrasing = Phrasing(variety, Phrasing.choose(prefs.replyLanguage, hinglish.isHinglish, variety), MoodReader.read(original))
        sessionEngine.phrasing = phrasing
        val started = System.currentTimeMillis()
        engineNote = null
        val reply = handleMessage(hinglish.text, onStep)
        val final = (reply as? BrainReply.Text)?.let { it.copy(text = ReplyStyle.restyle(it.text, phrasing, isSmallTalk = smallTalkRouter.reply(hinglish.text) != null)) } ?: reply
        // Engine log: how this message was understood and answered (Settings → Automation agent → Engine log).
        runCatching {
            val note = engineNote
            engineLog.add(com.cue.offlinebrain.agent.EngineLogEntry(
                at = started, question = original,
                understood = note?.understood ?: ("Not a data search" + if (hinglish.text != original) " · read as “${hinglish.text}”" else ""),
                source = note?.source ?: "other skill (${reply::class.simpleName ?: "reply"})",
                found = note?.found ?: 0, rules = note?.rules ?: "none",
                reply = final.plainText, millis = System.currentTimeMillis() - started, askedTimes = note?.askedTimes ?: 0
            ))
        }.onFailure { CrashLog.record("AGENT", "engine log write failed", it) }
        return final
    }

    private suspend fun handleMessage(text: String, onStep: (String) -> Unit): BrainReply {
        val normalized = text.trim()
        if (normalized.isBlank()) return BrainReply.Text("Type a request and I'll try a matching local skill.")

        val prefs = currentPrefs()

        // Typed YES confirms the last delete request; anything else cancels it.
        pendingDelete?.let { pending ->
            if (normalized != "YES" && normalized.equals("yes", ignoreCase = true)) {
                return BrainReply.Text("To delete, type YES in capital letters. Anything else cancels.")
            }
            pendingDelete = null
            if (normalized == "YES") return confirmChatDelete(pending)
            if (normalized.equals("no", ignoreCase = true) || normalized.equals("cancel", ignoreCase = true)) return BrainReply.Text("Delete cancelled. Nothing was removed.")
        }
        if (normalized.equals("undo", ignoreCase = true)) {
            lastChatDelete?.let { (ids, deletedAt) ->
                lastChatDelete = null
                if (System.currentTimeMillis() - deletedAt <= 10_000L) {
                    withContext(Dispatchers.IO) { db.dao().undoSoftDeleteNotifications(ids, deletedAt) }
                    return BrainReply.Text("Restored ${ids.size} notification(s).")
                }
                return BrainReply.Text("The 10-second undo window has passed.")
            }
        }

        // Typed answer to "which dataset?" ("1", "2", or the name).
        pendingDatasetChoice?.let { original ->
            pendingDatasetChoice = null
            val lower = normalized.lowercase(Locale.ROOT)
            val dataset = when {
                lower == "1" || lower.startsWith("notif") || lower.startsWith("message") || lower.startsWith("call") || lower.startsWith("events") -> com.cue.offlinebrain.events.DatasetSpec.EVENTS.name
                lower == "2" || lower.startsWith("activ") || lower.startsWith("app") || lower.startsWith("log") -> com.cue.offlinebrain.events.DatasetSpec.APP_ACTIVITY.name
                else -> null
            }
            if (dataset != null) {
                eventsEngine.handle(original, prefs.showFilterLine, prefs.weekStart, datasetOverride = dataset, force = true)?.let { return it }
            }
        }

        // Events engine clarification ("1", "sender") and paging ("more").
        if (eventsEngine.pendingClarification != null) {
            val reply = eventsEngine.handle(normalized, prefs.showFilterLine, prefs.weekStart)
            if (reply != null) return reply
        }
        if (eventsEngine.pendingPaging != null && (normalized.equals("more", true) || normalized.equals("next", true))) {
            val reply = eventsEngine.handle(normalized, prefs.showFilterLine, prefs.weekStart)
            if (reply != null) return reply
        }

        ScriptCommand.parse(normalized)?.let { command ->
            if (sandbox) return BrainReply.Text("$SELF_TEST_SKIPPED script command (add-on scripts are not part of the self-test).")
            return handleScriptCommand(command, prefs, onStep)
        }

        val followUp = notificationFollowUpKind(normalized)
        val previous = lastNotificationContext
        if (followUp != null && previous != null) {
            if (followUp == NotificationFollowUpKind.WHY) return BrainReply.Text(explainPreviousNotificationAnswer(previous))
            if (followUp == NotificationFollowUpKind.MARK_THAT_UNREAD) {
                val id = previous.latestNotificationId ?: return BrainReply.Text("There is no notification in the last result to mark unread.")
                db.dao().markNotificationUnread(id)
                return BrainReply.Text("Marked that notification unread.")
            }
            if (followUp == NotificationFollowUpKind.DELETE_THOSE) {
                if (previous.resultIds.isEmpty()) return BrainReply.Text("There are no saved notifications in the last result to delete.")
                val now = System.currentTimeMillis()
                return rememberDelete(BrainReply.NotificationDeleteConfirmation(previous.resultIds.take(500), previous.category, "the previous results", now, previous.resultIds.size))
            }
            if (followUp == NotificationFollowUpKind.REPLY_TO_LAST) {
                val row = previous.latestNotificationId?.let { db.dao().notificationById(it) }
                    ?: return BrainReply.Text("There is no notification in the last result to reply to.")
                if (!NotificationReplyRegistry.canReply(row.packageName, row.postedAt)) return BrainReply.Text("That notification's inline reply action is no longer available. Open the app and reply there.")
                val target = row.title.ifBlank { PackageLabelResolver.label(context, row.packageName) }
                val replyText = Regex("^reply to (?:him|her|them|that)(?: notification)?(?:\\s*:\\s*(.*))?$", RegexOption.IGNORE_CASE)
                    .matchEntire(normalized)?.groupValues?.getOrNull(1).orEmpty()
                return BrainReply.NotificationReplyConfirmation(row.id, row.packageName, row.postedAt, target, replyText)
            }
            val repeatedQuery = when (followUp) {
                NotificationFollowUpKind.AGAIN -> previous.query
                NotificationFollowUpKind.READ_IT -> previous.query.copy(action = NotificationQueryParser.Action.READ, notificationId = previous.latestNotificationId)
                NotificationFollowUpKind.MORE, NotificationFollowUpKind.DETAILS -> previous.query.copy(
                    action = if (previous.query.action == NotificationQueryParser.Action.READ ||
                        previous.query.action == NotificationQueryParser.Action.TELL || !previous.query.contact.isNullOrBlank())
                        previous.query.action else NotificationQueryParser.Action.LIST
                )
                NotificationFollowUpKind.WHY, NotificationFollowUpKind.REPLY_TO_LAST,
                NotificationFollowUpKind.MARK_THAT_UNREAD, NotificationFollowUpKind.DELETE_THOSE -> previous.query
            }
            return handleNotificationQuestion(normalized, NotificationQueryParser.Outcome.Parsed(repeatedQuery))
        }

        if (OnDeck.matches(normalized)) return onDeckReply()

        return route(normalized, prefs, allowAutomation = true, allowLearned = true, nested = false, onStep = onStep)
    }

    /** "What's on deck?": the open items from the Needs attention page, newest first. */
    private suspend fun onDeckReply(): BrainReply = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val open = runCatching { db.attentionDao().openItems() }.getOrDefault(emptyList())
            .filter { com.cue.offlinebrain.attention.AttentionRules.isVisible(it.status, it.promptAt, now) }
        val later = runCatching { db.attentionDao().openItems() }.getOrDefault(emptyList())
            .count { com.cue.offlinebrain.attention.AttentionRules.isWaitingLater(it.status, it.promptAt, now) }
        val info = "From the Needs attention page (open it from the Home card or Tools → Needs attention to mark items done, approve or dismiss them)."
        if (open.isEmpty()) {
            return@withContext BrainReply.Text(
                "Nothing needs your attention right now." + if (later > 0) " $later item${if (later == 1) "" else "s"} will come back later." else "",
                info
            )
        }
        val text = buildString {
            append("${open.size} thing${if (open.size == 1) "" else "s"} need${if (open.size == 1) "s" else ""} your attention")
            append(if (open.size > 5) ". The newest 5:\n" else ":\n")
            open.take(5).forEach { item ->
                append("• ").append(com.cue.offlinebrain.attention.AttentionRules.question(item.kind, item.title, item.sender))
                if (item.amount.isNotBlank()) append(" · ").append(item.amount)
                item.dueAt?.let { append(" · due ").append(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it))) }
                append('\n')
            }
            if (later > 0) append("$later more will come back later.")
        }.trimEnd()
        BrainReply.Text(text, info)
    }

    private fun rememberDelete(reply: BrainReply.NotificationDeleteConfirmation): BrainReply {
        pendingDelete = reply
        return reply
    }

    private suspend fun confirmChatDelete(pending: BrainReply.NotificationDeleteConfirmation): BrainReply = withContext(Dispatchers.IO) {
        val ids = pending.ids.distinct().take(500)
        if (ids.isEmpty()) return@withContext BrainReply.Text("There was nothing to delete.")
        val deletedAt = System.currentTimeMillis()
        db.dao().softDeleteNotifications(ids, deletedAt)
        lastChatDelete = ids to deletedAt
        log("notifications_deleted", ActivityLog.SOURCE_ROUTER, ActivityLog.STATUS_OK, "Deleted ${ids.size} notification(s) after typed YES")
        BrainReply.Text("Deleted ${ids.size} notification(s). Type UNDO within 10 seconds to restore them.")
    }

    /**
     * Router front door. Taught phrases and automation rules match the whole normalised sentence only;
     * everything else is decided by [Router] from evidence, and existing handlers stay as destinations.
     */
    private suspend fun route(
        normalized: String,
        prefs: AppSettings,
        allowAutomation: Boolean,
        allowLearned: Boolean,
        nested: Boolean,
        onStep: (String) -> Unit
    ): BrainReply {
        if (allowLearned) {
            LearnedPhraseMatcher.firstMatch(normalized, prefs.learnedPhrases)?.let { phrase ->
                return brainReplyFromLegacyText(runTaughtPhrase(phrase, normalized, prefs, onStep))
            }
        }
        if (allowAutomation) {
            val key = LearnedPhraseMatcher.normalize(normalized)
            val rule = withContext(Dispatchers.IO) { db.dao().enabledAutomationRules() }
                .firstOrNull { LearnedPhraseMatcher.normalize(it.triggerPhrase) == key }
            if (rule != null && LearnedPhraseMatcher.normalize(rule.actionText) != key) {
                CrashLog.record("AUTOMATION", "user rule matched id=${rule.id}")
                return route(rule.actionText.trim(), prefs, allowAutomation = false, allowLearned = true, nested = true, onStep = onStep)
            }
        }

        val evidence = collectEvidence(normalized, prefs)
        val start = StartRule.match(normalized)
        lastStartMatch = start
        val routed = Router.decide(evidence)
        // Search session: opened by the start rule, narrowed by fixed follow-up words, ended only by Cancel.
        if (!nested) sessionStep(normalized, start, routed, evidence)?.let { reply ->
            lastRoutedSentence = normalized
            lastNotificationContext = null
            return reply
        }
        // Start rule (stage one): calls, texts, notifications and notes are searched ONLY when the message starts
        // with check / show / show me / tell me AND names the data type. Without it, never a search of that data.
        val decision = when {
            start != null -> RouteDecision.Data(com.cue.offlinebrain.events.DatasetSpec.EVENTS.name, evidence)
            routed is RouteDecision.Data && routed.dataset == com.cue.offlinebrain.events.DatasetSpec.EVENTS.name -> RouteDecision.Chat(evidence)
            routed is RouteDecision.Ask && routed.options.isNotEmpty() -> RouteDecision.Chat(evidence)
            else -> routed
        }
        lastRouteDecision = decision
        if (!nested) {
            lastNotificationContext = null
            lastRoutedSentence = normalized
        }

        // A typed correction ("that's a web question") saved for this exact sentence wins over the router.
        if (!nested) routeRuleFor(normalized)?.let { target -> return routeTo(target, normalized, evidence, prefs, onStep) }

        if (start != null) {
            log("start_rule", ActivityLog.SOURCE_ROUTER, ActivityLog.STATUS_OK, start.types.joinToString(",") { it.label })
            if (start.memoryOnly) return notesReply(start)
        }
        // Inside a search session, conversation and general questions wait until the user taps Cancel.
        if (!nested && sessionFilters != null && (decision is RouteDecision.Knowledge || (decision is RouteDecision.Chat && smallTalkRouter.reply(normalized) != null))) {
            return BrainReply.Text(SESSION_BLOCKED)
        }

        // Script handlers marked "first" may answer before the built-in handler of the same route.
        val scriptRoute = when (decision) {
            is RouteDecision.Data -> ScriptRoute.DATA
            is RouteDecision.Knowledge -> ScriptRoute.KNOWLEDGE
            is RouteDecision.Chat -> ScriptRoute.CHAT
            else -> null
        }
        if (scriptRoute != null && !nested) {
            runScripts(evidence, scriptRoute, ScriptMode.FIRST, prefs)?.let { return it }
        }

        return when (decision) {
            is RouteDecision.Data -> {
                if (decision.dataset == com.cue.offlinebrain.events.DatasetSpec.EVENTS.name) wakeListenerForQuestion(prefs)
                val parsed = NotificationQueryParser.parse(normalized)
                if (prefersNotificationCard(decision, parsed)) handleNotificationQuestion(normalized, parsed)
                else eventsEngine.handle(normalized, prefs.showFilterLine, prefs.weekStart, datasetOverride = decision.dataset, force = true)
                    ?: runScripts(evidence, ScriptRoute.DATA, ScriptMode.FALLBACK, prefs)
                    ?: BrainReply.Text("I couldn't build a safe query for that. Try naming a source, sender or time, such as ‘texts from Rahul this week’.$CORRECTION_HINT")
            }
            is RouteDecision.Knowledge -> withScriptFallback(knowledgeReply(normalized, decision.topic, prefs, onStep), evidence, ScriptRoute.KNOWLEDGE, prefs, nested)
            is RouteDecision.Ask -> {
                if (decision.options.isNotEmpty() && !nested) pendingDatasetChoice = normalized
                BrainReply.Text(decision.question)
            }
            is RouteDecision.Action -> {
                if (decision.operationId == "notification_manage") {
                    val parsed = NotificationQueryParser.parse(normalized)
                    val manage = parsed is NotificationQueryParser.Outcome.Parsed && parsed.query.action in setOf(
                        NotificationQueryParser.Action.MARK_UNREAD, NotificationQueryParser.Action.DELETE,
                        NotificationQueryParser.Action.CLEAR, NotificationQueryParser.Action.REPLY
                    )
                    if (manage) {
                        val reply = handleNotificationQuestion(normalized, parsed)
                        return if (reply is BrainReply.NotificationDeleteConfirmation) rememberDelete(reply) else reply
                    }
                }
                dispatch(normalized, allowWiki = false, onStep = onStep)
            }
            is RouteDecision.Chat -> {
                val reply = dispatch(normalized, allowWiki = false, onStep = onStep)
                val text = (reply as? BrainReply.Text)?.text
                if (!nested && sessionFilters != null && text != null && (NOT_ANSWERED_PREFIXES.any { text.startsWith(it) } || SESSION_CHAT_REPLIES.any { text.startsWith(it) })) {
                    BrainReply.Text(SESSION_BLOCKED)
                } else withScriptFallback(reply, evidence, ScriptRoute.CHAT, prefs, nested)
            }
        }
    }

    // ---- Search session -------------------------------------------------------------------------------------
    private val _searchSessionActive = MutableStateFlow(false)
    /** True while a search session is open: the chat badge is green and Cancel is shown. */
    val searchSessionActive: StateFlow<Boolean> = _searchSessionActive.asStateFlow()
    @Volatile private var sessionFilters: SessionFilters? = null
    /** The filters of the open search, for tests and Diagnostics. */
    val currentSessionFilters: SessionFilters? get() = sessionFilters

    /** Cancel button, and the app closing. Nothing else ends a session. */
    fun endSearchSession() {
        sessionFilters = null
        _searchSessionActive.value = false
    }

    private val sessionData = object : SessionData {
        override suspend fun items(type: SessionType, from: Long, to: Long): List<SessionItem> = withContext(Dispatchers.IO) {
            val dao = db.dao()
            when (type) {
                SessionType.NOTIFICATIONS -> dao.notificationsBetween(from, to).map {
                    SessionItem(type, it.postedAt, it.title, PackageLabelResolver.label(context, it.packageName), it.text)
                }
                SessionType.SMS -> dao.smsBetween(from, to).map {
                    SessionItem(type, it.date, it.name.ifBlank { it.address }, "SMS", it.body, smsGroup = SmsGrouper.group(it.address, it.name, it.body))
                }
                SessionType.CALLS -> dao.callsBetween(from, to).map {
                    val kind = when (it.type) { 1 -> CallKind.RECEIVED; 2 -> CallKind.DIALED; 3, 4 -> CallKind.MISSED; 5, 6 -> CallKind.REJECTED; else -> null }
                    SessionItem(type, it.date, it.name.ifBlank { it.number }, "Phone", "", callKind = kind, durationSec = it.duration)
                }
                SessionType.ALARMS, SessionType.REMINDERS -> dao.alarmsBetween(from, to)
                    .filter { it.label.startsWith("Reminder:") == (type == SessionType.REMINDERS) }
                    .map { SessionItem(type, it.triggerAt, "", type.label.dropLast(1), it.label.removePrefix("Reminder:").trim() + if (it.enabled) "" else " (off)") }
                SessionType.NOTES -> dao.notesBetween(from, to).map { SessionItem(type, it.updatedAt, "", "Note", it.text + if (it.done) " (done)" else "") }
            }
        }

        override val rowLimit: Int get() = SESSION_ROW_LIMIT

        override suspend fun total(type: SessionType, from: Long, to: Long): Int? = withContext(Dispatchers.IO) {
            val dao = db.dao()
            runCatching {
                when (type) {
                    SessionType.NOTIFICATIONS -> dao.countNotificationsBetween(from, to)
                    SessionType.SMS -> dao.countSmsBetween(from, to)
                    SessionType.CALLS -> dao.countCallsBetween(from, to)
                    SessionType.NOTES -> dao.countNotesBetween(from, to)
                    else -> null
                }
            }.getOrNull()
        }

        /** Why a search found nothing: access off, nothing saved yet, or when the newest saved one is from. */
        override suspend fun emptyReason(type: SessionType, window: TimeWindow): String? = withContext(Dispatchers.IO) {
            val dao = db.dao()
            val newest = runCatching {
                when (type) {
                    SessionType.NOTIFICATIONS -> dao.newestNotificationAt()
                    SessionType.SMS -> dao.newestSmsAt()
                    SessionType.CALLS -> dao.newestCallAt()
                    else -> return@withContext null
                }
            }.getOrNull()
            val what = when (type) { SessionType.NOTIFICATIONS -> "notifications"; SessionType.SMS -> "texts"; else -> "calls" }
            if (type == SessionType.NOTIFICATIONS && !sandbox && notificationPermissionStatus() == null) {
                return@withContext "Notification access is off, so new notifications are not being saved. Turn it on in Settings → Permissions → Notification access."
            }
            when {
                newest == null || newest <= 0L -> "No $what have been saved on this phone yet." +
                    if (type == SessionType.NOTIFICATIONS) " New ones are saved as they arrive." else " Check that SMS and call saving is turned on in Settings → Permissions."
                window.from > newest -> "The newest saved one is from ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(newest))}."
                else -> null
            }
        }
    }
    private val sessionEngine by lazy { SessionEngine(sessionData) }
    private val questionModel by lazy { com.cue.offlinebrain.ml.QuestionUnderstanding(com.cue.offlinebrain.ml.TfliteQuestionModel.load(context)) }

    /** True when the question model file loaded on this phone. */
    val questionModelAvailable: Boolean get() = questionModel.available

    private suspend fun modelGuess(text: String, names: List<String>, apps: List<String>): com.cue.offlinebrain.ml.ModelGuess? {
        if (!currentPrefs().useQuestionModel) return null
        return withContext(Dispatchers.Default) { questionModel.guess(text, names, apps) }
    }

    /** Summary button: counts for every kind of saved data in [window]. Never opens or ends a session. */
    suspend fun dataSummary(window: TimeWindow): String = sessionEngine.fullSummary(window)

    private suspend fun sessionVocabulary(): Pair<List<String>, List<String>> = withContext(Dispatchers.IO) {
        val names = runCatching { db.dao().sessionKnownNames() }.getOrDefault(emptyList())
        val apps = runCatching { db.dao().notificationPackages() }.getOrDefault(emptyList())
            .map { PackageLabelResolver.label(context, it) } + listOf("SMS", "Phone")
        names to apps.distinct()
    }

    /** Opens, narrows or leaves alone the search session. Null: not a session message, route it normally. */
    private suspend fun sessionStep(normalized: String, start: StartMatch?, routed: RouteDecision, evidence: Evidence): BrainReply? {
        val lower = SessionParser.normalize(normalized)
        val opens = start != null || (StartRule.starterOf(lower) != null &&
            lower.split(' ').any { SessionWords.TYPE_WORDS[it] == SessionType.ALARMS || SessionWords.TYPE_WORDS[it] == SessionType.REMINDERS } &&
            !lower.contains(" how ") && !lower.contains(" what is ") && !lower.endsWith(" mean"))
        val current = sessionFilters
        if (!opens && current == null) return modelOpen(normalized, lower, evidence)
        if (!opens) {
            // Commands (alarms, reminders, notes, web search, device actions) still run as usual.
            val first = lower.substringBefore(' ')
            if (routed is RouteDecision.Action && first !in SESSION_LEAD_WORDS) return null
        }
        val now = System.currentTimeMillis()
        val (names, apps) = sessionVocabulary()
        val zone = java.time.ZoneId.systemDefault()
        val base = if (opens) SessionFilters() else current!!
        val update = SessionParser.apply(normalized, base, now, zone, names, apps)
        var filters = update.filters
        var modelNote = ""
        // The fixed rules come first. The model only helps when they left words they don't understand.
        if (!update.recognized || update.unknown.isNotEmpty()) {
            val g = modelGuess(normalized, names, apps)
            if (g != null && g.isData && g.intentScore >= com.cue.offlinebrain.ml.ModelFilters.USE_SCORE) {
                val m = com.cue.offlinebrain.ml.ModelFilters.merge(g, base, update.filters, now, zone, names, apps)
                if (m.added.isNotEmpty()) {
                    filters = m.filters
                    modelNote = "🤖 Understood as: ${m.added.joinToString(", ")} (on-device question model).\n"
                }
            }
        }
        if (!opens && !update.recognized && modelNote.isEmpty()) return null
        sessionFilters = filters
        _searchSessionActive.value = true
        lastRouteDecision = RouteDecision.Data(com.cue.offlinebrain.events.DatasetSpec.EVENTS.name, evidence)
        log(if (opens) "session_start" else "session_follow_up", ActivityLog.SOURCE_ROUTER, ActivityLog.STATUS_OK, filters.describe("default time") + if (modelNote.isNotEmpty()) " [model]" else "")
        val answer = sessionEngine.reply(filters, now)
        val (text, insights) = withInsights(answer, filters, now)
        val times = recordQuestion(filters, now, if (modelNote.isNotEmpty()) "rules + question model" else "rules", answer.items.size, insights)
        val opened = if (opens && current == null) "Search session started (badge is green).\n" else if (opens) "New search (old filters cleared).\n" else ""
        // The bubble shows only the real answer; filters, session notes and help sit behind the ⓘ button.
        return BrainReply.Text(text, opened + modelNote + usualNote(times) + answer.info)
    }

    /**
     * A message that starts with check / show / show me / tell me but names no data word ("tell me who rang me
     * this morning"). The question model may open a search, only when it is very sure. Ordinary chat never gets here.
     */
    private suspend fun modelOpen(normalized: String, lower: String, evidence: Evidence): BrainReply? {
        if (StartRule.starterOf(lower) == null || StartRule.notDataRequest(lower)) return null
        val (names, apps) = sessionVocabulary()
        val g = modelGuess(normalized, names, apps) ?: return null
        if (com.cue.offlinebrain.ml.ModelFilters.typeOf(g.intent) == null || g.intentScore < com.cue.offlinebrain.ml.ModelFilters.OPEN_SCORE) return null
        val now = System.currentTimeMillis()
        val zone = java.time.ZoneId.systemDefault()
        val ruled = SessionParser.apply(normalized, SessionFilters(), now, zone, names, apps).filters
        val m = com.cue.offlinebrain.ml.ModelFilters.merge(g, SessionFilters(), ruled, now, zone, names, apps)
        if (m.filters.types.isEmpty()) return null
        sessionFilters = m.filters
        _searchSessionActive.value = true
        lastRouteDecision = RouteDecision.Data(com.cue.offlinebrain.events.DatasetSpec.EVENTS.name, evidence)
        log("session_start", ActivityLog.SOURCE_ROUTER, ActivityLog.STATUS_OK, m.filters.describe("default time") + " [model]")
        val answer = sessionEngine.reply(m.filters, now)
        val (text, insights) = withInsights(answer, m.filters, now)
        val times = recordQuestion(m.filters, now, "question model", answer.items.size, insights)
        return BrainReply.Text(
            text,
            "Search session started (badge is green).\n" + usualNote(times) +
                "🤖 Understood as: ${m.added.joinToString(", ")} (on-device question model). If that's wrong, tap Cancel and ask again with a data word: calls, sms, notifications or notes.\n" +
                answer.info
        )
    }

    private suspend fun collectEvidence(normalized: String, prefs: AppSettings): Evidence = withContext(Dispatchers.IO) {
        val aliases = runCatching { db.dao().allAliases() }.getOrDefault(emptyList()).filter { it.category != ROUTE_CATEGORY }
        val values = com.cue.offlinebrain.events.DatasetSpec.ALL.associate { spec ->
            spec.name to spec.columns.filter { it.valueLinkable }.associate { col ->
                col.name to runCatching { db.dao().valuesForColumn(spec.name, col.name) }.getOrDefault(emptyList())
            }
        }
        Router.collectEvidence(normalized, java.time.ZonedDateTime.now(), prefs.weekStart, values, aliases)
    }

    /** Runs matching script handlers; null when none is installed, matches or answers. */
    private suspend fun runScripts(evidence: Evidence, route: ScriptRoute, mode: ScriptMode, prefs: AppSettings): BrainReply? =
        if (sandbox) null else withContext(Dispatchers.IO) {
            runCatching {
                val handlers = scripts.candidates(evidence, route, mode)
                if (handlers.isEmpty()) null
                else scripts.tryHandlers(handlers, evidence, route, prefs.weekStart, prefs.showFilterLine)?.let { BrainReply.Text(it.text) }
            }.getOrElse { error -> CrashLog.record("SCRIPTS", "script handlers failed", error); null }
        }

    /** When a built-in handler could not answer, give fallback scripts a turn, then offer the typed correction. */
    private suspend fun withScriptFallback(reply: BrainReply, evidence: Evidence, route: ScriptRoute, prefs: AppSettings, nested: Boolean): BrainReply {
        val text = (reply as? BrainReply.Text)?.text ?: return reply
        val notAnswered = NOT_ANSWERED_PREFIXES.any { text.startsWith(it) }
        if (!notAnswered || nested) return reply
        runScripts(evidence, route, ScriptMode.FALLBACK, prefs)?.let { return it }
        return BrainReply.Text(text + CORRECTION_HINT)
    }

    private suspend fun routeRuleFor(normalized: String): RouteTarget? = withContext(Dispatchers.IO) {
        val key = LearnedPhraseMatcher.normalize(normalized)
        if (key.isBlank()) return@withContext null
        runCatching { db.dao().aliasFor(key, ROUTE_CATEGORY) }.getOrNull()?.canonical?.let(RouteTarget::decode)
    }

    /** Answers a sentence through the route the user chose. */
    private suspend fun routeTo(target: RouteTarget, normalized: String, evidence: Evidence, prefs: AppSettings, onStep: (String) -> Unit): BrainReply {
        return when (target) {
            is RouteTarget.Script -> {
                val handler = scripts.manifest()?.handler(target.id)
                    ?: return BrainReply.Text("Script ${target.id} isn't installed. Type ‘update scripts’, or ‘forget that’ to drop this route.")
                if (handler.id in scripts.disabled()) return BrainReply.Text("Script ${handler.id} is turned off. Type ‘enable script ${handler.id}’.")
                withContext(Dispatchers.IO) {
                    scripts.tryHandlers(listOf(handler), evidence, ScriptRoute.ANY, prefs.weekStart, prefs.showFilterLine)
                }?.let { BrainReply.Text(it.text) }
                    ?: BrainReply.Text("Script ${handler.id} didn't answer that. Type ‘scripts status’ for the last error.")
            }
            is RouteTarget.Builtin -> when (target.route) {
                ScriptRoute.DATA -> {
                    val dataset = Router.chooseDataset(evidence) ?: com.cue.offlinebrain.events.DatasetSpec.EVENTS.name
                    if (dataset == com.cue.offlinebrain.events.DatasetSpec.EVENTS.name) wakeListenerForQuestion(prefs)
                    runScripts(evidence, ScriptRoute.DATA, ScriptMode.FIRST, prefs)
                        ?: eventsEngine.handle(normalized, prefs.showFilterLine, prefs.weekStart, datasetOverride = dataset, force = true)
                        ?: runScripts(evidence, ScriptRoute.DATA, ScriptMode.FALLBACK, prefs)
                        ?: BrainReply.Text("I couldn't build a safe query for that. Try naming a source, sender or time.")
                }
                ScriptRoute.WEB -> webReply(evidence, prefs)
                ScriptRoute.KNOWLEDGE -> {
                    val topic = (Router.decide(evidence) as? RouteDecision.Knowledge)?.topic ?: evidence.body
                    withScriptFallback(knowledgeReply(normalized, topic, prefs, onStep), evidence, ScriptRoute.KNOWLEDGE, prefs, nested = false)
                }
                ScriptRoute.CHAT, ScriptRoute.ANY -> dispatch(normalized, allowWiki = false, onStep = onStep)
            }
        }
    }

    private suspend fun webReply(evidence: Evidence, prefs: AppSettings): BrainReply {
        if (sandbox) return BrainReply.Text("$SELF_TEST_SKIPPED web search (the self-test stays offline).")
        val handlers = withContext(Dispatchers.IO) { runCatching { scripts.forRoute(evidence, ScriptRoute.WEB) }.getOrDefault(emptyList()) }
        if (handlers.isEmpty()) {
            return BrainReply.Text("No web-search script is installed yet. Type ‘update scripts’ to download the scripts, then ask again.")
        }
        return withContext(Dispatchers.IO) { scripts.tryHandlers(handlers, evidence, ScriptRoute.WEB, prefs.weekStart, prefs.showFilterLine) }
            ?.let { BrainReply.Text(it.text) }
            ?: BrainReply.Text("The web-search script couldn't answer that (no connection, or nothing found). Type ‘scripts status’ for details.")
    }

    private suspend fun handleScriptCommand(command: ScriptCommand, prefs: AppSettings, onStep: (String) -> Unit): BrainReply = when (command) {
        ScriptCommand.ListScripts -> BrainReply.Text(withContext(Dispatchers.IO) { scripts.listText() })
        ScriptCommand.Status -> BrainReply.Text(withContext(Dispatchers.IO) { scripts.statusText() })
        ScriptCommand.Update -> {
            onStep("Downloading scripts")
            BrainReply.Text(withContext(Dispatchers.IO) { scripts.sync() })
        }
        ScriptCommand.Rollback -> BrainReply.Text(withContext(Dispatchers.IO) { scripts.rollback() })
        is ScriptCommand.SetEnabled -> BrainReply.Text(withContext(Dispatchers.IO) { scripts.setEnabled(command.id, command.enabled) })
        is ScriptCommand.Source -> BrainReply.Text(withContext(Dispatchers.IO) { scripts.setSource(ScriptSourceRef(command.owner, command.repo, command.branch)) })
        is ScriptCommand.WebSearch -> webReply(collectEvidence(command.query, prefs), prefs)
        ScriptCommand.Forget -> {
            val key = lastSavedRouteKey
            if (key == null) BrainReply.Text("There's no route correction from this session to forget.")
            else {
                withContext(Dispatchers.IO) { db.dao().deleteAlias(key, ROUTE_CATEGORY) }
                lastSavedRouteKey = null
                log("route_rule_removed", ActivityLog.SOURCE_ROUTER, ActivityLog.STATUS_OK, "")
                BrainReply.Text("Forgotten. ‘$key’ goes back to the normal route.")
            }
        }
        is ScriptCommand.Correct -> {
            val sentence = lastRoutedSentence
            val target = command.target
            when {
                sentence == null -> BrainReply.Text("There's no earlier question to re-route. Ask it first, then tell me where it belongs.")
                target is RouteTarget.Script && scripts.manifest()?.handler(target.id) == null ->
                    BrainReply.Text("There is no installed script called ${target.id}. Type ‘scripts’ to see them.")
                else -> {
                    val key = LearnedPhraseMatcher.normalize(sentence)
                    withContext(Dispatchers.IO) {
                        db.dao().insertAliases(listOf(AliasMapEntity(alias = key, canonical = target.encode(), category = ROUTE_CATEGORY)))
                    }
                    lastSavedRouteKey = key
                    log("route_rule_saved", ActivityLog.SOURCE_ROUTER, ActivityLog.STATUS_OK, target.encode())
                    val answer = routeTo(target, sentence, collectEvidence(sentence, prefs), prefs, onStep)
                    val note = "Saved: ‘$sentence’ now goes to ${target.label()}. Type ‘forget that’ to undo."
                    if (answer is BrainReply.Text) BrainReply.Text("$note\n\n${answer.text}") else answer
                }
            }
        }
    }

    @Volatile var lastRouteDecision: RouteDecision? = null
        private set
    /** The start-rule result for the last routed message (null when it did not pass), for the self-test. */
    @Volatile var lastStartMatch: StartMatch? = null
        private set

    /** "check notes", "show my notes about wifi": saved notes, newest first; words after the type filter them. */
    private suspend fun notesReply(start: StartMatch): BrainReply = withContext(Dispatchers.IO) {
        val skip = setOf("my", "all", "the", "saved", "about", "for", "with", "of", "on", "in", "any", "me", "i", "do", "have", "list", "latest", "last")
        val typeWords = StartRule.wordsFor(DataType.MEMORY)
        val terms = start.rest.split(' ').filter { it.length >= 2 && it !in skip && it !in typeWords }
        val all = db.dao().recentNotes(500)
        val matches = if (terms.isEmpty()) all else all.filter { note -> terms.all { note.text.contains(it, ignoreCase = true) } }
        when {
            all.isEmpty() -> BrainReply.Text("You have no saved notes yet. Save one with ‘remember …’.")
            matches.isEmpty() -> BrainReply.Text("No saved note mentions ‘${terms.joinToString(" ")}’. You have ${all.size} note(s); type ‘show notes’ to see them.")
            else -> {
                val shown = matches.take(10)
                val head = if (terms.isEmpty()) "You have ${all.size} saved note(s):" else "${matches.size} note(s) mention ‘${terms.joinToString(" ")}’:"
                val more = if (matches.size > shown.size) "\n…and ${matches.size - shown.size} more." else ""
                BrainReply.Text(head + "\n" + shown.joinToString("\n") { "• " + it.text.take(200) + if (it.done) " (done)" else "" } + more)
            }
        }
    }

    /** Simple "show/any notifications" requests keep the existing notification cards. */
    private fun prefersNotificationCard(decision: RouteDecision.Data, parsed: NotificationQueryParser.Outcome): Boolean {
        val e = decision.evidence
        if (decision.dataset != com.cue.offlinebrain.events.DatasetSpec.EVENTS.name) return false
        if (parsed !is NotificationQueryParser.Outcome.Parsed) return false
        if (e.timeRange != null || e.valueTie || e.topicSearch) return false
        if (e.operators.any { it !in setOf(QueryOperator.ANY, QueryOperator.UNREAD, QueryOperator.ALL) }) return false
        if (e.questionWord in setOf("who", "when", "which", "how", "why")) return false
        return e.concepts.isNotEmpty() && e.concepts.all { it.label == "notifications" }
    }

    /** In On-demand mode a data question rebinds the listener (bounded 3-second wait) before querying. */
    private suspend fun wakeListenerForQuestion(prefs: AppSettings) {
        if (sandbox || !prefs.notificationLiveCaptureEnabled) return
        if (NotificationAccessState.enabled(context) && !NotificationAccessState.connected) {
            val reconnected = NotificationAccessState.ensureConnected(context, "chat-question")
            if (!reconnected) CrashLog.record("NOTIFICATIONS", "question rebind wait expired; querying saved rows")
        }
    }

    /** Definition questions with no data tie: small talk, then existing skills, then FAQ, then Wikipedia. */
    private suspend fun knowledgeReply(normalized: String, topic: String, prefs: AppSettings, onStep: (String) -> Unit): BrainReply {
        smallTalkRouter.reply(normalized)?.let { return BrainReply.Text(it) }
        if (VolumeCommandParser.parse(normalized) != VolumeCommand.NotCommand || DeviceStatusProvider.classify(normalized) != null) {
            return dispatch(normalized, allowWiki = false, onStep = onStep)
        }
        val skill = engine.classify(contextualize(normalized, prefs), prefs.customPhrase, prefs.defaultCity).name
        if (skill in setOf("weather", "news", "currency", "alarm", "help", "greeting", "summary", "custom")) {
            return dispatch(normalized, allowWiki = false, onStep = onStep)
        }
        val faq = searchFaq(topic.ifBlank { normalized })
        if (faq != null) return BrainReply.Text(faq)
        if (topic.isBlank()) return BrainReply.Text("Tell me what topic to look up.")
        return BrainReply.Text(withContext(Dispatchers.IO) {
            runCatching { online("Wikipedia") { publicSkills.wikipedia(topic) } }.getOrElse { "I don't know, and Wikipedia could not provide a usable answer for ‘$topic’." }
        })
    }

    private suspend fun searchFaq(text: String): String? = withContext(Dispatchers.IO) {
        val genericQuestionWords = setOf("how", "what", "who", "when", "where", "why", "which", "is", "are", "do", "does", "can", "you", "me")
        val terms = engine.tokenize(text).filter { it.length >= 3 && it.lowercase(Locale.ROOT) !in genericQuestionWords }.distinct().take(6)
        if (terms.isEmpty()) return@withContext null
        val fts = terms.joinToString(" OR ") { "\"$it\"" }
        val faq = try { db.dao().searchFaq(fts) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { CrashLog.record("FAQ", "FAQ search failed", error); emptyList() }
        faq.firstOrNull()?.answer?.takeIf { it.isNotBlank() }
    }

    /** Existing handlers as destinations. Volume and device status are checked exactly once, here. */
    private suspend fun dispatch(normalized: String, allowWiki: Boolean, onStep: (String) -> Unit): BrainReply {
        val volumeCommand = VolumeCommandParser.parse(normalized)
        if (volumeCommand != VolumeCommand.NotCommand) {
            if (sandbox && volumeCommand != VolumeCommand.Read) return BrainReply.Text("$SELF_TEST_WOULD_RUN volume change ($normalized)")
            val result = withContext(Dispatchers.Main) { DeviceStatusProvider.applyVolumeCommand(context, volumeCommand) }
            return if (volumeCommand == VolumeCommand.Read) deviceStatusCard("Media volume", result) else BrainReply.Text(result)
        }
        DeviceStatusProvider.classify(normalized)?.let { request ->
            if (sandbox && request !in READ_ONLY_STATUS_REQUESTS) return BrainReply.Text("$SELF_TEST_WOULD_RUN device change ($normalized)")
            val result = withContext(Dispatchers.Main) { DeviceStatusProvider.reply(context, request, normalized) }
            return if (request in READ_ONLY_STATUS_REQUESTS) deviceStatusCard(statusTitle(request), result) else BrainReply.Text(result)
        }
        return brainReplyFromLegacyText(dispatchLegacy(normalized, allowWiki, onStep))
    }

    /** Kept for taught phrases, chains and macros: nested commands go through the same router. */
    private suspend fun handleLegacy(text: String, allowAutomation: Boolean, allowLearned: Boolean, onStep: (String) -> Unit): String {
        val prefs = currentPrefs()
        val normalized = text.trim()
        if (normalized.isBlank()) return "Type a request and I'll try a matching local skill."
        val reply = route(normalized, prefs, allowAutomation, allowLearned, nested = true, onStep = onStep)
        if (reply is BrainReply.NotificationDeleteConfirmation) return "Deleting notifications from a macro is not allowed. Ask in chat and type YES to confirm."
        return reply.plainText
    }

    private suspend fun dispatchLegacy(text: String, allowWiki: Boolean, onStep: (String) -> Unit): String = withContext(Dispatchers.IO) {
        val prefs = currentPrefs()
        val normalized = text.trim()
        if (normalized.isBlank()) return@withContext "Type a request and I'll try a matching local skill."
        smallTalkRouter.reply(normalized)?.let { return@withContext it }
        if (normalized.startsWith("ask about this document:", ignoreCase = true)) {
            val question = normalized.substringAfter(':', "").trim()
            if (question.isBlank()) return@withContext "Type a question after ‘ask about this document:’."
            val marker = "\n--- CLEANED TEXT ---\n"
            val latestDocument = db.dao().observeLatestMessages().first()
                .firstOrNull { it.role == "assistant" && marker in it.text }
                ?.text?.substringAfter(marker, "")?.take(200_000).orEmpty()
            if (latestDocument.isBlank()) return@withContext "I couldn't find a saved PDF summary to answer from. Attach and summarize a PDF first."
            if (resumeParser.parse(latestDocument).kind == DocumentKind.RESUME) {
                val answer = resumeParser.answer(latestDocument, question)
                return@withContext if (answer.found)
                    "From the saved resume (only details present in its text; matched terms are highlighted):\n${answer.text}"
                else "I couldn't find that detail in the saved resume text, so I won't guess. Try a field such as name, email, phone, skills, education, languages, or a previous employer."
            }
            val answer = summarizer.summarize(latestDocument, maxSentences = 5, focus = question)
            return@withContext if (answer.isBlank()) "I couldn't find enough readable text in the saved document to answer that." else
                "From the saved document (extractive source sentences):\n$answer"
        }
        if (looksLikeWebUrl(normalized)) return@withContext online("web page") { documents.web(normalized) }

        val dryRun = normalized.startsWith("dry run ", ignoreCase = true)
        val commandText = if (dryRun) normalized.drop(8).trim() else normalized
        if (commandCandidate.containsMatchIn(commandText)) {
            val parsed = CompoundCommandParser.parse(commandText, installedCommandApps())
            if (parsed.recognized) {
                if (parsed.error != null) return@withContext "I couldn't safely plan that command: ${parsed.error}"
                val plan = parsed.plan ?: return@withContext "I couldn't make a safe plan for that command. Nothing was run."
                if (dryRun) return@withContext "Planned steps (dry run — nothing was opened or changed):\n${plan.plainText()}"
                onStep("Planning ${plan.actions.size} command step(s)")
                if (sandbox) return@withContext "$SELF_TEST_WOULD_RUN\n${plan.plainText()}"
                return@withContext DeviceActions.executeCompound(plan) { progress -> onStep(progress) }
            }
        }

        val request = contextualize(normalized, prefs)
        val match = engine.classify(request, prefs.customPhrase, prefs.defaultCity)
        when (match.name) {
            "greeting" -> "Hi. I work from rules stored on your phone. Try a weather lookup, ‘latest news’, ‘who is Ada Lovelace’, a currency conversion, an alarm, or a note."
            "help" -> "I can route clear requests to weather, RSS news, Wikipedia, currency, alarms, notes, PDF/web summaries, and basic accessibility actions. If a rule or source doesn't match, I'll say so."
            "weather" -> {
                val city = match.city ?: prefs.defaultCity
                rememberContext("weather", city)
                requestWithCache(WorkerCacheKeys.weather(city)) { online("weather") { publicSkills.weather(city) } }
            }
            "news" -> {
                rememberContext("news")
                requestWithCache(WorkerCacheKeys.headlines(prefs.newsFeed)) { online("news") { publicSkills.headlines(prefs.newsFeed) } }
            }
            "wiki" -> if (!allowWiki && !EXPLICIT_LOOKUP.containsMatchIn(request)) "I don't know how to handle that with my local rules. Try a built-in skill or add a trigger phrase in Settings."
                else if (match.query.isNullOrBlank()) "Tell me what person or topic to look up, such as ‘who is Ada Lovelace’." else online("Wikipedia") { publicSkills.wikipedia(match.query) }
            "currency" -> {
                val m = Regex("(?i)(?:(\\d+(?:\\.\\d+)?)\\s*)?([A-Z]{3})\\s+(?:to|in)\\s+([A-Z]{3})").find(request)
                    ?: Regex("(?i)convert\\s+(\\d+(?:\\.\\d+)?)\\s+([A-Z]{3})\\s+to\\s+([A-Z]{3})").find(request)
                if (m == null) "Try ‘convert 100 USD to INR’." else {
                    val amount = m.groupValues.getOrNull(1).orEmpty().takeIf { it.isNotBlank() }?.toDoubleOrNull() ?: 1.0
                    val from = m.groupValues.getOrNull(2).orEmpty()
                    val to = m.groupValues.getOrNull(3).orEmpty()
                    if (from.isBlank() || to.isBlank()) "Try ‘convert 100 USD to INR’." else online("currency") { publicSkills.currency(from, to, amount) }
                }
            }
            "alarm" -> {
                val slot = match.alarm ?: return@withContext "What time should I set it for? Try ‘set alarm for 7:30 am tomorrow’ or ‘remind me in 10 minutes’."
                rememberContext("alarm", alarmRequest = request)
                val alarm = AlarmEntity(label = "Reminder: ${slot.label}", triggerAt = slot.triggerAtMillis, cron = slot.cron)
                val id = db.dao().addAlarm(alarm)
                val scheduled = scheduleAlarm(alarm.copy(id = id))
                val whenText = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(slot.triggerAtMillis)
                val mirrorNote = if (scheduled && !sandbox && slot.cron == null && prefs.mirrorAlarmsToSystemClock)
                    withContext(Dispatchers.Main) { SystemClockAlarmMirror.addOneTime(context, slot.triggerAtMillis, alarm.label) } else ""
                if (scheduled) "Reminder set for $whenText${if (slot.cron != null) " (repeats)" else ""}. Android will announce it with alarm sound and speech.$mirrorNote"
                else "I saved the reminder for $whenText, but Android did not accept the alarm. Open Settings → Permissions checklist and check exact-alarm access and Xiaomi background settings."
            }
            "note" -> {
                val noteText = request.replace(Regex("(?i)^(please\\s+)?(remember|note|todo|to-do|task)(\\s+that|\\s+to)?\\s*"), "").trim()
                if (noteText.isBlank()) "Tell me what to remember, for example ‘remember buy milk’." else {
                    db.dao().addNote(NoteEntity(text = noteText.take(1000)))
                    "Saved a note: “${noteText.take(180)}”. It stays in the encrypted database on this device."
                }
            }
            "open_app", "tap" -> if (sandbox) "$SELF_TEST_WOULD_RUN $request" else withContext(Dispatchers.Main) { DeviceActions.execute(request) }
            "summary" -> {
                val webUrl = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(request)?.value
                if (webUrl != null) online("web page") { documents.web(webUrl) } else "Tap the paperclip to choose a PDF, or paste a full web-page URL. Text and scanned PDF pages can be summarized locally."
            }
            "custom" -> {
                if (prefs.customApiUrl.isBlank()) "Your custom phrase matched, but there is no API URL saved yet. Add one in Settings." else {
                    val headers = settings.customApiHeaders().lines().mapNotNull { line -> val ix = line.indexOf(':'); if (ix > 0) line.substring(0, ix).trim() to line.substring(ix + 1).trim() else null }.toMap()
                    requestWithCache(WorkerCacheKeys.customApi(prefs.customApiUrl, prefs.customJsonPath, headers)) { online("custom API") { publicSkills.customGet(prefs.customApiUrl, headers, prefs.customJsonPath) } }
                }
            }
            else -> {
                searchFaq(request)
                    ?: "I don't know how to handle that with my local rules. Try a built-in skill or add a trigger phrase in Settings."
            }
        }
    }

    private fun contextualize(text: String, prefs: AppSettings): String {
        val tomorrowFollowUp = Regex("(?i)^(?:and\\s+)?tomorrow[?!. ]*$").matches(text)
        if (tomorrowFollowUp && prefs.lastIntent == "alarm") {
            val time = Regex("(?i)\\b(\\d{1,2}(?::\\d{2})?\\s*(?:am|pm))\\b").find(prefs.lastAlarmRequest)?.groupValues?.getOrNull(1)
            if (time != null) return "set alarm for $time tomorrow"
        }
        if (prefs.lastIntent == "weather" && Regex("(?i)^(?:and\\s+)?what about\\s+").containsMatchIn(text)) {
            val city = text.replace(Regex("(?i)^(?:and\\s+)?what about\\s+"), "").trim().trimEnd('?', '.', '!')
            if (city.isNotBlank()) return "weather in ${city.take(80)}"
        }
        if (prefs.lastIntent == "weather" && Regex("(?i)^and\\s+tomorrow\\b").containsMatchIn(text)) {
            return "weather tomorrow in ${prefs.lastCity.ifBlank { prefs.defaultCity }}"
        }
        return text
    }

    private suspend fun runTaughtPhrase(phrase: LearnedPhrase, text: String, prefs: AppSettings, onStep: (String) -> Unit): String = when (phrase.intent) {
        "weather" -> {
            val city = Regex("(?i)\\b(?:in|for|near)\\s+([\\p{L}][\\p{L} .'-]{1,35})").find(text)?.groupValues?.getOrNull(1)?.trim() ?: prefs.defaultCity
            rememberContext("weather", city)
            requestWithCache(WorkerCacheKeys.weather(city)) { online("weather") { publicSkills.weather(city) } }
        }
        "news" -> { rememberContext("news"); requestWithCache(WorkerCacheKeys.headlines(prefs.newsFeed)) { online("news") { publicSkills.headlines(prefs.newsFeed) } } }
        "notifications" -> {
            val query = "what notifications did I get"
            handleNotificationQuestion(query, NotificationQueryParser.parse(query)).plainText
        }
        "alarm" -> {
            val request = engine.classify("alarm ${text.replace(phrase.phrase, "", ignoreCase = true)}", defaultCity = prefs.defaultCity)
            val slot = request.alarm ?: return "I learned that phrase for alarms. Add a time, for example ‘${phrase.phrase} at 7 am’."
            val entity = AlarmEntity(label = "Reminder: ${slot.label}", triggerAt = slot.triggerAtMillis, cron = slot.cron)
            val id = db.dao().addAlarm(entity)
            val scheduled = scheduleAlarm(entity.copy(id = id))
            val mirrorNote = if (scheduled && !sandbox && slot.cron == null && prefs.mirrorAlarmsToSystemClock)
                withContext(Dispatchers.Main) { SystemClockAlarmMirror.addOneTime(context, slot.triggerAtMillis, entity.label) } else ""
            if (scheduled) "Reminder set for ${java.text.DateFormat.getDateTimeInstance().format(slot.triggerAtMillis)}.$mirrorNote" else "Android did not accept that alarm. Check exact-alarm access."
        }
        "pdf" -> "I learned that phrase for PDFs. Tap the paperclip and choose a document to summarize."
        "morning" -> {
            val weather = requestWithCache(WorkerCacheKeys.weather(prefs.defaultCity)) { online("weather") { publicSkills.weather(prefs.defaultCity) } }
            val news = requestWithCache(WorkerCacheKeys.headlines(prefs.newsFeed)) { online("news") { publicSkills.headlines(prefs.newsFeed) } }
            "Morning check-in · weather for ${prefs.defaultCity}:\n$weather\n\nHeadlines:\n$news"
        }
        "open_app" -> {
            val target = phrase.argument.ifBlank { text.substringAfter(phrase.phrase, "").trim() }
            if (target.isBlank()) "This phrase needs an app name. Edit it and enter the app to open." else
                handleLegacy("open $target", allowAutomation = false, allowLearned = false, onStep = onStep)
        }
        "command", "search" -> {
            val command = phrase.argument.trim()
            if (command.isBlank()) "Edit this phrase and enter one chat command first." else {
                onStep("Running the saved command")
                handleLegacy(command, allowAutomation = false, allowLearned = false, onStep = onStep)
            }
        }
        "device_status" -> {
            onStep("Checking this phone's device status")
            handleLegacy("device status", allowAutomation = false, allowLearned = false, onStep = onStep)
        }
        "note" -> {
            val noteText = phrase.argument.trim()
            if (noteText.isBlank()) "Edit this phrase and enter the note text first." else
                handleLegacy("remember $noteText", allowAutomation = false, allowLearned = false, onStep = onStep)
        }
        "chain" -> {
            val steps = PhraseChainParser.parse(phrase.argument)
            if (steps.isEmpty()) "Edit this phrase and add one chat command per line." else {
                val results = mutableListOf<String>()
                for ((index, command) in steps.withIndex()) {
                    onStep("Phrase chain: step ${index + 1} of ${steps.size}")
                    val result = handleLegacy(command, allowAutomation = false, allowLearned = false, onStep = onStep)
                    results += "${index + 1}. $result"
                    if (MacroRunPolicy.isFailureReply(result)) {
                        results += "Stopped here; later actions were not run."
                        break
                    }
                    if (index < steps.lastIndex) delay(650L)
                }
                results.joinToString("\n").take(6_000)
            }
        }
        "custom_reply" -> phrase.argument.ifBlank { "Edit this phrase and enter the reply text first." }
        "macro" -> {
            val name = phrase.argument.ifBlank { text.substringAfter(phrase.phrase, "").trim() }
            val macro = if (name.isBlank()) null else db.dao().macroByName(name)
            var decodeFailed = false
            val steps = try { macro?.let { TypedMacroSteps.decode(it.steps) }.orEmpty() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) {
                CrashLog.record("AUTOMATION", "learned macro steps could not be decoded", error)
                decodeFailed = true
                emptyList()
            }
            if (decodeFailed) "I couldn't read that saved macro. Open it in the typed editor, check the steps and save it again."
            else if (macro == null || steps.isEmpty()) "I couldn't find a saved macro with usable steps. Edit the phrase and check its macro name." else {
                CrashLog.record("AUTOMATION", "user phrase started typed macro steps=${steps.size}")
                val results = mutableListOf<String>()
                val executor = MacroStepExecutor(
                    findMacro = { id -> db.dao().macroById(id) },
                    runChatCommand = { command ->
                        onStep("${macro.name}: handling a typed request")
                        val answer = handleLegacy(command, allowAutomation = false, allowLearned = false, onStep = onStep)
                        results += answer
                        answer
                    },
                    speakText = { speech -> if (sandbox) true else VoiceSpeechOutput.speakOnce(context, speech) },
                    onProgress = { progress -> onStep("${progress.macroName}: step ${progress.stepIndex + 1} of ${progress.stepCount}") },
                    onError = { error -> CrashLog.record("AUTOMATION", "learned typed macro step raised ${error.javaClass.simpleName}", error) }
                )
                val result = executor.run(macro)
                val completed = results.mapIndexed { index, answer -> "${index + 1}. $answer" }
                if (result.succeeded) "Ran “${macro.name}” through the app's normal request handlers:\n${completed.joinToString("\n")}" else {
                    val at = (result.failedStepIndex ?: 0) + 1
                    "Macro “${macro.name}” stopped at step $at of ${result.stepCount.coerceAtLeast(1)}: ${result.message ?: "the action failed"}. Later steps were not run." +
                        if (completed.isNotEmpty()) "\n${completed.joinToString("\n")}" else ""
                }
            }
        }
        else -> "That taught phrase is not connected to a supported skill."
    }

    private suspend fun requestWithCache(key: String, fetch: () -> String): String = try {
        fetch()
    } catch (error: IOException) {
        val cached = db.dao().workerCache(key)
        if (cached == null || !WorkerCachePolicy.isFresh(cached.updatedAt, System.currentTimeMillis())) throw error
        CrashLog.record("CACHE", "using recent cached response after a live request failed")
        val savedAt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(cached.updatedAt)
        "Live lookup failed. Showing the cached result saved at $savedAt instead:\n\n${cached.content}"
    }

    private suspend fun handleNotificationQuestion(text: String, outcome: NotificationQueryParser.Outcome): BrainReply {
        val query = when (outcome) {
            is NotificationQueryParser.Outcome.Parsed -> outcome.query
            is NotificationQueryParser.Outcome.Clarify -> return BrainReply.Text("I found more than one possible notification meaning (${outcome.candidates.sorted().joinToString(", ")}). Try naming one category, such as SMS, Chat, Calls, or Social.")
            is NotificationQueryParser.Outcome.Rejected -> return BrainReply.Text("I couldn't safely understand that notification request (${outcome.reason}). Try ‘show SMS notifications’, ‘read system notifications’, or ‘any new notifications’.")
        }
        val prefs = currentPrefs()
        if (!sandbox && prefs.notificationLiveCaptureEnabled && NotificationAccessState.enabled(context) && !NotificationAccessState.connected) {
            val reconnected = NotificationAccessState.ensureConnected(context, "chat-notification-query")
            if (!reconnected) CrashLog.record("NOTIFICATIONS", "chat query rebind wait expired; querying saved rows")
        }
        val permission = notificationPermissionStatus()
        if (permission == false) CrashLog.record("NOTIFICATIONS", "query requested while listener is enabled but not connected; using saved database rows")
        val category = query.category?.let(::notificationCategoryName)

        if (query.action == NotificationQueryParser.Action.MARK_UNREAD) {
            if (category == null) db.dao().markAllNotificationsUnread() else db.dao().markCategoryNotificationsUnread(category)
            return BrainReply.Text(if (category == null) "Marked all saved notifications unread." else "Marked all $category notifications unread.")
        }

        if (query.action == NotificationQueryParser.Action.REPLY) {
            val target = query.contact.orEmpty()
            val byId = query.notificationId?.let { db.dao().notificationById(it) }
            val packageMatches = db.dao().notificationPackageCounts().filter { row ->
                PackageLabelResolver.label(context, row.packageName).equals(target, true) ||
                    row.packageName.equals(target, true) || row.packageName.substringAfterLast('.').equals(target, true)
            }.flatMap { db.dao().notificationsFromPackage(it.packageName) }
            val candidates = (listOfNotNull(byId) + db.dao().searchNotifications(target) + packageMatches)
                .distinctBy { it.id }
                .filter { row -> row.title.contains(target, true) || row.text.contains(target, true) ||
                    row.packageName.contains(target, true) || PackageLabelResolver.label(context, row.packageName).contains(target, true) }
                .filter { NotificationReplyRegistry.canReply(it.packageName, it.postedAt) }
            val row = candidates.maxByOrNull { it.postedAt }
                ?: return BrainReply.Text("I couldn't find a recent saved notification from ‘$target’ with an active inline reply action. Open the app and reply there.")
            val display = row.title.ifBlank { PackageLabelResolver.label(context, row.packageName) }
            return BrainReply.NotificationReplyConfirmation(row.id, row.packageName, row.postedAt, display, query.replyText.orEmpty())
        }

        if (query.action == NotificationQueryParser.Action.DELETE || query.action == NotificationQueryParser.Action.CLEAR) {
            db.dao().purgeSoftDeletedNotifications(System.currentTimeMillis() - 10_000L)
            val bounds = notificationDeleteBounds(query, System.currentTimeMillis())
            val candidates = db.dao().notificationsForDelete(category.orEmpty(), bounds.first, bounds.second)
            val count = db.dao().countNotificationsForDelete(category.orEmpty(), bounds.first, bounds.second)
            return BrainReply.NotificationDeleteConfirmation(candidates.map { it.id }, category, bounds.third, System.currentTimeMillis(), count)
        }

        val appRows = if (query.fromApp.isNullOrBlank()) emptyList() else db.dao().notificationPackageCounts()
        val appMatches = if (query.fromApp.isNullOrBlank()) emptyList() else appRows.filter { row ->
            val label = PackageLabelResolver.label(context, row.packageName)
            label.equals(query.fromApp, ignoreCase = true) || row.packageName.equals(query.fromApp, ignoreCase = true) ||
                row.packageName.substringAfterLast('.').equals(query.fromApp, ignoreCase = true)
        }
        if (query.fromApp != null && appMatches.size > 1) {
            val labels = appMatches.take(5).joinToString(", ") { PackageLabelResolver.label(context, it.packageName) }
            return BrainReply.Text("I found more than one app matching ‘${query.fromApp}’: $labels. Please use the full app name.")
        }
        val targetPackage = appMatches.singleOrNull()?.packageName
        val calendar = java.util.Calendar.getInstance()
        val todayStart = if (query.todayOnly) calendar.clone().let { it as java.util.Calendar }.apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis else 0L
        val yesterdayStart = if (query.yesterdayOnly) calendar.clone().let { it as java.util.Calendar }.apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            add(java.util.Calendar.DAY_OF_YEAR, -1)
        }.timeInMillis else 0L
        val since = if (query.yesterdayOnly) yesterdayStart else todayStart
        val endBefore = if (query.yesterdayOnly) todayStart else 0L
        val showAll = Regex("\\b(all|history|every)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val effectiveUnreadOnly = if (showAll) false else (query.unreadOnly || true)
        val selectedRows = when {
            query.notificationId != null -> listOfNotNull(db.dao().notificationById(query.notificationId))
            query.fromApp != null && targetPackage != null -> db.dao().notificationsFromPackageFiltered(targetPackage, since, effectiveUnreadOnly)
            query.fromApp != null -> emptyList()
            category != null -> db.dao().notificationsByCategoryFiltered(category, since, effectiveUnreadOnly)
            !query.contact.isNullOrBlank() -> db.dao().searchNotificationsFiltered(query.contact, since, effectiveUnreadOnly)
            else -> db.dao().recentNotificationsFiltered(since, effectiveUnreadOnly)
        }
        val missedOnly = Regex("\\bmissed\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val callPackages = setOf("com.android.server.telecom", "com.android.phone", "com.android.incallui", "com.android.dialer", "com.google.android.dialer")
        val found = selectedRows.filter { row ->
            (targetPackage == null || row.packageName == targetPackage) &&
                (!missedOnly || query.category != NotificationQueryParser.Category.CALLS ||
                    Regex("missed|unanswered", RegexOption.IGNORE_CASE).containsMatchIn("${row.title} ${row.text}") || row.packageName.lowercase(Locale.ROOT) in callPackages) &&
                (query.contact.isNullOrBlank() || row.title.contains(query.contact, true) || row.text.contains(query.contact, true)) &&
                (endBefore == 0L || row.postedAt < endBefore)
        }
        val readCount = db.dao().readNotificationCount(category.orEmpty())
        val counts = db.dao().notificationCategoryCounts()
        val categoriesAvailable = counts.takeIf { it.isNotEmpty() }?.joinToString(" · ") { "${it.category} ${it.count}" } ?: "none yet"
        val appName = targetPackage?.let { PackageLabelResolver.label(context, it) }
        val empty = when {
            query.unreadOnly && category != null -> "No unread $category. You have $readCount read ones; say ‘show all ${category.lowercase()}’."
            category != null -> "No $category notifications saved yet. You have: $categoriesAvailable."
            query.fromApp != null && appName == null -> "I couldn't match ‘${query.fromApp}’ to an app with saved notifications. You have: $categoriesAvailable."
            appName != null -> "No saved notifications from $appName were found. You have: $categoriesAvailable."
            !query.contact.isNullOrBlank() -> "No saved notifications mentioning ${query.contact} were found. You have: $categoriesAvailable."
            else -> "No saved notifications yet. You have: $categoriesAvailable."
        }
        val notes = buildList {
            if (found.isEmpty()) add(empty)
            when (permission) {
                true -> Unit
                false -> add("Android's notification listener is disconnected. These results come from saved local records; check Settings → Diagnostics.")
                null -> add("Notification Access is off. I searched only saved local records; enable it in Settings to collect new notifications.")
            }
            if (!prefs.notificationLiveCaptureEnabled) add("Live capture is off; these are saved local records only.")
        }
        val note = notes.distinct().joinToString("\n\n")
        val title = when {
            category != null -> "$category notifications"
            appName != null -> "Notifications from $appName"
            !query.contact.isNullOrBlank() -> "Notifications mentioning ${query.contact}"
            else -> "Saved notifications"
        }
        val latestAt = found.maxOfOrNull { it.postedAt }
        val unreadCount = found.count { it.isUnread }
        val categoryCounts = if (category == null) counts.map { ReplyCategoryCount(it.category, it.count) }
            else found.groupingBy { it.category }.eachCount().map { ReplyCategoryCount(it.key, it.value) }.sortedByDescending { it.count }
                .ifEmpty { listOf(ReplyCategoryCount(category, 0)) }
        lastNotificationContext = NotificationFollowUpContext(query, category, found.size, latestAt, appName,
            found.map { it.id }, found.maxByOrNull { it.postedAt }?.id)

        val summaryOnly = category == null && query.contact.isNullOrBlank() && query.fromApp.isNullOrBlank() &&
            query.action in setOf(NotificationQueryParser.Action.ANY, NotificationQueryParser.Action.OPEN, NotificationQueryParser.Action.WHAT_IN)
        if (summaryOnly) return BrainReply.NotificationSummaryCard(title, category, found.size, unreadCount, latestAt, categoryCounts, note)

        val now = System.currentTimeMillis()
        // Showing results never marks them read; read state changes only on an explicit "mark … read" action.
        val shown = found
        val grouped = shown.groupBy { row ->
            if (row.category == "Music and media") "media\u0000${row.packageName}\u0000${row.title}"
            else listOf(row.packageName, row.title, row.text, row.category, row.groupName).joinToString("\u0000")
        }.values.mapNotNull { group -> group.maxByOrNull { it.postedAt }?.let { latest -> latest to group.size } }
            .sortedByDescending { it.first.postedAt }.take(12)
        val items = grouped.map { (row, repeatedCount) ->
            ReplyNotificationItem(
                id = row.id,
                packageName = row.packageName,
                title = row.title.ifBlank { PackageLabelResolver.label(context, row.packageName) },
                text = row.text,
                category = row.category,
                postedAt = row.postedAt,
                groupName = row.groupName,
                duplicateCount = repeatedCount,
                isUnread = row.isUnread
            )
        }
        return BrainReply.NotificationList(title, category, found.size, unreadCount, latestAt, categoryCounts, items, note,
            readAloudRequested = query.action == NotificationQueryParser.Action.READ)
    }

    private fun notificationDeleteBounds(query: NotificationQueryParser.Query, now: Long): Triple<Long, Long, String> {
        val today = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        val startToday = today.timeInMillis
        return when {
            query.todayOnly -> Triple(startToday, 0L, "today")
            query.yesterdayOnly -> {
                val yesterday = (today.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
                Triple(yesterday.timeInMillis, startToday, "yesterday")
            }
            query.lastMinutes != null -> Triple(now - query.lastMinutes.coerceAtLeast(1) * 60_000L, 0L, "the last ${query.lastMinutes} minutes")
            query.lastHours != null -> Triple(now - query.lastHours.coerceAtLeast(1) * 3_600_000L, 0L, "the last ${query.lastHours} hours")
            query.lastDays != null -> Triple(now - query.lastDays.coerceAtLeast(1) * 86_400_000L, 0L, "the last ${query.lastDays} days")
            query.olderThanDays != null -> Triple(0L, now - query.olderThanDays.coerceAtLeast(1) * 86_400_000L, "older than ${query.olderThanDays} days")
            else -> Triple(0L, 0L, "all saved history")
        }
    }

    private fun notificationCategoryName(category: NotificationQueryParser.Category): String = when (category) {
        NotificationQueryParser.Category.MESSAGES_SMS -> "Messages/SMS"
        NotificationQueryParser.Category.CHAT -> "Chat"
        NotificationQueryParser.Category.CALLS -> "Calls"
        NotificationQueryParser.Category.SYSTEM -> "System"
        NotificationQueryParser.Category.MUSIC_AND_MEDIA -> "Music and media"
        NotificationQueryParser.Category.SOCIAL -> "Social"
        NotificationQueryParser.Category.EMAIL -> "Email"
        NotificationQueryParser.Category.WEATHER -> "Weather"
        NotificationQueryParser.Category.SHOPPING -> "Shopping"
        NotificationQueryParser.Category.FOOD -> "Food"
        NotificationQueryParser.Category.GAMES -> "Games"
        NotificationQueryParser.Category.FINANCE -> "Finance"
    }

    private fun relativeNotificationTime(atMillis: Long): String {
        val age = (System.currentTimeMillis() - atMillis).coerceAtLeast(0L)
        val minutes = age / 60_000L
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 24 * 60 -> "${minutes / 60} hr ago"
            else -> java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(atMillis))
        }
    }

    private fun withNotificationAccessNote(result: String, access: Boolean?): String = when (access) {
        true -> result
        false -> "$result\n\nNotification Access is enabled, but Android's listener is disconnected. I did not start a rebind from this query; check Settings → Diagnostics."
        null -> "$result\n\nNotification Access is off. I searched only saved local records; enable it in Settings to collect new notifications."
    }

    /** null means Android permission is off; false means enabled but the listener is not connected yet. */
    private fun notificationPermissionStatus(): Boolean? {
        val enabled = runCatching { NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName) }
            .onFailure { CrashLog.record("NOTIFICATIONS", "listener permission query failed", it) }.getOrDefault(false)
        if (!enabled) return null
        if (NotificationAccessState.connected) return true
        return false
    }

    private fun notificationFollowUpKind(value: String): NotificationFollowUpKind? {
        val normalized = value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (normalized in setOf("read it", "read that", "read this")) return NotificationFollowUpKind.READ_IT
        if (normalized in setOf("mark that unread", "mark it unread", "mark this unread")) return NotificationFollowUpKind.MARK_THAT_UNREAD
        if (normalized in setOf("delete those", "delete them", "clear those", "clear them")) return NotificationFollowUpKind.DELETE_THOSE
        if (Regex("^reply to (him|her|them|that)( notification)?( .*)?$").matches(normalized)) return NotificationFollowUpKind.REPLY_TO_LAST
        return when (normalized) {
            "why", "why is that", "why did you say that", "explain", "explain that" -> NotificationFollowUpKind.WHY
            "more", "tell me more", "more details" -> NotificationFollowUpKind.MORE
            "details", "show details", "give me details", "full details" -> NotificationFollowUpKind.DETAILS
            "again", "repeat", "do that again", "say that again", "show that again" -> NotificationFollowUpKind.AGAIN
            else -> null
        }
    }

    private fun explainPreviousNotificationAnswer(previous: NotificationFollowUpContext): String {
        val subject = previous.category?.let { "$it notifications" }
            ?: previous.appName?.let { "notifications from $it" }
            ?: previous.query.contact?.let { "notifications mentioning $it" }
            ?: "saved notifications"
        val countText = if (previous.resultCount == 0) "I didn't find a matching saved item" else
            "I found ${previous.resultCount} matching saved item${if (previous.resultCount == 1) "" else "s"}"
        val filters = buildList {
            if (previous.query.unreadOnly) add("unread only")
            if (previous.query.todayOnly) add("today only")
            previous.query.fromApp?.takeIf(String::isNotBlank)?.let { add("from $it") }
        }
        val filterText = filters.takeIf { it.isNotEmpty() }?.joinToString(", ")?.let { " with the filter $it" }.orEmpty()
        val latestText = previous.latestAt?.let {
            " The newest matching item was saved ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(it))}."
        }.orEmpty()
        return "$countText for $subject$filterText in the notifications already saved on this phone.$latestText I didn't use Wikipedia or search the web, and notification data can't tell me why someone sent an alert."
    }

    private fun statusTitle(request: DeviceStatusProvider.Request): String = when (request) {
        DeviceStatusProvider.Request.SUMMARY -> "Device status"
        DeviceStatusProvider.Request.STORAGE -> "Storage"
        DeviceStatusProvider.Request.RAM -> "Memory"
        DeviceStatusProvider.Request.BATTERY -> "Battery"
        DeviceStatusProvider.Request.CHARGING -> "Charging"
        DeviceStatusProvider.Request.NETWORK -> "Network"
        DeviceStatusProvider.Request.VOLUME -> "Media volume"
        DeviceStatusProvider.Request.BRIGHTNESS -> "Screen brightness"
        DeviceStatusProvider.Request.PHONE_MODEL -> "Phone model"
        DeviceStatusProvider.Request.ANDROID_VERSION -> "Android version"
        DeviceStatusProvider.Request.UPTIME -> "Phone uptime"
        DeviceStatusProvider.Request.TEMPERATURE -> "Battery temperature"
        DeviceStatusProvider.Request.INSTALLED_APPS -> "Installed apps"
        DeviceStatusProvider.Request.NETWORK_OPERATOR -> "Mobile-network operator"
        DeviceStatusProvider.Request.IP_ADDRESS -> "Local network address"
        else -> "Device status"
    }

    private fun deviceStatusCard(title: String, text: String): BrainReply.DeviceStatusCard {
        val lines = text.lines().map(String::trim).filter(String::isNotBlank)
            .filterNot { it.equals("Device status", ignoreCase = true) }
        val rows = lines.map { line ->
            val pieces = line.split(':', limit = 2)
            val label = pieces.firstOrNull().orEmpty().trim().ifBlank { title }
            val value = pieces.getOrNull(1)?.trim()?.trimEnd('.') ?: line.trim().trimEnd('.')
            DeviceStatusRow(label, value, statusProgressPercent(value))
        }
        return BrainReply.DeviceStatusCard(title, rows.ifEmpty { listOf(DeviceStatusRow(title, text.trim())) })
    }

    private fun statusProgressPercent(value: String): Int? {
        Regex("(\\d{1,3})\\s*%").find(value)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it.coerceIn(0, 100) }
        val quantities = Regex("(\\d+(?:\\.\\d+)?)\\s*(B|KB|MB|GB|TB)", RegexOption.IGNORE_CASE)
            .findAll(value).take(2).mapNotNull { match ->
                val amount = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                val unit = match.groupValues[2].uppercase(Locale.ROOT)
                val scale = when (unit) { "B" -> 1.0; "KB" -> 1_000.0; "MB" -> 1_000_000.0; "GB" -> 1_000_000_000.0; else -> 1_000_000_000_000.0 }
                amount * scale
            }.toList()
        if (quantities.size >= 2 && quantities[1] > 0.0) return ((quantities[0] / quantities[1]) * 100).toInt().coerceIn(0, 100)
        val pair = Regex("(\\d+(?:\\.\\d+)?)\\s+of\\s+(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(value)
            ?: return null
        val current = pair.groupValues[1].toDoubleOrNull() ?: return null
        val maximum = pair.groupValues[2].toDoubleOrNull() ?: return null
        return if (maximum > 0.0) ((current / maximum) * 100).toInt().coerceIn(0, 100) else null
    }

    suspend fun savedNotificationCount(): Int = withContext(Dispatchers.IO) { db.dao().notificationRowCount() }
    suspend fun pruneLocalHistory(before: Long) = withContext(Dispatchers.IO) {
        db.dao().deleteNotificationsBefore(before)
        db.dao().deleteClipboardBefore(before)
    }
    suspend fun pruneActivityLog(before: Long) = withContext(Dispatchers.IO) {
        db.dao().deleteActivityEventsBefore(before)
    }
    suspend fun saveBackgroundCache(key: String, content: String) = withContext(Dispatchers.IO) {
        db.dao().putWorkerCache(WorkerCacheEntity(key, content.take(4_000)))
    }

    private fun formatNotifications(found: List<NotificationEntity>, emptyMessage: String, includeMessageBody: Boolean = false): String = if (found.isEmpty()) emptyMessage else {
        val counts = found.groupingBy { it.category }.eachCount().toList().sortedByDescending { it.second }.take(5)
            .joinToString(", ") { "${it.first}: ${it.second}" }
        "Saved notifications (local database; $counts):\n" + found.take(8).joinToString("\n") { row ->
            val sender = row.title.ifBlank { row.packageName.substringAfterLast('.') }
            val detail = NotificationPrivacyFormatter.line(row.category, sender, row.text, includeMessageBody)
            val group = row.groupName.takeIf { it.isNotBlank() && row.category == "Chat" }?.let { "$it — " }.orEmpty()
            "• $group$detail"
        }
    }

    suspend fun summarizePdf(uri: Uri, onProgress: (String) -> Unit = {}): String = withContext(Dispatchers.IO) { documents.pdf(uri, onProgress) }
    suspend fun summarizeWebUrl(url: String): String = withContext(Dispatchers.IO) { documents.web(url) }

    private fun installedCommandApps(): List<InstalledCommandApp> {
        val now = System.currentTimeMillis()
        launcherAppCache?.takeIf { now - it.first < 60_000L }?.let { return it.second }
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { info ->
                    val packageName = info.activityInfo?.packageName.orEmpty()
                    if (packageName.isBlank()) return@mapNotNull null
                    val label = try { info.loadLabel(context.packageManager).toString().trim() }
                    catch (error: Exception) { CrashLog.record("COMMAND", "launcher app label unavailable for $packageName", error); "" }
                    label.takeIf(String::isNotBlank)?.let { InstalledCommandApp(it.take(100), packageName.take(180)) }
                }
                .distinctBy { it.packageName }
                .take(300)
            launcherAppCache = now to apps
            apps
        } catch (error: Exception) {
            CrashLog.record("COMMAND", "installed launcher app list could not be read", error)
            emptyList()
        }
    }

    private fun looksLikeWebUrl(value: String) = value.startsWith("http://", true) || value.startsWith("https://", true)

    companion object {
        /** Prefixes the self-test uses to recognise replies where a real action or online lookup was skipped. */
        const val SELF_TEST_WOULD_RUN = "[Self-test] Would run:"
        /** Most rows of one kind a search reads at a time (calls, texts, notifications, notes). */
        const val SESSION_ROW_LIMIT = 5000
        const val SESSION_BLOCKED = "You're in a search session, so normal chat is paused. Tap Cancel at the top to chat normally. To narrow the search, type ‘from …’, ‘in …’, ‘today’, ‘missed’, ‘read them’ or ‘count’."
        /** Replies that mean "this was conversation", which a search session holds back. */
        private val SESSION_CHAT_REPLIES = listOf("Hi. I work from rules", "I can route clear requests")
        /** First words that belong to the session even when the router sees a command verb ("read them", "show all"). */
        private val SESSION_LEAD_WORDS = setOf("read", "show", "list", "count", "more", "next", "who", "when", "from", "by", "in", "on", "via",
            "only", "latest", "last", "first", "today", "yesterday", "clear", "reset", "any", "all", "how", "about", "missed", "received",
            "dialed", "dialled", "rejected", "incoming", "outgoing", "sms", "text", "texts", "calls", "call", "notifications", "notification")
        const val SELF_TEST_SKIPPED = "[Self-test] Skipped"

        /** alias_map category holding typed route corrections (exact normalised sentence -> route). */
        const val ROUTE_CATEGORY = "route"
        private const val CORRECTION_HINT = "\nIf this belongs somewhere else, reply ‘that's a web question’ (or data, knowledge, chat)."
        private val NOT_ANSWERED_PREFIXES = listOf(
            "I don't know how to handle that with my local rules",
            "I don't know, and Wikipedia could not provide",
            "Tell me what topic to look up"
        )
    }
}
