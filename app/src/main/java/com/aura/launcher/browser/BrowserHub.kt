package com.aura.launcher.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.aura.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What a page may ask of whoever is looking at it. */
interface BrowserWindow {
    val activity: Activity
    /** The files picked, or null when the person gave up. */
    fun chooseFiles(params: android.webkit.WebChromeClient.FileChooserParams, answer: (Array<android.net.Uri>?) -> Unit)
    /** Something the page says, until the person has read it. */
    fun tellPerson(text: String, read: () -> Unit)
    /** A line of text the page asks for; null when the person gave up. */
    fun askText(question: String, start: String, answer: (String?) -> Unit)
    /** A yes or no, in a dialog. */
    fun ask(question: String, answer: (Boolean) -> Unit)
    /** A name and a password, for a system that asks before showing any page. */
    fun askLogin(where: String, answer: (Pair<String, String>?) -> Unit)
    /** Android's own permission (camera, microphone, location). */
    fun permit(permissions: List<String>, answer: (Boolean) -> Unit)
    /** A video filling the screen; null when it goes back into the page. */
    fun fullscreen(view: View?, leave: () -> Unit)
    fun say(text: String)
}

/**
 * The browser inside the launcher: its tabs, and the one place both the
 * person and the assistant reach them through — so what one opens the other
 * sees, logins included.
 *
 * It belongs to the app, not to a screen. The screen comes and goes; the tabs
 * stay as they were, and the assistant can work in one with the browser
 * closed. Cookies, session ones too, are kept by the WebView across restarts,
 * and nothing here ever deletes them. Main thread only.
 */
class BrowserHub(private val app: Context, private val scope: CoroutineScope) {

    val store = BrowserStore(File(app.filesDir, "browser"))
    val driver = PageDriver(app)
    private val backstage = Backstage(app)
    internal val downloads = Downloads(this, app, scope, driver)
    /** See res/raw/files.js. */
    internal val pageStart: String by lazy { script(R.raw.files) }
    /** See res/raw/sound.js. */
    private val soundRule: String by lazy { script(R.raw.sound) }
    private fun script(id: Int) = app.resources.openRawResource(id).bufferedReader().use { it.readText() }

    val tabs = mutableStateListOf<Tab>()
    var current by mutableStateOf<Tab?>(null)
        private set

    /**
     * Pages open for something the assistant looks at by itself, with nobody
     * asking. They are not tabs: the person never finds one in the way, and
     * nothing of them is left when the look is over. The logins are the same.
     */
    internal val errands = ArrayList<Tab>()

    /** The tab the assistant worked in last. */
    val worked: Tab? get() = driven ?: lastDriven?.takeIf { it in tabs }
    private var lastDriven: Tab? = null

    /** The tab the assistant is working in, while it is. */
    var driven by mutableStateOf<Tab?>(null)
        private set

    /** A finger of the person's came down on the page since the assistant's last step. */
    private var byPerson by mutableStateOf(false)

    /**
     * Only the assistant's hands are on [tab]: a field it touches is no reason for
     * the keyboard to come up. The person touching the page may well want to write.
     */
    internal fun handsFree(tab: Tab) = driven === tab && !byPerson

    /** The person's own finger on the page, and not one of [PageDriver]'s. */
    internal fun touched() { byPerson = true }

    /** The browser's own screen, when it is in front. */
    var window by mutableStateOf<BrowserWindow?>(null)
        private set

    init {
        // As it was left. Nothing is loaded until it is looked at.
        store.saved.tabs.forEach { tabs += Tab(it.id, it.url, it.title, it.desktop) }
        current = tabs.firstOrNull { it.id == store.saved.current } ?: tabs.lastOrNull()
    }

    private var lastId = tabs.maxOfOrNull { it.id } ?: 0L

    // --------------------------------------------------------------- tabs --

    /** Opens [url] ("" is the start page) in a new tab, next to the one it came from. */
    fun open(url: String = "", opener: Tab? = null, show: Boolean = true): Tab {
        if (opener != null && opener in errands) return Tab(++lastId, url, opener = opener.id).also { errands += it }
        // One empty tab is enough.
        if (url.isEmpty() && opener == null) tabs.firstOrNull { it.blank }?.let { if (show) select(it); return it }
        val tab = Tab(++lastId, url, opener = opener?.id)
        tabs.add(if (opener != null) (tabs.indexOf(opener) + 1).coerceAtLeast(0) else tabs.size, tab)
        if (show) select(tab)
        saveSoon()
        return tab
    }

