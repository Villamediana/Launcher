package com.aura.launcher.browser

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.aura.launcher.R

/** Where a tab is and where it is going. */
internal class TabClient(private val hub: BrowserHub, private val tab: Tab) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val scheme = request.url.scheme?.lowercase()
        if (scheme in INSIDE) return false
        hub.stayed(tab)
        // Another app's address: only when a person's finger asked for it, never by the page alone.
        val by = hub.window
        if (by == null || hub.driven === tab || !request.hasGesture()) {
            tab.tell("the page tried to open another app ($scheme:), which was not done")
            return true
        }
        openOutside(by, request.url)?.let { view.loadUrl(it) }
        return true
    }

    /** Starts the app made for [uri]; the web page to show instead when there is none. */
    private fun openOutside(by: BrowserWindow, uri: Uri): String? {
        val intent = runCatching {
            if (uri.scheme == "intent") Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, uri)
        }.getOrNull() ?: return null
        val instead = intent.getStringExtra("browser_fallback_url")?.takeIf(Address::isWeb)
        // A page may name an address, not a door inside some app.
        intent.addCategory(Intent.CATEGORY_BROWSABLE).setComponent(null)
        intent.selector = null
        val opened = runCatching { by.activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!opened && instead == null) by.say(by.activity.getString(R.string.browser_no_app))
        return instead.takeUnless { opened }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        tab.loading = true
        tab.trouble = null
        if (url != "about:blank" && Address.host(url) != Address.host(tab.url)) {
            tab.icon = null
            hub.quieten(tab)
        }
        if (url != "about:blank") tab.url = url
    }

    override fun onPageFinished(view: WebView, url: String) {
        tab.loading = false
        hub.arrived(tab)
    }

    /** Also when a page changes its own address without loading, as most systems do now. */
    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        tab.arrivals++
        view.evaluateJavascript(hub.pageStart, null)
        if (url == "about:blank") return
        tab.canGoBack = view.canGoBack()
        tab.canGoForward = view.canGoForward()
        // What the assistant looks at by itself, day after day, is not where the person has been.
        if (!isReload && tab !in hub.errands) hub.store.visited(url, tab.title.takeIf { Address.host(tab.url) == Address.host(url) }.orEmpty())
        tab.url = url
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        // -1 with no words is a load given up on purpose (a download, a new address on top).
        if (request.isForMainFrame && error.errorCode != ERROR_UNKNOWN) tab.trouble = error.description?.toString().orEmpty().ifBlank { "?" }
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        val by = hub.window
        // Only a machine of one's own is worth the question; on the open web this is how one gets robbed.
        if (by == null || hub.driven === tab || !Address.isPrivate(error.url)) {
            handler.cancel()
            if (Address.host(error.url) == Address.host(tab.url)) tab.trouble = "certificate"
            return
        }
        by.ask(by.activity.getString(R.string.browser_certificate, Address.host(error.url))) { yes ->
            if (yes) handler.proceed() else { handler.cancel(); tab.trouble = "certificate" }
        }
    }

    override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String?) {
        val by = hub.window
        if (by == null) { tab.tell("$host asks for a name and password; the person has to open the browser and type them"); return handler.cancel() }
        by.askLogin(host) { login -> if (login == null) handler.cancel() else handler.proceed(login.first, login.second) }
    }

    /** Without this the whole launcher would go down with the page. */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        if (tab.view === view) hub.died(tab) else view.destroy()
        return true
    }

    private companion object {
        val INSIDE = setOf("http", "https", "about", "blob", "data", "javascript")
    }
}
