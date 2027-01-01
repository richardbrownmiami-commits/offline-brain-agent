package com.cue.offlinebrain.session

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The kinds of saved data a search session can look at. */
enum class SessionType(val label: String) {
    NOTIFICATIONS("Notifications"), SMS("SMS"), CALLS("Calls"), ALARMS("Alarms"), REMINDERS("Reminders"), NOTES("Notes")
}

enum class CallKind(val label: String) { MISSED("Missed"), RECEIVED("Received"), DIALED("Dialed"), REJECTED("Rejected") }

enum class SmsGroup(val label: String) { FINANCIAL("Financial"), PROMOTION("Promotion"), OTP("OTP"), CONTACTS("Contacts"), OTHER("Other") }

/** What the answer should show. */
enum class ShowMode { SUMMARY, LIST, READ, COUNT, WHO, WHEN, LATEST, FIRST }

data class TimeWindow(val from: Long, val to: Long, val label: String) {
    companion object {
        const val HOUR = 3_600_000L
        fun lastHours(now: Long, hours: Long, label: String = "last $hours h") = TimeWindow(now - hours * HOUR, now, label)
        fun all(now: Long) = TimeWindow(0L, Long.MAX_VALUE, "all saved history")
        /** Today from midnight until now. */
        fun today(now: Long, zone: ZoneId): TimeWindow {
            val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return TimeWindow(day.atStartOfDay(zone).toInstant().toEpochMilli(), now, "today")
        }
        fun yesterday(now: Long, zone: ZoneId): TimeWindow {
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return dayWindow(today.minusDays(1), zone, "yesterday")
        }
        fun dayWindow(day: LocalDate, zone: ZoneId, label: String) =
            TimeWindow(day.atStartOfDay(zone).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1, label)
    }
}

/** One saved row of any type, in one shape. */
data class SessionItem(
    val type: SessionType,
    val time: Long,
    val who: String,
    val app: String,
    val text: String,
    val callKind: CallKind? = null,
    val smsGroup: SmsGroup? = null,
    val durationSec: Long? = null
)

/** The filters of the open search. Empty types = every type. Null time = no time limit (all saved history). */
data class SessionFilters(
    val types: Set<SessionType> = emptySet(),
    val sender: String? = null,
    val app: String? = null,
    val callKind: CallKind? = null,
    val smsGroup: SmsGroup? = null,
    val words: List<String> = emptyList(),
    val time: TimeWindow? = null,
    val show: ShowMode = ShowMode.SUMMARY,
    val page: Int = 0
) {
    fun describe(defaultLabel: String): String = buildList {
        add(if (types.isEmpty()) "all data" else types.joinToString(" + ") { it.label.lowercase(Locale.ROOT) })
        callKind?.let { add(it.label.lowercase(Locale.ROOT)) }
        smsGroup?.let { add(it.label.lowercase(Locale.ROOT)) }
        sender?.let { add("from $it") }
        app?.let { add("in $it") }
        if (words.isNotEmpty()) add("about ‘${words.joinToString(" ")}’")
        add(time?.label ?: defaultLabel)
    }.joinToString(" · ")
}

/** Where saved rows come from. The app reads the encrypted database; tests use a fake. */
interface SessionData {
    suspend fun items(type: SessionType, from: Long, to: Long): List<SessionItem>
    /** Most rows [items] returns for one type; reaching it means there may be more saved. */
    val rowLimit: Int get() = Int.MAX_VALUE
    /** The true number of saved rows of [type] in the time, or null when unknown. */
    suspend fun total(type: SessionType, from: Long, to: Long): Int? = null
    /** A plain reason when [type] has nothing in [window], such as "Notification access is off". Null: no reason known. */
    suspend fun emptyReason(type: SessionType, window: TimeWindow): String? = null
}

/**
 * Fixed word lists for a search session. No AI: every word below is written here, and only these words
 * change the search. The lists only run while a session is open (or for a message that opens one).
 */
