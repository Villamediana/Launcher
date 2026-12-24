package com.aura.launcher.assist

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.launcher.R
import com.aura.launcher.ai.AssistState
import com.aura.launcher.ai.Source
import com.aura.launcher.ai.Turn
import com.aura.launcher.ai.WebImage
import com.aura.launcher.ai.Working
import com.aura.launcher.ui.theme.Aura
import com.aura.launcher.ui.theme.PaperTexture
import kotlin.math.PI
import kotlin.math.sin

/** What the microphone is doing, for the pill. */
data class Ear(val listening: Boolean = false, val level: Float = 0f, val partial: String = "", val transcribing: Boolean = false)

/**
 * The assistant over whatever app was in front: a pill at the bottom that
 * listens (waves that follow the voice), and above it a card with the answer —
 * pictures first, then the text, then where it came from.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistScreen(
    state: AssistState,
    ear: Ear,
    notReady: Boolean,
    onTalk: () -> Unit,
    onStopTalking: () -> Unit,
    onSend: (String) -> Unit,
    onOpen: (String) -> Unit,
    onSetup: () -> Unit,
    onClose: () -> Unit,
    /** The person started typing a question: a moment to get ready for it. */
    onStartTyping: () -> Unit = {},
    /** Enough: the answer stops where it is. */
    onStop: () -> Unit = {},
    /** The pill is being held down (walkie-talkie) or let go. */
    onHold: (Boolean) -> Unit = {},
    /** The answer to [AssistState.confirm]. */
    onConfirm: (Boolean) -> Unit = {},
    /** Stops listening without sending anything (the person chose to write instead). */
    onCancelTalking: () -> Unit = {},
    /** What goes with the next question (photos, files), not sent yet. */
    pending: List<com.aura.launcher.ai.Attachment> = emptyList(),
    onAttach: (AttachKind) -> Unit = {},
    onRemoveAttachment: (Int) -> Unit = {},
    /** Takes back a memory note: (turn, note). */
    onUndoMemory: (Int, Int) -> Unit = { _, _ -> },
    /** Opens an attached file in the app made for it. */
    onOpenFile: (com.aura.launcher.ai.AttachedNote) -> Unit = {},
    /** The page the assistant is working on, for the question that took it there. */
    browser: @Composable () -> Unit = {},
    /** A note or a list of the person's, by its number: as it is now, to be ticked right there. */
    note: @Composable (Int) -> Unit = {},
    /** How many things the assistant follows by itself, and the list of them. */
    followed: Int = 0,
    follows: @Composable () -> Unit = {},
) {
    var following by remember { mutableStateOf(false) }
    // A new question takes the place of the list; with nothing left in it there is no list.
    LaunchedEffect(state.turns.lastOrNull()?.id, followed == 0) { following = false }
    // Pictures opened big, over everything.
    var viewer by remember { mutableStateOf<Pair<List<Viewable>, Int>?>(null) }
    val onView: (List<Viewable>, Int) -> Unit = { items, i -> if (items.isNotEmpty()) viewer = items to i }
    val colors = Aura.colors
    // Kept while the launcher lives: closing the assistant or switching to the
    // voice and back brings back the box where the person was writing, text and all.
    var typing by AssistDraft.typing
    var draft by AssistDraft.text
    val hasCard = state.turns.isNotEmpty() || notReady || following
    val scrim by animateFloatAsState(if (hasCard) 0.32f else 0.12f, tween(260), label = "scrim")

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrim))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        )
        // The whole height above the keyboard: the card takes what is left over
        // and scrolls, so the bar to write in always rises with the keyboard.
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom,
        ) {
            AnimatedVisibility(
                visible = hasCard,
                modifier = Modifier.weight(1f, fill = false),
                enter = fadeIn(tween(200)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = 500f)) { it / 3 },
                exit = fadeOut(tween(150)) + slideOutVertically { it / 4 },
            ) {
                if (following) Box(
                    Modifier
                        .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.72f).dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, RoundedCornerShape(28.dp)),
                ) {
                    Box(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(vertical = 6.dp)) { follows() }
                    Box(Modifier.matchParentSize()) { PaperTexture() }
                } else AnswerCard(
                    state = state,
                    notReady = notReady,
                    onOpen = onOpen,
                    onSetup = onSetup,
                    onConfirm = onConfirm,
                    onUndoMemory = onUndoMemory,
                    onView = onView,
                    onOpenFile = onOpenFile,
                    browser = browser,
                    note = note,
                    modifier = Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.72f).dp),
                )
            }
            if (hasCard) Spacer(Modifier.height(12.dp))
            if (ear.listening && ear.partial.isNotBlank()) {
                Text(
                    ear.partial,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.ink,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.surfaceRaised)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
            if (followed > 0 && state.working == null && !ear.listening && !ear.transcribing && !typing) {
                FollowChip(followed, open = following) { following = !following }
                Spacer(Modifier.height(10.dp))
            }
            AnimatedVisibility(
                visible = pending.isNotEmpty(),
                enter = fadeIn() + androidx.compose.animation.expandVertically(),
                exit = fadeOut() + androidx.compose.animation.shrinkVertically(),
            ) {
                Box(Modifier.padding(bottom = 10.dp)) {
                    AttachmentStrip(
                        items = pending.map { com.aura.launcher.ai.AttachedNote(it.name, it.thumb, it.file, it.mime, it.data?.size ?: it.text?.length) },
                        onView = onView, onOpenFile = onOpenFile, onRemove = onRemoveAttachment, align = Alignment.CenterHorizontally,
                    )
                }
            }
            if (typing && !notReady) {
                TypeBar(
                    // A keyboard hands over the word it was still composing when the box goes away: after
                    // sending, that would be the whole question back in it.
                    text = draft, onText = { if (typing) draft = it }, hasPending = pending.isNotEmpty(), onAttach = onAttach,
                    onSend = { onSend(it); typing = false; draft = "" }, onVoice = { typing = false; onTalk() },
                )
            } else {
                Pill(
                    ear = ear,
                    working = state.working,
                    onStop = onStop,
                    onTalk = onTalk,
                    onStopTalking = onStopTalking,
                    onHold = onHold,
                    onType = { typing = true; onStartTyping() },
                    onAttach = if (notReady) null else onAttach,
                    onWrite = { heard ->
                        onCancelTalking()
                        draft = listOf(draft.trim(), heard.trim()).filter { it.isNotEmpty() }.joinToString(" ")
                        typing = true
                        onStartTyping()
                    },
                )
            }
        }
        viewer?.let { (items, start) ->
            MediaViewer(items, start, onOpenPage = { onOpen(it) }, onClose = { viewer = null })
        }
    }
}

