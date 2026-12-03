package com.aura.launcher.assist

/**
 * When a hands-free question is over: the person spoke, then paused.
 *
 * Loudness is judged against the room, not against a fixed line: a noise
 * floor follows the quietest moments (and rises only slowly), speech is
 * clearly above it, a pause is back near it. A fixed line failed in noisy
 * places — a bus, a street, a fan — where the room alone was "speech" and
 * listening never ended.
 */
class EndOfSpeech(private val startedAt: Long) {

    enum class Verdict { LISTENING, SPEECH_STARTED, ENDED, NOTHING_SAID, TOO_LONG }

    private var floor = -1f
    private var spokeMs = 0L
    private var lastLoudAt = 0L
    private var lastAt = startedAt
    private var started = false

    /** [level] 0–1 at [now] (ms). */
    fun add(level: Float, now: Long): Verdict {
        val step = (now - lastAt).coerceIn(0, 500)
        lastAt = now
        val loud = floor >= 0 && level > floor + SPEECH_ABOVE && level > MIN_SPEECH
        floor = when {
            floor < 0 -> level
            level < floor -> floor + (level - floor) * 0.5f
            // Talking must not lift the room's line much, or a long
            // sentence would end itself; a room that got louder still does.
            loud -> floor + (level - floor) * FLOOR_RISE_TALKING
            else -> floor + (level - floor) * FLOOR_RISE
        }
        if (loud) {
            spokeMs += step
            lastLoudAt = now
        }
        return when {
            !started && spokeMs >= MIN_SPEECH_MS -> { started = true; Verdict.SPEECH_STARTED }
            started && now - lastLoudAt > END_SILENCE_MS -> Verdict.ENDED
            !started && now - startedAt > NOTHING_SAID_MS -> Verdict.NOTHING_SAID
            now - startedAt > MAX_MS -> Verdict.TOO_LONG
            else -> Verdict.LISTENING
        }
    }

    companion object {
        /** How fast the floor creeps up towards louder sound (per sample). */
        const val FLOOR_RISE = 0.01f
        const val FLOOR_RISE_TALKING = 0.003f
        /** Speech is this far above the room. */
        const val SPEECH_ABOVE = 0.16f
        /** And never quieter than this (a silent room is not a voice). */
        const val MIN_SPEECH = 0.2f
        const val MIN_SPEECH_MS = 240L
        const val END_SILENCE_MS = 1_100L
        const val NOTHING_SAID_MS = 7_000L
        const val MAX_MS = 90_000L
    }
}