object SessionWords {
    val TYPE_WORDS: Map<String, SessionType> = buildMap {
        listOf("notification", "notifications", "notif", "notifs", "alerts").forEach { put(it, SessionType.NOTIFICATIONS) }
        listOf("sms", "smses", "text", "texts", "texted").forEach { put(it, SessionType.SMS) }
        listOf("call", "calls", "called", "calllog", "rang").forEach { put(it, SessionType.CALLS) }
        listOf("alarm", "alarms").forEach { put(it, SessionType.ALARMS) }
        listOf("reminder", "reminders").forEach { put(it, SessionType.REMINDERS) }
        listOf("note", "notes", "memory", "memories").forEach { put(it, SessionType.NOTES) }
    }
    val CALL_WORDS: Map<String, CallKind> = buildMap {
        listOf("missed", "unanswered").forEach { put(it, CallKind.MISSED) }
        listOf("received", "incoming", "answered").forEach { put(it, CallKind.RECEIVED) }
        listOf("dialed", "dialled", "outgoing").forEach { put(it, CallKind.DIALED) }
        listOf("rejected", "declined", "blocked", "cut").forEach { put(it, CallKind.REJECTED) }
    }
    val SMS_GROUP_WORDS: Map<String, SmsGroup> = buildMap {
        listOf("bank", "banks", "banking", "financial", "finance", "transaction", "transactions", "payment", "payments", "debit", "credit").forEach { put(it, SmsGroup.FINANCIAL) }
        listOf("promotion", "promotions", "promotional", "promo", "promos", "offer", "offers", "ads", "marketing").forEach { put(it, SmsGroup.PROMOTION) }
        listOf("otp", "otps").forEach { put(it, SmsGroup.OTP) }
        listOf("contact", "contacts", "personal").forEach { put(it, SmsGroup.CONTACTS) }
    }
    val SHOW_WORDS: Map<String, ShowMode> = mapOf(
        "read" to ShowMode.READ, "full" to ShowMode.READ, "open" to ShowMode.READ,
        "count" to ShowMode.COUNT, "total" to ShowMode.COUNT,
        "who" to ShowMode.WHO, "whom" to ShowMode.WHO,
        "when" to ShowMode.WHEN,
        "latest" to ShowMode.LATEST, "newest" to ShowMode.LATEST, "recent" to ShowMode.LATEST,
        "first" to ShowMode.FIRST, "oldest" to ShowMode.FIRST, "earliest" to ShowMode.FIRST,
        "list" to ShowMode.LIST,
        "summary" to ShowMode.SUMMARY, "summarise" to ShowMode.SUMMARY, "summarize" to ShowMode.SUMMARY
    )
    /** Words that carry no filter on their own. */
    val FILLER = setOf(
        "check", "show", "tell", "me", "my", "the", "a", "an", "any", "all", "of", "for", "is", "are", "was", "were",
        "i", "did", "do", "does", "have", "has", "had", "got", "get", "there", "it", "them", "those", "these", "that",
        "this", "and", "or", "to", "please", "only", "just", "also", "now", "new", "message", "messages", "msg", "msgs",
        "what", "which", "one", "ones", "s", "again", "too", "with", "at", "items", "data", "everything"
    )
    val PREPOSITIONS_WHO = setOf("from", "by", "sender", "of")
    val PREPOSITIONS_APP = setOf("in", "on", "via", "app")
    val PREPOSITIONS_WORD = setOf("about", "containing", "contains", "word", "mentioning", "saying")
}

/** Result of reading one message inside a session. */
data class SessionUpdate(val filters: SessionFilters, val recognized: Boolean, val unknown: List<String>)