@Composable
private fun Pill(
    ear: Ear,
    working: Working?,
    onStop: () -> Unit,
    onTalk: () -> Unit,
    onStopTalking: () -> Unit,
    onHold: (Boolean) -> Unit,
    onType: () -> Unit,
    /** From listening straight to writing, with what was heard so far. */
    onWrite: (String) -> Unit,
    onAttach: ((AttachKind) -> Unit)? = null,
) {
    val colors = Aura.colors
    val ink = colors.ink
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val paper = colors.paper
    val now by rememberUpdatedState(Triple(ear, working, Triple(onTalk, onStopTalking, onHold)))
    var pressed by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (pressed) 1.06f else 1f, spring(dampingRatio = 0.6f, stiffness = 500f), label = "grow")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .graphicsLayer { scaleX = grow; scaleY = grow }
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 600f))
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(ink)
            // Walkie-talkie: press and it listens, let go and it is sent. A
            // short tap listens hands-free instead (it ends after a pause),
            // and a tap while listening sends at once. On the whole pill, so
            // the gesture survives the pill changing under the finger.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val (e, w, calls) = now
                    val (talk, stopTalking, hold) = calls
                    when {
                        e.transcribing || w != null -> waitForUpOrCancellation()
                        e.listening -> if (waitForUpOrCancellation() != null) stopTalking()
                        else -> {
                            pressed = true
                            talk()
                            hold(true)
                            val up = waitForUpOrCancellation()
                            pressed = false
                            hold(false)
                            val heldFor = (up?.uptimeMillis ?: currentEvent.changes.first().uptimeMillis) - down.uptimeMillis
                            if (heldFor >= HOLD_MS) stopTalking()
                        }
                    }
                }
            }
            .padding(horizontal = 8.dp),
    ) {
        when {
            ear.listening -> {
                // Rather write? The pencil stops listening and opens the keyboard, keeping what was heard.
                RoundButton(Icons.Rounded.Edit, stringResource(R.string.assist_type), paper.copy(alpha = 0.75f), Color.Transparent) {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    onWrite(ear.partial)
                }
                Spacer(Modifier.width(4.dp))
                Waves(level = ear.level, color = paper, modifier = Modifier.width(120.dp).height(28.dp))
                Spacer(Modifier.width(8.dp))
                // Sends now; without it, a pause after speaking also sends.
                RoundButton(Icons.Rounded.ArrowUpward, stringResource(R.string.assist_send), ink, paper, onStopTalking)
            }
            ear.transcribing || working != null -> {
                Spacer(Modifier.width(14.dp))
                Breathing(color = paper, modifier = Modifier.width(44.dp).height(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(
                        when (working) {
                            null -> R.string.assist_transcribing
                            Working.THINKING -> R.string.assist_thinking
                            Working.SEARCHING -> R.string.assist_searching
                            Working.ACTING -> R.string.assist_acting
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = paper,
                )
                if (working == null) Spacer(Modifier.width(16.dp))
                else {
                    Spacer(Modifier.width(8.dp))
                    RoundButton(Icons.Rounded.Stop, stringResource(R.string.assist_stop), paper, paper.copy(alpha = 0.16f)) {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        onStop()
                    }
                }
            }
            else -> {
                RoundButton(Icons.Rounded.Edit, stringResource(R.string.assist_type), paper.copy(alpha = 0.7f), Color.Transparent) {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    onType()
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Rounded.Mic, null, tint = paper, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.assist_tap_to_talk), style = MaterialTheme.typography.bodyMedium, color = paper)
                }
                if (onAttach != null) AttachButton(paper.copy(alpha = 0.7f), onAttach) else Spacer(Modifier.width(6.dp))
            }
        }
    }
}

