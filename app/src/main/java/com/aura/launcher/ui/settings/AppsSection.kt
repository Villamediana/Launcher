package com.aura.launcher.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Public
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aura.launcher.apps.OwnApp

/** The launcher's own apps, a tap away. */
@Composable
internal fun AppsSettings() {
    val context = LocalContext.current
    Spacer(Modifier.height(6.dp))
    SettingsGroup {
        OwnApp.entries.forEachIndexed { i, own ->
            if (i > 0) Divider()
            PlaceRow(iconOf(own), stringResource(own.title)) { own.open(context) }
        }
    }
}

private fun iconOf(own: OwnApp) = when (own) {
    OwnApp.NOTES -> Icons.AutoMirrored.Rounded.Notes
    OwnApp.LISTS -> Icons.Rounded.Checklist
    OwnApp.BROWSER -> Icons.Rounded.Public
}
