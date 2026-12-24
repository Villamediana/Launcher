package com.aura.launcher.assist

import android.app.assist.AssistStructure
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What was on the screen when the assistant button was pressed: the picture
 * and the text Android hands a digital assistant (with "Use screenshot" /
 * "Use text from screen" on). Kept only until the next press; never saved.
 */
object ScreenGrab {
    @Volatile private var picture: Bitmap? = null
    @Volatile private var words: String? = null
    @Volatile private var at = 0L
    /** A press through the voice service is under way (the screenshot may still be coming). */
    @Volatile var pending = false
        private set
    /** This card was opened by the voice service (so the screen was asked for). */
    @Volatile var wasAsked = false
        private set
    /** The last press found the card already in front. */
    @Volatile private var again = false

    /** Opened some other way: nothing from an earlier press may be taken for this screen. */
    fun clear() { picture = null; words = null; pending = false; wasAsked = false }
    private fun reset() { picture = null; words = null; at = System.currentTimeMillis(); pending = true; wasAsked = true }
    /**
     * The assistant button. Pressed [again], with the card already in front, the screen behind it was
     * handed over before: what comes now would be a picture of the card.
     */
    fun pressed(again: Boolean) { this.again = again; if (!again) reset() }
    fun put(bitmap: Bitmap?) { if (again && !pending) return; picture = bitmap; pending = false }
    fun putText(text: String?) { if (!again) words = text?.takeIf { it.isNotBlank() } }

    /** The latest grab, waiting a moment for one that is still on its way. */
    suspend fun latest(): Pair<Bitmap?, String?> {
        if (pending) withTimeoutOrNull(2_000) { while (pending) delay(50) }
        return picture to words
    }

    /** All the words of the screen behind, in reading order, without repeats. */
    fun textOf(structure: AssistStructure?, max: Int = 6_000): String? {
        structure ?: return null
        val seen = LinkedHashSet<String>()
        fun walk(node: AssistStructure.ViewNode?) {
            node ?: return
            listOfNotNull(node.text?.toString(), node.contentDescription?.toString(), node.hint?.takeIf { node.text.isNullOrBlank() })
                .map { it.trim() }.filter { it.isNotEmpty() }.forEach { seen += it }
            for (i in 0 until node.childCount) walk(node.getChildAt(i))
        }
        for (i in 0 until structure.windowNodeCount) walk(structure.getWindowNodeAt(i).rootViewNode)
        return seen.joinToString("\n").let { if (it.length > max) it.take(max) + "…" else it }.ifBlank { null }
    }
}

/** Being the phone's digital assistant through the official service (see the manifest). */
class AuraVoiceService : VoiceInteractionService()

class AuraSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AuraSession(this)
}

/** No window of its own: it only opens the assistant's card and catches the screenshot. */
class AuraSession(context: Context) : VoiceInteractionSession(context) {

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 29) setUiEnabled(false)
        current = this
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        ScreenGrab.pressed(again = (context.applicationContext as? com.aura.launcher.AuraApp)?.assistant?.screen != null)
        // Nothing will come when the person left "Use screenshot" off.
        if (showFlags and SHOW_WITH_SCREENSHOT == 0) ScreenGrab.put(null)
        val open = Intent(context, AssistActivity::class.java).putExtra(AssistActivity.EXTRA_VIA_SESSION, true)
        if (Build.VERSION.SDK_INT >= 29) startAssistantActivity(open)
        else {
            context.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            // Android 8–9: the screenshot only comes to a session still showing; it hides once it has it (or soon anyway).
            if (!ScreenGrab.pending) hide()
            else android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ runCatching { hide() } }, 1_200)
        }
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        ScreenGrab.put(screenshot?.let { runCatching { it.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() })
        if (Build.VERSION.SDK_INT < 29) runCatching { hide() }
    }

    @Deprecated("Older Android")
    @Suppress("DEPRECATION")
    override fun onHandleAssist(data: Bundle?, structure: AssistStructure?, content: android.app.assist.AssistContent?) {
        ScreenGrab.putText(ScreenGrab.textOf(structure))
    }

    override fun onHide() {
        super.onHide()
        if (ScreenGrab.pending) ScreenGrab.put(null)
        if (current === this) current = null
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var current: AuraSession? = null

        /** The card closed: the session ends with it. */
        fun end() {
            runCatching { current?.finish() }
            current = null
        }
    }
}

/**
 * The assistant's recogniser, as Android requires one: it passes everything
 * to the phone's own recogniser (Google's when there is one), so whatever
 * asks the phone for speech recognition keeps working.
 */
class AuraRecognitionService : RecognitionService() {
    private var inner: SpeechRecognizer? = null

    override fun onStartListening(intent: Intent, callback: Callback) {
        val other = otherRecognizer()
        if (other == null) { runCatching { callback.error(SpeechRecognizer.ERROR_CLIENT) }; return }
        inner?.destroy()
        inner = SpeechRecognizer.createSpeechRecognizer(this, other).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { runCatching { callback.readyForSpeech(params ?: Bundle()) } }
                override fun onBeginningOfSpeech() { runCatching { callback.beginningOfSpeech() } }
                override fun onRmsChanged(rmsdB: Float) { runCatching { callback.rmsChanged(rmsdB) } }
                override fun onBufferReceived(buffer: ByteArray?) { runCatching { callback.bufferReceived(buffer ?: ByteArray(0)) } }
                override fun onEndOfSpeech() { runCatching { callback.endOfSpeech() } }
                override fun onError(error: Int) { runCatching { callback.error(error) } }
                override fun onResults(results: Bundle?) { runCatching { callback.results(results ?: Bundle()) } }
                override fun onPartialResults(partialResults: Bundle?) { runCatching { callback.partialResults(partialResults ?: Bundle()) } }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(intent)
        }
    }

    override fun onStopListening(callback: Callback) { inner?.stopListening() }
    override fun onCancel(callback: Callback) { inner?.cancel() }

    override fun onDestroy() {
        inner?.destroy()
        inner = null
        super.onDestroy()
    }

    private fun otherRecognizer(): ComponentName? {
        val found = packageManager.queryIntentServices(Intent(SERVICE_INTERFACE), 0)
            .map { it.serviceInfo }
            .filter { it.packageName != packageName }
        val pick = found.firstOrNull { it.packageName == "com.google.android.googlequicksearchbox" }
            ?: found.firstOrNull { it.packageName.startsWith("com.google.") }
            ?: found.firstOrNull()
        return pick?.let { ComponentName(it.packageName, it.name) }
    }
}