/** What it is following, a tap away. */
@Composable
private fun FollowChip(count: Int, open: Boolean, onClick: () -> Unit) {
    val colors = Aura.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (open) colors.paperDeep else colors.surfaceRaised)
            .border(1.dp, colors.hairline, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(Icons.Rounded.Visibility, null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.follow_title) + " · " + count, style = MaterialTheme.typography.labelLarge, color = colors.inkMuted)
    }
}

/** The half-written question, kept while the launcher process lives. */
internal object AssistDraft {
    val typing = mutableStateOf(false)
    val text = mutableStateOf("")
}

/** Held this long, letting go sends: shorter is a tap. */
private const val HOLD_MS = 350L

@Composable
private fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, tint: Color, background: Color, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onClick),
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/**
 * The voice as bars: each one a sine running across the pill, its height
 * following how loud the person is. Never quite flat while listening, so the
 * pill reads as awake.
 */
@Composable
private fun Waves(level: Float, color: Color, modifier: Modifier) {
    val loud by animateFloatAsState(level, spring(dampingRatio = 0.6f, stiffness = 300f), label = "loud")
    val phase by rememberInfiniteTransition(label = "waves").animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "phase",
    )
    Canvas(modifier) {
        val bars = 21
        val gap = size.width / bars
        val w = gap * 0.42f
        for (i in 0 until bars) {
            val x = i * gap + gap / 2
            val centre = 1f - kotlin.math.abs(i - bars / 2f) / (bars / 2f)
            val wave = (sin(phase + i * 0.55f) + 1f) / 2f
            val h = size.height * (0.12f + (0.18f + 0.7f * loud) * (0.35f + 0.65f * wave) * (0.35f + 0.65f * centre))
            drawRoundRect(
                color = color.copy(alpha = 0.55f + 0.45f * centre),
                topLeft = Offset(x - w / 2, (size.height - h) / 2),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2, w / 2),
            )
        }
    }
}

