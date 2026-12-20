package com.aura.launcher.assist

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aura.launcher.R
import com.aura.launcher.ai.AttachedNote
import com.aura.launcher.ai.MemoryNote
import com.aura.launcher.ui.theme.Aura
import kotlinx.coroutines.delay

/** A picture that opens big: the image, and the page it came from when there is one. */
data class Viewable(val src: String, val page: String? = null)

/** Comes in once, from a little below, as it first appears. */
@Composable
fun Modifier.appear(enabled: Boolean, delayMs: Int = 0): Modifier {
    val progress = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) {
            if (delayMs > 0) delay(delayMs.toLong())
            progress.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 24.dp.toPx()
        val s = 0.97f + 0.03f * progress.value
        scaleX = s; scaleY = s
    }
}

/**
 * What went with a question, or waits to go: photos big enough to see in a
 * row that slides, files as cards. A tap opens them.
 */
@Composable
fun AttachmentStrip(
    items: List<AttachedNote>,
    onView: (List<Viewable>, Int) -> Unit,
    onOpenFile: (AttachedNote) -> Unit,
    onRemove: ((Int) -> Unit)? = null,
    align: Alignment.Horizontal = Alignment.Start,
    /** Photos and files share one height, so a row of them reads as one thing. */
    tile: Dp = 72.dp,
) {
    val photos = items.filter { it.thumb != null }
    val viewables = photos.map { Viewable(it.file ?: it.thumb!!) }
    val state = rememberLazyListState()
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state),
        horizontalArrangement = Arrangement.spacedBy(8.dp, align),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(horizontal = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        itemsIndexed(items, key = { i, a -> "$i/${a.name}/${a.file}" }) { i, a ->
            Box(Modifier.animateItem().appear(enabled = onRemove != null)) {
                if (a.thumb != null) PhotoThumb(
                    a.thumb, tile,
                    onClick = { onView(viewables, photos.indexOf(a).coerceAtLeast(0)) },
                    onRemove = onRemove?.let { r -> { r(i) } },
                )
                else FileChip(a, height = tile, onClick = { onOpenFile(a) }, onRemove = onRemove?.let { r -> { r(i) } })
            }
        }
    }
}

@Composable
fun PhotoThumb(thumb: String, size: Dp, onClick: () -> Unit, onRemove: (() -> Unit)? = null) {
    val colors = Aura.colors
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, spring(dampingRatio = 0.6f), label = "press")
    Box(
        Modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(16.dp))
            .pointerInput(onClick) {
                detectTapGestures(onPress = { pressed = true; tryAwaitRelease(); pressed = false }, onTap = { onClick() })
            },
    ) {
        NetImage(thumb, Modifier.fillMaxSize().border(1.dp, colors.hairline, RoundedCornerShape(16.dp)))
        if (onRemove != null) Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.5f)).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, stringResource(R.string.assist_remove), tint = Color.White, modifier = Modifier.size(15.dp)) }
    }
}

/** A file: its kind at a glance, its name, how big. */
@Composable
fun FileChip(a: AttachedNote, height: Dp = 72.dp, onClick: () -> Unit, onRemove: (() -> Unit)? = null) {
    val colors = Aura.colors
    val ext = a.name.substringAfterLast('.', "").uppercase().take(4)
    val icon = when {
        a.mime == "application/pdf" || ext == "PDF" -> Icons.Rounded.PictureAsPdf
        a.mime.startsWith("text/") || ext in setOf("TXT", "MD", "CSV", "DOC", "DOCX") -> Icons.Rounded.Description
        else -> Icons.Rounded.InsertDriveFile
    }
    val detail = listOfNotNull(
        ext.ifBlank { null },
        a.size?.let { if (it >= 1_000_000) "%.1f MB".format(it / 1_000_000.0) else "${maxOf(1, it / 1000)} KB" },
    ).joinToString(" · ")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(height)
            .widthIn(min = height * 2, max = 220.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceRaised)
            .border(1.dp, colors.hairline, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = if (onRemove != null) 4.dp else 16.dp),
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(colors.paperDeep), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = colors.inkMuted, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(a.name, style = MaterialTheme.typography.labelLarge, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.inkFaint, maxLines = 1)
        }
        if (onRemove != null) Box(
            Modifier.padding(start = 2.dp).size(36.dp).clip(CircleShape).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, stringResource(R.string.assist_remove), tint = colors.inkMuted, modifier = Modifier.size(18.dp)) }
    }
}

/**
 * Pictures seen big, over everything: slide between them, pinch or double-tap
 * to zoom, the page they came from a tap away.
 */
