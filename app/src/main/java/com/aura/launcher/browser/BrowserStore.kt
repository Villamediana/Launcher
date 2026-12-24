package com.aura.launcher.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.aura.launcher.apps.normalizeText
import com.aura.launcher.data.readTextAtomically
import com.aura.launcher.data.writeTextAtomically
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class SavedTab(val id: Long, val url: String, val title: String = "", val desktop: Boolean = false)

/** A page that was opened: how often, when last, and whether it is kept on the start page. */
@Serializable
data class Site(val url: String, val title: String = "", val visits: Int = 1, val at: Long = 0, val pinnedAt: Long = 0) {
    val pinned: Boolean get() = pinnedAt > 0
}

@Serializable
data class Saved(val tabs: List<SavedTab> = emptyList(), val current: Long = 0, val sites: List<Site> = emptyList())

/**
 * The browser's own memory: the tabs that were open, the pages visited and
 * the ones pinned. On the phone only, and out of every backup.
 *
 * The logins are not here: they are cookies and site storage, which the
 * WebView keeps in the app's private folder. Nothing in the launcher ever
 * clears them.
 */
class BrowserStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    private val json = Json { ignoreUnknownKeys = true }
    private val file = File(dir, "state.json")

    var saved: Saved = runCatching {
        if (file.isFile) json.decodeFromString<Saved>(file.readTextAtomically()) else Saved()
    }.onFailure { Log.w(TAG, "Unreadable browser state; starting over", it) }.getOrDefault(Saved())
        private set

    val sites: List<Site> get() = saved.sites

    fun keepTabs(tabs: List<SavedTab>, current: Long) { saved = saved.copy(tabs = tabs, current = current) }

    /** A page was opened. The same page again counts, whatever its query was. */
    fun visited(url: String, title: String) {
        if (!Address.isWeb(url)) return
        val key = Address.plain(url)
        val old = saved.sites.firstOrNull { Address.plain(it.url) == key }
        val site = Site(
            url = if (old?.pinned == true) old.url else Address.tidy(url),
            title = title.ifBlank { old?.title.orEmpty() }.take(120),
            visits = (old?.visits ?: 0) + 1, at = clock(), pinnedAt = old?.pinnedAt ?: 0,
        )
        val rest = saved.sites.filter { it !== old }
        // Pinned ones never fall off the end.
        val room = MAX_SITES - 1 - rest.count { it.pinned }
        saved = saved.copy(sites = listOf(site) + rest.filter { it.pinned } + rest.filterNot { it.pinned }.sortedByDescending { it.at }.take(room))
    }

    fun titled(url: String, title: String) = change(url) { it.copy(title = title.take(120)) }

    fun pin(url: String, title: String, on: Boolean) {
        val key = Address.plain(url)
        if (saved.sites.none { Address.plain(it.url) == key }) saved = saved.copy(sites = saved.sites + Site(url, title.take(120), 0, clock()))
        change(url) { it.copy(pinnedAt = if (on) clock() else 0, url = if (on) url else it.url, title = title.ifBlank { it.title }.take(120)) }
    }

    fun isPinned(url: String) = Address.plain(url).let { key -> saved.sites.any { it.pinned && Address.plain(it.url) == key } }

    fun forget(url: String) {
        val key = Address.plain(url)
        saved = saved.copy(sites = saved.sites.filterNot { Address.plain(it.url) == key })
    }

    private fun change(url: String, block: (Site) -> Site) {
        val key = Address.plain(url)
        saved = saved.copy(sites = saved.sites.map { if (Address.plain(it.url) == key) block(it) else it })
    }

    /**
     * What the start page shows: the pinned pages in the order they were
     * pinned, then the most opened page of each site.
     */
    fun start(limit: Int = 12): List<Site> {
        val pinned = saved.sites.filter { it.pinned }.sortedBy { it.pinnedAt }
        val hosts = pinned.map { Address.host(it.url) }.toSet()
        val often = saved.sites.filterNot { it.pinned || isSearch(it.url) }
            .groupBy { Address.host(it.url) }
            .filterKeys { it !in hosts }
            .mapNotNull { (_, pages) -> pages.maxByOrNull { it.visits } to pages.sumOf { it.visits } }
            .filter { it.second >= 2 }
            .sortedByDescending { it.second }
            .mapNotNull { it.first }
        return (pinned + often).take(maxOf(limit, pinned.size))
    }

    /** Pages for what is being typed: every word somewhere in the title or the address. */
    fun suggest(typed: String, limit: Int = 6): List<Site> {
        val words = normalizeText(typed).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val now = clock()
        return saved.sites.filterNot { isSearch(it.url) }.mapNotNull { s ->
            val host = normalizeText(Address.host(s.url))
            val text = normalizeText(s.title) + " " + normalizeText(s.url.substringAfter("://"))
            if (!words.all { it in text }) return@mapNotNull null
            val days = (now - s.at) / 86_400_000.0
            var score = Math.log(1.0 + s.visits) + (if (s.pinned) 2.0 else 0.0) - days / 60
            if (words.any { host.startsWith(it) }) score += 3
            s to score
        }.sortedByDescending { it.second }.map { it.first }.take(limit)
    }

    private fun isSearch(url: String) = Address.host(url).startsWith("google.") && "/search" in url

    @Synchronized
    fun write() {
        dir.mkdirs()
        runCatching { file.writeTextAtomically(json.encodeToString(Saved.serializer(), saved)) }
            .onFailure { Log.w(TAG, "Could not save the browser state", it) }
    }

    // -------------------------------------------------------------- icons --

    private fun iconFile(url: String) = File(dir, "icons/" + Address.host(url).replace(Regex("[^A-Za-z0-9.-]"), "_").take(80) + ".png")

    fun keepIcon(url: String, icon: Bitmap) {
        val f = iconFile(url)
        if (f.isFile && f.length() > 0 && clock() - f.lastModified() < ICON_KEEP_MS && icon.width <= ICON_GOOD_PX) return
        runCatching { f.parentFile?.mkdirs(); f.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    fun icon(url: String): Bitmap? = iconFile(url).takeIf { it.isFile }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }

    companion object {
        fun of(context: android.content.Context) = BrowserStore(File(context.filesDir, "browser"))

        private const val TAG = "BrowserStore"
        private const val MAX_SITES = 500
        private const val ICON_KEEP_MS = 7L * 24 * 60 * 60 * 1000
        private const val ICON_GOOD_PX = 48
    }
}
