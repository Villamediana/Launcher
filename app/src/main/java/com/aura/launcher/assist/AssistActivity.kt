package com.aura.launcher.assist

import android.Manifest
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
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.aura.launcher.AuraApp
import com.aura.launcher.MainActivity
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.Assistant
import com.aura.launcher.ui.WithAppLanguage
import com.aura.launcher.ui.defaultLanguageFor
import com.aura.launcher.ui.theme.AuraTheme
import com.aura.launcher.ui.toLocale

/**
 * What the phone's assistant button opens: a see-through window over the app
 * in front, the pill listening straight away.
 *
 * The launcher is offered as the phone's assistant by handling
 * ACTION_ASSIST; Android lists it under Default apps › Digital assistant.
 */
class AssistActivity : ComponentActivity(), AssistHost {

    private val app: AuraApp get() = application as AuraApp
    private lateinit var assistant: Assistant
    private lateinit var voice: Listener

    override val context: Context get() = this

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        assistant = Assistant(app, lifecycleScope)
        val language = app.currentSettings.value.language ?: defaultLanguageFor(this)
        val hearModel = app.ai.config.value.hearModel
        voice = if (hearModel.isNotBlank()) {
            val prompt = CloudVoice.hint(app.appRepository.apps.value.map { it.displayLabel })
            CloudVoice(this, lifecycleScope) { audio, mime, onDelta ->
                app.foundry.transcribe(audio, mime, hearModel, prompt = prompt, onDelta = onDelta)
            }
        } else {
            Voice(this, language.toLocale().toLanguageTag())
        }

        setContent {
            val settings by app.currentSettings.collectAsState()
            val state by assistant.state.collectAsState()
            val config by app.ai.config.collectAsState()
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
                        onSend = { assistant.ask(it, this) },
                        onOpen = ::openUrl,
                        onSetup = ::openSetup,
                        onClose = ::finish,
                        onStartTyping = { assistant.warmCache() },
                        onHold = voice::hold,
                        onConfirm = assistant::confirm,
                        onCancelTalking = voice::stop,
                    )
                }
            }
        }
        assistant.prepare(this)
        if (savedInstanceState == null && app.ai.config.value.ready) listen()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The button pressed again while open: listen again.
        if (app.ai.config.value.ready) listen()
    }

    private fun listen() {
        if (!voice.available) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        assistant.cancel()
        voice.start(onHeard = { assistant.ask(it, this) }, onNothing = { }, onSpeech = { assistant.warmCache() })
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
     */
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

    override fun onStop() {
        super.onStop()
        // Gone from the screen: nothing keeps listening or working in the dark.
        voice.stop()
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        voice.stop()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, android.R.anim.fade_out)
    }
}
