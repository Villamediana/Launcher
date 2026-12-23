package com.aura.launcher.browser

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import com.aura.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Files a page hands over, into the phone's Downloads.
 *
 * An address goes to Android's own download manager, with the cookies the
 * page had. A file the page made itself (a report exported in the browser,
 * which is how most systems do it now) has no address anybody else can open:
 * it is read inside the page and written from here.
 */
internal class Downloads(private val hub: BrowserHub, private val context: Context, private val scope: CoroutineScope, private val driver: PageDriver) {

    fun start(tab: Tab, url: String, agent: String?, disposition: String?, mime: String?) {
        when {
            url.startsWith("blob:") || url.startsWith("data:") -> scope.launch { fromPage(tab, url, mime) }
            Address.isWeb(url) -> fromAddress(tab, url, agent, disposition, mime)
            else -> said(tab, null)
        }
    }

    private fun fromAddress(tab: Tab, url: String, agent: String?, disposition: String?, mime: String?) {
        val name = nameFrom(disposition)?.let { fileName(it, mime.orEmpty()) } ?: URLUtil.guessFileName(url, disposition, mime)
        val ok = runCatching {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setMimeType(mime)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
            agent?.let { request.addRequestHeader("User-Agent", it) }
            tab.url.takeIf(Address::isWeb)?.let { request.addRequestHeader("Referer", it) }
            // Before Android 10 the shared folder needs a storage grant nothing else here has a use for.
            if (Build.VERSION.SDK_INT >= 29) request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            else request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, name)
            context.getSystemService(DownloadManager::class.java).enqueue(request)
        }.isSuccess
        said(tab, name.takeIf { ok })
    }

    private suspend fun fromPage(tab: Tab, url: String, mime: String?) {
        val q = org.json.JSONObject.quote(url)
        // A window opened only to hold the file is empty: the file is in the page that opened it.
        val from = opener(tab) ?: tab
        val ran = driver.run(
            from,
            """
            const kept = window[Symbol.for('launcher.files')];
            const link = [...document.querySelectorAll('a[download]')].find((a) => a.href === $q);
            const blob = (kept && kept.blobs.get($q)) || await (await fetch($q)).blob();
            if (blob.size > $MAX_BYTES) throw new Error('too big');
            const data = await new Promise((ok, no) => { const r = new FileReader(); r.onload = () => ok(r.result); r.onerror = no; r.readAsDataURL(blob); });
            return [(kept && kept.names.get($q)) || (link ? link.download : ''), blob.type, data.slice(data.indexOf(',') + 1)].join('\n');
            """.trimIndent(),
        )
        val parts = (ran as? Ran.Done)?.value?.split('\n', limit = 3)
        val name = withContext(Dispatchers.IO) {
            runCatching {
                check(parts != null && parts.size == 3)
                val type = parts[1].substringBefore(';').ifBlank { mime.orEmpty() }.ifBlank { "application/octet-stream" }
                write(fileName(parts[0], type), type, Base64.decode(parts[2], Base64.DEFAULT))
            }.getOrNull()
        }
        said(tab, name)
    }

    /** Returns the name it ended up with (Android adds a number to a repeated one). */
    private fun write(name: String, mime: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT < 29) {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("no storage")
            return File(dir, name).apply { writeBytes(bytes) }.name
        }
        val r = context.contentResolver
        val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
        }) ?: throw IOException("no storage")
        r.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IOException("no storage")
        return r.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: name
    }

    /** The page that opened [tab], when [tab] is an empty window that never went anywhere. */
    private fun opener(tab: Tab): Tab? = if (Address.isWeb(tab.url)) null else hub.tabs.firstOrNull { it.id == tab.opener }

    private fun said(which: Tab, name: String?) {
        val tab = opener(which) ?: which
        if (tab !== which) hub.close(which)
        tab.tell(if (name != null) "a file went to the phone's Downloads: $name" else "a file could not be downloaded")
        hub.stayed(tab)
        val text = if (name != null) context.getString(R.string.browser_downloaded, name) else context.getString(R.string.browser_download_failed)
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    internal companion object {
        const val MAX_BYTES = 40_000_000

        private val EXTENDED = Regex("""filename\*\s*=\s*([\w-]*)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
        private val PLAIN = Regex("""filename\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^;]+))""", RegexOption.IGNORE_CASE)

        /** The name the server gave it. The one with accents comes in a form of its own, which Android's reader does not know. */
        fun nameFrom(disposition: String?): String? {
            val d = disposition ?: return null
            EXTENDED.find(d)?.let { m ->
                runCatching { java.net.URLDecoder.decode(m.groupValues[2].trim().replace("+", "%2B"), m.groupValues[1].ifBlank { "UTF-8" }) }.getOrNull()?.let { return it }
            }
            return PLAIN.find(d)?.let { m -> m.groupValues[1].replace(Regex("""\\(.)"""), "$1").ifBlank { m.groupValues[2].trim() } }?.takeIf { it.isNotBlank() }
        }

        fun fileName(asked: String, mime: String): String {
            val clean = asked.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim(' ', '.').take(120)
            if (clean.contains('.')) return clean
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            return clean.ifBlank { "arquivo" } + if (ext != null) ".$ext" else ""
        }
    }
}