    fun select(tab: Tab) {
        current?.takeIf { it !== tab }?.let { it.view?.takeIf { _ -> it !== driven }?.onPause() }
        current = tab
        tab.usedAt = System.currentTimeMillis()
        saveSoon()
    }

    /** A page for an errand: see [errands]. */
    fun errand(): Tab = Tab(++lastId, "").also { it.lent = true; errands += it }

    /** The look is over: its pages go, and only they. */
    fun endErrands() {
        if (driven in errands) release()
        errands.toList().forEach(::close)
    }

    fun close(tab: Tab) {
        if (errands.remove(tab)) {
            val atWork = driven === tab
            if (atWork) driven = null
            drop(tab)
            if (atWork) errands.firstOrNull { it.id == tab.opener }?.let(::drive)
            return
        }
        val i = tabs.indexOf(tab)
        if (i < 0) return
        tabs.remove(tab)
        val atWork = driven === tab
        if (atWork) driven = null
        if (tab.view?.parent === home) home = null
        drop(tab)
        if (current === tab) (tabs.firstOrNull { it.id == tab.opener } ?: tabs.getOrNull(i) ?: tabs.lastOrNull()).let { next ->
            current = null
            if (next != null) select(next)
            // A sign-in box that did its job closes itself: the assistant goes back to the page that opened it.
            if (atWork && next != null && next.id == tab.opener) drive(next)
        }
        saveSoon()
    }

    /** Goes to what was typed, in [tab]. */
    fun go(tab: Tab, typed: String) {
        val url = Address.of(typed)
        tab.url = url
        tab.loading = true
        tab.title = ""
        tab.trouble = null
        tab.asleep = null
        val had = tab.view
        val view = wake(tab)
        if (had != null) {
            // To another place on the same page there is no page to leave.
            val within = '#' in url && url.substringBefore('#') == had.url?.substringBefore('#')
            if (!within) driver.leave(view)
            view.loadUrl(url)
        }
    }

    fun reload(tab: Tab) {
        tab.trouble = null
        tab.view?.let { if (it.url.isNullOrEmpty() || it.url == "about:blank") it.loadUrl(tab.url) else it.reload() }
    }

    fun setDesktop(tab: Tab, on: Boolean) {
        tab.desktop = on
        tab.view?.let { dress(it, on); it.reload() }
        saveSoon()
    }

    // ------------------------------------------------------------ WebView --

    /** The tab's WebView, made and loaded if it was away. */
    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun wake(tab: Tab): WebView {
        tab.usedAt = System.currentTimeMillis()
        tab.view?.let { return it }
        val view = WebView(MutableContextWrapper(window?.activity ?: app))
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportMultipleWindows(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        hush(view)
        dress(view, tab.desktop)
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            // Single sign-on lives in the other site's cookies.
            setAcceptThirdPartyCookies(view, true)
        }
        view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        view.webViewClient = TabClient(this, tab)
        view.webChromeClient = TabChrome(this, tab)
        view.setDownloadListener { url, agent, disposition, mime, _ -> downloads.start(tab, url, agent, disposition, mime) }
        // Stopping one page's clock stops them all; this one is about to be used.
        view.resumeTimers()
        paused = false
        tab.view = view
        val back = tab.asleep
        tab.asleep = null
        if (back == null || view.restoreState(back) == null) if (tab.url.isNotEmpty()) view.loadUrl(tab.url)
        thin(keep = tab)
        return view
    }

    /** Quiet until touched, by our rule instead of the WebView's (see sound.js). One too old to take ours keeps its own. */
    private fun hush(view: WebView) {
        view.settings.mediaPlaybackRequiresUserGesture = runCatching {
            val takes = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            if (takes) WebViewCompat.addDocumentStartJavaScript(view, soundRule, setOf("*"))
            !takes
        }.getOrDefault(true)
    }

    /** A phone's browser, or a computer's. */
    private fun dress(view: WebView, desktop: Boolean) {
        view.settings.userAgentString = userAgent(WebSettings.getDefaultUserAgent(app), desktop)
    }

