package com.aura.launcher.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.data.Settings
import com.aura.launcher.ui.theme.Aura

/** The places everything in Ajustes lives, in the order they are listed. */
internal enum class World { APPS, TELA, WIDGETS, ACOES, IA, DADOS }

/**
 * Ajustes, opened: one short list.
 *
 * One row per page: the launcher's own apps, how it looks, what is on the home
 * screen, the gestures, the assistant, and the system. Nothing on this page is a setting itself, so it
 * reads as a table of contents rather than as one more screen to work out.
 */
@Composable
internal fun WorldsRoot(app: AuraApp, settings: Settings, onOpen: (World) -> Unit) {
    Spacer(Modifier.height(6.dp))
    SettingsGroup {
        World.entries.forEachIndexed { index, world ->
            if (index > 0) Divider()
            PlaceRow(iconFor(world), worldTitle(world), stringResource(worldHint(world))) { onOpen(world) }
        }
    }
}

@Composable
internal fun worldTitle(world: World): String = stringResource(
    when (world) {
        World.APPS -> R.string.world_apps
        World.TELA -> R.string.world_tela
        World.WIDGETS -> R.string.world_widgets
        World.ACOES -> R.string.world_acoes
        World.IA -> R.string.world_ia
        World.DADOS -> R.string.world_dados
    },
)

private fun iconFor(world: World): ImageVector = when (world) {
    World.APPS -> Icons.Rounded.Apps
    World.TELA -> Icons.Rounded.Palette
    World.WIDGETS -> Icons.Rounded.Widgets
    World.ACOES -> Icons.Rounded.Gesture
    World.IA -> Icons.Rounded.AutoAwesome
    World.DADOS -> Icons.Rounded.Tune
}

private fun worldHint(world: World): Int = when (world) {
    World.APPS -> R.string.world_apps_hint
    World.TELA -> R.string.world_tela_hint
    World.WIDGETS -> R.string.world_widgets_hint
    World.ACOES -> R.string.world_acoes_hint
    World.IA -> R.string.world_ia_hint
    World.DADOS -> R.string.world_dados_hint
}

/** A place to go to: its icon, its name, and what is there when the name does not say it. */
@Composable
internal fun PlaceRow(icon: ImageVector, title: String, hint: String? = null, onOpen: () -> Unit) {
    val colors = Aura.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(colors.accent.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = colors.accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.inkFaint)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = colors.inkFaint, modifier = Modifier.size(20.dp))
    }
}
