package com.aura.launcher.notes

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.ui.components.PaperCard
import com.aura.launcher.ui.components.SectionLabel
import com.aura.launcher.ui.components.SwipeAway
import com.aura.launcher.ui.theme.Aura
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * [NotesScreen] as the launcher shows it, in a window of its own or as one more
 * page of Settings: while it is there, the assistant knows which one is open.
 */
@Composable
internal fun NotesPlace(app: AuraApp, lists: Boolean, open: Int?, onOpen: (Int?) -> Unit, onLeave: () -> Unit) {
    val context = LocalContext.current
    val now by rememberUpdatedState(open)
    LifecycleStartEffect(app) {
        val inFront: () -> Int? = { now }
        app.openNote = inFront
        onStopOrDispose { if (app.openNote === inFront) app.openNote = null }
    }
    NotesScreen(
        app.notes, lists, open, onOpen,
        onShare = { note ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, note.plain()).putExtra(Intent.EXTRA_SUBJECT, note.name)
            runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
        onLeave = onLeave,
    )
}

/** The notes, or the lists: the shelf with all of them, and the page of the one that is [open]. */
@Composable
internal fun NotesScreen(
    notes: Notes,
    lists: Boolean,
    open: Int?,
    onOpen: (Int?) -> Unit,
    onShare: (Note) -> Unit,
    onLeave: () -> Unit,
) {
    val colors = Aura.colors
    val all by notes.all.collectAsState()
    val shelf = rememberLazyListState()
    var words by rememberSaveable { mutableStateOf("") }
    /** Being written at the foot of the open list, not on it yet. */
    var adding by rememberSaveable(open) { mutableStateOf("") }
    /** Just deleted: it can still come back. */
    var dropped by rememberSaveable { mutableStateOf<Int?>(null) }

    /** What was still being written goes on the list; a page nothing was written on leaves nothing behind. */
    fun tidy() {
        val id = open ?: return
        if (adding.isNotBlank()) notes.change(id) { it.plus(listOf(adding)) }
        if (notes.get(id)?.blank == true) notes.remove(id)
    }
    fun closePage() { tidy(); onOpen(null) }
    fun drop(id: Int) {
        dropped = id.takeIf { notes.get(id)?.blank == false }
        notes.remove(id)
        if (open == id) onOpen(null)
    }
    BackHandler { if (open != null) closePage() else onLeave() }
    // Put away with a page open, without the arrow. A window that Android closes to bring back
    // later is another matter: it keeps what was being written, to go on from there.
    // (A lambda: two references to the same local function count as equal, and the first would stay.)
    val putAway by rememberUpdatedState { tidy() }
    val life = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(life) { onDispose { if (life.currentState != Lifecycle.State.DESTROYED) putAway() } }

    // Deleted by the assistant while it was open: there is no page to be on.
    val there = open == null || all.any { it.id == open && it.gone == 0L }
    LaunchedEffect(there) { if (!there) onOpen(null) }
    LaunchedEffect(dropped) { if (dropped != null) { delay(UNDO_MS); dropped = null } }

    Box(Modifier.fillMaxSize().background(colors.paper)) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).imePadding()) {
            AnimatedContent(
                targetState = open,
                transitionSpec = {
                    val dir = if (targetState != null) 1 else -1
                    (slideInHorizontally(SLIDE) { it / 5 * dir } + fadeIn(tween(220, delayMillis = 40))) togetherWith
                        (slideOutHorizontally(SLIDE) { -it / 8 * dir } + fadeOut(tween(120)))
                },
                label = "note",
                modifier = Modifier.fillMaxSize(),
            ) { id ->
                if (id == null) {
                    val mine = remember(all, lists) { all.filter { it.isList == lists && it.gone == 0L && !it.blank }.sortedByDescending { it.at } }
                    Shelf(
                        mine, lists, words, shelf,
                        onWords = { words = it }, onOpen = { onOpen(it.id) }, onDrop = { drop(it.id) }, onBack = onLeave,
                        onNew = { words = ""; onOpen(notes.add(items = if (lists) emptyList() else null).id) },
                    )
                } else all.firstOrNull { it.id == id }?.let { n ->
                    Page(notes, n, adding, onAdding = { adding = it }, onShare = { onShare(n) }, onDrop = { drop(id) }, onBack = ::closePage)
                }
            }
            val last = dropped?.let { id -> all.firstOrNull { it.id == id } }
            var said by remember { mutableStateOf("") }
            if (last != null) said = last.name
            AnimatedVisibility(
                last != null && last.gone != 0L,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(tween(160)) + slideInVertically { it / 2 }, exit = fadeOut(tween(160)) + slideOutVertically { it / 2 },
            ) {
                Undo(said) { dropped?.let(notes::restore); dropped = null }
            }
        }
    }
}

