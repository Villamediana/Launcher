package com.aura.launcher.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import com.aura.launcher.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/** A page as it can be told in words: what is written on it, what can be touched, each with a number. */
@Serializable
data class PageNow(
    val url: String = "",
    val title: String = "",
    /** Something in front locks the rest (a dialog): only that is listed. */
    val dialog: Boolean = false,
    val lines: List<String> = emptyList(),
    /** Lines left out before and after, on a long page. */
    val above: Int = 0,
    val below: Int = 0,
    val at: Int = 0,
    val height: Int = 0,
    val view: Int = 0,
    /** Page units to screen units, and where the visible part begins when it is zoomed in. */
    val zoom: Double = 1.0,
    val left: Double = 0.0,
    val top: Double = 0.0,
    val loading: Boolean = false,
)

/** How a script ended. */
sealed interface Ran {
    /** To the end; [value] is what it returned. */
    data class Done(val value: String?) : Ran
    data class Failed(val why: String) : Ran
    /** The page went away under it (a link, a form sent): what was left did not run. */
    data object Moved : Ran
}

/**
 * Runs JavaScript in a tab the way a person's hands and eyes would be used:
 * the script finds things by the words on them, and a tap is a finger on the
 * glass, which the page cannot tell from the real one.
 *
 * The script goes in together with res/raw/page.js, which gives it tap, type,
 * wait and the rest. Nothing of the launcher is exposed to the page: there is
 * no JavaScript interface. The script leaves its answer on the window and it
 * is collected from here. Main thread only.
 */
class PageDriver(private val context: Context) {

    private val library: String by lazy { context.resources.openRawResource(R.raw.page).bufferedReader().use { it.readText() } }
    private val ids = AtomicLong()

    /** Runs [script] on [tab]. The page may take its time, but not more than [limitMs]. */
    suspend fun run(tab: Tab, script: String, limitMs: Long = RUN_LIMIT_MS): Ran {
        val view = tab.view ?: return Ran.Failed("the tab is closed")
        val id = "r${ids.incrementAndGet()}"
        val arrivals = tab.arrivals
        tab.syntaxError = null
        val started = view.eval(wrap(library, script, id, touchable(view)))
        if (started == null) {
            // The whole thing did not even parse: the console has the reason.
            delay(30)
            return if (tab.arrivals != arrivals) Ran.Moved else Ran.Failed("the script did not run: " + (tab.syntaxError ?: "check its syntax"))
        }
        var finished = false
        try {
            val end = withTimeoutOrNull(limitMs) {
                var pause = 15L
                while (true) {
                    delay(pause)
                    pause = (pause + 10).coerceAtMost(60)
                    if (tab.view !== view) return@withTimeoutOrNull Ran.Moved
                    val peeked = view.eval("(function(){var s=window[Symbol.for('launcher.page')];return s?JSON.stringify(s.peek('$id')):null})()")
                    val step = peeked?.let { runCatching { JSON.decodeFromString<Step>(it) }.getOrNull() }
                        ?: return@withTimeoutOrNull Ran.Moved
                    step.want?.let { hand(view, it); view.eval("window[Symbol.for('launcher.page')]?.did('$id',${it.n})"); pause = 15 }
                    if (step.done) return@withTimeoutOrNull step.error?.let { Ran.Failed(it) } ?: Ran.Done(step.value)
                }
                @Suppress("UNREACHABLE_CODE") Ran.Moved
            }
            finished = end != null
            return end ?: Ran.Failed("it was still going after ${limitMs / 1000} s, so it was stopped")
        } finally {
            if (!finished && tab.view === view) view.evaluateJavascript("window[Symbol.for('launcher.page')]?.halt('$id')", null)
        }
    }

    /**
     * Until [tab] gets somewhere after [before] arrivals: a new page, an error
     * instead of one, or a file where a page was expected.
     */
    suspend fun arrive(tab: Tab, before: Int) {
        var toldAt = 0L
        withTimeoutOrNull(ARRIVE_LIMIT_MS) {
            while (tab.trouble == null) {
                // A page left open goes on living until the next one is there: it changes its own
                // address, says things. None of that is the page that was asked for.
                if (tab.arrivals != before && !stillThere(tab)) return@withTimeoutOrNull
                if (tab.news.isNotEmpty()) {
                    if (toldAt == 0L) toldAt = SystemClock.uptimeMillis()
                    if (SystemClock.uptimeMillis() - toldAt > NEWS_MS) return@withTimeoutOrNull
                }
                delay(20)
            }
        }
    }