/** Three dots breathing: working, nothing to show yet. */
@Composable
private fun Breathing(color: Color, modifier: Modifier) {
    val t by rememberInfiniteTransition(label = "breath").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Restart), label = "t",
    )
    Canvas(modifier) {
        val r = size.height / 4.5f
        for (i in 0 until 3) {
            val p = ((t - i * 0.18f + 1f) % 1f)
            val lift = sin(p * PI).toFloat()
            drawCircle(
                color = color.copy(alpha = 0.35f + 0.65f * lift),
                radius = r * (0.8f + 0.35f * lift),
                center = Offset(size.width * (0.2f + 0.3f * i), size.height / 2 - lift * size.height * 0.18f),
            )
        }
    }
}

@Composable
private fun TypeBar(text: String, onText: (String) -> Unit, onSend: (String) -> Unit, onVoice: () -> Unit, hasPending: Boolean = false, onAttach: (AttachKind) -> Unit = {}) {
    val colors = Aura.colors
    // The cursor at the end of what was already there, ready to fix or finish it.
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))) }
    if (field.text != text) field = androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(colors.surfaceRaised)
            .border(1.dp, colors.hairline, RoundedCornerShape(26.dp))
            .padding(start = 4.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
    ) {
        AttachButton(colors.inkMuted, onAttach)
        Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
            if (text.isEmpty()) Text(stringResource(R.string.assist_type_hint), style = MaterialTheme.typography.bodyLarge, color = colors.inkFaint)
            BasicTextField(
                value = field,
                onValueChange = { field = it; onText(it.text) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink),
                cursorBrush = SolidColor(colors.accent),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank() || hasPending) onSend(text) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        if (text.isBlank() && !hasPending) {
            RoundButton(Icons.Rounded.Mic, stringResource(R.string.assist_tap_to_talk), colors.ink, Color.Transparent, onVoice)
        } else {
            RoundButton(Icons.Rounded.ArrowUpward, stringResource(R.string.assist_send), colors.paper, colors.ink) { onSend(text) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnswerCard(
    state: AssistState,
    notReady: Boolean,
    onOpen: (String) -> Unit,
    onSetup: () -> Unit,
    onConfirm: (Boolean) -> Unit,
    onUndoMemory: (Int, Int) -> Unit = { _, _ -> },
    onView: (List<Viewable>, Int) -> Unit = { _, _ -> },
    onOpenFile: (com.aura.launcher.ai.AttachedNote) -> Unit = {},
    browser: @Composable () -> Unit,
    note: @Composable (Int) -> Unit,
    modifier: Modifier,
) {
    val colors = Aura.colors
    val scroll = androidx.compose.foundation.rememberScrollState()
    val last = state.turns.lastOrNull()
    // Follows the answer as it is written — until the person scrolls up to read,
    // and again once they are back at the end or ask something else.
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(scroll) {
        androidx.compose.runtime.snapshotFlow { scroll.isScrollInProgress to scroll.canScrollForward }.collect { (moving, more) ->
            if (!more) follow = true else if (moving && scroll.lastScrolledBackward) follow = false
        }
    }
    LaunchedEffect(last?.id, state.confirm) { follow = true }
    LaunchedEffect(last?.id, last?.images?.size, state.confirm, scroll.maxValue) {
        if (follow) scroll.animateScrollTo(scroll.maxValue)
    }
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(colors.surface)
            .border(1.dp, colors.hairline, RoundedCornerShape(28.dp)),
    ) {
        if (notReady) {
            Column(Modifier.padding(22.dp)) {
                Text(stringResource(R.string.assist_not_ready_title), style = MaterialTheme.typography.titleMedium, color = colors.ink)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.assist_not_ready), style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted)
                Spacer(Modifier.height(14.dp))
                Text(
                    stringResource(R.string.assist_open_settings),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.paper,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.ink)
                        .clickable(onClick = onSetup)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(22.dp),
                modifier = Modifier
                    .verticalScroll(scroll)
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                // Long-press to select and copy any question or answer.
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                        state.turns.forEachIndexed { i, turn ->
                            key(turn.id) {
                                TurnView(
                                    turn, working = if (i == state.turns.lastIndex) state.working else null, fresh = i == state.turns.lastIndex && !turn.done,
                                    onOpen = onOpen, onView = onView, onOpenFile = onOpenFile, onUndoMemory = { j -> onUndoMemory(i, j) },
                                    browser = browser.takeIf { turn.browsed && i == state.turns.lastIndex },
                                    // Each one once, in the last answer it was in: it is the same thing in all of them.
                                    notes = turn.notes.filter { id -> state.turns.drop(i + 1).none { id in it.notes } }, note = note,
                                )
                            }
                        }
                    }
                }
                state.confirm?.let { ConfirmRow(it, onConfirm) }
            }
        }
        Box(Modifier.matchParentSize()) { PaperTexture() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnView(
    turn: Turn,
    working: Working?,
    fresh: Boolean = false,
    onOpen: (String) -> Unit,
    onView: (List<Viewable>, Int) -> Unit = { _, _ -> },
    onOpenFile: (com.aura.launcher.ai.AttachedNote) -> Unit = {},
    onUndoMemory: (Int) -> Unit = {},
    browser: (@Composable () -> Unit)? = null,
    notes: List<Int> = emptyList(),
    note: @Composable (Int) -> Unit = {},
) {
    val colors = Aura.colors
    Column(Modifier.fillMaxWidth()) {
        // The person's side, on the right like a message: one bubble with what they attached and what they asked.
        if (turn.question.isNotBlank() || turn.attached.isNotEmpty()) Box(Modifier.fillMaxWidth().appear(fresh), contentAlignment = Alignment.CenterEnd) {
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp))
                    .background(colors.paperDeep)
                    .padding(if (turn.attached.isEmpty()) androidx.compose.foundation.layout.PaddingValues(0.dp) else androidx.compose.foundation.layout.PaddingValues(6.dp)),
            ) {
                if (turn.attached.isNotEmpty()) AttachmentStrip(turn.attached, onView = onView, onOpenFile = onOpenFile, align = Alignment.End, tile = 64.dp)
                if (turn.question.isNotBlank()) Text(
                    turn.question,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 23.sp),
                    color = colors.ink,
                    modifier = Modifier.padding(horizontal = if (turn.attached.isEmpty()) 16.dp else 10.dp, vertical = if (turn.attached.isEmpty()) 11.dp else 8.dp),
                )
            }
        }
        if (turn.steps.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.appear(fresh)) { StepsPill(turn.steps, active = working != null) }
        }
        if (browser != null) {
            Spacer(Modifier.height(12.dp))
            browser()
        }
        if (turn.images.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Images(turn.images, onView)
        }
        val written = remember(turn.answer) { Markdown.clean(turn.answer).isNotBlank() }
        if (written) {
            Spacer(Modifier.height(14.dp))
            MarkdownText(smooth(turn.answer, live = working != null))
        } else if (working != null && turn.error == null) {
            Spacer(Modifier.height(14.dp))
            Shimmer()
        }
        turn.error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.danger)
        }
        notes.forEach { id ->
            key(id) {
                Spacer(Modifier.height(14.dp))
                Box(Modifier.appear(fresh)) { note(id) }
            }
        }
        if (turn.memories.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                turn.memories.forEachIndexed { j, m -> MemoryLine(m, fresh = fresh) { onUndoMemory(j) } }
            }
        }
        if (turn.sources.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Sources(turn.sources, onOpen)
        }
    }
}

