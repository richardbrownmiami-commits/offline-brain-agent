package com.cue.offlinebrain.session

import com.cue.offlinebrain.lang.Phrasing
import com.cue.offlinebrain.session.SessionEngine.Companion.noun
import com.cue.offlinebrain.session.SessionEngine.Companion.num
import com.cue.offlinebrain.session.SessionEngine.Companion.period

/**
 * Several wordings, in English and Hinglish, for each search answer. The first English wording of every list is
 * the one the app always used, so [Phrasing.FIXED] gives exactly the old answers. Numbers, names and times are
 * filled in by the caller: only the words around them change.
 */
class Wording(private val ph: Phrasing) {
    private val hi get() = ph.hinglish

    companion object {
        fun nounHi(t: SessionType, callKind: CallKind? = null, smsGroup: SmsGroup? = null): String = when (t) {
            SessionType.NOTIFICATIONS -> "notification"
            SessionType.SMS -> (when (smsGroup) {
                SmsGroup.FINANCIAL -> "bank/payment "; SmsGroup.PROMOTION -> "ad/offer "; SmsGroup.OTP -> "OTP "
                SmsGroup.CONTACTS -> "personal "; SmsGroup.OTHER -> "baaki "; null -> ""
            }) + "SMS"
            SessionType.CALLS -> (callKind?.let { if (it == CallKind.DIALED) "outgoing " else it.label.lowercase() + " " } ?: "") + "call"
            SessionType.ALARMS -> "alarm"
            SessionType.REMINDERS -> "reminder"
            SessionType.NOTES -> "note"
        }

        fun groupHi(group: SmsGroup, n: Int): String = "${num(n)} " + when (group) {
            SmsGroup.FINANCIAL -> "bank/payment ke"; SmsGroup.PROMOTION -> "ad/offer"; SmsGroup.OTP -> "OTP"
            SmsGroup.CONTACTS -> "logon ke"; SmsGroup.OTHER -> "baaki"
        }

        fun joinAndHi(parts: List<String>): String = when (parts.size) {
            0 -> ""; 1 -> parts[0]; else -> parts.dropLast(1).joinToString(", ") + " aur " + parts.last()
        }

        /** "Aaj", "Kal", "Pichle 5 ghante mein", "22 Dec ko"; empty for all saved history. */
        fun periodHi(w: TimeWindow): String {
            val l = w.label
            return when {
                l == "all saved history" -> ""
                l.startsWith("today") -> "Aaj"
                l == "yesterday" -> "Kal"
                l == "day before yesterday" -> "Parso"
                l == "this morning" -> "Aaj subah"
                l == "this evening" -> "Aaj shaam"
                Regex("last (\\d+) h").matches(l) -> "Pichle ${l.removePrefix("last ").removeSuffix(" h")} ghante mein"
                Regex("last (\\d+) min").matches(l) -> "Pichle ${l.removePrefix("last ").removeSuffix(" min")} minute mein"
                Regex("last (\\d+) days").matches(l) -> "Pichle ${l.removePrefix("last ").removeSuffix(" days")} din mein"
                Regex("last (\\d+) weeks?").matches(l) -> "Pichle ${l.removePrefix("last ").substringBefore(' ')} hafte mein"
                l.contains(" – ") -> l.replace(" – ", " se ") + " tak"
                l.firstOrNull()?.isDigit() == true -> "$l ko"
                else -> "$l mein"
            }
        }
    }

    private fun lower(p: String) = p.replaceFirstChar { it.lowercase() }
    private fun colon(b: String) = if (b.isNotEmpty()) ": $b." else "."

    /** Hinglish filter words that go before the count: "Dad se ", "WhatsApp mein ". */
    private fun qualHi(f: SessionFilters): String = buildString {
        f.sender?.let { append("$it se ") }
        f.app?.let { append("$it mein ") }
        if (f.words.isNotEmpty()) append("‘${f.words.joinToString(" ")}’ wale ")
    }