// --------------------------------------------------------------- the shelf --

@Composable
private fun Shelf(
    notes: List<Note>,
    lists: Boolean,
    words: String,
    state: LazyListState,
    onWords: (String) -> Unit,
    onOpen: (Note) -> Unit,
    onDrop: (Note) -> Unit,
    onNew: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = Aura.colors
    val shown = remember(notes, words) { Notes.matching(notes, words) }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp)) {
            Round(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.settings_back_cd), onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(if (lists) R.string.lists_title else R.string.notes_title),
                style = MaterialTheme.typography.titleLarge, color = colors.ink, modifier = Modifier.weight(1f),
            )
            Round(Icons.Rounded.Add, stringResource(if (lists) R.string.lists_new else R.string.notes_new), filled = true, onClick = onNew)
        }
        if (notes.isNotEmpty()) {
            SearchField(words, onWords, Modifier.padding(horizontal = 22.dp))
            Spacer(Modifier.height(12.dp))
        }
        if (shown.isEmpty()) Box(Modifier.fillMaxSize().padding(bottom = 80.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(if (notes.isNotEmpty()) R.string.notes_nothing else if (lists) R.string.lists_none else R.string.notes_none),
                style = MaterialTheme.typography.bodyLarge, color = colors.inkFaint,
            )
        } else LazyColumn(
            state = state,
            contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(shown, key = { it.id }) { n ->
                SwipeAway(stringResource(R.string.notes_delete), onAction = { onDrop(n) }, modifier = Modifier.animateItem()) {
                    Sheet(n) { onOpen(n) }
                }
            }
        }
    }
}

/** One of them on the shelf. */
@Composable
private fun Sheet(n: Note, onOpen: () -> Unit) {
    val colors = Aura.colors
    PaperCard(Modifier.fillMaxWidth(), corner = 20.dp) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    n.name, style = MaterialTheme.typography.titleMedium, color = colors.ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    if (n.isList) "${n.done}/${n.items.orEmpty().size}" else remember(n.at) { day(n.at) },
                    style = MaterialTheme.typography.bodySmall, color = colors.inkFaint,
                )
            }
            val gist = remember(n) { n.gist }
            if (gist.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(gist, style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted, maxLines = if (n.isList) 2 else 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Today by the hour, before that by the day. */
internal fun day(at: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val then = Instant.ofEpochMilli(at).atZone(zone)
    val how = when { then.toLocalDate() == today -> "HH:mm"; then.year == today.year -> "d MMM"; else -> "d MMM yyyy" }
    return then.format(DateTimeFormatter.ofPattern(how, Locale.getDefault()))
}

@Composable
private fun SearchField(words: String, onWords: (String) -> Unit, modifier: Modifier) {
    val colors = Aura.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(23.dp)).background(colors.surface).border(1.dp, colors.hairline, RoundedCornerShape(23.dp)).padding(start = 16.dp, end = 6.dp),
    ) {
        Icon(Icons.Rounded.Search, null, tint = colors.inkFaint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(11.dp))
        Box(Modifier.weight(1f)) {
            if (words.isEmpty()) Text(stringResource(R.string.drawer_search_placeholder), style = MaterialTheme.typography.bodyLarge, color = colors.inkFaint)
            BasicTextField(
                words, onWords, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink), cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), modifier = Modifier.fillMaxWidth(),
            )
        }
        if (words.isNotEmpty()) Small(Icons.Rounded.Close, stringResource(R.string.drawer_clear_cd)) { onWords("") }
    }
}

// ---------------------------------------------------------------- the page --