    /** Marks the page in [view] as the one being left, for [arrive]. */
    fun leave(view: WebView) = view.evaluateJavascript("window[$LEFT]=1", null)

    private suspend fun stillThere(tab: Tab) = tab.view?.eval("window[$LEFT]?'old':''") == "old"

    /** The page once it is still, as words. Follows it through redirects. */
    suspend fun page(tab: Tab, budget: Int = PAGE_BUDGET): PageNow? = withTimeoutOrNull(ARRIVE_LIMIT_MS) {
        while (true) {
            if (tab.trouble != null || tab.view == null) return@withTimeoutOrNull null
            when (val ran = run(tab, "await settle(); return page($budget);", 15_000)) {
                is Ran.Done -> {
                    val now = ran.value?.let { runCatching { JSON.decodeFromString<PageNow>(it) }.getOrNull() }
                    // The empty page between two addresses is not where it was going.
                    if (now != null && !(now.url == "about:blank" && tab.loading)) return@withTimeoutOrNull now
                }
                else -> Unit
            }
            delay(150)
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    /** What the page looks like, one dot per page unit at its [zoom]: a point on it is a point to tap. */
    fun picture(view: WebView, zoom: Double): Bitmap? {
        if (view.width <= 0 || view.height <= 0) return null
        val unit = (view.resources.displayMetrics.density * zoom.coerceIn(0.2, 8.0)).toFloat()
        return runCatching {
            val shot = Bitmap.createBitmap((view.width / unit).toInt(), (view.height / unit).toInt(), Bitmap.Config.ARGB_8888)
            shot.eraseColor(Color.WHITE)
            Canvas(shot).apply { scale(1 / unit, 1 / unit); translate(-view.scrollX.toFloat(), -view.scrollY.toFloat()) }.also(view::draw)
            shot
        }.getOrNull()
    }

    private suspend fun hand(view: WebView, want: Want) {
        when {
            want.path.isNotEmpty() -> finger(view, want.path, want.ms)
            want.key != null -> { hold(view); press(view, want.key) }
            want.text != null -> { hold(view); typeInto(view, want.text) }
        }
    }

    /** Keys go to the view that has the focus, and then to the field inside it. */
    private fun hold(view: WebView) { if (!view.hasFocus()) view.requestFocus() }

    /** A finger down on the first point, along the others if there are more, and up at the end. */
    private suspend fun finger(view: WebView, path: List<List<Double>>, ms: Long) {
        val density = view.resources.displayMetrics.density
        val right = (view.width - 1f).coerceAtLeast(0f)
        val bottom = (view.height - 1f).coerceAtLeast(0f)
        val points = path.filter { it.size >= 2 }.map { (x, y) ->
            (x * density).toFloat().coerceIn(0f, right) to (y * density).toFloat().coerceIn(0f, bottom)
        }
        if (points.isEmpty() || view.height <= 0) return
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, at: Pair<Float, Float>) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.first, at.second, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            view.onTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, points.first())
        if (points.size == 1) delay(ms.coerceIn(TAP_MS, 5_000)) else {
            // Held a moment first, so a thing that is picked up by holding is picked up.
            delay(120)
            for ((a, b) in points.zipWithNext()) for (i in 1..DRAG_STEPS) {
                val t = i / DRAG_STEPS.toFloat()
                send(MotionEvent.ACTION_MOVE, a.first + (b.first - a.first) * t to a.second + (b.second - a.second) * t)
                delay(16)
            }
            delay(60)
        }
        send(MotionEvent.ACTION_UP, points.last())
    }

