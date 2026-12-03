package com.aura.launcher.routine

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aura.launcher.R
import com.aura.launcher.ui.theme.Aura

/** "↗ Moovit · you usually open it here": one tap opens it, the × puts it aside. */
@Composable
fun RoutineChip(label: String, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Aura.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(colors.surfaceRaised.copy(alpha = 0.92f))
            .border(1.dp, colors.hairline, RoundedCornerShape(22.dp))
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Icon(Icons.Rounded.NearMe, null, tint = colors.accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.routine_usually_here), style = MaterialTheme.typography.bodySmall, color = colors.inkFaint)
        Spacer(Modifier.width(2.dp))
        Icon(
            Icons.Rounded.Close,
            contentDescription = stringResource(R.string.routine_dismiss),
            tint = colors.inkFaint,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onDismiss)
                .padding(8.dp)
                .size(16.dp),
        )
    }
}