    /** Puts the tab to rest: what it takes to come back is kept, the page's memory is given up. */
    private fun rest(tab: Tab) {
        val view = tab.view ?: return
        tab.asleep = Bundle().takeIf { view.saveState(it) != null }
        drop(tab)
    }

    private fun drop(tab: Tab) {
        val view = tab.view ?: return
        tab.view = null
        tab.loading = false
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    /** The page's process died (memory, a crash). The launcher goes on; the tab loads again when seen. */
    internal fun died(tab: Tab) {
        drop(tab)
        tab.lives++
    }

    /** At most [MAX_AWAKE] pages in memory; the ones not used for longest rest first. */
    private fun thin(keep: Tab, most: Int = MAX_AWAKE) {
        val awake = tabs.filter { it.view != null && it !== keep && it !== current && it !== driven }.sortedBy { it.usedAt }
        awake.take((awake.size + 1 - most).coerceAtLeast(0)).forEach(::rest)
    }

    fun trim(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && level != ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) return
        tabs.filter { it !== driven && (it !== current || window == null) }.forEach(::rest)
    }

    // -------------------------------------------------------------- shown --

    /** The browser's screen came to the front, or left it. */
    fun shownIn(w: BrowserWindow) {
        window = w
        breathe()
        tabs.forEach { it.livesIn(w.activity) }
        current?.let { tab ->
            tab.view?.onResume()
            // While the screen was away the page went to the card or backstage, or was put to
            // rest for its memory: either way it has to be put back in its place.
            if (tab.view == null || tab.view?.parent !== home) tab.lives++
        }
    }

    fun hiddenFrom(w: BrowserWindow) {
        if (window !== w) return
        window = null
        tabs.forEach { it.livesIn(app) }
        // A stopped screen draws nothing more, not even its own goodbye: the page is taken off it here.
        driven?.let(::goBackstage)
        CookieManager.getInstance().flush()
        save()
        holdBreath()
    }

    /** Puts the tab's page in [frame], taking it from wherever it was. */
    fun mount(tab: Tab, frame: FrameLayout) {
        // The phone's WebView can be missing for a moment while the store updates it. A page that
        // does not open is a page that does not open; the launcher must not go with it.
        val view = runCatching { wake(tab) }.getOrElse { tab.trouble = it.message ?: "WebView"; return }
        if (view.parent === frame) return
        tab.leaveParent()
        frame.removeAllViews()
        frame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.onResume()
        if (window != null) {
            home = frame
            // Looked at by the person, it is theirs now.
            if (tab !== driven) tab.lent = false
        }
    }

    /** Where the browser's own screen shows its page. */
    private var home: FrameLayout? = null

    fun unmount(tab: Tab, frame: FrameLayout) {
        if (home === frame) home = null
        if (tab.view?.parent !== frame) return
        tab.leaveParent()
        // The person looked away; the assistant goes on where it was.
        if (tab === driven) goBackstage(tab)
    }

