package com.aura.launcher.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aura.launcher.R
import com.aura.launcher.control.ScreenSwitch
import com.aura.launcher.ui.theme.Aura

/**
 * Screen control's status. Turned on by hand in Android's settings (it then
 * switches itself off when a bank opens), or — with the one command from a
 * computer — on and off by itself around each task.
 */
@Composable
internal fun ScreenControlSettings() {
    val context = LocalContext.current
    val colors = Aura.colors
    var canToggle by remember { mutableStateOf(ScreenSwitch.canToggle(context)) }
    var on by remember { mutableStateOf(ScreenSwitch.enabledInSettings(context)) }
    var copied by remember { mutableStateOf(false) }
    var showCommand by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            canToggle = ScreenSwitch.canToggle(context)
            on = ScreenSwitch.enabledInSettings(context)
        }
    }

    Spacer(Modifier.height(10.dp))
    GroupLabel(stringResource(R.string.screen_title))
    SettingsGroup {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            RowTitle(
                title = stringResource(
                    when {
                        canToggle -> R.string.screen_ready
                        on -> R.string.screen_manual_on
                        else -> R.string.screen_off
                    },
                ),
                subtitle = stringResource(if (canToggle) R.string.screen_ready_hint else R.string.screen_manual_hint),
            )
        }
    }
    if (!canToggle) {
        Spacer(Modifier.height(8.dp))
        PrimaryAction(
            icon = Icons.Rounded.TouchApp,
            label = stringResource(if (on) R.string.screen_manual_off else R.string.screen_manual),
            filled = !on,
            tint = if (on) colors.inkMuted else colors.accent,
            onClick = { ScreenSwitch.openSettings(context) },
        )
        Hint(stringResource(R.string.screen_shortcut_hint))
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.screen_auto_title),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkMuted,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { showCommand = !showCommand }
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
        if (showCommand) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(stringResource(R.string.screen_setup_hint), style = MaterialTheme.typography.bodySmall, color = colors.inkFaint)
                Spacer(Modifier.height(8.dp))
                Text(
                    ScreenSwitch.ADB_COMMAND,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = colors.ink,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.paperDeep)
                        .clickable {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("adb", ScreenSwitch.ADB_COMMAND))
                            copied = true
                        }
                        .padding(12.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(if (copied) R.string.screen_copied else R.string.screen_tap_to_copy),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkFaint,
                )
            }
        }
    }
}