object SessionParser {
    private val NUMBER_WORDS = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "ten" to 10, "twelve" to 12)

    fun normalize(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}\\s']"), " ").replace("'s ", " ").replace(Regex("\\s+"), " ").trim()

    /**
     * Applies [text] to [current]. A message that opens a session starts from empty filters; a follow-up keeps the
     * old ones: a word for the same thing replaces it, a word for something new adds to it.
     */
    fun apply(
        text: String,
        current: SessionFilters,
        now: Long,
        zone: ZoneId,
        knownNames: List<String>,
        knownApps: List<String>
    ): SessionUpdate {
        var f = current.copy(page = 0)
        var recognized = false
        val unknown = mutableListOf<String>()
        var s = " " + normalize(text) + " "

        // Paging and resets first.
        if (Regex(" (more|next) ").containsMatchIn(s) && s.trim().split(' ').size <= 3) {
            return SessionUpdate(current.copy(page = current.page + 1), true, emptyList())
        }
        fun cut(r: Regex, block: (MatchResult) -> Unit) {
            r.findAll(s).toList().forEach(block)
            s = r.replace(s, " ")
        }
        cut(Regex(" (clear|reset) (filters?|all|search) | start over ")) { f = SessionFilters(types = f.types); recognized = true }
        cut(Regex(" (any|all) apps? ")) { f = f.copy(app = null); recognized = true }
        cut(Regex(" (anyone|anybody|everyone|everybody|any sender|all senders) ")) { f = f.copy(sender = null); recognized = true }
        cut(Regex(" (any ?time|all ?time|all history|ever) ")) { f = f.copy(time = TimeWindow.all(now)); recognized = true }
        cut(Regex(" (all types|all data|everything) ")) { f = f.copy(types = emptySet(), callKind = null, smsGroup = null); recognized = true }

        // Calendar dates first: "22 dec", "27 feb 2025", "february", "from 22 dec till now", "from 22 dec to 28 feb".
        DatePhrases.find(s, now, zone)?.let { found -> f = f.copy(time = found.window); s = found.rest; recognized = true }

        // Time.
        cut(Regex(" (?:in the |in )?(?:last|past) (\\d+|one|two|three|four|five|six|seven|ten|twelve)? ?(hours?|hrs?|h|minutes?|mins?|days?|weeks?) ")) { m ->
            val n = m.groupValues[1].let { it.toLongOrNull() ?: NUMBER_WORDS[it]?.toLong() ?: 1L }
            val unit = m.groupValues[2]
            f = f.copy(time = when {
                unit.startsWith("h") -> TimeWindow.lastHours(now, n, "last $n h")
                unit.startsWith("m") -> TimeWindow(now - n * 60_000L, now, "last $n min")
                unit.startsWith("d") -> TimeWindow.lastHours(now, n * 24, "last ${n * 24} h")
                else -> TimeWindow.lastHours(now, n * 24 * 7, "last $n week${if (n == 1L) "" else "s"}")
            }); recognized = true
        }
        cut(Regex(" today ")) { f = f.copy(time = TimeWindow.today(now, zone)); recognized = true }
        cut(Regex(" (day before yesterday|the day before yesterday) ")) {
            val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(2)
            f = f.copy(time = TimeWindow.dayWindow(day, zone, "day before yesterday")); recognized = true
        }
        cut(Regex(" yesterday ")) { f = f.copy(time = TimeWindow.yesterday(now, zone)); recognized = true }
        cut(Regex(" this week ")) { f = f.copy(time = TimeWindow.lastHours(now, 24 * 7, "last 7 days")); recognized = true }
        cut(Regex(" this morning ")) {
            val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            f = f.copy(time = TimeWindow(day.atTime(5, 0).atZone(zone).toInstant().toEpochMilli(), day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), "this morning")); recognized = true
        }
        cut(Regex(" (tonight|this evening) ")) {
            val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            f = f.copy(time = TimeWindow(day.atTime(18, 0).atZone(zone).toInstant().toEpochMilli(), now, "this evening")); recognized = true
        }
        cut(Regex(" how (many|much) ")) { f = f.copy(show = ShowMode.COUNT); recognized = true }
        cut(Regex(" (last one|last time|the last|last) ")) { f = f.copy(show = ShowMode.LATEST); recognized = true }
        cut(Regex(" (show|read) (the )?(messages?|text|body|bodies) ")) { f = f.copy(show = ShowMode.READ); recognized = true }
        cut(Regex(" (show|list) all ")) { f = f.copy(show = ShowMode.LIST); recognized = true }

        val words = s.trim().split(' ').filter { it.isNotBlank() }
        val before = f
        var i = 0
        var newTypes: MutableSet<SessionType>? = null
        fun addType(t: SessionType) { if (newTypes == null) newTypes = mutableSetOf(); newTypes!!.add(t) }
        while (i < words.size) {
            val w = words[i]
            when {
                w in SessionWords.TYPE_WORDS -> { addType(SessionWords.TYPE_WORDS.getValue(w)); recognized = true }
                w in SessionWords.CALL_WORDS -> { f = f.copy(callKind = SessionWords.CALL_WORDS.getValue(w)); recognized = true }
                w in SessionWords.SMS_GROUP_WORDS -> { f = f.copy(smsGroup = SessionWords.SMS_GROUP_WORDS.getValue(w)); recognized = true }
                w in SessionWords.SHOW_WORDS -> { f = f.copy(show = SessionWords.SHOW_WORDS.getValue(w)); recognized = true }
                w in SessionWords.PREPOSITIONS_WHO || w in SessionWords.PREPOSITIONS_APP || w in SessionWords.PREPOSITIONS_WORD -> {
                    val phrase = takePhrase(words, i + 1)
                    if (phrase.isEmpty()) { i++; continue }
                    val value = phrase.joinToString(" ")
                    val app = bestMatch(value, knownApps)
                    val name = bestMatch(value, knownNames)
                    when {
                        w in SessionWords.PREPOSITIONS_WORD -> f = f.copy(words = (f.words + value).distinct())
                        // "from bank", "from banks": a kind of sender, not a person's name.
                        w in SessionWords.PREPOSITIONS_WHO && phrase.size == 1 && phrase[0] in SessionWords.SMS_GROUP_WORDS &&
                            knownNames.none { it.equals(phrase[0], true) } -> f = f.copy(smsGroup = SessionWords.SMS_GROUP_WORDS.getValue(phrase[0]), sender = null)
                        w in SessionWords.PREPOSITIONS_APP && w != "app" && phrase.size == 1 && phrase[0] in SessionWords.TYPE_WORDS -> addType(SessionWords.TYPE_WORDS.getValue(phrase[0]))
                        w in SessionWords.PREPOSITIONS_APP || (app != null && name == null) -> f = f.copy(app = app ?: value)
                        // "from dad" after "from bank": the new sender replaces the old kind of sender.
                        else -> f = f.copy(sender = name ?: value, smsGroup = if (w in SessionWords.PREPOSITIONS_WHO && f.smsGroup == before.smsGroup) null else f.smsGroup)
                    }
                    recognized = true
                    i += 1 + phrase.size
                    continue
                }
                w == "to" && i + 1 < words.size && f.callKind == CallKind.DIALED -> {
                    val phrase = takePhrase(words, i + 1)
                    if (phrase.isNotEmpty()) { f = f.copy(sender = bestMatch(phrase.joinToString(" "), knownNames) ?: phrase.joinToString(" ")); recognized = true; i += 1 + phrase.size; continue }
                }
                w in SessionWords.FILLER -> Unit
                else -> {
                    // A bare saved app or contact name: "whatsapp", "rahul".
                    val app = bestMatch(w, knownApps, exactOnly = true)
                    val name = bestMatch(w, knownNames, exactOnly = w.length < 5)
                    when {
                        app != null -> { f = f.copy(app = app); recognized = true }
                        name != null -> { f = f.copy(sender = name); recognized = true }
                        else -> unknown += w
                    }
                }
            }
            i++
        }
        newTypes?.let { nt ->
            // Switching to another kind of data drops the old person / app / group filters,
            // unless this same message typed them ("notifications from dad" keeps "dad").
            if (current.types.isNotEmpty() && nt != current.types) {
                f = f.copy(
                    sender = if (f.sender != before.sender) f.sender else null,
                    app = if (f.app != before.app) f.app else null,
                    callKind = if (f.callKind != before.callKind) f.callKind else null,
                    smsGroup = if (f.smsGroup != before.smsGroup) f.smsGroup else null,
                    words = if (f.words != before.words) f.words else emptyList()
                )
            }
            f = f.copy(types = nt)
        }
        // A call word means calls; an SMS group word with no type means SMS.
        if (f.callKind != null && f.types.isNotEmpty() && SessionType.CALLS !in f.types && newTypes != null) f = f.copy(callKind = null)
        if (f.callKind != null && f.types.isEmpty()) f = f.copy(types = setOf(SessionType.CALLS))
        if (f.smsGroup != null && f.types.isEmpty()) f = f.copy(types = setOf(SessionType.SMS))
        return SessionUpdate(f, recognized, unknown)
    }

    private fun takePhrase(words: List<String>, from: Int): List<String> {
        val out = mutableListOf<String>()
        var j = from
        while (j < words.size && out.size < 3) {
            val w = words[j]
            if (w in SessionWords.FILLER && out.isEmpty() && w in setOf("the", "my", "a")) { j++; continue }
            if (w in SessionWords.TYPE_WORDS || w in SessionWords.CALL_WORDS || w in SessionWords.SHOW_WORDS ||
                w in SessionWords.PREPOSITIONS_WHO || w in SessionWords.PREPOSITIONS_APP || w in SessionWords.PREPOSITIONS_WORD ||
                w in SessionWords.FILLER || (w in SessionWords.SMS_GROUP_WORDS && out.isNotEmpty())) break
            out += w
            j++
        }
        return out
    }

    /** Exact (case-insensitive) beats a saved name that contains it, which beats a 1–2 letter typo. */
    fun bestMatch(value: String, candidates: List<String>, exactOnly: Boolean = false): String? {
        val v = value.lowercase(Locale.ROOT).trim()
        if (v.length < 2) return null
        candidates.firstOrNull { it.lowercase(Locale.ROOT) == v }?.let { return it }
        if (exactOnly) return null
        candidates.firstOrNull { c -> c.lowercase(Locale.ROOT).split(' ').any { it == v } }?.let { return it }
        if (v.length >= 4) candidates.firstOrNull { c -> c.lowercase(Locale.ROOT).split(' ').any { typo(it, v) } }?.let { return it }
        // "papa" finds a contact saved as "Dad", "mummy" finds "Mom" (English and Hinglish family words).
        RELATIONS.firstOrNull { v in it }?.let { group ->
            candidates.firstOrNull { c -> c.lowercase(Locale.ROOT).split(' ').any { it in group } }?.let { return it }
        }
        return null
    }

    private val RELATIONS = listOf(
        setOf("dad", "daddy", "papa", "pappa", "father", "pitaji", "abbu", "baba"),
        setOf("mom", "mommy", "mum", "mummy", "mumma", "mummi", "mother", "maa", "mama", "ammi"),
        setOf("brother", "bro", "bhai", "bhaiya", "bhaiyya"),
        setOf("sister", "sis", "didi", "behen"),
        setOf("wife", "biwi", "patni"),
        setOf("husband", "pati")
    )

    private fun typo(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        val max = if (minOf(a.length, b.length) < 6) 1 else 2
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) { val t = dp[j]; dp[j] = if (a[i - 1] == b[j - 1]) prev else 1 + minOf(prev, dp[j], dp[j - 1]); prev = t }
        }
        return dp[b.length] <= max
    }
}

