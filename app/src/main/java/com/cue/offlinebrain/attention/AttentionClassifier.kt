package com.cue.offlinebrain.attention

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** What kind of "needs attention" item this is. Stored by name in the attention_items table. */
enum class AttentionKind { BILL, ACTION, MISSED_CALL, REMINDER, ALARM }

/** Item states. A candidate (REVIEW) is never a task until the user approves it. */
object AttentionStatus {
    const val REVIEW = "REVIEW"          // found in an SMS/notification; waiting for Approve / Dismiss
    const val PENDING = "PENDING"        // approved bill/action; waiting for Done
    const val WAITING = "WAITING"        // reminder/alarm/missed call; waiting for Done / Not done / Later
    const val SNOOZED = "SNOOZED"        // Later: asks again one hour later
    const val RESCHEDULED = "RESCHEDULED"
    const val DONE = "DONE"
    const val DISMISSED = "DISMISSED"    // dismissing is never the same as done

    val OPEN = setOf(REVIEW, PENDING, WAITING, SNOOZED)
    val CLOSED = setOf(RESCHEDULED, DONE, DISMISSED)
}

data class AttentionDetection(
    val kind: AttentionKind,
    val title: String,
    val matched: List<String>,
    val dueAt: Long? = null,
    val amount: String = "",
    val payUrl: String = ""
)

/**
 * Fixed offline rules (no AI) that spot texts and notifications that may need you: bills, recharges,
 * EMIs, renewals, "action required". Conservative: ads, OTPs and "payment received" messages are ignored,
 * and every result is only a candidate the user must approve.
 */
object AttentionClassifier {
    private val billTerms = listOf(
        "bill due", "payment due", "due date", "amount due", "total due", "minimum due", "min due",
        "pay by", "pay before", "last date to pay", "last date for payment", "bill generated", "bill is generated",
        "invoice due", "electricity bill", "water bill", "gas bill", "broadband bill", "internet bill",
        "wifi bill", "wi-fi bill", "mobile bill", "postpaid bill", "credit card bill", "card statement",
        "recharge due", "recharge expires", "recharge expired", "plan expires", "plan expired", "plan will expire",
        "validity expires", "validity ends", "validity will end", "pack expires", "pack will expire",
        "insurance premium", "premium due", "renewal premium", "loan emi", "emi due", "emi of", "emi is due",
        "subscription renewal", "renewal due", "due for renewal", "auto-debit", "auto debit", "autopay"
    )
    private val actionTerms = listOf(
        "action required", "action needed", "immediate action", "please respond", "needs your response",
        "document required", "documents required", "verification required", "kyc pending", "kyc expired", "update your kyc",
        "account will be suspended", "account will be blocked", "service will be disconnected", "will be disconnected",
        "payment failed", "renew immediately", "renewal required", "reply by", "respond by", "submit by", "upload by",
        "complete by", "confirm by", "deadline", "due today", "due tomorrow", "do not forget", "don't forget"
    )
    /** Only for SMS/notifications from people and chat apps would these be too noisy, so they are never used there. */
    private val strongActions = setOf("account will be suspended", "account will be blocked", "service will be disconnected", "will be disconnected", "payment failed")
    private val promotionalTerms = listOf(
        "limited time offer", "limited period offer", "exclusive offer", "special offer", "shop now", "buy now", "order now",
        "cashback", "discount", "coupon", "promo code", "use code", "sale ends", "sale is live", "unsubscribe", "win a",
        "% off", "flat off", "lowest price", "best price", "pre-approved", "preapproved", "apply now", "get up to", "hurry",
        "free data", "extra data", "free trial", "t&c apply", "tnc apply"
    )
    /** Already-finished money messages and one-time codes are never "needs attention". */
    private val doneOrCodeTerms = listOf(
        "otp", "one time password", "one-time password", "verification code", "security code",
        "payment received", "payment successful", "payment of rs", "successfully paid", "has been paid", "is paid",
        "thank you for your payment", "thanks for your payment", "thank you for paying", "recharge successful",
        "recharge is successful", "has been credited", "is credited", "credited to", "has been debited", "is debited", "debited from", "debited by"
    )

    private val regexCache = HashMap<String, Regex>()
    private fun has(text: String, term: String): Boolean {
        val r = synchronized(regexCache) {
            regexCache.getOrPut(term) {
                val start = if (term.first().isLetterOrDigit()) "\\b" else ""
                val end = if (term.last().isLetterOrDigit()) "\\b" else ""
                Regex(start + Regex.escape(term) + end)
            }
        }
        return r.containsMatchIn(text)
    }

