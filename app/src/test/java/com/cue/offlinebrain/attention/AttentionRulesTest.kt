package com.cue.offlinebrain.attention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionRulesTest {
    @Test fun remindersAndNamedAlarmsAreChecked() {
        assertEquals(AttentionKind.REMINDER, AttentionRules.scheduledKind("Reminder: pay rent"))
        assertEquals(AttentionKind.REMINDER, AttentionRules.scheduledKind("Reminder"))
        assertEquals(AttentionKind.ALARM, AttentionRules.scheduledKind("Take medicine"))
        assertEquals("pay rent", AttentionRules.scheduledTitle("Reminder: pay rent"))
    }

    @Test fun plainAndTestAlarmsAreNotChecked() {
        assertNull(AttentionRules.scheduledKind("Alarm"))
        assertNull(AttentionRules.scheduledKind("wake up"))
        assertNull(AttentionRules.scheduledKind("diagnostic recurring"))
        assertNull(AttentionRules.scheduledKind("Reminder: diagnostic"))
        assertNull(AttentionRules.scheduledKind("  "))
    }

    @Test fun missedCallOnlyFromSavedContacts() {
        assertTrue(AttentionRules.isMissedCallFromContact(3, "Rahul", "+919800000000"))
        assertFalse(AttentionRules.isMissedCallFromContact(3, "+919800000000", "+919800000000"))
        assertFalse(AttentionRules.isMissedCallFromContact(3, "98000 00000", "9800000000"))
        assertFalse(AttentionRules.isMissedCallFromContact(3, "Unknown", ""))
        assertFalse(AttentionRules.isMissedCallFromContact(1, "Rahul", "+919800000000"))
    }

    @Test fun calledBackMeansOutgoingOrAnswered() {
        assertTrue(AttentionRules.spokeAfter(2, 0))
        assertTrue(AttentionRules.spokeAfter(1, 30))
        assertFalse(AttentionRules.spokeAfter(1, 0))
        assertFalse(AttentionRules.spokeAfter(3, 0))
    }

    @Test fun sameTextSameKeyIgnoringSpacesAndCase() {
        assertEquals(AttentionRules.textKey("Bill due  28/12!"), AttentionRules.textKey("bill due 28 12"))
        assertNotEquals(AttentionRules.textKey("Bill due 28/12"), AttentionRules.textKey("Bill due 29/12"))
        assertEquals("", AttentionRules.textKey("  !! "))
    }

    @Test fun visibilityFollowsTwoHourAndLaterRules() {
        val now = 10_000_000L
        assertTrue(AttentionRules.isVisible(AttentionStatus.REVIEW, now + 999, now))
        assertTrue(AttentionRules.isVisible(AttentionStatus.WAITING, now, now))
        assertFalse(AttentionRules.isVisible(AttentionStatus.WAITING, now + 1, now))
        assertTrue(AttentionRules.isWaitingLater(AttentionStatus.SNOOZED, now + AttentionRules.LATER_MS, now))
        assertFalse(AttentionRules.isVisible(AttentionStatus.DONE, 0, now))
        assertFalse(AttentionRules.isVisible(AttentionStatus.DISMISSED, 0, now))
        assertEquals(7_200_000L, AttentionRules.GRACE_MS)
        assertEquals(3_600_000L, AttentionRules.LATER_MS)
    }

    @Test fun previewIsShort() {
        assertEquals(240, AttentionRules.preview("a".repeat(500)).length)
        assertEquals("one two", AttentionRules.preview(" one \n two "))
    }
}
