package com.cue.offlinebrain.selftest

import java.util.Locale

/** Builds the plain-text report shown on the Diagnostics screen and shared as a file. */
object SelfTestReport {
    data class Header(
        val appVersion: String,
        val commit: String,
        val device: String,
        val android: String,
        val startedAt: String,
        val totalMillis: Long,
        val nearMidnight: Boolean
    )

    fun percent(part: Int, whole: Int): String = if (whole == 0) "0%" else "${(part * 100.0 / whole).let { Math.round(it) }}%"

    /** One-line summary for the screen. */
    fun summary(results: List<CaseResult>): String {
        val passed = results.count { it.verdict == Verdict.PASS }
        return "$passed of ${results.size} questions answered correctly (${percent(passed, results.size)})."
    }

    fun build(header: Header, results: List<CaseResult>): String = buildString {
        val passed = results.count { it.verdict == Verdict.PASS }
        appendLine("OFFLINE BRAIN AGENT · QUESTION SELF-TEST REPORT")
        appendLine("App ${header.appVersion} · commit ${header.commit}")
        appendLine("Phone: ${header.device} · Android ${header.android}")
        appendLine("Run at: ${header.startedAt} · took ${header.totalMillis / 1000.0} s")
        appendLine()
        appendLine("The app asked itself ${results.size} questions about made-up phone data (calls, texts, notifications,")
        appendLine("alarms, reminders, notes and the app log) kept in a temporary database. Your real data was not")
        appendLine("read or changed, no alarm was set on the phone, no app was opened and nothing went online.")
        if (header.nearMidnight) {
            appendLine()
            appendLine("NOTE: this run started within 30 minutes of midnight, so 'today' held only a few minutes of data.")
            appendLine("Run it again later in the day for the most reliable result.")
        }
        appendLine()
        appendLine("OVERALL: ${summary(results)}")
        Verdict.values().filter { it != Verdict.PASS }.forEach { v ->
            val n = results.count { it.verdict == v }
            if (n > 0) appendLine("  ${v.label}: $n")
        }
        val slow = results.filter { it.slow }
        if (slow.isNotEmpty()) appendLine("  Slow (over ${SelfTestGrader.SLOW_MILLIS / 1000.0} s): ${slow.size}")
        val avg = if (results.isEmpty()) 0 else results.sumOf { it.observation.millis } / results.size
        appendLine("  Average answer time: $avg ms")
        appendLine()

        appendLine("SCORE BY TYPE OF QUESTION")
        SelfTestGroup.values().forEach { g ->
            val inGroup = results.filter { it.case.group == g }
            if (inGroup.isNotEmpty()) {
                val ok = inGroup.count { it.verdict == Verdict.PASS }
                appendLine(String.format(Locale.ROOT, "  %-44s %3d / %-3d %5s", g.label, ok, inGroup.size, percent(ok, inGroup.size)))
            }
        }
        appendLine()

        val failures = results.filter { it.verdict != Verdict.PASS }
        if (failures.isEmpty()) {
            appendLine("Every question was answered correctly.")
        } else {
            appendLine("WHAT NEEDS FIXING (most failures first)")
            failures.groupBy { it.case.fixArea }.entries.sortedByDescending { it.value.size }.forEachIndexed { i, (area, items) ->
                appendLine("  ${i + 1}. $area: ${items.size} question(s)")
            }
            appendLine()
            appendLine("DETAILS OF EACH FAILED QUESTION")
            failures.groupBy { it.case.fixArea }.entries.sortedByDescending { it.value.size }.forEach { (area, items) ->
                appendLine()
                appendLine("== $area ==")
                items.forEach { r ->
                    appendLine("[${r.case.id}] ${r.verdict.label.uppercase(Locale.ROOT)} · ${r.case.group.label}")
                    if (r.case.before.isNotEmpty()) appendLine("  Asked first: ${r.case.before.joinToString(" → ") { "“$it”" }}")
                    appendLine("  Question: “${r.case.question}”")
                    appendLine("  App answered: ${oneLine(r.observation.answer)}")
                    r.reasons.forEach { appendLine("  Why wrong: $it") }
                    if (r.slow) appendLine("  Slow: ${r.observation.millis} ms")
                }
            }
        }
        if (slow.isNotEmpty()) {
            appendLine()
            appendLine("SLOW ANSWERS")
            slow.sortedByDescending { it.observation.millis }.forEach { appendLine("  ${it.observation.millis} ms · “${it.case.question}”") }
        }
        appendLine()
        appendLine("QUESTIONS ANSWERED CORRECTLY")
        results.filter { it.verdict == Verdict.PASS }.forEach { appendLine("  ✓ [${it.case.id}] “${it.case.question}” (${it.observation.millis} ms)") }
    }

    private fun oneLine(text: String): String {
        val flat = text.replace(Regex("\\s*\\n\\s*"), " | ").trim()
        return if (flat.length > 300) flat.take(300) + "…" else flat.ifBlank { "(empty)" }
    }
}
