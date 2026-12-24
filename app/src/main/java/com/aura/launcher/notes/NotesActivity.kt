package com.aura.launcher.notes

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.aura.launcher.AuraApp
import com.aura.launcher.ui.WithAppLanguage
import com.aura.launcher.ui.defaultLanguageFor
import com.aura.launcher.ui.theme.AuraTheme
import com.aura.launcher.ui.theme.isDark

/** The notes, an app inside the launcher. */
open class NotesActivity : ComponentActivity() {

    /** Lists instead of notes. */
    protected open val lists: Boolean get() = false

    private val app: AuraApp get() = application as AuraApp
    private var open by mutableStateOf<Int?>(null)

    /** What the assistant takes for "this" while the screen is here. */
    private val inFront: () -> Int? = { open }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        open = if (savedInstanceState != null) savedInstanceState.getInt(NOTE).takeIf { it != 0 } else asked(intent)
        setContent {
            val settings by app.currentSettings.collectAsState()
            val dark = settings.themeMode.isDark(this)
            LaunchedEffect(dark) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            WithAppLanguage(settings.language ?: defaultLanguageFor(this)) {
                AuraTheme(mode = settings.themeMode) {
                    NotesScreen(app.notes, lists, open, onOpen = { open = it }, onShare = ::share, onLeave = ::finish)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        asked(intent)?.let { open = it }
    }

    private fun asked(intent: Intent?): Int? = intent?.getIntExtra(NOTE, 0)?.takeIf { it != 0 }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(NOTE, open ?: 0)
    }

    override fun onStart() {
        super.onStart()
        app.openNote = inFront
    }

    override fun onStop() {
        if (app.openNote === inFront) app.openNote = null
        super.onStop()
    }

    private fun share(note: Note) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, note.plain()).putExtra(Intent.EXTRA_SUBJECT, note.name)
        runCatching { startActivity(Intent.createChooser(send, null)) }
    }

    companion object {
        private const val NOTE = "note"

        fun open(context: Context, note: Note) = context.startActivity(
            Intent(context, if (note.isList) ListsActivity::class.java else NotesActivity::class.java).putExtra(NOTE, note.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** The lists, another. */
class ListsActivity : NotesActivity() {
    override val lists: Boolean get() = true
}