    /** One kind of data: "Yesterday you got 3 texts: 2 from banks or payments and 1 ad or offer." */
    fun single(t: SessionType, window: TimeWindow, n: String, rowCount: Int, f: SessionFilters, qual: String, b: String, bHi: String): String {
        val p = period(window)
        val alarmish = t == SessionType.ALARMS || t == SessionType.REMINDERS
        val stock = alarmish || t == SessionType.NOTES
        val nounText = noun(t, rowCount, f.callKind, f.smsGroup)
        val isAre = if (rowCount == 1) "is" else "are"
        if (hi) {
            val pp = periodHi(window)
            val q = qualHi(f)
            val nn = nounHi(t, f.callKind, f.smsGroup)
            val tail = colon(bHi)
            val options = when {
                pp.isEmpty() && alarmish -> listOf("$q$n $nn set hain", "Abhi $q$n $nn set hain", "Aapke $q$n $nn lage hue hain")
                pp.isEmpty() -> listOf("Aapke phone mein $q$n $nn saved hain", "Ab tak $q$n $nn saved hain", "Kul milaake $q$n $nn save hain", "Saved history mein $q$n $nn mile")
                stock -> listOf("$pp $q$n $nn hain", "$pp $q$n $nn mile", "Dekho, ${lower(pp)} $q$n $nn hain")
                else -> listOf("$pp $q$n $nn aaye", "Dekho, ${lower(pp)} $q$n $nn aaye hain", "$pp $q$n $nn mile", "Maine dekha, ${lower(pp)} $q$n $nn aaye")
            }
            return ph.pick("single.$t.${if (pp.isEmpty()) "all" else "period"}", emptyList(), options.map { it + tail })
        }
        val pl = lower(p)
        val tail = colon(b)
        val options = when {
            p.isEmpty() && alarmish -> listOf("You have $n $nounText$qual set", "There $isAre $n $nounText$qual set right now", "Right now $n $nounText$qual $isAre set")
            p.isEmpty() -> listOf("You have $n $nounText$qual saved", "There $isAre $n $nounText$qual in your saved history", "I found $n $nounText$qual saved on the phone", "Your phone has $n $nounText$qual saved")
            stock -> listOf("$p there $isAre $n $nounText$qual", "I found $n $nounText$qual $pl", "$p I see $n $nounText$qual")
            else -> {
                val verb = if (t == SessionType.CALLS) "you had" else "you got"
                listOf("$p $verb $n $nounText$qual", "$n $nounText$qual came in $pl", "I found $n $nounText$qual $pl", "Looks like $n $nounText$qual $pl", "There ${if (rowCount == 1) "was" else "were"} $n $nounText$qual $pl")
            }
        }
        return ph.pick("single.$t.${if (p.isEmpty()) "all" else "period"}", options.map { it + tail })
    }

    /** Several kinds of data at once. */
    fun multi(window: TimeWindow, total: String, totalCount: Int, f: SessionFilters, qual: String, parts: String, partsHi: String): String {
        val p = period(window)
        if (hi) {
            val pp = periodHi(window)
            val q = qualHi(f)
            val options = if (pp.isEmpty()) listOf("Aapke phone mein $q$total cheezein saved hain", "Ab tak $q$total items saved hain")
                else listOf("$pp $q$total items mile", "Dekho, ${lower(pp)} $q$total cheezein hain")
            return ph.pick("multi.${if (pp.isEmpty()) "all" else "period"}", emptyList(), options.map { "$it: $partsHi." })
        }
        val isAre = if (totalCount == 1) "is" else "are"
        val options = if (p.isEmpty()) listOf("You have $total matching items$qual saved", "I found $total matching items$qual in your saved history", "There $isAre $total matching items$qual saved")
            else listOf("$p there $isAre $total matching items$qual", "I found $total matching items$qual ${lower(p)}", "${lower(p).replaceFirstChar { it.uppercase() }}: $total matching items$qual")
        return ph.pick("multi.${if (p.isEmpty()) "all" else "period"}", options.map { "$it: $parts." })
    }

