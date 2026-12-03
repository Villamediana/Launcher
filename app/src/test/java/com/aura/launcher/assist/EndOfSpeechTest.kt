package com.aura.launcher.assist

import com.aura.launcher.assist.EndOfSpeech.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EndOfSpeechTest {

    /** Feeds [ms] of [level] at 60 ms a sample; returns every verdict that was not LISTENING, with when. */
    private fun EndOfSpeech.feed(t: LongArray, ms: Long, level: (Int) -> Float): List<Pair<Verdict, Long>> {
        val out = ArrayList<Pair<Verdict, Long>>()
        var i = 0
        val end = t[0] + ms
        while (t[0] < end) {
            t[0] += 60
            val v = add(level(i++), t[0])
            if (v != Verdict.LISTENING) out += v to t[0]
        }
        return out
    }

    private fun jitter(i: Int) = ((i * 7919) % 11 - 5) / 100f

    @Test fun aQuietRoomEndsAfterAPause() {
        val t = longArrayOf(0)
        val e = EndOfSpeech(0)
        assertTrue(e.feed(t, 500) { 0.1f + jitter(it) }.isEmpty())
        assertEquals(Verdict.SPEECH_STARTED, e.feed(t, 2_000) { 0.7f + jitter(it) }.single().first)
        val end = e.feed(t, 2_000) { 0.1f + jitter(it) }.first()
        assertEquals(Verdict.ENDED, end.first)
        assertTrue(end.second - 2_500 in 1_000..1_400)
    }

    /** A bus: the room alone is louder than the old fixed line. It still ends. */
    @Test fun aNoisyRoomStillEnds() {
        val t = longArrayOf(0)
        val e = EndOfSpeech(0)
        assertTrue(e.feed(t, 800) { 0.5f + jitter(it) }.isEmpty())
        assertEquals(Verdict.SPEECH_STARTED, e.feed(t, 2_500) { 0.82f + jitter(it) }.single().first)
        val end = e.feed(t, 3_000) { 0.5f + jitter(it) }.first()
        assertEquals(Verdict.ENDED, end.first)
        assertTrue(end.second - 3_300 < 1_500)
    }

    @Test fun aShortBreathDoesNotEndIt() {
        val t = longArrayOf(0)
        val e = EndOfSpeech(0)
        e.feed(t, 400) { 0.1f }
        e.feed(t, 1_000) { 0.7f }
        assertTrue(e.feed(t, 600) { 0.1f }.isEmpty())
        assertTrue(e.feed(t, 1_000) { 0.7f }.isEmpty())
    }

    @Test fun nothingSaid() {
        val t = longArrayOf(0)
        val e = EndOfSpeech(0)
        assertEquals(Verdict.NOTHING_SAID, e.feed(t, 7_500) { 0.12f + jitter(it) }.first().first)
    }

    /** Fifteen seconds without a pause (reading something aloud) is not cut. */
    @Test fun aLongSentenceIsNotCut() {
        val t = longArrayOf(0)
        val e = EndOfSpeech(0)
        e.feed(t, 400) { 0.1f + jitter(it) }
        val heard = e.feed(t, 15_000) { 0.7f + jitter(it) }
        assertEquals(listOf(Verdict.SPEECH_STARTED), heard.map { it.first })
    }
}
