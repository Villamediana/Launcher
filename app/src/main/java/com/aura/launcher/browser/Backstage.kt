package com.aura.launcher.browser

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * A screen of the app's own that nobody sees, for the page the assistant is
 * working on while the person does something else.
 *
 * A WebView in no window is a page in a background tab: its clocks slow
 * down, nothing is drawn, and there is no glass to touch. Here it sits in a
 * real window, on a private display that ends in the bin, so a page behaves
 * exactly as it would under a finger. It needs no permission: the display is
 * the app's, and only the app's windows can go on it.
 *
 * It exists only while there is work. Main thread only.
 */
internal class Backstage(private val app: Context) {

    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var stage: Presentation? = null
    private var frame: FrameLayout? = null

    val width: Int get() = app.resources.displayMetrics.widthPixels
    val height: Int get() = (app.resources.displayMetrics.heightPixels * HEIGHT).toInt()

    /** Puts [view] on, taking it from wherever it was. False when the phone would not have it. */
    fun show(view: View): Boolean {
        val frame = frame ?: open() ?: return false
        if (view.parent === frame) return true
        (view.parent as? ViewGroup)?.removeView(view)
        frame.removeAllViews()
        frame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return true
    }

    private fun open(): FrameLayout? = runCatching {
        val pixels = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader = pixels
        // Drawn and thrown away: what matters is that the page believes it is seen.
        pixels.setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() } }, Handler(Looper.getMainLooper()))
        val d = app.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            "launcher-browser", width, height, app.resources.displayMetrics.densityDpi, pixels.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        )
        display = d
        val holder = FrameLayout(app)
        val p = Presentation(app, d.display)
        p.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.WHITE))
            // Never takes the focus from what the person is doing, nor the keyboard. FLAG_ALT_FOCUSABLE_IM
            // must stay out: together with this one it asks for the keyboard instead of refusing it.
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
        p.setCancelable(false)
        p.setContentView(holder)
        p.show()
        stage = p
        frame = holder
        holder
    }.onFailure { Log.w(TAG, "No backstage on this phone; pages are worked on without a finger", it); close() }.getOrNull()

    fun close() {
        frame?.removeAllViews()
        frame = null
        runCatching { stage?.dismiss() }
        stage = null
        runCatching { display?.release() }
        display = null
        runCatching { reader?.close() }
        reader = null
    }

    companion object {
        private const val TAG = "Backstage"
        /** Of the phone's height: about what a page gets between the bars. */
        const val HEIGHT = 0.8f
    }
}
