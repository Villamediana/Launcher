package com.aura.launcher.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Listening, with the phone's own speech recogniser.
 *
 * Free and on the phone: no audio goes to the Foundry and no transcription is
 * billed. It ends by itself when the person stops talking; [level] drives the
 * waves in the pill and [partial] shows the words as they are heard.
 */
class Voice(private val context: Context, private val languageTag: String) : Listener {

    private val _level = MutableStateFlow(0f)
    override val level: StateFlow<Float> = _level.asStateFlow()

    private val _partial = MutableStateFlow("")
    override val partial: StateFlow<String> = _partial.asStateFlow()

    private val _listening = MutableStateFlow(false)
    override val listening: StateFlow<Boolean> = _listening.asStateFlow()

    /** The phone hands the words over as it hears them: never a wait at the end. */
    override val transcribing: StateFlow<Boolean> = MutableStateFlow(false)

    private var recognizer: SpeechRecognizer? = null

    override val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    override fun start(onHeard: (String) -> Unit, onNothing: () -> Unit, onSpeech: () -> Unit) {
        stop()
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        _partial.value = ""
        _level.value = 0f
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { _listening.value = true }
            override fun onBeginningOfSpeech() = onSpeech()
            override fun onRmsChanged(rmsdB: Float) {
                // Roughly -2 (silence) to 10 (talking close to the phone).
                _level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { _level.value = 0f }
            override fun onError(error: Int) {
                _listening.value = false
                _level.value = 0f
                val heard = _partial.value
                if (heard.isNotBlank()) onHeard(heard) else onNothing()
            }
            override fun onResults(results: Bundle?) {
                _listening.value = false
                _level.value = 0f
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?: _partial.value
                if (text.isNotBlank()) onHeard(text) else onNothing()
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?.takeIf { it.isNotBlank() }?.let { _partial.value = it }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        _listening.value = true
        r.startListening(intent)
    }

    /** Stop listening and take what was heard so far. */
    override fun finish() {
        recognizer?.stopListening()
    }

    override fun stop() {
        recognizer?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }
        recognizer = null
        _listening.value = false
        _level.value = 0f
    }
}
