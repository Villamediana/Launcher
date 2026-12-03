package com.aura.launcher.assist

import kotlinx.coroutines.flow.StateFlow

/**
 * Something that listens to the person: the phone's own recogniser
 * ([Voice]) or a transcription model on their Foundry ([CloudVoice]).
 */
interface Listener {
    /** 0 (silence) to 1 (loud), for the waves. */
    val level: StateFlow<Float>
    /** The words so far. */
    val partial: StateFlow<String>
    val listening: StateFlow<Boolean>
    /** Listening is over and the words are on their way back. */
    val transcribing: StateFlow<Boolean>
    val available: Boolean

    /** Must be called on the main thread. [onSpeech]: the person started talking. */
    fun start(onHeard: (String) -> Unit, onNothing: () -> Unit, onSpeech: () -> Unit = {})

    /**
     * Walkie-talkie: while held, a pause is not the end; letting go is
     * ([finish] follows). Not held, it stops by itself after a silence.
     */
    fun hold(held: Boolean) = Unit

    /** Stop listening and use what was heard. */
    fun finish()

    /** Stop and throw away. */
    fun stop()
}