@Composable
private fun Page(notes: Notes, n: Note, adding: String, onAdding: (String) -> Unit, onShare: () -> Unit, onDrop: () -> Unit, onBack: () -> Unit) {
    val colors = Aura.colors
    // Just made: straight to writing.
    val fresh = remember { n.blank }
    val writing = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (!fresh) return@LaunchedEffect
        // The line to write on is there only once the page was laid out.
        repeat(2) { withFrameNanos { } }
        runCatching { writing.requestFocus() }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp)) {
            Round(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.settings_back_cd), onClick = onBack)
            Spacer(Modifier.weight(1f))
            var menu by remember { mutableStateOf(false) }
            Box {
                Round(Icons.Rounded.MoreVert, stringResource(R.string.browser_more)) { menu = true }
                DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = colors.surfaceRaised) {
                    if (!n.blank) Choice(Icons.Rounded.Share, R.string.browser_share) { menu = false; onShare() }
                    if (n.done > 0) {
                        val ticked = n.items.orEmpty().filter { it.done }.map { it.id }.toSet()
                        Choice(Icons.Rounded.RadioButtonUnchecked, R.string.lists_untick) { menu = false; notes.change(n.id) { it.tick(ticked, false) } }
                        Choice(Icons.Rounded.PlaylistRemove, R.string.lists_clear) { menu = false; notes.change(n.id) { it.without(ticked) } }
                    }
                    Choice(Icons.Rounded.DeleteOutline, R.string.notes_delete) { menu = false; onDrop() }
                }
            }
        }
        Words(
            n.title, now = { notes.get(n.id)?.title }, onChange = { t -> notes.change(n.id) { it.copy(title = t) } },
            hint = stringResource(R.string.notes_name), style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, lineHeight = 30.sp),
            max = Note.MAX_TITLE, enter = { runCatching { writing.requestFocus() } },
            modifier = Modifier.padding(horizontal = 26.dp).testTag("title"),
        )
        Spacer(Modifier.height(10.dp))
        if (n.isList) Items(notes, n, adding, onAdding, writing)
        else Words(
            n.text, now = { notes.get(n.id)?.text }, onChange = { t -> notes.change(n.id) { it.copy(text = t) } },
            hint = stringResource(R.string.notes_write), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.5.sp, lineHeight = 26.sp),
            max = Note.MAX_TEXT, modifier = Modifier.weight(1f).padding(horizontal = 26.dp).focusRequester(writing).testTag("text"), fill = true,
        )
    }
}

@Composable
private fun Items(notes: Notes, n: Note, adding: String, onAdding: (String) -> Unit, writing: FocusRequester) {
    val colors = Aura.colors
    val (done, left) = n.items.orEmpty().partition { it.done }
    val state = rememberLazyListState()
    var here by remember { mutableStateOf(false) }
    fun add(lines: List<String>) { notes.change(n.id) { it.plus(lines) } }
    // The line to write on goes down as the list grows; it stays above the keyboard.
    LaunchedEffect(left.size) {
        if (!here) return@LaunchedEffect
        val view = state.layoutInfo
        if (view.visibleItemsInfo.none { it.key == "new" && it.offset + it.size <= view.viewportEndOffset }) state.animateScrollToItem(left.size, -(view.viewportSize.height * 2 / 3))
    }
    LazyColumn(state = state, contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 80.dp), modifier = Modifier.fillMaxSize()) {
        items(left, key = { it.id }) { ItemLine(notes, n.id, it, Modifier.animateItem()) }
        item(key = "new") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.animateItem().fillMaxWidth()) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = colors.inkFaint, modifier = Modifier.size(22.dp)) }
                Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    if (adding.isEmpty()) Text(stringResource(R.string.lists_add), style = MaterialTheme.typography.bodyLarge, color = colors.inkFaint)
                    BasicTextField(
                        adding,
                        onValueChange = { t ->
                            // Several lines at once (pasted, or a keyboard whose Enter is a new line): each is one thing.
                            if ('\n' in t) { add(t.lines()); onAdding("") } else onAdding(t.take(Note.MAX_ITEM))
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink), cursorBrush = SolidColor(colors.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, capitalization = KeyboardCapitalization.Sentences),
                        keyboardActions = KeyboardActions(onNext = { if (adding.isNotBlank()) add(listOf(adding)); onAdding("") }),
                        modifier = Modifier.fillMaxWidth().focusRequester(writing).onFocusChanged { here = it.isFocused }.testTag("new"),
                    )
                }
            }
        }
        if (done.isNotEmpty()) {
            item(key = "done") { SectionLabel(stringResource(R.string.lists_done, done.size), Modifier.animateItem().padding(start = 12.dp, top = 16.dp, bottom = 4.dp)) }
            items(done, key = { it.id }) { ItemLine(notes, n.id, it, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun ItemLine(notes: Notes, list: Int, item: NoteItem, modifier: Modifier) {
    val colors = Aura.colors
    var here by remember { mutableStateOf(false) }
    val drop = { notes.change(list) { it.without(setOf(item.id)) }; Unit }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Tick(item.done, item.text) { on -> notes.change(list) { it.tick(setOf(item.id), on) } }
        Words(
            item.text,
            now = { notes.get(list)?.items?.firstOrNull { it.id == item.id }?.text },
            onChange = { t -> notes.change(list) { it.say(item.id, t) } },
            style = MaterialTheme.typography.bodyLarge.copy(
                color = if (item.done) colors.inkFaint else colors.ink,
                textDecoration = if (item.done) TextDecoration.LineThrough else null,
            ),
            max = Note.MAX_ITEM, enter = {},
            modifier = Modifier.weight(1f).padding(vertical = 10.dp).onFocusChanged {
                // Emptied and left: that is how a line is taken out by hand.
                if (here && !it.isFocused && notes.get(list)?.items?.firstOrNull { i -> i.id == item.id }?.text?.isBlank() == true) drop()
                here = it.isFocused
            },
        )
        if (here) Small(Icons.Rounded.Close, stringResource(R.string.lists_drop_item), drop)
    }
}

/** The circle that is ticked. */
@Composable
internal fun Tick(done: Boolean, what: String, onTick: (Boolean) -> Unit) {
    val colors = Aura.colors
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = what, role = Role.Checkbox) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onTick(!done) }.testTag("tick:$what"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(if (done) colors.accent else Color.Transparent).border(1.6.dp, if (done) colors.accent else colors.inkFaint, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (done) Icon(Icons.Rounded.Check, null, tint = colors.surfaceRaised, modifier = Modifier.size(15.dp)) }
    }
}