/** Sorts SMS into groups by fixed word lists. A few may land in the wrong group. */
object SmsGrouper {
    private val OTP = Regex("\\b(otp|one[ -]?time password|verification code|security code|login code)\\b|\\bcode (is )?\\d{4,8}\\b|\\b\\d{4,8} is your\\b", RegexOption.IGNORE_CASE)
    private val FINANCIAL = Regex("\\b(debited|credited|a/c|acct|account|upi|txn|transaction|balance|bank|emi|loan|card ending|neft|imps|rtgs|rs\\.?|inr|withdrawn|spent|paid)\\b|₹", RegexOption.IGNORE_CASE)
    private val PROMO = Regex("\\b(offer|offers|sale|discount|cashback|deal|deals|coupon|voucher|win|free|limited time|shop now|subscribe|recharge now|% off|off on|hurry|exclusive)\\b", RegexOption.IGNORE_CASE)
    private val BANK_SENDER = Regex("(BK|BNK|BANK|HDFC|ICICI|SBI|AXIS|KOTAK|PAYTM|PHONEPE|GPAY)", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("^\\+?[0-9 ()-]{7,}$")
    /** Loan / card sales messages from banks: ads, not money moving. */
    private val SALES = Regex("\\b(pre-?approved|claim (your|now)|apply now|apply today|eligible for|get up to|avail (now|your)|instant (personal )?loan|loan offer|limit upgrade|click here|t&c apply|tnc apply|lowest (emi|interest|rate))\\b", RegexOption.IGNORE_CASE)
    /** Words that mean money really moved or a balance changed. */
    private val MONEY_MOVED = Regex("\\b(debited|credited|sent|received|withdrawn|spent|paid|txn|transaction|refund(ed)?|avl bal|available balance|upi ref|ref no)\\b", RegexOption.IGNORE_CASE)

    fun group(address: String, name: String, body: String): SmsGroup = when {
        OTP.containsMatchIn(body) -> SmsGroup.OTP
        SALES.containsMatchIn(body) && !MONEY_MOVED.containsMatchIn(body) -> SmsGroup.PROMOTION
        FINANCIAL.containsMatchIn(body) || (!PHONE.matches(address) && BANK_SENDER.containsMatchIn(address)) -> SmsGroup.FINANCIAL
        PROMO.containsMatchIn(body) -> SmsGroup.PROMOTION
        name.isNotBlank() || PHONE.matches(address) -> SmsGroup.CONTACTS
        else -> SmsGroup.OTHER
    }
}

/** A search answer: [text] is the real answer shown in the bubble; [info] sits behind the ⓘ button. */
data class SessionAnswer(val text: String, val info: String, val items: List<SessionItem> = emptyList()) {
    val combined: String get() = if (info.isBlank()) text else "$text\n\n$info"
}

/** Runs the open search and writes the answer. */
class SessionEngine(private val data: SessionData, private val zone: ZoneId = ZoneId.systemDefault()) {
    /** Wording for the next answer (English or Hinglish, varied). [Phrasing.FIXED] keeps the first English wording. */
    @Volatile var phrasing: com.cue.offlinebrain.lang.Phrasing = com.cue.offlinebrain.lang.Phrasing.FIXED
    companion object {
        const val PAGE = 10
        const val EXAMPLES = 5
        val HINTS = "Type to narrow it: ‘from <name>’, ‘in <app>’, ‘today’, ‘22 dec’, ‘from 1 dec till now’, ‘missed’, ‘bank’, ‘read them’, ‘count’, ‘more’. Tap Cancel at the top to end the search."
        private val OTP_DIGITS = Regex("\\b\\d{4,8}\\b")
        private val SENDER_CODE = Regex("^[A-Z]{2}-([A-Z0-9]{3,9})(-[A-Z])?$")

        /** "2000" → "2,000". */
        fun num(n: Int): String = String.format(Locale.ENGLISH, "%,d", n)

        /** Sentence opening for a time window: "Today", "Yesterday", "On 22 Dec 2026", "In the last 5 h". */
        fun period(w: TimeWindow): String {
            val l = w.label
            return when {
                l == "all saved history" -> ""
                l.startsWith("today") -> "Today"
                l == "yesterday" -> "Yesterday"
                l == "day before yesterday" -> "The day before yesterday"
                l.startsWith("last ") -> "In the $l"
                l.startsWith("this ") -> "This " + l.removePrefix("this ")
                l.contains(" – ") -> "From " + l.replace(" – ", " to ")
                l.firstOrNull()?.isDigit() == true -> "On $l"
                else -> "In $l"
            }
        }

        fun noun(type: SessionType, n: Int, callKind: CallKind? = null, smsGroup: SmsGroup? = null): String {
            val one = n == 1
            return when (type) {
                SessionType.NOTIFICATIONS -> if (one) "notification" else "notifications"
                SessionType.SMS -> (when (smsGroup) {
                    SmsGroup.FINANCIAL -> "bank/payment "
                    SmsGroup.PROMOTION -> "ad/offer "
                    SmsGroup.OTP -> "OTP "
                    SmsGroup.CONTACTS -> "personal "
                    SmsGroup.OTHER -> "other "
                    null -> ""
                }) + if (one) "text" else "texts"
                SessionType.CALLS -> (callKind?.let { (if (it == CallKind.DIALED) "outgoing" else it.label.lowercase(Locale.ROOT)) + " " } ?: "") + if (one) "call" else "calls"
                SessionType.ALARMS -> if (one) "alarm" else "alarms"
                SessionType.REMINDERS -> if (one) "reminder" else "reminders"
                SessionType.NOTES -> if (one) "note" else "notes"
            }
        }

        fun groupPhrase(group: SmsGroup, n: Int): String = when (group) {
            SmsGroup.FINANCIAL -> "${num(n)} from banks or payments"
            SmsGroup.PROMOTION -> "${num(n)} ${if (n == 1) "ad or offer" else "ads or offers"}"
            SmsGroup.OTP -> "${num(n)} OTP ${if (n == 1) "code" else "codes"}"
            SmsGroup.CONTACTS -> "${num(n)} from people"
            SmsGroup.OTHER -> "${num(n)} other"
        }

        fun callPhrase(kind: CallKind?, n: Int): String = "${num(n)} " + when (kind) {
            CallKind.MISSED -> "missed"; CallKind.RECEIVED -> "received"; CallKind.DIALED -> "outgoing"; CallKind.REJECTED -> "rejected"; null -> "other"
        }

        /** "a, b and c". */
        fun joinAnd(parts: List<String>): String = when (parts.size) {
            0 -> ""; 1 -> parts[0]; else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        }

        /** A readable sender: "AD-HDFCBN-P" → "HDFCBN"; a blank name → "Unknown number". */
        fun readableWho(item: SessionItem): String {
            val w = item.who.trim()
            if (w.isBlank()) return if (item.type == SessionType.CALLS || item.type == SessionType.SMS) "Unknown number" else ""
            SENDER_CODE.matchEntire(w)?.let { return it.groupValues[1] }
            return w
        }
    }

