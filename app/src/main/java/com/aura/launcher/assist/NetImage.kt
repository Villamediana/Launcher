package com.aura.launcher.assist

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.aura.launcher.ui.theme.Aura
import com.aura.launcher.ui.theme.PaperGrayscale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** A picture from the web, small, kept for the session. Grey on Papel, like every photo there. */
@Composable
fun NetImage(url: String, modifier: Modifier = Modifier, fit: Boolean = false, maxSide: Int = 640) {
    var image by remember(url, maxSide) { mutableStateOf(Images.cached(url, maxSide)) }
    LaunchedEffect(url, maxSide) { if (image == null) image = Images.load(url, maxSide) }
    val colors = Aura.colors
    val shown = image
    if (shown == null) {
        Box(modifier.background(colors.paperDeep))
    } else {
        Image(
            bitmap = shown,
            contentDescription = null,
            contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
            colorFilter = if (colors.eInk) PaperGrayscale else null,
            modifier = modifier,
        )
    }
}

internal object Images {
    private val cache = LruCache<String, ImageBitmap>(40)
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    fun cached(url: String, maxSide: Int = 640): ImageBitmap? = cache.get("$maxSide|$url")

    suspend fun load(url: String, maxSide: Int = 640): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            // A picture a tool sent inline (a QR code): no network.
            val bytes = if (url.startsWith("data:")) android.util.Base64.decode(url.substringAfter(","), android.util.Base64.DEFAULT)
            // A photo the person attached, kept in the app's cache.
            else if (url.startsWith("/")) java.io.File(url).takeIf { it.length() in 1..25_000_000 }?.readBytes() ?: return@runCatching null
            else http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android) Launcher").build())
                .execute().use { if (it.isSuccessful) it.body?.bytes() else null } ?: return@runCatching null
            if (bytes.size > 25_000_000) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            // Either side too big is enough to shrink: a very tall picture would not fit in a texture.
            while (bounds.outWidth / (sample * 2) >= maxSide || bounds.outHeight / (sample * 2) >= maxSide) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()
        }.getOrNull()?.also { cache.put("$maxSide|$url", it) }
    }
}
