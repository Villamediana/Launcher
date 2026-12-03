package com.aura.launcher.assist

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.log10

/**
 * Listening with a transcription model on the person's Foundry
 * (gpt-4o-mini-transcribe and the like): far better than most phones' own
 * recogniser with names, accents and mixed languages.
 *
 * The voice is recorded on the phone (Opus, about 3 KB a second) and sent
 * once listening ends; the words stream back. Listening ends when the
 * person lets go of the pill (walkie-talkie) or, when not held, after a
 * short silence once they have spoken.
 */
class CloudVoice(
    private val context: Context,
    private val scope: CoroutineScope,
    private val transcribe: suspend (audio: File, mime: String, onDelta: (String) -> Unit) -> String,
) : Listener {

    private val _level = MutableStateFlow(0f)
    override val level: StateFlow<Float> = _level.asStateFlow()
    private val _partial = MutableStateFlow("")
    override val partial: StateFlow<String> = _partial.asStateFlow()
    private val _listening = MutableStateFlow(false)
    override val listening: StateFlow<Boolean> = _listening.asStateFlow()
    private val _transcribing = MutableStateFlow(false)
    override val transcribing: StateFlow<Boolean> = _transcribing.asStateFlow()
    override val available: Boolean get() = true

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var watch: Job? = null
    private var sending: Job? = null
    private var held = false
    private var onHeard: (String) -> Unit = {}
    private var onNothing: () -> Unit = {}

    /** Opus in Ogg where the phone has it (Android 10+), AAC in MP4 before. */
    private val ogg = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    private val mime get() = if (ogg) "audio/ogg" else "audio/mp4"

    override fun start(onHeard: (String) -> Unit, onNothing: () -> Unit, onSpeech: () -> Unit) {
        stop()
        this.onHeard = onHeard
        this.onNothing = onNothing
        _partial.value = ""
        _level.value = 0f
        val out = File(context.cacheDir, if (ogg) "voice.ogg" else "voice.m4a").also { it.delete() }
        val r = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder())
        val ok = runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            if (ogg) {
                r.setOutputFormat(MediaRecorder.OutputFormat.OGG)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            } else {
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            }
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(24_000)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
        }.onFailure { Log.w(TAG, "Could not record", it) }.isSuccess
        if (!ok) {
            runCatching { r.release() }
            onNothing()
            return
        }
        recorder = r
        file = out
        _listening.value = true
        watch = scope.launch { watchVoice(onSpeech) }
    }

    /** The waves, and the end of a hands-free question: a pause after speaking. */
    private suspend fun watchVoice(onSpeech: () -> Unit) {
        val started = System.currentTimeMillis()
        var spokeAt = 0L
        var quietSince = 0L
        while (scope.isActive && _listening.value) {
            delay(SAMPLE_MS)
            val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
            val db = if (amp > 0) 20 * log10(amp / 32_767.0) else -90.0
            val level = ((db + 50) / 44).toFloat().coerceIn(0f, 1f)
            _level.value = level
            val now = System.currentTimeMillis()
            if (level >= SPEECH_LEVEL) {
                if (spokeAt == 0L) onSpeech()
                spokeAt = now
                quietSince = 0L
            } else if (quietSince == 0L) {
                quietSince = now
            }
            if (held) continue
            when {
                spokeAt == 0L && now - started > NOTHING_SAID_MS -> { stop(); onNothing(); return }
                spokeAt != 0L && quietSince != 0L && now - quietSince > END_SILENCE_MS -> { finish(); return }
                now - started > MAX_MS -> { finish(); return }
            }
        }
    }

    override fun hold(held: Boolean) {
        this.held = held
    }

    override fun finish() {
        val r = recorder ?: return
        val audio = file ?: return
        recorder = null
        watch?.cancel()
        _listening.value = false
        _level.value = 0f
        val recorded = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        // A tap too short to hold any audio: MediaRecorder refuses to stop.
        if (!recorded || audio.length() < MIN_BYTES) { onNothing(); return }
        _transcribing.value = true
        sending = scope.launch {
            val text = try {
                transcribe(audio, mime) { delta -> _partial.value += delta }.trim()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Transcription failed", e)
                ""
            } finally {
                _transcribing.value = false
                withContext(kotlinx.coroutines.NonCancellable) { audio.delete() }
            }
            if (text.isNotBlank()) onHeard(text) else onNothing()
        }
    }

    override fun stop() {
        watch?.cancel()
        sending?.cancel()
        recorder?.let { r -> runCatching { r.stop() }; runCatching { r.release() } }
        recorder = null
        file?.delete()
        held = false
        _listening.value = false
        _transcribing.value = false
        _level.value = 0f
    }

    private companion object {
        const val TAG = "CloudVoice"
        const val SAMPLE_MS = 60L
        const val SPEECH_LEVEL = 0.35f
        const val END_SILENCE_MS = 1_300L
        const val NOTHING_SAID_MS = 7_000L
        const val MAX_MS = 90_000L
        const val MIN_BYTES = 1_500L
    }
}
