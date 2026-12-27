package com.cue.offlinebrain.attention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AttentionClassifierTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val sent = LocalDate.of(2026, 12, 20).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun detect(body: String, billsOnly: Boolean = false) = AttentionClassifier.detect("", body, sent, billsOnly, zone)

    @Test fun electricityBillWithAmountDateAndLink() {
        val d = detect("Your electricity bill of Rs 1,245.50 is generated. Due date 28/12/2026. Pay at https://pay.example.in/x.")
        assertNotNull(d); d!!
        assertEquals(AttentionKind.BILL, d.kind)
        assertEquals("Rs 1,245.50", d.amount)
        assertEquals(day(2026, 12, 28), d.dueAt)
        assertEquals("https://pay.example.in/x", d.payUrl)
    }

    @Test fun rupeeSignAndNamedMonth() {
        val d = detect("Postpaid bill ₹599 for 98xxxx. Pay by 5 Jan to avoid late fee.")!!
        assertEquals("₹599", d.amount)
        assertEquals(day(2027, 1, 5), d.dueAt) // no year: next 5 January after the message
    }

    @Test fun rechargeExpiresTomorrow() {
        val d = detect("Your plan expires tomorrow. Recharge to continue services.")!!
        assertEquals(AttentionKind.BILL, d.kind)
        assertEquals(day(2026, 12, 21), d.dueAt)
    }

    @Test fun emiDue() {
        assertEquals(AttentionKind.BILL, detect("Loan EMI of Rs 4500 is due on 05-01-2027.")!!.kind)
    }

    @Test fun premiumIsNotEmi() {
        // "emi" must be a whole word: "premium" alone is not a bill
        assertNull(detect("Premium members get early access"))
    }

    @Test fun adsAreIgnored() {
        assertNull(detect("Mobile bill offer! Get 20% off and cashback on your mobile bill. Shop now"))
        assertNull(detect("Pre-approved loan, EMI of Rs 999 only. Apply now"))
    }

    @Test fun otpAndPaidMessagesAreIgnored() {
        assertNull(detect("123456 is your OTP to pay electricity bill. Do not share."))
        assertNull(detect("Thank you for your payment of Rs 599 towards your mobile bill."))
        assertNull(detect("Rs 500 has been debited from a/c XX12 for credit card bill payment"))
    }

    @Test fun strongActionWinsOverDoneWords() {
        val d = detect("Payment failed for your broadband bill. Service will be disconnected today.")!!
        assertEquals(AttentionKind.BILL, d.kind)
    }

    @Test fun actionRequired() {
        val d = detect("Action required: KYC pending. Submit by 31 Dec.")!!
        assertEquals(AttentionKind.ACTION, d.kind)
        assertTrue(d.matched.contains("action required"))
    }

    @Test fun chatAppsCountOnlyBillWords() {
        assertNull(detect("don't forget the deadline tomorrow!", billsOnly = true))
        assertNotNull(detect("bhai electricity bill due date is 30/12", billsOnly = true))
    }

    @Test fun ordinaryTextIsNothing() {
        assertNull(detect("See you at 5 near the station"))
        assertNull(detect(""))
    }

    @Test fun dueDateNeedsDueWords() {
        // A date without "due/pay by" is not treated as the due date
        val d = detect("Bill generated on 15/12/2026 for Rs 300.")!!
        assertNull(d.dueAt)
    }
}
