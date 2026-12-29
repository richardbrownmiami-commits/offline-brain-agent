package com.cue.offlinebrain.selftest

import android.content.Context
import android.os.Build
import androidx.room.Room
import com.cue.offlinebrain.BuildConfig
import com.cue.offlinebrain.data.AliasMapEntity
import com.cue.offlinebrain.data.AppSettings
import com.cue.offlinebrain.data.BrainDatabase
import com.cue.offlinebrain.data.BrainReply
import com.cue.offlinebrain.data.BrainRepository
import com.cue.offlinebrain.data.EventFtsEntity
import com.cue.offlinebrain.data.EventValueIndexer
import com.cue.offlinebrain.data.SettingsStore
import com.cue.offlinebrain.diagnostics.CrashLog
import com.cue.offlinebrain.router.RouteDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.text.DateFormat
import java.time.ZonedDateTime
import java.util.Date

/**
 * Runs every [SelfTestCases] question through the same chat brain the user talks to, but against a fresh
 * in-memory database filled with [SelfTestFixture] data. Each question gets its own fresh database, so one
 * answer (for example setting an alarm) never affects the next.
 */
class SelfTestRunner(private val context: Context, private val settings: SettingsStore) {

    data class Progress(val done: Int, val total: Int, val current: String)
    data class Outcome(val results: List<CaseResult>, val report: String, val summary: String, val file: File)

    private val testPrefs = AppSettings(showFilterLine = true, weekStart = "Monday", notificationLiveCaptureEnabled = false)

    suspend fun run(cases: List<SelfTestCase> = SelfTestCases.all, onProgress: (Progress) -> Unit = {}): Outcome = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val fixture = SelfTestFixture(ZonedDateTime.now())
        CrashLog.record("SELFTEST", "question self-test started: ${cases.size} questions")
        val results = cases.mapIndexed { index, case ->
            onProgress(Progress(index, cases.size, case.question))
            SelfTestGrader.grade(case, ask(case, fixture))
        }
        onProgress(Progress(cases.size, cases.size, ""))
        val header = SelfTestReport.Header(
            appVersion = BuildConfig.VERSION_NAME,
            commit = BuildConfig.GIT_COMMIT_HASH,
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            startedAt = DateFormat.getDateTimeInstance().format(Date(started)),
            totalMillis = System.currentTimeMillis() - started,
            nearMidnight = fixture.nearMidnight
        )
        val report = SelfTestReport.build(header, results)
        val file = reportFile(context).also { it.parentFile?.mkdirs(); it.writeText(report) }
        val summary = SelfTestReport.summary(results)
        CrashLog.record("SELFTEST", "question self-test finished: $summary")
        Outcome(results, report, summary, file)
    }

    private suspend fun ask(case: SelfTestCase, fixture: SelfTestFixture): Observation {
        val db = Room.inMemoryDatabaseBuilder(context, BrainDatabase::class.java).build()
        try {
            seed(db, fixture)
            val repo = BrainRepository(context, db, settings, sandbox = true, prefsOverride = testPrefs)
            repo.seedFaqs()
            for (turn in case.before) runCatching { withTimeout(TURN_TIMEOUT_MS) { repo.handle(turn) } }
            val before = snapshot(db)
            val start = System.nanoTime()
            val reply = try {
                withTimeout(TURN_TIMEOUT_MS) { repo.handle(case.question) }
            } catch (timeout: TimeoutCancellationException) {
                return Observation("", false, false, false, "no answer after ${TURN_TIMEOUT_MS / 1000} seconds", TURN_TIMEOUT_MS)
            }
            val millis = (System.nanoTime() - start) / 1_000_000
            val text = (reply as? BrainReply.Text)?.fullText ?: reply.plainText
            val searched = repo.lastRouteDecision is RouteDecision.Data ||
                reply is BrainReply.NotificationList || reply is BrainReply.NotificationSummaryCard ||
                reply is BrainReply.NotificationDeleteConfirmation
            val acted = snapshot(db) != before || text.contains(BrainRepository.SELF_TEST_WOULD_RUN)
            val online = text.contains(BrainRepository.SELF_TEST_SKIPPED)
            return Observation(text, searched, acted, online, null, millis)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            CrashLog.record("SELFTEST", "question ${case.id} raised ${error.javaClass.simpleName}", error)
            return Observation("", false, false, false, "${error.javaClass.simpleName}: ${error.message ?: "no message"}")
        } finally {
            runCatching { db.close() }
        }
    }

    /** Alarms and notes as they stand, to see whether a question set, changed or deleted something. */
    private suspend fun snapshot(db: BrainDatabase): String {
        val dao = db.dao()
        val alarms = dao.allAlarmsForBackup().joinToString(";") { "${it.id},${it.label},${it.triggerAt},${it.cron},${it.enabled}" }
        val notes = dao.allNotesForBackup().joinToString(";") { "${it.id},${it.text},${it.done}" }
        return "$alarms|$notes"
    }

    private suspend fun seed(db: BrainDatabase, f: SelfTestFixture) {
        val dao = db.dao()
        dao.insertAliases(f.apps.map { AliasMapEntity(alias = it.packageName, canonical = it.label, category = "app") })
        val notifications = f.notifications.mapIndexed { i, n -> n.copy(id = i + 1L) }
        dao.insertNotifications(notifications)
        notifications.forEach { n ->
            val app = f.apps.first { it.packageName == n.packageName }
            dao.upsertEventValue("events", "app", app.label, n.postedAt)
            dao.upsertEventValue("events", "app", n.packageName, n.postedAt)
            dao.upsertEventValue("events", "source", n.category, n.postedAt)
            dao.upsertEventValue("events", "sender", n.title, n.postedAt)
            dao.insertEventFts(EventFtsEntity(rowId = n.id.toInt(), data = n.text, detail = n.title))
        }
        dao.insertPhoneSms(f.sms)
        f.sms.forEach { EventValueIndexer.indexSms(dao, it) }
        dao.insertPhoneCalls(f.calls)
        f.calls.forEach { EventValueIndexer.indexCall(dao, it) }
        f.activity.forEach { event -> dao.insertActivityEvent(event); EventValueIndexer.indexActivity(dao, event) }
        dao.insertAlarms(f.alarms.mapIndexed { i, a -> a.copy(id = i + 1L) })
        dao.insertNotes(f.notes.mapIndexed { i, n -> n.copy(id = i + 1L) })
    }

    companion object {
        const val TURN_TIMEOUT_MS = 10_000L
        /** Lives next to the diagnostics log, so the existing file provider can share it. */
        fun reportFile(context: Context): File = File(File(context.applicationContext.filesDir, "diagnostics"), "question-self-test.txt")
    }
}