/**
 * A field over words that others may change too (the assistant, another
 * screen): what they write shows up here, and what is being typed is never
 * undone by its own echo. [now] is what is saved at this very moment.
 */
@Composable
private fun Words(
    saved: String,
    now: () -> String?,
    onChange: (String) -> Unit,
    style: TextStyle,
    max: Int,
    modifier: Modifier,
    hint: String = "",
    /** A single line of thought: Enter goes on to the next thing instead of breaking it. */
    enter: (() -> Unit)? = null,
    fill: Boolean = false,
) {
    val colors = Aura.colors
    var field by remember { mutableStateOf(TextFieldValue(saved)) }
    LaunchedEffect(saved) { now()?.let { if (it != field.text) field = TextFieldValue(it, TextRange(it.length)) } }
    Box(modifier.fillMaxWidth()) {
        if (field.text.isEmpty() && hint.isNotEmpty()) Text(hint, style = style, color = colors.inkFaint)
        BasicTextField(
            field,
            onValueChange = { v ->
                val broken = enter != null && '\n' in v.text
                val next = if (broken) v.copy(text = v.text.replace('\n', ' ')) else v
                if (next.text.length <= max) {
                    val typed = next.text != field.text
                    field = next
                    if (typed) onChange(next.text)
                }
            },
            textStyle = style.copy(color = if (style.color == Color.Unspecified) colors.ink else style.color),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = if (enter != null) ImeAction.Next else ImeAction.Default),
            keyboardActions = KeyboardActions(onNext = { enter?.invoke() }),
            modifier = if (fill) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
        )
    }
}

// ------------------------------------------------------------- small things --

@Composable
private fun Round(icon: ImageVector, label: String, filled: Boolean = false, onClick: () -> Unit) {
    val colors = Aura.colors
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (filled) colors.accent else colors.surface).border(1.dp, if (filled) colors.accent else colors.hairline, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = if (filled) colors.surfaceRaised else colors.inkMuted, modifier = Modifier.size(if (filled) 20.dp else 17.dp)) }
}

@Composable
private fun Small(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Aura.colors.inkFaint, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun Choice(icon: ImageVector, label: Int, onClick: () -> Unit) {
    val colors = Aura.colors
    DropdownMenuItem(
        text = { Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = colors.ink) },
        leadingIcon = { Icon(icon, null, tint = colors.inkMuted, modifier = Modifier.size(19.dp)) },
        onClick = onClick,
    )
}

/** Deleted, and the way back for a few seconds. */
@Composable
private fun Undo(name: String, onUndo: () -> Unit) {
    val colors = Aura.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 22.dp, vertical = 16.dp).clip(RoundedCornerShape(24.dp)).background(colors.ink).padding(start = 18.dp, end = 6.dp),
    ) {
        Text(
            stringResource(R.string.notes_deleted, name), style = MaterialTheme.typography.bodyMedium, color = colors.paper,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).padding(vertical = 13.dp),
        )
        Text(
            stringResource(R.string.assist_mem_undo), style = MaterialTheme.typography.labelLarge, color = colors.paper,
            modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onUndo).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

private val SLIDE = spring(dampingRatio = 0.9f, stiffness = 900f, visibilityThreshold = IntOffset.VisibilityThreshold)
private const val UNDO_MS = 6_000L
