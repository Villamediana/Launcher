package com.aura.launcher.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.ui.theme.Aura

/** The routines' switch and the button that forgets everything they learned. */
@Composable
internal fun RoutineSettings(app: AuraApp) {
    val on by app.routines.enabled.collectAsState()
    var erased by remember { mutableStateOf(false) }
    GroupLabel(stringResource(R.string.routine_title))
    SettingsGroup {
        SwitchRow(
            title = stringResource(R.string.routine_switch),
            subtitle = stringResource(R.string.routine_switch_hint),
            checked = on,
            onChange = app.routines::setEnabled,
        )
    }
    Spacer(Modifier.height(8.dp))
    PrimaryAction(
        icon = Icons.Rounded.DeleteOutline,
        label = stringResource(if (erased) R.string.routine_erased else R.string.routine_erase),
        tint = Aura.colors.inkMuted,
        filled = false,
        enabled = !erased,
        onClick = { app.routines.erase(); erased = true },
    )
}
