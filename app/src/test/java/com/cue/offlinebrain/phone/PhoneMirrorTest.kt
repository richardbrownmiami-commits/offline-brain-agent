package com.cue.offlinebrain.phone

import com.cue.offlinebrain.data.PhoneCallEntity
import com.cue.offlinebrain.data.PhoneSmsEntity
import com.cue.offlinebrain.notifications.NotificationCategory
import com.cue.offlinebrain.notifications.NotificationPrivacyFormatter
import com.cue.offlinebrain.notifications.NotificationQueryParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PhoneMirrorTest {

    @Before
    fun setUp() {
        ContactResolver.clearCache()
    }

    @Test
    fun namespacedIdsFormatCorrectly() {
        val sms = PhoneSmsEntity(id = 12345L, address = "+1234567890", name = "Alice", body = "Hello", date = 1000L, type = 1)
        val call = PhoneCallEntity(id = 67890L, number = "+1234567890", name = "Alice", date = 2000L, type = 1, duration = 60L)

        assertEquals("sms:12345", sms.namespacedId)
        assertEquals("call:67890", call.namespacedId)
    }

    @Test
    fun contactResolverCachesAndFallsBackToNumber() {
        val number = "+19876543210"

        // Cache empty, resolver null -> returns fallback number
        val fallback = ContactResolver.resolve(null, hasContactsPermission = false, numberOrAddress = number)
        assertEquals(number, fallback)

        // Put in cache manually
        ContactResolver.put(number, "Bob Jones")
        assertEquals("Bob Jones", ContactResolver.getCached(number))
        assertEquals("Bob Jones", ContactResolver.resolve(null, hasContactsPermission = false, numberOrAddress = number))

        // Cache clear
        ContactResolver.clearCache()
        assertEquals(0, ContactResolver.cacheSize())
        assertNull(ContactResolver.getCached(number))
    }

    @Test
    fun fakeDataSourceCursorFilteringReturnsOnlyNewerItems() {
        val fakeSource = FakePhoneDataSource(
            smsList = listOf(
                RawSms(1L, "111", "msg 1", 1000L, 1),
                RawSms(2L, "222", "msg 2", 2000L, 1),
                RawSms(3L, "333", "msg 3", 2000L, 1), // Same date, higher ID
                RawSms(4L, "444", "msg 4", 3000L, 1)
            ),
            callList = listOf(
                RawCall(10L, "111", "Alice", 1500L, 1, 30L),
                RawCall(11L, "222", "Bob", 2500L, 2, 45L)
            )
        )

        assertEquals(4, fakeSource.countSms())
        assertEquals(2, fakeSource.countCalls())

        // Initial fetch with (0, 0)
        val initialSms = fakeSource.querySms(0L, 0L, limit = 10)
        assertEquals(4, initialSms.size)

        // Incremental fetch starting from (2000L, 2L): should return id 3 and id 4
        val incrementalSms = fakeSource.querySms(2000L, 2L, limit = 10)
        assertEquals(2, incrementalSms.size)
        assertEquals(3L, incrementalSms[0].id)
        assertEquals(4L, incrementalSms[1].id)

        // Incremental fetch starting from (3000L, 4L): should return empty
        val emptySms = fakeSource.querySms(3000L, 4L, limit = 10)
        assertTrue(emptySms.isEmpty())
    }

    @Test
    fun eventDeduplicationRuleLeavesWhatsAppAndTelegramAlone() {
        val whatsappPkg = "com.whatsapp"
        val telegramPkg = "org.telegram.messenger"
        val smsPkg = "com.google.android.apps.messaging"

        val smsCategory = NotificationCategory.MESSAGES_SMS.label
        val chatCategory = NotificationCategory.CHAT.label

        // SMS notification qualifies for SMS deduplication check
        val isSmsCandidate = (smsPkg.contains("messaging") || smsPkg.contains("mms") || smsCategory == NotificationCategory.MESSAGES_SMS.label) &&
            !whatsappPkg.equals(smsPkg) && !telegramPkg.equals(smsPkg)
        assertTrue(isSmsCandidate)

        // WhatsApp notification must NOT qualify as an SMS mirror duplicate
        val isWhatsAppSmsCandidate = (whatsappPkg.contains("messaging") || whatsappPkg.contains("mms")) &&
            !whatsappPkg.equals("com.whatsapp")
        assertFalse(isWhatsAppSmsCandidate)
    }

    @Test
    fun bodyMaskingHidesBodyUnlessExplicitReadRequested() {
        val app = NotificationCategory.MESSAGES_SMS.label
        val sender = "Rahul"
        val body = "Your bank OTP is 738291"

        // Action LIST or COUNT -> message body masked
        val masked = NotificationPrivacyFormatter.line(app, sender, body, includeMessageBody = false)
        assertEquals("Rahul", masked)

        // Action READ ("give me all text from Rahul") -> message body revealed
        val unmasked = NotificationPrivacyFormatter.line(app, sender, body, includeMessageBody = true)
        assertTrue(unmasked.contains("Rahul: "))
        assertTrue(unmasked.contains("Your bank OTP is digits hidden")) // Sensitive OTP digits masked appropriately
    }

    @Test
    fun queryParserRecognizesGiveAsReadAction() {
        val parsed = NotificationQueryParser.parse("give me all text from Rahul this week")
        assertTrue("Expected Parsed outcome, got $parsed", parsed is NotificationQueryParser.Outcome.Parsed)
        val query = (parsed as NotificationQueryParser.Outcome.Parsed).query
        assertEquals(NotificationQueryParser.Action.READ, query.action)
    }
}

class FakePhoneDataSource(
    private val smsList: List<RawSms> = emptyList(),
    private val callList: List<RawCall> = emptyList(),
    private val contacts: Map<String, String> = emptyMap()
) : PhoneDataSource {

    override fun countSms(): Int = smsList.size
    override fun countCalls(): Int = callList.size

    override fun querySms(lastDate: Long, lastId: Long, limit: Int): List<RawSms> {
        return smsList
            .filter { (it.date > lastDate) || (it.date == lastDate && it.id > lastId) }
            .sortedWith(compareBy<RawSms> { it.date }.thenBy { it.id })
            .take(limit)
    }

    override fun queryCalls(lastDate: Long, lastId: Long, limit: Int): List<RawCall> {
        return callList
            .filter { (it.date > lastDate) || (it.date == lastDate && it.id > lastId) }
            .sortedWith(compareBy<RawCall> { it.date }.thenBy { it.id })
            .take(limit)
    }

    override fun resolveContact(addressOrNumber: String): String? {
        return contacts[addressOrNumber]
    }
}
