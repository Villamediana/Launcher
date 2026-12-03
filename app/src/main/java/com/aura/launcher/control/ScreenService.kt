package com.aura.launcher.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** An AccessibilityNodeInfo seen as a [UiNode]. Children are read once, on demand. */
private class AndroidNode(val info: AccessibilityNodeInfo) : UiNode {
    override val className get() = info.className?.toString()
    override val text get() = info.text?.toString()
    override val description get() = info.contentDescription?.toString()
    override val hint get() = if (Build.VERSION.SDK_INT >= 26) info.hintText?.toString() else null
    override val viewId get() = info.viewIdResourceName
    override val clickable get() = info.isClickable
    override val longClickable get() = info.isLongClickable
    override val editable get() = info.isEditable
    override val scrollable get() = info.isScrollable
    override val checkable get() = info.isCheckable
    override val checked get() = info.isChecked
    override val focused get() = info.isFocused
    override val enabled get() = info.isEnabled
    override val selected get() = info.isSelected
    override val visible get() = info.isVisibleToUser
    override val bounds: Box by lazy { Rect().also(info::getBoundsInScreen).let { Box(it.left, it.top, it.right, it.bottom) } }
    override val children: List<UiNode> by lazy {
        (0 until info.childCount).mapNotNull { info.getChild(it)?.let(::AndroidNode) }
    }
}

/** What the agent sees in one look. */
data class Screen(
    val app: String,
    val packageName: String,
    val elements: List<Element>,
    val protected: Boolean,
    val width: Int,
    val height: Int,
)

/**
 * The launcher's hands and eyes on other apps, for the screen agent only.
 *
 * Reads the screen as a list of elements (no pixels unless asked), acts by
 * accessibility actions or a drawn gesture, and shows the agent's pill on
 * top. Switched on and off by [ScreenSwitch] around each task, or by hand in
 * Android's settings; a banking app coming to the front while no task runs
 * switches it off either way.
 */
class ScreenService : AccessibilityService() {

