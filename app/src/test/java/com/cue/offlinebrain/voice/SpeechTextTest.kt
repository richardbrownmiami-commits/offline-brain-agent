package com.cue.offlinebrain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {
    @Test fun dropsEmojiAndBullets() {
        val s = SpeechText.clean("🔎 calls · all saved history\n6 found:\n• Calls: 6 (Missed 3, Received 2)")
        assertFalse(s, s.contains("🔎"))
        assertFalse(s, s.contains("•"))
        assertTrue(s, s.contains("calls"))
        assertTrue(s, s.contains("Calls: 6"))
    }

    @Test fun hiddenOtpIsSaidAsHidden() {
        val s = SpeechText.clean("Your OTP is ••••••. Do not share it.")
        assertTrue(s, s.contains("hidden"))
        assertFalse(s, s.contains("•"))
    }

    @Test fun plainTextStaysTheSame() {
        assertEquals("Alarm set for 7:00 AM.", SpeechText.clean("Alarm set for 7:00 AM."))
    }

    @Test fun emptyAfterCleaning() {
        assertEquals("", SpeechText.clean("🤖 ✅"))
    }
}
