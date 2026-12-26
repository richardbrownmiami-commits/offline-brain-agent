package com.cue.offlinebrain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceEndpointerTest {
    private val quiet = 60.0
    private val voice = 3_000.0

    /** Feeds 100 ms chunks; returns the time (ms) when it asked to stop, or -1. */
    private fun run(e: SilenceEndpointer, chunks: List<Pair<Double, Boolean>>): Long {
        chunks.forEachIndexed { i, (rms, words) -> if (e.onChunk(rms, words, i * 100L)) return i * 100L }
        return -1
    }

    @Test fun stopsAbout1point3SecondsAfterSpeechEnds() {
        val e = SilenceEndpointer()
        val chunks = List(5) { quiet to false } + List(10) { voice to (it % 3 == 0) } + List(30) { quiet to false }
        // Last speech chunk is index 14 (1.4 s); stop at 1.4 + 1.3 = 2.7 s.
        assertEquals(2_700L, run(e, chunks))
    }

    @Test fun waitsWhileNothingIsSaid() {
        val e = SilenceEndpointer()
        assertEquals(-1L, run(e, List(100) { quiet to false }))
        assertFalse(e.speechHeard)
    }

    @Test fun loudNoiseWithoutWordsDoesNotStartTheCountdown() {
        val e = SilenceEndpointer()
        assertEquals(-1L, run(e, List(3) { quiet to false } + List(2) { 9_000.0 to false } + List(40) { quiet to false }))
    }

    @Test fun shortPauseInsideASentenceDoesNotStop() {
        val e = SilenceEndpointer()
        val chunks = List(5) { voice to true } + List(10) { quiet to false } + List(5) { voice to true } + List(20) { quiet to false }
        // Pause of 1.0 s at index 5..14 is kept; last speech at index 19 → stop at 3.2 s.
        assertEquals(3_200L, run(e, chunks))
    }

    @Test fun steadyBackgroundNoiseCountsAsSilence() {
        val e = SilenceEndpointer()
        val fan = 500.0
        val chunks = List(20) { fan to false } + List(5) { 4_000.0 to true } + List(30) { fan to false }
        assertEquals(3_700L, run(e, chunks))
    }

    @Test fun rmsOfPcm() {
        val pcm = ByteArray(4)
        // two samples: +1000 and -1000 → rms 1000
        pcm[0] = (1000 and 0xFF).toByte(); pcm[1] = (1000 shr 8).toByte()
        pcm[2] = (-1000 and 0xFF).toByte(); pcm[3] = ((-1000) shr 8).toByte()
        assertEquals(1000.0, SilenceEndpointer.rms(pcm, 4), 0.01)
        assertTrue(SilenceEndpointer.rms(ByteArray(0), 0) == 0.0)
    }
}