    private fun goBackstage(tab: Tab) {
        val view = tab.view ?: return
        if (backstage.show(view)) { view.onResume(); return }
        // Without one, at least a page with a size: scripts still work, fingers do not.
        view.measure(View.MeasureSpec.makeMeasureSpec(backstage.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(backstage.height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, backstage.width, backstage.height)
    }

    /** Pages run only while somebody uses them: the person looking, or the assistant working. */
    private fun breathe() {
        (tabs + errands).firstNotNullOfOrNull { it.view }?.resumeTimers()
        paused = false
    }

    private fun holdBreath() {
        if (window != null || driven != null || paused) return
        tabs.forEach { it.view?.onPause() }
        val any = tabs.firstNotNullOfOrNull { it.view } ?: return
        any.pauseTimers()
        paused = true
    }

    private var paused = false

    // ---------------------------------------------------------- assistant --

    /**
     * The tab for the assistant to go to [url] in: the one where that site is
     * already open, the person's included. Another site never takes a tab of
     * theirs away: it goes in one of the assistant's own, new if there is none.
     */
    fun tabFor(url: String, among: List<Tab> = tabs): Tab {
        if (among === errands) return driven?.takeIf { it in errands } ?: errand()
        val site = Address.site(url)
        val there = tabs.filter { Address.isWeb(it.url) && Address.site(it.url) == site }
        return driven?.takeIf { it in there }
            ?: there.maxWithOrNull(compareBy({ Address.plain(it.url) == Address.plain(url) }, { it === current }, { it.usedAt }))
            ?: listOfNotNull(driven, current).plus(tabs).firstOrNull { it.lent || it === current && it.blank }
            ?: lend()
    }

    /** A new tab of the assistant's own. */
    fun lend(): Tab = open().also { it.lent = true }

    /** The assistant takes hold of [tab]. It is on its feet, laid out, and running, whoever is looking. */
    fun drive(tab: Tab): WebView {
        val view = wake(tab)
        driven = tab
        byPerson = false
        if (tab !in errands) lastDriven = tab
        breathe()
        view.onResume()
        // Pop-ups are how many systems open their next screen; the finger here is the assistant's.
        view.settings.javaScriptCanOpenWindowsAutomatically = true
        if (!view.isAttachedToWindow || view.windowVisibility != View.VISIBLE) goBackstage(tab)
        stayUp()
        return view
    }

    /** The phone in a pocket does not stop a task halfway: the processor stays up while there is work, and not a minute more. */
    private fun stayUp() { working = true; runCatching { awake.acquire(STAY_UP_MS) } }
    private var working = false

    private val awake by lazy {
        app.getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "launcher:browser").apply { setReferenceCounted(false) }
    }

    private fun backstageDone() {
        driven?.let(::keepPicture)
        backstage.close()
        if (working) { working = false; if (awake.isHeld) awake.release() }
    }

    /** The question is over: the tab stays as the assistant left it. */
    fun release() {
        backstageDone()
        val tab = driven ?: return
        driven = null
        tab.view?.settings?.javaScriptCanOpenWindowsAutomatically = false
        CookieManager.getInstance().flush()
        save()
        holdBreath()
    }

    /** How the page looks now, for the list of tabs and the assistant's card. */
    fun keepPicture(tab: Tab) {
        val v = tab.view ?: return
        if (v.width <= 0 || v.height <= 0) return
        runCatching {
            val k = PICTURE_PX.toFloat() / v.width
            val b = Bitmap.createBitmap(PICTURE_PX, (PICTURE_PX * 1.25f).toInt(), Bitmap.Config.RGB_565)
            b.eraseColor(android.graphics.Color.WHITE)
            v.draw(android.graphics.Canvas(b).apply { scale(k, k); translate(-v.scrollX.toFloat(), -v.scrollY.toFloat()) })
            tab.picture = b
        }
    }

    /** The page seemed to be leaving and is not (it handed over a file, or an address for another app). */
    internal fun stayed(tab: Tab) {
        tab.loading = false
        tab.view?.evaluateJavascript("(function(){var s=window[Symbol.for('launcher.page')];if(s)s.leaving=0})()", null)
    }

    // ------------------------------------------------------------- saving --

    internal fun arrived(tab: Tab) {
        tab.view?.let { v -> tab.canGoBack = v.canGoBack(); tab.canGoForward = v.canGoForward() }
        CookieManager.getInstance().flush()
        saveSoon()
    }

    internal fun iconOf(tab: Tab, icon: Bitmap) {
        tab.icon = icon
        val url = tab.url
        scope.launch(Dispatchers.IO) { store.keepIcon(url, icon) }
    }

    private var saving: Job? = null

    private fun saveSoon() {
        saving?.cancel()
        saving = scope.launch { delay(1_500); save() }
    }

    fun save() {
        store.keepTabs(tabs.filter { Address.isWeb(it.url) }.map { it.saved() }, current?.id ?: 0)
        scope.launch { withContext(Dispatchers.IO) { store.write() } }
    }

    companion object {
        private const val MAX_AWAKE = 4
        private const val PICTURE_PX = 480
        /** Renewed at every step, so it only runs out when a step hangs. */
        private const val STAY_UP_MS = 3 * 60 * 1000L

        /**
         * The browser as it introduces itself: the phone's own Chrome engine,
         * without the mark of a page embedded in some app, which many systems
         * answer with a cut-down version or a refusal.
         */
        fun userAgent(default: String, desktop: Boolean): String {
            val plain = default.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
            if (!desktop) return plain
            return plain.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile ", " ")
        }
    }
}
