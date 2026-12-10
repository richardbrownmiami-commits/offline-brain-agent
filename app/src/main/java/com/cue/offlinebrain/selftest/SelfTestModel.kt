package com.cue.offlinebrain.selftest

import java.util.Locale

/** The groups shown in the self-test report. */
enum class SelfTestGroup(val label: String) {
    CALLS("Calls"),
    SMS("Text messages (SMS)"),
    NOTIFICATIONS("Notifications"),
    MIXED("Across calls, SMS and notifications"),
    ALARMS("Alarms"),
    REMINDERS("Reminders"),
    MEMORY("Memory and notes"),
    APP_LOG("App activity log"),
    FOLLOW_UP("Follow-up questions"),
    DEVICE("Phone status"),
    CHAT("Chat and help"),
    NOT_DATA("Sentences that must NOT search your data")
}

/**
 * What a correct answer must look like. All text checks ignore upper/lower case.
 * @param all every word must appear in the answer.
 * @param anyOf for each group, at least one of its words must appear.
 * @param none none of these may appear.
 * @param searchesData true: the answer must come from the saved data; false: it must not (trick sentences).
 * @param acts true: the app must set/save/run something (alarm, reminder, note, app action).
 */
data class Expect(
    val all: List<String> = emptyList(),
    val anyOf: List<List<String>> = emptyList(),
    val none: List<String> = emptyList(),
    val searchesData: Boolean? = null,
    val acts: Boolean? = null
)

/**
 * One question in the self-test.
 * @param before earlier chat turns sent first in the same conversation (for follow-ups and "remember ..." then "what ...").
 * @param fixArea short plain-language name of the part that needs work when this fails; the report groups failures by it.
 */
data class SelfTestCase(
    val id: String,
    val group: SelfTestGroup,
    val question: String,
    val expect: Expect,
    val fixArea: String,
    val before: List<String> = emptyList()
)

/** What the app actually did for one question. */
data class Observation(
    val answer: String,
    val searchedData: Boolean,
    val acted: Boolean,
    val wentOnline: Boolean,
    val error: String? = null,
    val millis: Long = 0
)

enum class Verdict(val label: String) {
    PASS("Correct"),
    WRONG("Wrong answer"),
    NOT_UNDERSTOOD("Not understood"),
    CRASH("Crashed")
}

data class CaseResult(
    val case: SelfTestCase,
    val observation: Observation,
    val verdict: Verdict,
    val reasons: List<String>
) {
    val slow: Boolean get() = observation.millis > SelfTestGrader.SLOW_MILLIS
}

object SelfTestGrader {
    const val SLOW_MILLIS = 1_500L

    /** Replies that mean the app did not understand the request at all. */
    val NOT_UNDERSTOOD_MARKERS = listOf(
        "I don't know how to handle that",
        "I couldn't build a safe query",
        "I couldn't safely understand",
        "Type a request and I'll try",
        "Tell me what topic to look up",
        "Tell me what person or topic to look up",
        "I don't know, and Wikipedia",
        "That taught phrase is not connected"
    )

    fun grade(case: SelfTestCase, obs: Observation): CaseResult {
        if (obs.error != null) return CaseResult(case, obs, Verdict.CRASH, listOf("The app hit an error: ${obs.error}"))
        val text = obs.answer
        val lower = text.lowercase(Locale.ROOT)
        val e = case.expect
        val reasons = mutableListOf<String>()

        if (e.searchesData == false && obs.searchedData) reasons += "It searched your data, but this sentence is not a question about your data."
        if (e.searchesData == true && !obs.searchedData) {
            reasons += if (obs.wentOnline) "It tried an online lookup instead of searching your phone data." else "It did not search your phone data."
        }
        if (e.acts == true && !obs.acted) reasons += "It did not set, save or run anything."
        if (e.acts == false && obs.acted) reasons += "It set, saved or ran something, but it should only answer."

        val missing = e.all.filter { it.lowercase(Locale.ROOT) !in lower }
        if (missing.isNotEmpty()) reasons += "Missing from the answer: ${missing.joinToString(", ") { "“$it”" }}."
        e.anyOf.forEach { group ->
            if (group.none { it.lowercase(Locale.ROOT) in lower }) reasons += "Should mention one of: ${group.joinToString(" / ") { "“$it”" }}."
        }
        val unwanted = e.none.filter { it.lowercase(Locale.ROOT) in lower }
        if (unwanted.isNotEmpty()) reasons += "Should not include: ${unwanted.joinToString(", ") { "“$it”" }}."

        if (reasons.isEmpty()) return CaseResult(case, obs, Verdict.PASS, emptyList())
        val notUnderstood = NOT_UNDERSTOOD_MARKERS.any { text.contains(it, ignoreCase = true) }
        return CaseResult(case, obs, if (notUnderstood && e.searchesData != false) Verdict.NOT_UNDERSTOOD else Verdict.WRONG, reasons)
    }
}