/** What can go with a question. */
enum class AttachKind { CAMERA, PHOTOS, FILES }

@Composable
private fun AttachButton(tint: Color, onPick: (AttachKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RoundButton(Icons.Rounded.AttachFile, stringResource(R.string.assist_attach), tint, Color.Transparent) { open = true }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(
                Triple(AttachKind.CAMERA, Icons.Rounded.PhotoCamera, R.string.assist_attach_camera),
                Triple(AttachKind.PHOTOS, Icons.Rounded.Image, R.string.assist_attach_photos),
                Triple(AttachKind.FILES, Icons.Rounded.Description, R.string.assist_attach_files),
            ).forEach { (kind, icon, label) ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    leadingIcon = { Icon(icon, null) },
                    onClick = { open = false; onPick(kind) },
                )
            }
        }
    }
}

/**
 * The answer as it streams, let out at an even pace: chunks that arrive in
 * bursts read as smooth writing, and the text catches up fast when far behind.
 */
@Composable
private fun smooth(text: String, live: Boolean): String {
    var shown by remember { androidx.compose.runtime.mutableIntStateOf(if (live) 0 else text.length) }
    // One writer for the whole answer, reading where the text is now. Started again with
    // each piece that arrived, it never got past its own pause: words that come faster
    // than it writes kept it from writing at all until the answer was over.
    val latest by rememberUpdatedState(text)
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { latest.length }.collect {
            while (shown < latest.length) {
                // Thirty steps a second read as writing; one per frame was laying the
                // whole answer out again up to 120 times a second.
                kotlinx.coroutines.delay(33)
                shown = minOf(latest.length, shown + maxOf(4, (latest.length - shown) / 4))
            }
        }
    }
    return text.take(shown.coerceAtMost(text.length))
}

