package com.aura.launcher.assist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.aura.launcher.ai.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/**
 * Turns what the person picked (a photo, a PDF, a document) into an
 * [Attachment] the model can read — small enough to be quick and cheap:
 * pictures shrink to [MAX_SIDE], text is cut at [MAX_TEXT].
 */
object Attachments {
    private const val MAX_SIDE = 1600
    private const val THUMB_SIDE = 320
    private const val MAX_TEXT = 60_000
    private const val MAX_FILE = 20_000_000
    /** A PDF goes whole (base64) with every request of its question. */
    private const val MAX_PDF = 10_000_000
    private val TEXT_EXT = setOf("txt", "md", "csv", "tsv", "json", "xml", "html", "htm", "log", "kt", "java", "js", "ts", "py", "sh", "yml", "yaml", "ini", "srt", "vtt")

    suspend fun load(context: Context, uri: Uri, maxBytes: Int = MAX_FILE): Attachment = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val (shownName, size) = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) to (if (c.isNull(1)) null else c.getLong(1)) else null
            }
        }.getOrNull() ?: (null to null)
        val name = shownName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = resolver.getType(uri) ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val readable = mime.startsWith("image/") || mime == "application/pdf" || mime.startsWith("text/") || ext in TEXT_EXT ||
            mime.endsWith("json") || mime.endsWith("xml") || ext == "docx"
        // What the model cannot read goes by name only: no need to load it.
        if (!readable) return@withContext Attachment(name, mime, text = null, size = size?.toInt())
        val cap = minOf(maxBytes, if (mime == "application/pdf") MAX_PDF else MAX_FILE)
        if (cap <= 0) throw IllegalArgumentException("$name: já tem anexo demais nesta pergunta")
        if (size != null && size > cap) throw IllegalArgumentException("$name: grande demais (máx. ${cap / 1_000_000} MB)")
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > cap) throw IllegalArgumentException("$name: grande demais (máx. ${cap / 1_000_000} MB)")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IllegalArgumentException("$name: não consegui abrir")
        when {
            mime.startsWith("image/") -> picture(name, bytes)
            mime == "application/pdf" -> Attachment(name, mime, bytes)
            mime.startsWith("text/") || ext in TEXT_EXT || mime.endsWith("json") || mime.endsWith("xml") ->
                Attachment(name, mime, text = String(bytes, Charsets.UTF_8).let { if (it.length > MAX_TEXT) it.take(MAX_TEXT) + "\n[…cut]" else it })
            ext == "docx" -> Attachment(name, mime, text = docxText(bytes).let { if (it.length > MAX_TEXT) it.take(MAX_TEXT) + "\n[…cut]" else it })
            else -> Attachment(name, mime, bytes, size = bytes.size)
        }
    }

    /**
     * A copy in the cache (what the card opens when tapped). Copies older than
     * a day are swept on the way.
     */
    fun keep(context: Context, a: Attachment): Attachment {
        if (a.file != null || (a.data == null && a.text == null)) return a
        val dir = java.io.File(context.cacheDir, "anexos").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
        val safe = a.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80).ifBlank { "anexo" }
        val f = java.io.File(dir, "${System.nanoTime()}-$safe")
        runCatching { f.writeBytes(a.data ?: a.text?.toByteArray() ?: return a) }.onFailure { return a }
        return a.withFile(f.absolutePath)
    }

    /** A photo from the gallery: turned upright, shrunk, as JPEG. */
    fun picture(name: String, bytes: ByteArray): Attachment {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_SIDE || bounds.outHeight / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("$name: não é uma imagem que eu consiga ler")
        val turn = runCatching { ExifInterface(bytes.inputStream()).rotationDegrees }.getOrDefault(0)
        return fromBitmap(name, rotate(decoded, turn))
    }

    /** A picture taken by the assistant (its camera, the screen). */
    fun fromBitmap(name: String, bitmap: Bitmap, maxSide: Int = MAX_SIDE): Attachment {
        val big = fit(bitmap, maxSide)
        val small = fit(bitmap, THUMB_SIDE)
        return Attachment(name, "image/jpeg", jpeg(big, 85), thumb = "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(jpeg(small, 75)))
    }

    fun rotate(b: Bitmap, degrees: Int): Bitmap =
        if (degrees % 360 == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

    private fun fit(b: Bitmap, side: Int): Bitmap {
        val longest = maxOf(b.width, b.height)
        if (longest <= side) return b
        val k = side.toFloat() / longest
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
    }

    private fun jpeg(b: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    /** The words of a Word document (its paragraphs), without opening Word. */
    fun docxText(bytes: ByteArray): String {
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name != "word/document.xml") continue
                val xml = zip.readBytes().toString(Charsets.UTF_8)
                return xml.replace(Regex("</w:p>"), "\n").replace(Regex("<w:tab/>"), "\t").replace(Regex("<[^>]+>"), "")
                    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
                    .lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()
            }
        }
        return ""
    }
}