    /**
     * [billsOnly] is used for chat-app notifications (WhatsApp and similar): people write "deadline" or
     * "don't forget" all the time, so only real bill wording counts there.
     */
    fun detect(title: String, body: String, receivedAt: Long, billsOnly: Boolean = false, zone: ZoneId = ZoneId.systemDefault()): AttentionDetection? {
        val text = normalize("$title $body")
        if (text.isBlank()) return null
        val bills = billTerms.filter { has(text, it) }
        val actions = if (billsOnly) emptyList() else actionTerms.filter { has(text, it) }
        if (bills.isEmpty() && actions.isEmpty()) return null
        val strong = actions.any { it in strongActions }
        if (!strong && doneOrCodeTerms.any { has(text, it) }) return null
        if (!strong && promotionalTerms.any { has(text, it) }) return null
        val details = PaymentDetailsExtractor.extract("$title $body", receivedAt, zone)
        return if (bills.isNotEmpty()) {
            AttentionDetection(AttentionKind.BILL, "Possible bill or payment due", bills, details.dueAt, details.amount, details.payUrl)
        } else {
            AttentionDetection(AttentionKind.ACTION, "Possible action needed", actions, details.dueAt, details.amount, details.payUrl)
        }
    }

    internal fun normalize(value: String): String = value.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
}

data class PaymentDetails(val dueAt: Long? = null, val amount: String = "", val payUrl: String = "")

/** Due date, amount and link. Dates count only right after "due", "pay by" and similar words. */
object PaymentDetailsExtractor {
    private const val DUE_WORDS = """(?:due(?:\s+date)?(?:\s+is|\s+on)?|pay\s+by|pay\s+before|last\s+date(?:\s+to\s+pay|\s+for\s+payment)?|expires?(?:\s+on)?|expiring\s+on|valid\s+till|validity\s+(?:ends?|till)(?:\s+on)?)"""
    private val numericDue = Regex("""$DUE_WORDS\s*[:\-]?\s*(\d{1,2})[/.\-](\d{1,2})(?:[/.\-](\d{2,4}))?""", RegexOption.IGNORE_CASE)
    private val namedDue = Regex(
        """$DUE_WORDS\s*[:\-]?\s*(\d{1,2})(?:st|nd|rd|th)?[\s\-]*(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\b[\s,\-]*(\d{4}|\d{2}(?!\d|:))?""",
        RegexOption.IGNORE_CASE
    )
    private val currencyAmount = Regex("""(₹|rs\.?|inr)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
    private val labelledAmount = Regex("""(?:amount\s+due|total\s+due|payable\s+amount|amount\s+payable|bill\s+amount)\s*(?:is|of|:)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
    private val url = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun extract(message: String, receivedAt: Long, zone: ZoneId = ZoneId.systemDefault()): PaymentDetails {
        val amount = currencyAmount.find(message)?.let { m ->
            val sign = if (m.groupValues[1] == "₹") "₹" else "Rs "
            sign + m.groupValues[2].trimEnd(',')
        } ?: labelledAmount.find(message)?.groupValues?.get(1)?.trimEnd(',')?.let { "Rs $it" }.orEmpty()
        val link = url.find(message)?.value?.trimEnd('.', ',', ';', ')', ']', '}').orEmpty()
        return PaymentDetails(dueDate(message, receivedAt, zone), amount.take(40), link.take(300))
    }

    private fun dueDate(message: String, receivedAt: Long, zone: ZoneId): Long? {
        val sent = Instant.ofEpochMilli(receivedAt).atZone(zone).toLocalDate()
        val lower = message.lowercase(Locale.ROOT)
        val relative = when {
            Regex("""\b(due|pay|payment|expires?|expiring)\b[^.]{0,30}\bday after tomorrow\b""").containsMatchIn(lower) -> sent.plusDays(2)
            Regex("""\b(due|pay|payment|expires?|expiring)\b[^.]{0,30}\btomorrow\b""").containsMatchIn(lower) -> sent.plusDays(1)
            Regex("""\b(due|pay|payment|expires?|expiring)\b[^.]{0,30}\btoday\b""").containsMatchIn(lower) -> sent
            else -> null
        }
        if (relative != null) return startOfDay(relative, zone)
        numericDue.find(message)?.let { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return@let
            val month = m.groupValues[2].toIntOrNull() ?: return@let
            resolve(day, month, m.groupValues[3], sent)?.let { return startOfDay(it, zone) }
        }
        namedDue.find(message)?.let { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return@let
            val month = months.indexOf(m.groupValues[2].take(3).lowercase(Locale.ROOT)) + 1
            if (month == 0) return@let
            resolve(day, month, m.groupValues[3], sent)?.let { return startOfDay(it, zone) }
        }
        return null
    }

    /** No year: the next such date that is not more than 30 days before the message (a bill is rarely that late). */
    private fun resolve(day: Int, month: Int, rawYear: String, sent: LocalDate): LocalDate? {
        val year = when {
            rawYear.isBlank() -> sent.year
            rawYear.length == 2 -> 2000 + (rawYear.toIntOrNull() ?: return null)
            else -> rawYear.toIntOrNull() ?: return null
        }
        val date = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
        return if (rawYear.isBlank() && date.isBefore(sent.minusDays(30))) date.plusYears(1) else date
    }

    private fun startOfDay(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()
}