@Composable
fun MediaViewer(items: List<Viewable>, start: Int, onOpenPage: (String) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    Box(Modifier.fillMaxSize().background(Color.Black).appear(true)) {
        HorizontalPager(pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
            ZoomableImage(items[page].src)
        }
        Box(
            Modifier.statusBarsPadding().padding(16.dp).size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, null, tint = Color.White) }
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items.getOrNull(pager.currentPage)?.page?.takeIf { it.startsWith("http") }?.let { url ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.14f))
                        .clickable { onOpenPage(url) }.padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(domainOf(url), style = MaterialTheme.typography.labelLarge, color = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.height(14.dp))
            }
            if (items.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(items.size) { i ->
                    val on = i == pager.currentPage
                    val w by animateFloatAsState(if (on) 18f else 6f, spring(dampingRatio = 0.7f), label = "dot")
                    Box(Modifier.height(6.dp).width(w.dp).clip(CircleShape).background(Color.White.copy(alpha = if (on) 0.95f else 0.4f)))
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(src: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f })
            }
            .pointerInput(Unit) {
                // Two fingers zoom; once zoomed one finger moves the picture. At 1x a swipe goes to the pager.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            offset = if (scale > 1f) offset + event.calculatePan() else Offset.Zero
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        NetImage(
            src,
            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
            fit = true, maxSide = 2048,
        )
    }
}

/**
 * Every action of a question in one pill: the current one slides in over the
 * last, a count says how many; a tap unfolds them as a little timeline.
 */
@Composable
fun StepsPill(steps: List<String>, active: Boolean) {
    val colors = Aura.colors
    var open by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, spring(dampingRatio = 0.7f), label = "chevron")
    Column(
        Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.paperDeep)
            .clickable(enabled = steps.size > 1) { open = !open }
            .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 420f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Crossfade(active, label = "state") { busy ->
                if (busy) Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) { Pulse(colors.inkMuted) }
                else Icon(Icons.Rounded.Check, null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(8.dp))
            AnimatedContent(
                targetState = if (open) "" else steps.last(),
                transitionSpec = {
                    (slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it } + fadeIn(tween(180))) togetherWith
                        (slideOutVertically(tween(180)) { -it } + fadeOut(tween(120)))
                },
                label = "step",
            ) { step -> Text(step, style = MaterialTheme.typography.labelLarge, color = colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (steps.size > 1) {
                Spacer(Modifier.width(8.dp))
                AnimatedContent(steps.size, label = "count") { n ->
                    Text(
                        n.toString(), style = MaterialTheme.typography.labelSmall, color = colors.paper,
                        modifier = Modifier.clip(CircleShape).background(colors.inkMuted).padding(horizontal = 7.dp, vertical = 1.dp),
                    )
                }
                Icon(
                    Icons.Rounded.ExpandMore, null, tint = colors.inkFaint,
                    modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = turn },
                )
            }
        }
        AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(top = 4.dp)) {
                steps.forEachIndexed { i, step ->
                    val last = i == steps.lastIndex
                    val line = colors.hairline
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .appear(true, delayMs = 35 * i)
                            .drawBehind {
                                // The thread between the steps.
                                val x = 8.dp.toPx()
                                if (i > 0) drawLine(line, Offset(x, 0f), Offset(x, size.height / 2), 2.dp.toPx())
                                if (!last) drawLine(line, Offset(x, size.height / 2), Offset(x, size.height), 2.dp.toPx())
                            }
                            .padding(vertical = 5.dp),
                    ) {
                        Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) {
                            if (last && active) Pulse(colors.ink)
                            else Box(Modifier.size(8.dp).clip(CircleShape).background(if (last) colors.ink else colors.inkFaint))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(step, style = MaterialTheme.typography.labelLarge, color = if (last) colors.ink else colors.inkMuted)
                    }
                }
            }
        }
    }
}

/** A dot that breathes while something is being done. */
@Composable
private fun Pulse(color: Color) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse")
    val s by t.animateFloat(
        0.6f, 1.15f,
        androidx.compose.animation.core.infiniteRepeatable(tween(700), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "s",
    )
    Box(Modifier.size(10.dp).graphicsLayer { scaleX = s; scaleY = s; alpha = 0.5f + 0.4f * s }.clip(CircleShape).background(color))
}

/** What the assistant wrote to its memory: one short line, undo a tap away. */
@Composable
fun MemoryLine(note: MemoryNote, fresh: Boolean, onUndo: () -> Unit) {
    val colors = Aura.colors
    val (icon, text) = when (note.kind) {
        MemoryNote.Kind.SAVED -> Icons.Rounded.Psychology to "${note.about} · ${note.text}"
        MemoryNote.Kind.SECRET -> Icons.Rounded.Key to "${note.about} · ${note.text}"
        MemoryNote.Kind.FORGOT -> Icons.Rounded.RemoveCircleOutline to listOf(note.about, note.text).filter { it.isNotBlank() }.joinToString(" · ")
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .appear(fresh)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.paperDeep.copy(alpha = 0.6f))
            .padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
    ) {
        Icon(icon, null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.copy(textDecoration = if (note.undone || note.kind == MemoryNote.Kind.FORGOT) TextDecoration.LineThrough else null),
            color = colors.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).padding(vertical = 6.dp),
        )
        if (note.kind != MemoryNote.Kind.FORGOT && !note.undone) Box(
            Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onUndo),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.assist_mem_undo), tint = colors.ink, modifier = Modifier.size(17.dp)) }
        else Spacer(Modifier.width(8.dp))
    }
}
