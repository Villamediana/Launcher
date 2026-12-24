package com.aura.launcher.assist

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.aura.launcher.AuraApp
import com.aura.launcher.MainActivity
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.Assistant
import com.aura.launcher.ai.AssistNotice
import com.aura.launcher.ai.Attachment
import com.aura.launcher.ai.inWords
import com.aura.launcher.assist.AttachKind
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import com.aura.launcher.ui.WithAppLanguage
import com.aura.launcher.ui.defaultLanguageFor
import com.aura.launcher.ui.theme.AuraTheme
import com.aura.launcher.ui.toLocale

/**
 * What the phone's assistant button opens: a see-through window over the app
 * in front, with the conversation so far and the pill to speak or write. It
 * listens when asked to, and not before: often one only comes to read.
 *
 * The launcher is offered as the phone's assistant by handling
 * ACTION_ASSIST; Android lists it under Default apps › Digital assistant.
 */
class AssistActivity : ComponentActivity(), AssistHost {

    private val app: AuraApp get() = application as AuraApp
    private lateinit var assistant: Assistant
    private lateinit var voice: Listener

    override val context: Context get() = this
    override val cameraOwner: androidx.lifecycle.LifecycleOwner get() = this

    /** Photos and files that go with the next question. */
    private val pending = androidx.compose.runtime.mutableStateListOf<Attachment>()
    private var camera by androidx.compose.runtime.mutableStateOf(false)

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen()
    }

    private var permitted: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    private val permitLock = kotlinx.coroutines.sync.Mutex()
    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        picking = false
        permitted?.complete(granted)
    }

    /**
     * Another screen of ours is in front for a moment (a picker, a permission
     * dialog): the card must not take that for "closed".
     */
    private var picking = false

    /** Asked on the card, one at a time; the function waits for the answer. */
    override suspend fun permit(permission: String): Boolean = permitLock.withLock {
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) return@withLock true
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (isFinishing) return@withContext false
            val d = kotlinx.coroutines.CompletableDeferred<Boolean>()
            permitted = d
            picking = true
            runCatching { askPermission.launch(permission) }.onFailure { picking = false; d.complete(false) }
            d.await().also { permitted = null }
        }
    }

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        picking = false
        if (granted) camera = true
    }
    private val pickPhotos = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris -> picking = false; attach(uris) }
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> picking = false; attach(uris) }

    /** One after the other (a few big files at once would not fit in memory), within [MAX_PENDING_BYTES]. */
    private fun attach(uris: List<Uri>) {
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            for (uri in uris.take(6)) {
                if (pending.size >= 8) break
                runCatching {
                    val room = MAX_PENDING_BYTES - pending.sumOf { it.data?.size ?: 0 }
                    val a = Attachments.load(this@AssistActivity, uri, maxBytes = room)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Attachments.keep(this@AssistActivity, a) }
                }.onSuccess { pending += it }
                    .onFailure { android.widget.Toast.makeText(this@AssistActivity, it.message ?: "?", android.widget.Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun onAttach(kind: AttachKind) {
        when (kind) {
            AttachKind.CAMERA ->
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera = true
                else { picking = true; askCamera.launch(Manifest.permission.CAMERA) }
            AttachKind.PHOTOS -> runCatching { picking = true; pickPhotos.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                .onFailure { picking = false }
            AttachKind.FILES -> runCatching { picking = true; pickFiles.launch(arrayOf("*/*")) }.onFailure { picking = false }
        }
    }

    /** An attached file, in the app made for it (a PDF in the reader). */
    private fun openFile(a: com.aura.launcher.ai.AttachedNote) {
        val path = a.file ?: return
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", java.io.File(path))
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, a.mime.ifBlank { contentResolver.getType(uri) ?: "*/*" })
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(Intent.createChooser(view, a.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { android.widget.Toast.makeText(this, it.message ?: "?", android.widget.Toast.LENGTH_SHORT).show() }
    }

    private fun send(text: String) {
        assistant.ask(text, this, pending.toList())
        pending.clear()
        askNotificationsOnce()
    }

    /** A question can finish with the card closed: its answer comes as a notification. Asked once. */
    private fun askNotificationsOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("assist", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        prefs.edit().putBoolean("asked_notifications", true).apply()
        lifecycleScope.launch { permit(Manifest.permission.POST_NOTIFICATIONS) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (!intent.getBooleanExtra(EXTRA_VIA_SESSION, false)) ScreenGrab.clear()
        assistant = app.assistant
        assistant.opened(keep = intent.getBooleanExtra(EXTRA_SHOW, false))
        assistant.screen = this
        AssistNotice.clear(this)
        showFound(intent)
        // Opening starts on the pill; the half-written text waits behind the pencil.
        if (savedInstanceState == null) AssistDraft.typing.value = false
        val language = app.currentSettings.value.language ?: defaultLanguageFor(this)
        val hearModel = app.ai.config.value.hearModel
        voice = if (hearModel.isNotBlank()) {
            val prompt = CloudVoice.hint(app.appRepository.apps.value.map { it.displayLabel })
            CloudVoice(this, lifecycleScope, onFailed = ::notHeard) { audio, mime, onDelta ->
                app.foundry.transcribe(audio, mime, hearModel, prompt = prompt, onDelta = onDelta)
            }
        } else {
            Voice(this, language.toLocale().toLanguageTag())
        }

        setContent {
            val settings by app.currentSettings.collectAsState()
            val state by assistant.state.collectAsState()
            val config by app.ai.config.collectAsState()
            val followed by app.follows.list.collectAsState()
            val listening by voice.listening.collectAsState()
            val level by voice.level.collectAsState()
            val partial by voice.partial.collectAsState()
            val transcribing by voice.transcribing.collectAsState()
            WithAppLanguage(settings.language ?: defaultLanguageFor(this@AssistActivity)) {
                AuraTheme(mode = settings.themeMode) {
                    AssistScreen(
                        state = state,
                        ear = Ear(listening, level, partial, transcribing),
                        notReady = !config.ready,
                        onTalk = ::listen,
                        onStopTalking = voice::finish,
                        onSend = ::send,
                        onOpen = ::openUrl,
                        onSetup = ::openSetup,
                        onClose = ::finish,
                        onStartTyping = { assistant.warmCache() },
                        onHold = voice::hold,
                        onStop = assistant::cancel,
                        onConfirm = assistant::confirm,
                        onCancelTalking = voice::stop,
                        pending = pending,
                        onAttach = ::onAttach,
                        onRemoveAttachment = { i -> if (i in pending.indices) pending.removeAt(i) },
                        onUndoMemory = assistant::undoMemory,
                        onOpenFile = ::openFile,
                        followed = followed.count { !it.over },
                        follows = { com.aura.launcher.ui.settings.FollowList(app.follows) },
                        note = { id ->
                            com.aura.launcher.notes.NoteCard(app.notes, id) { com.aura.launcher.notes.NotesActivity.open(this@AssistActivity, it); finish() }
                        },
                        browser = {
                            com.aura.launcher.browser.BrowserPeek(app.browser, writing = AssistDraft.typing.value) {
                                com.aura.launcher.browser.BrowserActivity.open(this@AssistActivity)
                                finish()
                            }
                        },
                    )
                    if (camera) CameraSheet(
                        onShot = { b ->
                            lifecycleScope.launch {
                                val a = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                    Attachments.keep(this@AssistActivity, Attachments.fromBitmap("foto.jpg", b))
                                }
                                if (pending.size < 8) pending += a
                                camera = false
                            }
                        },
                        onClose = { camera = false },
                    )
                }
            }
        }
        assistant.prepare(this)
        if (savedInstanceState == null) askWritten()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.getBooleanExtra(EXTRA_VIA_SESSION, false) && !intent.getBooleanExtra(EXTRA_SHOW, false)) ScreenGrab.clear()
        if (askWritten()) return
        showFound(intent)
        if (!intent.getBooleanExtra(EXTRA_SHOW, false)) pressedAgain()
    }

    /** The button, with the card already there: once to speak, once more to send what was said. Somebody writing is left to it. */
    private fun pressedAgain() = when {
        !app.ai.config.value.ready || AssistDraft.typing.value -> Unit
        voice.listening.value -> voice.finish()
        // Sent, and on its way back in words: starting over would lose it.
        voice.transcribing.value -> Unit
        else -> listen()
    }

    /** Opened from what it found while following something: that is what the card shows. */
    private fun showFound(intent: Intent) {
        val f = intent.getIntExtra(EXTRA_FOLLOW, 0).takeIf { it != 0 }?.let(app.follows::get) ?: return
        assistant.found(f.title, f.told.ifBlank { f.trouble })
    }

    /** Opened with the question already written (from the app search): it goes straight away. */
    private fun askWritten(): Boolean {
        val question = written?.takeIf { it.isNotBlank() } ?: return false
        written = null
        if (!app.ai.config.value.ready) return false
        send(question)
        return true
    }

    private fun listen() {
        if (!voice.available) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        voice.start(onHeard = ::send, onNothing = { }, onSpeech = { assistant.warmCache() })
    }

    /** The words were spoken and got lost on the way: said, instead of the pill going quiet as if nobody had talked. */
    private fun notHeard(why: Exception) {
        val text = getString(com.aura.launcher.R.string.assist_not_heard, why.inWords(resources))
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    private fun openSetup() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, "ia")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }

    /**
     * Most phones never tell an app that the assistant button was let go
     * (the power key stays with the system). The few that pass the key on —
     * a headset button, a dedicated assistant key — get walkie-talkie: let
     * go, and what was said is sent.
     *
     * The framework's own method; androidx only restricts its override of it.
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val assistKey = event.keyCode == android.view.KeyEvent.KEYCODE_ASSIST ||
            event.keyCode == android.view.KeyEvent.KEYCODE_VOICE_ASSIST ||
            event.keyCode == android.view.KeyEvent.KEYCODE_HEADSETHOOK
        if (assistKey && event.action == android.view.KeyEvent.ACTION_UP && voice.listening.value) {
            voice.finish()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun close() = finish()

    override fun onStart() {
        super.onStart()
        // Back from a picker the person left with the home button: nothing will come.
        picking = false
        assistant.screen = this
    }

    override fun onStop() {
        super.onStop()
        voice.stop()
        // A picker or a permission dialog of ours in front: the card is still open underneath.
        if (picking) return
        // Gone from the screen: nothing keeps listening. A question that is
        // still going goes on without the card and ends in a notification.
        permitted?.complete(false)
        if (assistant.working && !isChangingConfigurations) com.aura.launcher.ai.WorkService.start(this)
        if (assistant.screen === this) {
            assistant.screen = null
            // A yes/no nobody can answer now is a no.
            assistant.confirm(false)
        }
        if (!isChangingConfigurations) {
            finish()
            AuraSession.end()
        }
    }

    override fun onDestroy() {
        voice.stop()
        if (assistant.screen === this) assistant.screen = null
        super.onDestroy()
    }

    companion object {
        /** Open to show what is there (the "done" notification), even over a card already open. */
        const val EXTRA_SHOW = "show"
        /** The number of the followed thing the notification was about. */
        const val EXTRA_FOLLOW = "follow"
        /** Opened by the digital-assistant session (the screen behind may have been shared). */
        const val EXTRA_VIA_SESSION = "via_session"
        /**
         * The question on its way to the card. Handed over inside the app and
         * never read from an intent: any app may open this screen, and none
         * but this one may tell the assistant what to do.
         */
        private var written: String? = null

        /** Asks [question] as if it had been typed on the card. */
        fun ask(context: Context, question: String) {
            written = question
            context.startActivity(Intent(context, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        /** All that waits to go with one question, together. */
        private const val MAX_PENDING_BYTES = 25_000_000
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, android.R.anim.fade_out)
    }
}
