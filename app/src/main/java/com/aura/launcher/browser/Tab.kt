package com.aura.launcher.browser

import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * One tab. Its WebView ([view]) comes and goes: a tab not looked at for a
 * while, or one from the last time the phone was on, is only an address and a
 * title until somebody opens it. Main thread only.
 */
class Tab(val id: Long, url: String, title: String = "", desktop: Boolean = false, val opener: Long? = null) {

    /** Empty: the start page. */
    var url by mutableStateOf(url)
        internal set
    var title by mutableStateOf(title)
        internal set
    var desktop by mutableStateOf(desktop)
        internal set
    var icon by mutableStateOf<Bitmap?>(null)
        internal set
    var loading by mutableStateOf(false)
        internal set
    var progress by mutableIntStateOf(0)
        internal set
    var canGoBack by mutableStateOf(false)
        internal set
    var canGoForward by mutableStateOf(false)
        internal set
    /** Why the page did not open, in the WebView's words; null when it did. */
    var trouble by mutableStateOf<String?>(null)
        internal set
    /** How it looked when it was last on the screen. */
    var picture by mutableStateOf<Bitmap?>(null)
        internal set

    /** Goes up when the page has to be put on the screen again (its process died). */
    internal var lives by mutableIntStateOf(0)

    var view: WebView? = null
        internal set

    /** Back, forward and the scroll, kept while the WebView is away. */
    internal var asleep: Bundle? = null

    /** Goes up with every address the tab arrives at. */
    internal var arrivals = 0
    internal var usedAt = 0L
    /** What the page's own "are you sure?" gets while the assistant is at it. */
    internal var sayYes = false
    /** The last script that did not parse, in the console's words. */
    internal var syntaxError: String? = null

    /** What happened on the way that a script would want to hear about (a file saved, a question answered). */
    internal val news = ArrayDeque<String>()
    internal fun tell(what: String) { news.addLast(what); while (news.size > 8) news.removeFirst() }

    /** The start page. A pop-up has no address either until it goes somewhere, but it is a page, often written on the spot. */
    val blank: Boolean get() = url.isEmpty() && opener == null
    val name: String get() = title.ifBlank { if (url.isEmpty()) "" else Address.host(url) }

    /** Opened by the assistant for itself: it may take it to another site later. The person's own tabs it uses only for the site they are on. */
    internal var lent = false

    fun saved() = SavedTab(id, url, title, desktop)

    /** The activity the page may show its dialogs on, or the app when nobody is looking. */
    internal fun livesIn(context: Context) { (view?.context as? MutableContextWrapper)?.baseContext = context }

    internal fun leaveParent() { (view?.parent as? ViewGroup)?.removeView(view) }
}
