package com.aura.launcher.browser

import android.Manifest
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import com.aura.launcher.R

/** Everything a page asks of the browser round it: titles, pop-ups, files, permissions, dialogs. */
internal class TabChrome(private val hub: BrowserHub, private val tab: Tab) : WebChromeClient() {

    override fun onProgressChanged(view: WebView, progress: Int) { tab.progress = progress }

    override fun onReceivedTitle(view: WebView, title: String?) {
        // Before a page has a title the WebView gives its address.
        val t = title.orEmpty().takeUnless { it.startsWith("http") || it == "about:blank" } ?: return
        tab.title = t
        hub.store.titled(tab.url, t)
    }

    override fun onReceivedIcon(view: WebView, icon: Bitmap?) { icon?.let { hub.iconOf(tab, it) } }

    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, result: Message): Boolean {
        if (!isUserGesture && hub.driven !== tab) return false
        val next = hub.open(opener = tab)
        (result.obj as WebView.WebViewTransport).webView = hub.wake(next)
        result.sendToTarget()
        if (hub.driven === tab) { tab.tell("the page opened a new tab, ${(if (next in hub.errands) hub.errands else hub.tabs).indexOf(next) + 1}, now in front"); hub.drive(next) }
        return true
    }

    override fun onCloseWindow(window: WebView) = hub.close(tab)

    override fun onShowFileChooser(view: WebView, answer: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
        val by = hub.window
        if (by == null) { tab.tell("the page asks for a file; the person has to open the browser and choose it"); answer.onReceiveValue(null); return true }
        by.chooseFiles(params) { answer.onReceiveValue(it) }
        return true
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        // Protected songs and films (Spotify and the like). A browser plays them without asking.
        if (request.resources.all { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }) return request.grant(request.resources)
        val by = hub.window ?: return request.deny()
        val asked = request.resources.filter { it in DEVICES }
        if (asked.isEmpty()) return request.deny()
        val res = by.activity.resources
        val what = asked.map { res.getString(if (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE) R.string.browser_camera else R.string.browser_microphone) }
        by.ask(res.getString(R.string.browser_allow, Address.host(request.origin.toString()), what.joinToString(" + "))) { yes ->
            if (!yes) request.deny()
            else by.permit(asked.mapNotNull(DEVICES::get)) { granted -> if (granted) request.grant(asked.toTypedArray()) else request.deny() }
        }
    }

    override fun onGeolocationPermissionsShowPrompt(origin: String, answer: GeolocationPermissions.Callback) {
        val by = hub.window
        if (by == null) { tab.tell("the page asked where the person is and was not told; write the address in it yourself"); return answer.invoke(origin, false, false) }
        val res = by.activity.resources
        by.ask(res.getString(R.string.browser_allow, Address.host(origin), res.getString(R.string.browser_location))) { yes ->
            if (!yes) answer.invoke(origin, false, false)
            else by.permit(listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) { answer.invoke(origin, it, it) }
        }
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        hub.window?.fullscreen(view) { callback.onCustomViewHidden() } ?: callback.onCustomViewHidden()
    }

    override fun onHideCustomView() { hub.window?.fullscreen(null) {} }

    // -- dialogs: the assistant's are answered here and told to it; the person's are ours to draw --
    // (the WebView's own only show when its context is an activity itself, and are otherwise answered "no" unseen)

    private val byHand get() = hub.driven !== tab

    override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
        val by = hub.window
        when {
            !byHand -> { tab.tell("the page said: \"${message.orEmpty().take(300)}\""); result.confirm() }
            by == null -> result.confirm()
            else -> by.tellPerson(message.orEmpty()) { result.confirm() }
        }
        return true
    }

    override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
        val by = hub.window
        fun answer(yes: Boolean) = if (yes) result.confirm() else result.cancel()
        when {
            !byHand -> {
                val yes = tab.sayYes
                tab.tell("the page asked \"${message.orEmpty().take(300)}\" and was told ${if (yes) "yes" else "no (send yes: true with the script if the person wants it)"}")
                answer(yes)
            }
            by == null -> answer(false)
            else -> by.ask(message.orEmpty(), ::answer)
        }
        return true
    }

    override fun onJsPrompt(view: WebView, url: String?, message: String?, default: String?, result: JsPromptResult): Boolean {
        val by = hub.window
        when {
            !byHand -> { tab.tell("the page asked for a text (\"${message.orEmpty().take(200)}\") and got none"); result.cancel() }
            by == null -> result.cancel()
            else -> by.askText(message.orEmpty(), default.orEmpty()) { if (it == null) result.cancel() else result.confirm(it) }
        }
        return true
    }

    override fun onJsBeforeUnload(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
        val by = hub.window
        if (!byHand || by == null) result.confirm()
        else by.ask(by.activity.getString(R.string.browser_leave)) { if (it) result.confirm() else { result.cancel(); hub.stayed(tab) } }
        return true
    }

    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
        if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR && "SyntaxError" in message.message()) {
            tab.syntaxError = message.message().removePrefix("Uncaught ").take(200)
        }
        return true
    }

    private companion object {
        val DEVICES = mapOf(
            PermissionRequest.RESOURCE_VIDEO_CAPTURE to Manifest.permission.CAMERA,
            PermissionRequest.RESOURCE_AUDIO_CAPTURE to Manifest.permission.RECORD_AUDIO,
        )
    }
}