@Composable
private fun Images(images: List<WebImage>, onView: (List<Viewable>, Int) -> Unit) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val all = images.map { Viewable(it.full, it.page.takeIf { p -> p.startsWith("http") }) }
    LazyRow(
        state = state,
        flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(state),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(images, key = { _, it -> it.full }) { i, image ->
            // One picture fills the width; several slide by.
            val single = images.size == 1
            Box(Modifier.animateItem().appear(true, delayMs = 50 * i)) {
                PhotoThumb(image.thumb, size = if (single) 220.dp else 150.dp, onClick = { onView(all, i) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Sources(sources: List<Source>, onOpen: (String) -> Unit) {
    val colors = Aura.colors
    Column {
        Text(
            stringResource(R.string.assist_sources),
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkFaint,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            sources.take(6).forEachIndexed { i, s ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.paperDeep)
                        .clickable { onOpen(s.url) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = colors.inkFaint, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.width(6.dp))
                    Text(domainOf(s.url), style = MaterialTheme.typography.labelMedium, color = colors.inkMuted, maxLines = 1)
                }
            }
        }
    }
}

/** The one thing the assistant asks before doing: a saved secret leaving the phone. */
@Composable
private fun ConfirmRow(question: String, onAnswer: (Boolean) -> Unit) {
    val colors = Aura.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.paperDeep)
            .padding(16.dp),
    ) {
        Text(question, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.assist_confirm_yes),
                style = MaterialTheme.typography.labelLarge,
                color = colors.paper,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.ink)
                    .clickable { onAnswer(true) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
            Text(
                stringResource(R.string.assist_confirm_no),
                style = MaterialTheme.typography.labelLarge,
                color = colors.ink,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, colors.hairline, RoundedCornerShape(14.dp))
                    .clickable { onAnswer(false) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/** Grey lines where the answer is about to be. */
@Composable
private fun Shimmer() {
    val colors = Aura.colors
    val t by rememberInfiniteTransition(label = "shimmer").animateFloat(
        0.35f, 0.8f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a",
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1f, 0.92f, 0.6f).forEach { w ->
            Box(
                Modifier
                    .fillMaxWidth(w)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.hairline.copy(alpha = t)),
            )
        }
    }
}

internal fun domainOf(url: String): String =
    runCatching { java.net.URI(url).host.removePrefix("www.") }.getOrNull() ?: url
