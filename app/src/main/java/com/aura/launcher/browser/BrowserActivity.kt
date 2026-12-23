package com.aura.launcher.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.aura.launcher.AuraApp
import com.aura.launcher.assist.AssistActivity
import com.aura.launcher.ui.WithAppLanguage
import com.aura.launcher.ui.defaultLanguageFor
import com.aura.launcher.ui.theme.AuraTheme
import com.aura.launcher.ui.theme.isDark

/** Something the page wants the person to answer, over everything. */
internal sealed interface Question {
    /** What the page would have been told had nobody answered: it never waits for ever. */
    fun drop()

    data class Note(val text: String, val read: () -> Unit) : Question { override fun drop() = read() }
    data class YesNo(val text: String, val answer: (Boolean) -> Unit) : Question { override fun drop() = answer(false) }
    data class Text(val text: String, val start: String, val answer: (String?) -> Unit) : Question { override fun drop() = answer(null) }
    data class Login(val where: String, val answer: (Pair<String, String>?) -> Unit) : Question { override fun drop() = answer(null) }
}

/**
 * The browser's screen. The tabs live in [BrowserHub]; this shows them and
 * lends the pages what only an activity has: file pickers, permission
 * dialogs, the full screen.
 */
class BrowserActivity : ComponentActivity(), BrowserWindow {

    private val app: AuraApp get() = application as AuraApp
    private val hub: BrowserHub get() = app.browser

    override val activity: Activity get() = this

    /** In front: only then does the page sit in this window. */
    private var started by mutableStateOf(false)
    private var question by mutableStateOf<Question?>(null)
    private var video by mutableStateOf<View?>(null)
    private var leaveVideo: () -> Unit = {}

    private var onFiles: ((Array<Uri>?) -> Unit)? = null
    private val files = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val picked = r.data?.clipData?.let { c -> Array(c.itemCount) { c.getItemAt(it).uri } }
            ?: WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data)
        onFiles?.invoke(picked.takeIf { r.resultCode == RESULT_OK })
        onFiles = null
    }
    private var onPermit: ((Boolean) -> Unit)? = null
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        onPermit?.invoke(got.isNotEmpty() && got.values.any { it })
        onPermit = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) take(intent)
        if (hub.current == null) hub.open()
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
                    BrowserScreen(
                        hub = hub, inFront = started, question = question, video = video,
                        onAnswered = { question = null },
                        onLeaveVideo = { leaveVideo() },
                        onAssistant = { startActivity(Intent(this, AssistActivity::class.java)) },
                        onShare = ::share, onOutside = ::openOutside,
                        onLeave = { moveTaskToBack(true) },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        val url = intent?.getStringExtra(EXTRA_URL)?.takeIf(Address::isWeb) ?: return
        intent.removeExtra(EXTRA_URL)
        hub.open(url)
    }

    override fun onStart() {
        super.onStart()
        hub.shownIn(this)
        started = true
    }

    override fun onStop() {
        started = false
        hub.hiddenFrom(this)
        super.onStop()
    }

    override fun onDestroy() {
        // Whoever was waiting for an answer gets one: a page left hanging never asks again.
        onFiles?.invoke(null)
        onPermit?.invoke(false)
        question?.drop()
        super.onDestroy()
    }

    // ---------------------------------------------------- BrowserWindow --

    override fun chooseFiles(params: WebChromeClient.FileChooserParams, answer: (Array<Uri>?) -> Unit) {
        onFiles?.invoke(null)
        onFiles = answer
        val intent = params.createIntent()
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        // ".xlsx, .csv" is not a type Android knows how to filter by: everything is shown.
        val types = params.acceptTypes.filter { it.contains('/') }
        intent.type = types.singleOrNull() ?: "*/*"
        if (types.size > 1 && types.size == params.acceptTypes.size) intent.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
        runCatching { files.launch(intent) }.onFailure { onFiles = null; answer(null) }
    }

    private fun put(q: Question) {
        question?.drop()
        question = q
    }

    override fun tellPerson(text: String, read: () -> Unit) = put(Question.Note(text, read))
    override fun ask(question: String, answer: (Boolean) -> Unit) = put(Question.YesNo(question, answer))
    override fun askText(question: String, start: String, answer: (String?) -> Unit) = put(Question.Text(question, start, answer))
    override fun askLogin(where: String, answer: (Pair<String, String>?) -> Unit) = put(Question.Login(where, answer))

    override fun permit(permissions: List<String>, answer: (Boolean) -> Unit) {
        val missing = permissions.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return answer(true)
        onPermit?.invoke(false)
        onPermit = answer
        this.permissions.launch(missing.toTypedArray())
    }

    override fun fullscreen(view: View?, leave: () -> Unit) {
        video = view
        leaveVideo = leave
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (view != null) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun share(tab: Tab) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tab.url).putExtra(Intent.EXTRA_SUBJECT, tab.name)
        runCatching { startActivity(Intent.createChooser(send, null)) }
    }

    private fun openOutside(tab: Tab) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(tab.url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
    }

    companion object {
        private const val EXTRA_URL = "url"

        /** Opens the browser as it was left, or on [url] in a tab of its own. */
        fun open(context: Context, url: String? = null) {
            context.startActivity(
                Intent(context, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (url != null) putExtra(EXTRA_URL, url) },
            )
        }
    }
}