    /** Nothing matched. */
    fun empty(f: SessionFilters, window: TimeWindow, types: Set<SessionType>): String {
        val one = types.singleOrNull()
        if (hi) {
            val pp = periodHi(window).ifEmpty { "Saved history mein" }
            val q = qualHi(f)
            val nn = one?.let { nounHi(it, f.callKind, f.smsGroup) } ?: "cheez"
            return ph.pick("empty", emptyList(), listOf("$pp ${q}koi $nn nahi mila.", "$pp ${q}ek bhi $nn nahi aaya.", "Kuch nahi mila: ${lower(pp)} ${q}koi $nn nahi hai.", "Abhi tak ${lower(pp)} ${q}koi $nn nahi dikha."))
        }
        val p = period(window)
        val what = if (one != null) noun(one, 2, f.callKind, f.smsGroup) else "matching items"
        val qual = qualifierOf(f)
        val where = if (p.isEmpty()) "in your saved history" else lower(p)
        return ph.pick("empty", listOf("No $what$qual $where.", "Nothing here: no $what$qual $where.", "I couldn't find any $what$qual $where.", "Zero $what$qual $where, as far as I can see."))
    }

    private fun qualifierOf(f: SessionFilters): String = buildString {
        f.sender?.let { append(" from $it") }
        f.app?.let { append(" in $it") }
        if (f.words.isNotEmpty()) append(" mentioning ‘${f.words.joinToString(" ")}’")
    }

    fun newestHead(k: Int) = ph.pick("newest", listOf("Newest $k:", "The latest $k:", "Here are the newest $k:", "Most recent $k:"), listOf("Sabse naye $k:", "Latest $k ye rahe:", "Naye wale $k:"))
    fun latestHead() = ph.pick("latest", listOf("The latest one:", "Here's the most recent:", "Most recent:", "This is the newest:"), listOf("Sabse latest wala:", "Ye sabse naya hai:", "Aakhri wala ye raha:"))
    fun firstHead(inTime: Boolean) = ph.pick("first.$inTime",
        listOf("The earliest one" + (if (inTime) " in this time" else "") + ":", "The first one" + (if (inTime) " in this time" else "") + ":", "Oldest" + (if (inTime) " in this time" else "") + ":"),
        listOf("Sabse pehla wala:", "Ye sabse purana hai:"))
    fun whenLine(time: String, who: String) = ph.pick("when",
        listOf("The last one was $time ($who).", "The most recent was $time ($who).", "Last time was $time ($who)."),
        listOf("Aakhri wala $time aaya tha ($who).", "Sabse latest $time ko tha ($who)."))
    fun whenTotal(total: String, earliest: String) = ph.pick("when.total",
        listOf(" $total in total; the earliest was $earliest.", " $total altogether; the first was $earliest."),
        listOf(" Kul $total, sabse pehla $earliest.", " Total $total, pehla wala $earliest."))
    fun whoHead(n: Int, top: Boolean): String {
        val people = if (n == 1) "person or sender" else "people or senders"
        return ph.pick("who.$top", listOf("${num(n)} $people" + (if (top) ", top 15" else "") + ":", "From ${num(n)} $people" + (if (top) " (top 15)" else "") + ":"),
            listOf("${num(n)} logon/senders se" + (if (top) " (top 15)" else "") + ":", "Ye ${num(n)} log/senders" + (if (top) " (top 15)" else "") + ":"))
    }
    fun allShown(total: String) = ph.pick("allshown", listOf("That's all $total. No more results.", "That was all $total. Nothing more."), listOf("Bas, kul $total the. Aur kuch nahi.", "Saare $total dikha diye."))
    fun listHead(a: Int, b: Int, total: String) = ph.pick("list", listOf("Showing $a–$b of $total:", "Here are $a–$b of $total:"), listOf("$total mein se $a–$b:", "Ye rahe $a–$b (kul $total):"))
    fun moreHint(page: Int) = ph.pick("more", listOf("Type ‘more’ for the next $page.", "Say ‘more’ for the next $page."), listOf("Agle $page ke liye ‘more’ likho.", "Aur dekhne ke liye ‘more’ bolo."))
}
