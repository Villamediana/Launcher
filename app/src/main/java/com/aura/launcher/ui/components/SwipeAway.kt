package com.aura.launcher.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.aura.launcher.ui.theme.Aura
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Something that is swiped aside to be put away. One gesture for every list
 * that has it: two copies would have drifted in threshold and in feel, and a
 * list that behaves almost like the one above it is worse than one that
 * behaves differently on purpose.
 *
 * Plain state while a finger is down and an [Animatable] once it lifts — the
 * same split the notification cards and the drawer use, and for the same
 * reason: a row that chases the thumb through a coroutine never feels attached
 * to it.
 */
@Composable
internal fun SwipeAway(
    /** What appears behind the row as it travels. */
    revealLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = Aura.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current

    val threshold = remember(density) { with(density) { 110.dp.toPx() } }
    val settle = remember { Animatable(0f) }
    var dragX by remember { mutableStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }

    val offset = if (dragging) dragX else settle.value
    val progress = (abs(offset) / threshold).coerceIn(0f, 1f)

    Box(modifier.fillMaxWidth()) {
        // Says what letting go will do, and gets clearer the further it travels.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .matchParentSize()
                .padding(horizontal = 22.dp),
        ) {
            Text(
                text = revealLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.accent.copy(alpha = progress),
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationX = offset
                    alpha = 1f - progress * 0.45f
                }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta -> dragX += delta },
                    onDragStarted = {
                        scope.launch { settle.stop() }
                        dragX = settle.value
                        dragging = true
                    },
                    onDragStopped = { velocity ->
                        val far = abs(dragX) > threshold || abs(velocity) > 900f
                        scope.launch {
                            settle.snapTo(dragX)
                            dragging = false
                            if (far) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                // Off the side first, then out of the list: the gap
                                // closing is a separate beat from the row leaving.
                                settle.animateTo(
                                    if (dragX > 0) threshold * 4f else -threshold * 4f,
                                    spring(dampingRatio = 1f, stiffness = 900f),
                                )
                                onAction()
                            } else {
                                settle.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 700f))
                            }
                        }
                    },
                ),
        ) { content() }
    }
}
