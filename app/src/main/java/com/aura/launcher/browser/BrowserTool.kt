package com.aura.launcher.browser

import android.content.res.Resources
import com.aura.launcher.R
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.AssistTool
import com.aura.launcher.ai.Foundry
import com.aura.launcher.assist.Attachments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The browser in the assistant's hands: one function, and what goes through
 * it is whatever the model writes. There is no list of things it can do on a
 * page. It gets the page in words (and as a picture when it asks), writes
 * JavaScript for what it wants to happen, and sees what came of it — the way
 * a person at a keyboard would work in a system they have never seen.
 *
 * One instance per question: it remembers what the model was last shown, and
 * tells only what changed.
 *
 * [alone]: nobody asked just now; it works in pages of its own, out of the
 * person's tabs.
 */
class BrowserTool(private val alone: Boolean = false, private val browser: () -> BrowserHub) : AssistTool {

    /** Made only when it is really used: most questions never open a browser. */
    private val hub by lazy { browser() }

    override val name = "browser"
    override val longHaul = true

    private var shown: Pair<Long, PageNow>? = null

    override val definition: JsonObject = Foundry.function(
        name, DESCRIPTION,
        JsonObject(mapOf(
            "doing" to text("What you are doing now, two to five words in the person's language, shown to them as a step"),
            "url" to text("Go to this address first (or words to search on Google)"),
            "tab" to text("Which tab: its number, or \"new\" (two pages at once, or one to leave as it is). Default: with a url, the tab where that site is already open; without, the one in use"),
            "script" to text("JavaScript to run in the page (the body of an async function)"),
            "look" to flag("true to also get a picture of the screen"),
            "yes" to flag("true to answer yes to the page's own \"are you sure?\" boxes during this script"),
        )),
        listOf("doing"),
    )

    override fun label(args: JsonObject, res: Resources): String =
        args.s("doing")?.take(60) ?: args.s("url")?.let { Address.host(Address.of(it)) } ?: res.getString(R.string.browser_title)

    override suspend fun run(args: JsonObject, host: AssistHost): String = withContext(Dispatchers.Main) {
        val url = args.s("url")
        val tab = tabFor(args.s("tab"), url) ?: return@withContext "error: there is no such tab. ${tabsLine()}"
        if (!alone && hub.current !== tab) hub.select(tab)
        // The page may have been put to rest, or have crashed, since the last step.
        if (tab.view == null && url == null) tab.trouble = null
        tab.news.clear()
        tab.sayYes = args.b("yes")
        val out = StringBuilder()
        try {
            val before = tab.arrivals
            if (url != null) hub.go(tab, url)
            val view = hub.drive(tab)
            // On its way into a window (the browser's, or the one nobody sees): a finger needs a glass.
            withTimeoutOrNull(800) { while (!hub.driver.touchable(view)) delay(16) }
            // A page still on its way would take the script down with it.
            if (url != null) hub.driver.arrive(tab, before)
            if (tab.loading || url != null) hub.driver.page(tab, budget = 1)
            args.s("script")?.let { script ->
                when (val ran = hub.driver.run(tab, script)) {
                    is Ran.Done -> ran.value?.takeIf { it.isNotBlank() }?.let { out.append("Returned: ").append(cut(it, MAX_RETURNED)).append("\n\n") }
                    is Ran.Failed -> out.append("The script stopped: ").append(ran.why.take(600)).append("\n\n")
                    Ran.Moved -> out.append("The page changed while the script ran; anything after that point did not run.\n\n")
                }
            }
        } finally {
            tab.sayYes = false
        }
        // A pop-up may have come to the front.
        val front = hub.driven ?: tab
        if (front.view == null) hub.drive(front)
        val now = hub.driver.page(front)
        (tab.news + if (front !== tab) front.news else emptyList()).forEach { out.append("Note: ").append(it).append('\n') }
        tab.news.clear(); front.news.clear()
        if (now == null) {
            out.append("The page did not open: ").append(front.trouble ?: "it is taking too long; look again in a moment").append(" (").append(shortUrl(front.url)).append(")\n")
        } else {
            out.append(tell(now, shown?.takeIf { it.first == front.id }?.second))
            shown = front.id to now
        }
        if (tabs.size > 1) out.append("\n").append(tabsLine())
        if (args.b("look")) front.view?.let { hub.driver.picture(it, now?.zoom ?: 1.0) }?.let { shot ->
            host.see(listOf(withContext(Dispatchers.Default) { Attachments.fromBitmap("browser", shot, MAX_PICTURE) }))
            out.append("\nPicture attached below, ${shot.width}x${shot.height}: its points are the ones tap(x, y) and drag take")
            if (now != null && (now.left > 1 || now.top > 1)) out.append(", plus ${now.left.toInt()},${now.top.toInt()}, where the zoomed part begins")
            out.append('.')
        }
        out.toString().trim()
    }