    internal var overlay: AgentOverlay? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlay = AgentOverlay(this)
        // Switched on by hand for a task that was waiting for it.
        ScreenAgent.onServiceReady(application as com.aura.launcher.AuraApp)
    }

    /** When the screen last changed (not counting the launcher's own pill). */
    @Volatile
    private var lastChange = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (event.packageName?.toString() != packageName) lastChange = SystemClock.uptimeMillis()
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (Protected.isProtected(this, pkg) && !ScreenAgent.running) {
            // Nothing to do here, and a bank checks for exactly this. Turned
            // on by hand, the service switches itself off (quietly: no
            // notice); the next task that needs it asks for it again.
            if (ScreenSwitch.canToggle(this)) ScreenSwitch.turnOff(this) else disableSelf()
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        overlay?.hide()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        overlay?.hide()
        instance = null
        super.onDestroy()
    }

    /**
     * While a task runs the service also hears every change on screen, to
     * know when an app has settled; the rest of the time it hears only
     * window changes, so being on costs next to nothing.
     */
    fun watchClosely(on: Boolean) {
        val info = serviceInfo ?: return
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            (if (on) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED else 0)
        info.notificationTimeout = if (on) 50 else 100
        runCatching { serviceInfo = info }
    }

    /**
     * Waits until the screen stops changing: at least [min] ms after an
     * action, then until nothing changed for [quiet] ms, never more than
     * [max] ms (a video or a spinner never goes quiet).
     */
    suspend fun settle(min: Long = 220, quiet: Long = 280, max: Long = 1_600) {
        val start = SystemClock.uptimeMillis()
        delay(min)
        while (SystemClock.uptimeMillis() - start < max) {
            if (SystemClock.uptimeMillis() - lastChange >= quiet) return
            delay(40)
        }
    }

    // ------------------------------------------------------------- reading --

    fun read(): Screen {
        val metrics = resources.displayMetrics
        val screen = Box(0, 0, metrics.widthPixels, metrics.heightPixels)
        val appWindows = runCatching { windows }.getOrDefault(emptyList())
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
            .sortedByDescending { it.layer }
        val active = rootInActiveWindow
        val roots = buildList {
            active?.let { add(it) }
            appWindows.mapNotNull { it.root }
                .filter { it.packageName != packageName && it.packageName != active?.packageName }
                .filter { it.packageName?.toString()?.startsWith("com.android.systemui") != true }
                .forEach { add(it) }
        }
        val pkg = active?.packageName?.toString().orEmpty()
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        if (Protected.isProtected(this, pkg)) {
            return Screen(label, pkg, emptyList(), protected = true, screen.width, screen.height)
        }
        val elements = UiTree.elements(roots.map(::AndroidNode), screen)
        return Screen(label, pkg, elements, protected = false, screen.width, screen.height)
    }

    /** What the app behind the assistant's card shows, as text. */
    sealed interface Behind {
        data class Text(val app: String, val text: String) : Behind
        data object Protected : Behind
        data object Nothing : Behind
    }

    /**
     * The text of the app the person was looking at when they opened the
     * assistant — the topmost app window that is not the launcher's own.
     */
    fun readBehind(): Behind {
        val metrics = resources.displayMetrics
        val root = runCatching { windows }.getOrDefault(emptyList())
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .firstOrNull { it.packageName != packageName && it.packageName?.toString()?.startsWith("com.android.systemui") != true }
            ?: return Behind.Nothing
        val pkg = root.packageName?.toString().orEmpty()
        if (Protected.isProtected(this, pkg)) return Behind.Protected
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        val text = UiTree.text(listOf(AndroidNode(root)), Box(0, 0, metrics.widthPixels, metrics.heightPixels))
        return if (text.isBlank()) Behind.Nothing else Behind.Text(label, text)
    }

    /** A small JPEG of the screen, base64, for when the list is not enough (API 30+). */
    suspend fun screenshot(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        overlay?.setVisible(false)
        return try {
            suspendCancellableCoroutine { cont ->
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val hardware = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        result.hardwareBuffer.close()
                        val soft = hardware?.copy(Bitmap.Config.ARGB_8888, false)
                        hardware?.recycle()
                        if (soft == null) { cont.resume(null); return }
                        val scale = 720f / soft.width
                        val small = Bitmap.createScaledBitmap(soft, 720, (soft.height * scale).toInt(), true)
                        val out = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 70, out)
                        cont.resume(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                    }
                    override fun onFailure(errorCode: Int) = cont.resume(null)
                })
            }
        } finally {
            overlay?.setVisible(true)
        }
    }

    // ------------------------------------------------------------- acting --

    fun click(e: Element, long: Boolean = false): Boolean {
        overlay?.pulse(e.bounds.centerX, e.bounds.centerY)
        val info = (e.node as? AndroidNode)?.info
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        if (info != null && (if (long) info.isLongClickable else info.isClickable) && info.performAction(action)) return true
        return tapAt(e.bounds.centerX, e.bounds.centerY, if (long) 650 else 60)
    }

    fun type(e: Element, text: String, submit: Boolean): Boolean {
        val info = (e.node as? AndroidNode)?.info ?: return false
        overlay?.pulse(e.bounds.centerX, e.bounds.centerY)
        info.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val ok = info.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
        )
        if (ok && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            info.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return ok
    }

    fun scroll(e: Element?, forward: Boolean, screenW: Int, screenH: Int): Boolean {
        val info = (e?.node as? AndroidNode)?.info
        if (info != null && info.isScrollable) {
            if (info.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true
        }
        val box = e?.bounds ?: Box(0, 0, screenW, screenH)
        val x = box.centerX.toFloat()
        val top = box.top + box.height * 0.25f
        val bottom = box.top + box.height * 0.75f
        return swipe(x, if (forward) bottom else top, x, if (forward) top else bottom)
    }

    fun global(action: Int) = performGlobalAction(action)

    private fun tapAt(x: Int, y: Int, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return gesture(GestureDescription.StrokeDescription(path, 0, durationMs))
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        return gesture(GestureDescription.StrokeDescription(path, 0, 320))
    }

    /** A drawn gesture, with the pill out of its way until it ends. */
    private fun gesture(stroke: GestureDescription.StrokeDescription): Boolean {
        overlay?.letTouchesThrough(true)
        val done = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { overlay?.letTouchesThrough(false) }
            override fun onCancelled(gestureDescription: GestureDescription?) { overlay?.letTouchesThrough(false) }
        }
        val sent = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), done, null)
        if (!sent) overlay?.letTouchesThrough(false)
        return sent
    }

    companion object {
        @Volatile
        var instance: ScreenService? = null
            private set
    }
}