    private fun maskOtp(item: SessionItem, text: String): String =
        if (item.smsGroup == SmsGroup.OTP || Regex("\\b(otp|code)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) OTP_DIGITS.replace(text) { "•".repeat(it.value.length) } else text

    private fun timeText(ms: Long): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val today = Instant.now().atZone(zone).toLocalDate()
        val clock = t.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
        return when (t.toLocalDate()) {
            today -> "today $clock"
            today.minusDays(1) -> "yesterday $clock"
            else -> if (t.year == today.year) t.format(DateTimeFormatter.ofPattern("d MMM h:mm a", Locale.ENGLISH))
                else t.format(DateTimeFormatter.ofPattern("d MMM yyyy h:mm a", Locale.ENGLISH))
        }
    }

    private fun matches(f: SessionFilters, item: SessionItem): Boolean =
        (f.callKind == null || item.type != SessionType.CALLS || item.callKind == f.callKind) &&
            (f.smsGroup == null || item.type != SessionType.SMS || item.smsGroup == f.smsGroup) &&
            (f.sender == null || item.who.contains(f.sender, true) || (item.type == SessionType.NOTIFICATIONS && item.text.contains(f.sender, true))) &&
            (f.app == null || item.app.contains(f.app, true)) &&
            f.words.all { w -> item.text.contains(w, true) || item.who.contains(w, true) }

    /** True when a filter that the database can't apply (person, app, group, words) narrows rows of [type]. */
    private fun narrowed(f: SessionFilters, type: SessionType): Boolean =
        f.sender != null || f.app != null || f.words.isNotEmpty() ||
            (type == SessionType.CALLS && f.callKind != null) || (type == SessionType.SMS && f.smsGroup != null)

    private class Fetched(val items: List<SessionItem>, val capped: Set<SessionType>)

    private suspend fun fetchAll(f: SessionFilters, window: TimeWindow, upcomingAlarms: Boolean): Fetched {
        val types = f.types.ifEmpty { SessionType.entries.toSet() }
        val capped = mutableSetOf<SessionType>()
        val items = types.flatMap { type ->
            val alarmType = type == SessionType.ALARMS || type == SessionType.REMINDERS
            val raw = data.items(type, window.from, if (alarmType && upcomingAlarms) Long.MAX_VALUE else window.to)
            if (raw.size >= data.rowLimit) capped += type
            raw
        }.filter { matches(f, it) }.sortedByDescending { it.time }
        return Fetched(items, capped)
    }

    /**
     * Rows that match [f] in [window]. With [upcomingAlarms], alarms and reminders also include every one still to
     * ring after the window (so the Summary button's "last 5 h" still shows an alarm set for tomorrow).
     */
    suspend fun fetch(f: SessionFilters, window: TimeWindow, upcomingAlarms: Boolean = false): List<SessionItem> =
        fetchAll(f, window, upcomingAlarms).items

    /** The answer for the open search, answer and ⓘ details together (tests, self-test). */
    suspend fun answer(f: SessionFilters, now: Long): String = reply(f, now).combined

    /** The answer for the open search: a plain sentence first, then the newest items. Filters and help go to [SessionAnswer.info]. */
    suspend fun reply(f: SessionFilters, now: Long): SessionAnswer {
        // No time typed = no time limit: every saved row (newest first). Only the Summary button uses fixed hours.
        val window = f.time ?: TimeWindow.all(now)
        val fetched = fetchAll(f, window, upcomingAlarms = f.time == null)
        val items = fetched.items
        val info = mutableListOf("🔎 Searched: " + f.copy(time = window).describe(window.label))
        val types = f.types.ifEmpty { SessionType.entries.toSet() }

        // Real totals: when the database held more rows than one search reads, ask it for the true count.
        val totals = mutableMapOf<SessionType, String>()
        for (type in fetched.capped) {
            val read = items.count { it.type == type }
            val total = if (!narrowed(f, type)) data.total(type, window.from, window.to) else null
            totals[type] = if (total != null && total > read) num(total) else "more than ${num(read)}"
            info += "Only the newest ${num(data.rowLimit)} ${noun(type, 2)} are read for the breakdown. Add a date (‘today’, ‘22 dec’) for exact groups."
        }

        if (items.isEmpty()) {
            val sentence = Wording(phrasing).empty(f, window, types)
            val reasons = types.mapNotNull { data.emptyReason(it, window) }
            info += if (f.time != null) "Try another date, ‘any time’, or remove a filter (‘any app’, ‘anyone’)." else "Try removing a filter (‘any app’, ‘anyone’)."
            info += HINTS
            return SessionAnswer((listOf(sentence) + reasons).joinToString("\n"), info.joinToString("\n"))
        }

        val w = Wording(phrasing)
        val body = when (f.show) {
            ShowMode.SUMMARY -> sentence(f, window, items, types, totals) + "\n" + examples(items)
            ShowMode.COUNT -> sentence(f, window, items, types, totals)
            ShowMode.LATEST -> w.latestHead() + "\n" + line(items.first(), full = true)
            ShowMode.FIRST -> w.firstHead(f.time != null) + "\n" + line(items.last(), full = true)
            ShowMode.WHEN -> w.whenLine(timeText(items.first().time), readableWho(items.first()).ifBlank { items.first().app }) +
                if (items.size > 1) w.whenTotal(num(items.size), timeText(items.last().time)) else ""
            ShowMode.WHO -> {
                val groups = items.groupBy { readableWho(it).ifBlank { "(no name)" } }.entries.sortedByDescending { it.value.size }
                w.whoHead(groups.size, groups.size > 15) + "\n" +
                    groups.take(15).joinToString("\n") { (who, rows) -> "• $who — ${num(rows.size)} (last ${timeText(rows.first().time)})" }
            }
            ShowMode.LIST, ShowMode.READ -> {
                val from = f.page * PAGE
                val page = items.drop(from).take(PAGE)
                if (page.isEmpty()) w.allShown(num(items.size))
                else w.listHead(from + 1, from + page.size, num(items.size)) + "\n" + page.joinToString("\n") { line(it, full = f.show == ShowMode.READ) } +
                    if (items.size > from + page.size) "\n" + w.moreHint(PAGE) else ""
            }
        }
        info += HINTS
        return SessionAnswer(body, info.joinToString("\n"), items)
    }

    private fun qualifier(f: SessionFilters): String = buildString {
        f.sender?.let { append(" from $it") }
        f.app?.let { append(" in $it") }
        if (f.words.isNotEmpty()) append(" mentioning ‘${f.words.joinToString(" ")}’")
    }

    /** "Yesterday you got 3 texts: 2 from banks or payments and 1 ad or offer." */
    private fun sentence(f: SessionFilters, window: TimeWindow, items: List<SessionItem>, types: Set<SessionType>, totals: Map<SessionType, String>): String {
        val byType = items.groupBy { it.type }
        val present = SessionType.entries.filter { it in byType }
        fun countOf(t: SessionType) = totals[t] ?: num(byType.getValue(t).size)
        fun breakdown(t: SessionType, rows: List<SessionItem>): String = when (t) {
            SessionType.SMS -> if (f.smsGroup != null) "" else joinAnd(rows.groupingBy { it.smsGroup ?: SmsGroup.OTHER }.eachCount()
                .entries.sortedByDescending { it.value }.map { groupPhrase(it.key, it.value) })
            SessionType.CALLS -> if (f.callKind != null) "" else joinAnd(rows.groupingBy { it.callKind }.eachCount()
                .entries.sortedByDescending { it.value }.map { callPhrase(it.key, it.value) })
            SessionType.NOTIFICATIONS -> if (f.app != null) "" else {
                val apps = rows.groupingBy { it.app.ifBlank { "Other" } }.eachCount().entries.sortedByDescending { it.value }
                joinAnd(apps.take(5).map { "${num(it.value)} from ${it.key}" } + if (apps.size > 5) listOf("${num(apps.drop(5).sumOf { it.value })} from other apps") else emptyList())
            }
            SessionType.ALARMS, SessionType.REMINDERS -> {
                val now = System.currentTimeMillis()
                val upcoming = rows.count { it.time >= now }
                if (upcoming in 1 until rows.size) "${num(upcoming)} still to ring" else ""
            }
            SessionType.NOTES -> ""
        }
        val qual = qualifier(f)
        val w = Wording(phrasing)
        if (present.size == 1) {
            val t = present.first()
            val rows = byType.getValue(t)
            return w.single(t, window, countOf(t), rows.size, f, qual, breakdown(t, rows), hinglishBreakdown(f, t, rows))
        }
        val parts = present.map { t -> "${countOf(t)} ${noun(t, byType.getValue(t).size, f.callKind.takeIf { t == SessionType.CALLS }, f.smsGroup.takeIf { t == SessionType.SMS })}" }
        val partsHi = present.map { t -> "${countOf(t)} ${Wording.nounHi(t, f.callKind.takeIf { t == SessionType.CALLS }, f.smsGroup.takeIf { t == SessionType.SMS })}" }
        return w.multi(window, num(items.size), items.size, f, qual, joinAnd(parts), Wording.joinAndHi(partsHi))
    }

    /** The same breakdown as [sentence] in Hinglish: "2 bank/payment ke aur 1 ad/offer". */
    private fun hinglishBreakdown(f: SessionFilters, t: SessionType, rows: List<SessionItem>): String = when (t) {
        SessionType.SMS -> if (f.smsGroup != null) "" else Wording.joinAndHi(rows.groupingBy { it.smsGroup ?: SmsGroup.OTHER }.eachCount()
            .entries.sortedByDescending { it.value }.map { Wording.groupHi(it.key, it.value) })
        SessionType.CALLS -> if (f.callKind != null) "" else Wording.joinAndHi(rows.groupingBy { it.callKind }.eachCount()
            .entries.sortedByDescending { it.value }.map { callPhrase(it.key, it.value) })
        SessionType.NOTIFICATIONS -> if (f.app != null) "" else {
            val apps = rows.groupingBy { it.app.ifBlank { "Other" } }.eachCount().entries.sortedByDescending { it.value }
            Wording.joinAndHi(apps.take(5).map { "${num(it.value)} ${it.key} se" } + if (apps.size > 5) listOf("${num(apps.drop(5).sumOf { it.value })} baaki apps se") else emptyList())
        }
        SessionType.ALARMS, SessionType.REMINDERS -> {
            val now = System.currentTimeMillis()
            val upcoming = rows.count { it.time >= now }
            if (upcoming in 1 until rows.size) "${num(upcoming)} abhi bajne baaki" else ""
        }
        SessionType.NOTES -> ""
    }

    private fun examples(items: List<SessionItem>): String {
        val shown = items.take(EXAMPLES)
        return (if (items.size > shown.size) Wording(phrasing).newestHead(shown.size) + "\n" else "") + shown.joinToString("\n") { line(it, full = false) }
    }

    private fun line(item: SessionItem, full: Boolean): String {
        val who = readableWho(item)
        val kind = when (item.type) {
            SessionType.CALLS -> (item.callKind?.let { if (it == CallKind.DIALED) "Outgoing" else it.label } ?: "Call") +
                // Missed and rejected calls have no talk time, so no length is shown for them.
                (if (item.callKind == CallKind.RECEIVED || item.callKind == CallKind.DIALED)
                    item.durationSec?.takeIf { it > 0 }?.let { " · ${if (it >= 60) "${it / 60}m " else ""}${it % 60}s" } ?: "" else "")
            SessionType.SMS -> when (item.smsGroup) {
                SmsGroup.FINANCIAL -> "Bank/payment"; SmsGroup.PROMOTION -> "Ad/offer"; SmsGroup.OTP -> "OTP"; SmsGroup.CONTACTS -> "Text"; else -> "Text"
            }
            else -> item.app.ifBlank { item.type.label }
        }
        val text = maskOtp(item, item.text).replace('\n', ' ').let { if (full || it.length <= 80) it else it.take(80).trimEnd() + "…" }
        val whoPart = if (who.isNotBlank()) " · $who" else ""
        return "• ${timeText(item.time)}$whoPart · $kind" + if (text.isNotBlank()) " — $text" else ""
    }

    /** The Summary button: counts for every type in [window], with groups. Never opens or closes a session. */
    suspend fun fullSummary(window: TimeWindow): String {
        val items = fetch(SessionFilters(), window, upcomingAlarms = true)
        if (items.isEmpty()) return "Nothing saved in ${window.label}, and no alarms or reminders are set."
        val byType = items.groupBy { it.type }
        fun top(rows: List<SessionItem>, n: Int = 5) = rows.groupingBy { it.who.ifBlank { "(no name)" } }.eachCount()
            .entries.sortedByDescending { it.value }.take(n).joinToString(", ") { "${it.key} ${it.value}" }
        return buildString {
            append("Summary · ${window.label} · ${items.size} items\n")
            byType[SessionType.NOTIFICATIONS]?.let { rows ->
                append("\n🔔 Notifications: ${rows.size}\n")
                rows.groupingBy { it.app.ifBlank { "Other" } }.eachCount().entries.sortedByDescending { it.value }.take(8)
                    .forEach { append("   • ${it.key}: ${it.value}\n") }
            }
            byType[SessionType.SMS]?.let { rows ->
                append("\n✉️ SMS: ${rows.size}\n")
                rows.groupBy { it.smsGroup ?: SmsGroup.OTHER }.entries.sortedBy { it.key.ordinal }.forEach { (g, r) ->
                    append("   • ${g.label}: ${r.size} — ${top(r, 3)}\n")
                }
            }
            byType[SessionType.CALLS]?.let { rows ->
                append("\n📞 Calls: ${rows.size}\n")
                rows.groupBy { it.callKind }.entries.sortedBy { it.key?.ordinal ?: 9 }.forEach { (k, r) ->
                    append("   • ${k?.label ?: "Other"}: ${r.size} — ${top(r, 3)}\n")
                }
            }
            listOf(SessionType.ALARMS to "⏰", SessionType.REMINDERS to "📌").forEach { (t, icon) ->
                byType[t]?.let { rows ->
                    val upcoming = rows.count { it.time >= window.to.coerceAtMost(System.currentTimeMillis()) }
                    append("\n$icon ${t.label}: ${rows.size} (still to ring: $upcoming)\n")
                }
            }
            byType[SessionType.NOTES]?.let { append("\n📝 Notes / memory: ${it.size} saved or changed\n") }
        }.trimEnd()
    }
}