    private fun tabFor(which: String?, url: String?): Tab? = when {
        which == "new" -> if (alone) hub.errand() else hub.lend()
        which != null -> which.filter { it.isDigit() }.toIntOrNull()?.let { tabs.getOrNull(it - 1) }
        url != null -> hub.tabFor(Address.of(url), tabs)
        alone -> hub.driven?.takeIf { it in tabs } ?: hub.errand()
        else -> hub.driven ?: hub.current ?: hub.lend()
    }

    private val tabs: List<Tab> get() = if (alone) hub.errands else hub.tabs

    private fun tabsLine() = "Tabs: " + tabs.mapIndexed { i, t ->
        "${i + 1}${if (t === (hub.driven ?: hub.current)) "*" else ""} ${cut(t.name.ifBlank { "(empty)" }, 40)}"
    }.joinToString(" · ")

    companion object {
        private const val MAX_RETURNED = 12_000
        /** Never shrunk on the way: its points have to stay the page's. */
        private const val MAX_PICTURE = 2_400

        private fun text(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
        private fun flag(d: String) = buildJsonObject { put("type", "boolean"); put("description", d) }
        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
        private fun cut(s: String, n: Int) = if (s.length > n) s.take(n) + "… (cut)" else s
        private fun shortUrl(url: String) = Address.tidy(url).let { if (it.length > 160) it.take(160) + "…" else it }

        /**
         * The page for the model. The first time, all of it; after that only
         * the lines that are new, as long as it is still the same page: a
         * long list does not have to be read again because one box was ticked.
         */
        internal fun tell(now: PageNow, before: PageNow?): String = buildString {
            append(now.title.ifBlank { "(no title)" }).append(" — ").append(shortUrl(now.url))
            if (now.height > now.view + 40) append("  [at ").append(now.at * 100 / (now.height - now.view).coerceAtLeast(1)).append("% of the page]")
            append('\n')
            if (now.dialog) append("(a box is open in front; the rest waits behind it)\n")
            val same = before != null && Address.plain(before.url) == Address.plain(now.url) && before.dialog == now.dialog
            if (same) {
                val had = before!!.lines.groupingBy { it }.eachCount().toMutableMap()
                val fresh = now.lines.filter { l -> val n = had[l] ?: 0; if (n > 0) { had[l] = n - 1; false } else true }
                val gone = had.values.sum()
                if (fresh.isEmpty() && gone == 0) { append("(the page is the same as before)"); return@buildString }
                if (fresh.sumOf { it.length } * 2 < now.lines.sumOf { it.length }) {
                    if (fresh.isNotEmpty()) append("New since last time:\n").append(fresh.joinToString("\n"))
                    if (gone > 0) {
                        // On a long page only a stretch is told: what is not in it now may just be further up.
                        val stretch = now.above + now.below + before.above + before.below > 0
                        append(if (fresh.isNotEmpty()) "\n" else "").append("(").append(gone).append(if (stretch) " earlier lines are not in this stretch of the page)" else " earlier lines are gone)")
                    }
                    if (now.below > 0) append("\n(").append(now.below).append(" more lines below)")
                    return@buildString
                }
            }
            if (now.above > 0) append("(").append(now.above).append(" lines above)\n")
            append(now.lines.joinToString("\n").ifBlank { "(nothing written on it: look at the picture)" })
            if (now.below > 0) append("\n(").append(now.below).append(" more lines below: scroll, find or read)")
        }

        private val DESCRIPTION = """
The person's own browser, yours to use freely on any site or system; their logins are there and stay. A call can go to an address and run a script you write in the page, and answers with what the script returned and the page in words: every link, button and field has a number, like [12 button "Save"]. After the first time you get only what changed. The script is plain JavaScript (await, document, fetch, all of it) plus tap, type, pick, wait, scroll, find, read, hold, drag, key and keys (see Browser in your instructions). Do several steps in one script when you can, and return what you want to know.
""".trim()

        /** What the scripts have at hand, for the fixed instructions: a function's own description has a size limit. */
        val HANDBOOK = """
In a browser script, besides plain JavaScript, you have these. A "thing" is a number from the page, the words on it, a CSS selector or an element:
- tap(thing) or tap(x, y); hold(thing); drag(from, to, …) with things or [x, y]: a real finger, anywhere on the page.
- type(field, "text", {enter: true}); pick(list, "option"); keys("text") and key("Enter" | "Escape" | "ctrl+a" …) go to whatever has the focus.
- wait("words" | selector | () => condition | ms); scroll("down" | "up" | "end" | thing).
- find(thing) gives the element; read(thing?) its whole text; show() the whole page again.
All of them are async except find, read and show. When words are not enough (a chart, a map, a drawing, a frame of another site, a layout you do not understand) ask for look and act by position.
""".trim()
    }
}
