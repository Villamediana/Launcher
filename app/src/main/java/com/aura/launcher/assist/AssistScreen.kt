package com.aura.launcher.assist

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
) {
    val colors = Aura.colors
    // Kept while the launcher lives: closing the assistant or switching to the
    // voice and back brings back the box where the person was writing, text and all.
    var typing by AssistDraft.typing
    var draft by AssistDraft.text
    val hasCard = state.turns.isNotEmpty() || notReady
    val scrim by animateFloatAsState(if (hasCard) 0.32f else 0.12f, tween(260), label = "scrim")

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrim))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(
                visible = hasCard,
                enter = fadeIn(tween(200)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = 500f)) { it / 3 },
                exit = fadeOut(tween(150)) + slideOutVertically { it / 4 },
            ) {
                AnswerCard(
                    state = state,
                    notReady = notReady,
                    onOpen = onOpen,
                    onSetup = onSetup,
                    onConfirm = onConfirm,
                    onUndoMemory = onUndoMemory,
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
            if (pending.isNotEmpty()) {
                PendingRow(pending, onRemoveAttachment)
                Spacer(Modifier.height(10.dp))
            }
            if (typing && !notReady) {
                TypeBar(
                    text = draft, onText = { draft = it }, hasPending = pending.isNotEmpty(), onAttach = onAttach,
                    onSend = { onSend(it); typing = false; draft = "" }, onVoice = { typing = false; onTalk() },
                )
            } else {
                Pill(
                    ear = ear,
                    working = state.working,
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
    }
}

@Composable
private fun Pill(
    ear: Ear,
    working: Working?,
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
                Spacer(Modifier.width(16.dp))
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
    modifier: Modifier,
) {
    val colors = Aura.colors
    val scroll = androidx.compose.foundation.rememberScrollState()
    val last = state.turns.lastOrNull()
    // Follows the answer as it is written; a card that only grows to fit.
    LaunchedEffect(state.turns.size, last?.answer?.length, last?.images?.size, state.confirm, scroll.maxValue) {
        scroll.animateScrollTo(scroll.maxValue)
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
                            TurnView(turn, working = if (i == state.turns.lastIndex) state.working else null, onOpen = onOpen, onUndoMemory = { j -> onUndoMemory(i, j) })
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
private fun TurnView(turn: Turn, working: Working?, onOpen: (String) -> Unit, onUndoMemory: (Int) -> Unit = {}) {
    val colors = Aura.colors
    Column {
        if (turn.question.isNotBlank()) Text(
            turn.question,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp, lineHeight = 27.sp),
            color = colors.ink,
        )
        if (turn.attached.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                turn.attached.forEach { a ->
                    if (a.thumb != null) PhotoThumb(a.thumb, size = 64.dp)
                    else FileChip(a.name, null, null)
                }
            }
        }
        if (turn.steps.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            StepsPill(turn.steps, active = working != null)
        }
        if (turn.images.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Images(turn.images, onOpen)
        }
        val answer = Markdown.clean(turn.answer).trim()
        if (answer.isNotEmpty()) {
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
        if (turn.memories.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            turn.memories.forEachIndexed { j, m -> MemoryLine(m) { onUndoMemory(j) } }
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

/** Photos and files waiting to go with the next question. */
@Composable
private fun PendingRow(pending: List<com.aura.launcher.ai.Attachment>, onRemove: (Int) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 4.dp),
    ) {
        pending.forEachIndexed { i, a ->
            if (a.thumb != null) PhotoThumb(a.thumb, onRemove = { onRemove(i) })
            else FileChip(a.name, a.mime, a.data?.size, onRemove = { onRemove(i) })
        }
    }
}

/** A photo going (or gone) with a question. */
@Composable
private fun PhotoThumb(thumb: String, size: androidx.compose.ui.unit.Dp = 56.dp, onRemove: (() -> Unit)? = null) {
    val colors = Aura.colors
    Box(Modifier.size(size)) {
        NetImage(
            thumb,
            Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).border(1.dp, colors.hairline, RoundedCornerShape(16.dp)),
        )
        if (onRemove != null) Box(
            Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, stringResource(R.string.assist_remove), tint = Color.White, modifier = Modifier.size(13.dp)) }
    }
}

/** A file going (or gone) with a question: its kind, its name, how big. */
@Composable
private fun FileChip(name: String, mime: String?, bytes: Int?, onRemove: (() -> Unit)? = null) {
    val colors = Aura.colors
    val ext = name.substringAfterLast('.', "").uppercase().take(4)
    val icon = when {
        mime == "application/pdf" || ext == "PDF" -> Icons.Rounded.PictureAsPdf
        mime?.startsWith("text/") == true || ext in setOf("TXT", "MD", "CSV", "DOC", "DOCX") -> Icons.Rounded.Description
        else -> Icons.Rounded.InsertDriveFile
    }
    val detail = listOfNotNull(
        ext.ifBlank { null },
        bytes?.let { if (it >= 1_000_000) "%.1f MB".format(it / 1_000_000.0) else "${maxOf(1, it / 1000)} KB" },
    ).joinToString(" · ")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(56.dp)
            .widthIn(max = 220.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .border(1.dp, colors.hairline, RoundedCornerShape(16.dp))
            .padding(start = 8.dp, end = if (onRemove != null) 4.dp else 14.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(colors.paperDeep),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = colors.inkMuted, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(name, style = MaterialTheme.typography.labelLarge, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.inkFaint, maxLines = 1)
        }
        if (onRemove != null) Box(
            Modifier.padding(start = 4.dp).size(32.dp).clip(CircleShape).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, stringResource(R.string.assist_remove), tint = colors.inkMuted, modifier = Modifier.size(18.dp)) }
    }
}

/**
 * Every action of a question in one pill: the current one slides in over the
 * last, a count says how many there were, a tap lists them all.
 */
@Composable
private fun StepsPill(steps: List<String>, active: Boolean) {
    val colors = Aura.colors
    var open by remember { mutableStateOf(false) }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(colors.paperDeep)
                .clickable(enabled = steps.size > 1) { open = !open }
                .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 500f))
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            androidx.compose.animation.Crossfade(active, label = "state") { busy ->
                if (busy) Breathing(color = colors.inkMuted, modifier = Modifier.width(18.dp).height(12.dp))
                else Icon(Icons.Rounded.Check, null, tint = colors.inkMuted, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.width(8.dp))
            androidx.compose.animation.AnimatedContent(
                targetState = steps.last(),
                transitionSpec = {
                    (slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it } + fadeIn(tween(180))) togetherWith
                        (slideOutVertically(tween(180)) { -it } + fadeOut(tween(120)))
                },
                label = "step",
            ) { step -> Text(step, style = MaterialTheme.typography.labelMedium, color = colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (steps.size > 1) {
                Spacer(Modifier.width(8.dp))
                Text(
                    steps.size.toString(),
                    style = MaterialTheme.typography.labelSmall, color = colors.paper,
                    modifier = Modifier.clip(CircleShape).background(colors.inkMuted).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        AnimatedVisibility(open, enter = fadeIn() + androidx.compose.animation.expandVertically(), exit = fadeOut() + androidx.compose.animation.shrinkVertically()) {
            Column(Modifier.padding(start = 12.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                steps.forEach { Text("✓ $it", style = MaterialTheme.typography.labelMedium, color = colors.inkMuted) }
            }
        }
    }
}

/** "Lembrei: Ana — mora em Campinas · Desfazer" */
@Composable
private fun MemoryLine(note: com.aura.launcher.ai.MemoryNote, onUndo: () -> Unit) {
    val colors = Aura.colors
    val label = when (note.kind) {
        com.aura.launcher.ai.MemoryNote.Kind.SAVED -> stringResource(R.string.assist_mem_saved, note.about, note.text)
        com.aura.launcher.ai.MemoryNote.Kind.SECRET -> stringResource(R.string.assist_mem_secret, note.text, note.about)
        com.aura.launcher.ai.MemoryNote.Kind.FORGOT -> stringResource(R.string.assist_mem_forgot, listOf(note.about, note.text).filter { it.isNotBlank() }.joinToString(" — "))
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Icon(Icons.Rounded.Psychology, null, tint = colors.inkFaint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium.copy(textDecoration = if (note.undone) androidx.compose.ui.text.style.TextDecoration.LineThrough else null),
            color = colors.inkMuted,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (note.kind != com.aura.launcher.ai.MemoryNote.Kind.FORGOT && !note.undone) {
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.assist_mem_undo),
                style = MaterialTheme.typography.labelMedium.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
                color = colors.ink,
                modifier = Modifier.clickable(onClick = onUndo).padding(4.dp),
            )
        }
    }
}

/**
 * The answer as it streams, let out at an even pace: chunks that arrive in
 * bursts read as smooth writing, and the text catches up fast when far behind.
 */
@Composable
private fun smooth(text: String, live: Boolean): String {
    var shown by remember { mutableStateOf(if (live) 0 else text.length) }
    LaunchedEffect(text, live) {
        if (!live && shown >= text.length) return@LaunchedEffect
        while (shown < text.length) {
            androidx.compose.runtime.withFrameNanos { }
            val behind = text.length - shown
            shown += maxOf(2, behind / 6)
        }
        shown = text.length
    }
    return text.take(shown.coerceAtMost(text.length))
}

@Composable
private fun Images(images: List<WebImage>, onOpen: (String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(images, key = { it.full }) { image ->
            // A picture a tool sent (a QR code) has no page and must be seen whole.
            val inline = image.page.isBlank()
            NetImage(
                image.thumb,
                Modifier
                    .height(if (inline) 220.dp else 112.dp)
                    .width(if (inline) 220.dp else if (images.size == 1) 260.dp else 150.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .then(if (inline) Modifier else Modifier.clickable { onOpen(image.page) }),
            )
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

@Composable
private fun Chip(text: String) {
    val colors = Aura.colors
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = colors.inkMuted,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.paperDeep)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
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