    private fun press(view: WebView, name: String) {
        val parts = name.split('+').map { it.trim() }.filter { it.isNotEmpty() }
        val code = keyCode(parts.lastOrNull().orEmpty()) ?: return
        val meta = parts.dropLast(1).fold(0) { m, k -> m or (MODIFIERS[k.lowercase()] ?: 0) }
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            view.dispatchKeyEvent(KeyEvent(now, SystemClock.uptimeMillis(), action, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD))
        }
    }

    /** The way a keyboard app writes, accents and emoji included; as key presses when no field is listening. */
    private suspend fun typeInto(view: WebView, text: String) {
        val field = runCatching { view.onCreateInputConnection(EditorInfo()) }.getOrNull()
        if (field != null && runCatching { field.commitText(text, 1) }.getOrDefault(false)) return
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        for (c in text) { map.getEvents(charArrayOf(c))?.forEach(view::dispatchKeyEvent); delay(12) }
    }

    /** A page off the screen gets no fingers: its script presses things itself. */
    fun touchable(view: WebView) = view.isAttachedToWindow && view.windowVisibility == View.VISIBLE && view.isShown && view.width > 0

    private suspend fun WebView.eval(js: String): String? = withTimeoutOrNull(EVAL_LIMIT_MS) {
        suspendCancellableCoroutine { cont ->
            evaluateJavascript(js) { raw ->
                if (cont.isActive) cont.resume(raw?.let { runCatching { (JSON.parseToJsonElement(it) as? JsonPrimitive)?.contentOrNull }.getOrNull() })
            }
        }
    }

    @Serializable
    private data class Step(val done: Boolean = false, val value: String? = null, val error: String? = null, val want: Want? = null)

    @Serializable
    private data class Want(
        val n: Int,
        val path: List<List<Double>> = emptyList(),
        val ms: Long = TAP_MS,
        val key: String? = null,
        val text: String? = null,
    )

    companion object {
        internal val JSON = Json { ignoreUnknownKeys = true }
        const val RUN_LIMIT_MS = 60_000L
        private const val EVAL_LIMIT_MS = 10_000L
        private const val ARRIVE_LIMIT_MS = 25_000L
        /** A file in place of a page is told, and no page comes. A page that does come is here sooner than this. */
        private const val NEWS_MS = 2_500L
        private const val LEFT = "Symbol.for('launcher.left')"
        private const val TAP_MS = 55L
        private const val DRAG_STEPS = 14
        private val MODIFIERS = mapOf(
            "ctrl" to (KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON), "control" to (KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON),
            "shift" to (KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON), "alt" to (KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON),
        )

        /** "Enter", "ArrowDown", "a", "7" — the names a web page uses — as Android's code. */
        internal fun keyCode(name: String): Int? = when (name.lowercase()) {
            "enter", "return" -> KeyEvent.KEYCODE_ENTER
            "escape", "esc" -> KeyEvent.KEYCODE_ESCAPE
            "tab" -> KeyEvent.KEYCODE_TAB
            "backspace" -> KeyEvent.KEYCODE_DEL
            "delete" -> KeyEvent.KEYCODE_FORWARD_DEL
            "arrowdown", "down" -> KeyEvent.KEYCODE_DPAD_DOWN
            "arrowup", "up" -> KeyEvent.KEYCODE_DPAD_UP
            "arrowleft", "left" -> KeyEvent.KEYCODE_DPAD_LEFT
            "arrowright", "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "home" -> KeyEvent.KEYCODE_MOVE_HOME
            "end" -> KeyEvent.KEYCODE_MOVE_END
            "pageup" -> KeyEvent.KEYCODE_PAGE_UP
            "pagedown" -> KeyEvent.KEYCODE_PAGE_DOWN
            "space", " " -> KeyEvent.KEYCODE_SPACE
            else -> name.singleOrNull()?.lowercaseChar()?.let { c ->
                when (c) {
                    in 'a'..'z' -> KeyEvent.KEYCODE_A + (c - 'a')
                    in '0'..'9' -> KeyEvent.KEYCODE_0 + (c - '0')
                    else -> null
                }
            } ?: Regex("f(\\d{1,2})").matchEntire(name.lowercase())?.groupValues?.get(1)?.toInt()?.takeIf { it in 1..12 }?.let { KeyEvent.KEYCODE_F1 + it - 1 }
        }

        const val PAGE_BUDGET = 7_000

        /** The script inside the library, ready for the page. */
        internal fun wrap(library: String, script: String, id: String, touch: Boolean): String {
            // The newline ends a comment the script may finish with.
            val at = library.indexOf(SLOT)
            return (library.substring(0, at) + script + "\n" + library.substring(at + SLOT.length))
                .let { it.substring(0, it.lastIndexOf(ENDS)) + "})(\"$id\", $touch)" }
        }

        private const val SLOT = "/*SCRIPT*/"
        private const val ENDS = "})(\"__ID__\", __TOUCH__)"
    }
}
