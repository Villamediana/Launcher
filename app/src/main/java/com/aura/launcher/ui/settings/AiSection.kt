package com.aura.launcher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.ai.Effort
import com.aura.launcher.ai.ModelInfo
import com.aura.launcher.ai.Usage
import com.aura.launcher.ai.inWords
import com.aura.launcher.ui.theme.Aura
import kotlinx.coroutines.CancellationException

/**
 * The assistant's page: which Foundry, which model, how hard it thinks, and
 * what it has spent. The key is sealed on the phone (see KeyVault).
 */
@Composable
internal fun AiSettings(app: AuraApp) {
    val config by app.ai.config.collectAsState()
    val spent by app.ai.spent.collectAsState()
    var models by remember { mutableStateOf<List<ModelInfo>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    /** Bumped to ask again: a new key, or the person tapping "try again". */
    var ask by remember { mutableIntStateOf(0) }
    val context = LocalContext.current

    // With an address and a key there is nothing left to ask the person: the
    // models come by themselves, and the first one is used until they choose.
    LaunchedEffect(config.endpoint, config.hasKey, ask) {
        models = null
        error = null
        if (config.endpoint.isBlank() || !config.hasKey) return@LaunchedEffect
        loading = true
        try {
            val found = app.foundry.models()
            models = found
            if (app.ai.config.value.model.isBlank()) found.firstOrNull { !it.hears }?.let { app.ai.setModel(it.id, it.base) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.inWords(context.resources)
        } finally {
            loading = false
        }
    }

    Spacer(Modifier.height(6.dp))
    GroupLabel(stringResource(R.string.ai_connection))
    SettingsGroup {
        TextRow(
            title = stringResource(R.string.ai_endpoint),
            value = config.endpoint,
            placeholder = stringResource(R.string.ai_endpoint_hint),
        ) { app.ai.setEndpoint(it) }
        Divider()
        TextRow(
            title = stringResource(R.string.ai_key),
            value = "",
            placeholder = stringResource(if (config.hasKey) R.string.ai_key_saved else R.string.ai_key_paste),
            secret = true,
        ) { if (it.isNotBlank()) { app.ai.setKey(it); ask++ } }
    }

    Spacer(Modifier.height(10.dp))
    GroupLabel(stringResource(R.string.ai_think_title))
    if (loading) Hint(stringResource(R.string.ai_models_loading))
    error?.let {
        Hint(it)
        PrimaryAction(icon = Icons.Rounded.Refresh, label = stringResource(R.string.ai_models_retry), onClick = { ask++ })
        Spacer(Modifier.height(8.dp))
    }
    val thinkers = models?.filter { !it.hears }
    val hearers = models?.filter { it.hears }
    when {
        thinkers != null && thinkers.isEmpty() -> Hint(stringResource(R.string.ai_models_empty))
        thinkers != null -> SettingsGroup {
            thinkers.forEachIndexed { index, model ->
                if (index > 0) Divider()
                ModelRow(model, selected = model.id == config.model) { app.ai.setModel(model.id, model.base) }
            }
        }
        config.model.isNotBlank() -> SettingsGroup {
            ModelRow(ModelInfo(config.model, config.baseModel), selected = true) {}
        }
    }

    // The voice: the phone's recogniser, or a transcription model on the same Foundry.
    Spacer(Modifier.height(10.dp))
    GroupLabel(stringResource(R.string.ai_hear_title))
    SettingsGroup {
        ModelRow(
            ModelInfo(stringResource(R.string.ai_hear_phone), stringResource(R.string.ai_hear_phone_hint)),
            selected = config.hearModel.isBlank(),
        ) { app.ai.setHearModel("") }
        val shown = hearers ?: listOfNotNull(config.hearModel.takeIf { it.isNotBlank() }?.let { ModelInfo(it, "", hears = true) })
        shown.forEach { model ->
            Divider()
            ModelRow(model, selected = model.id == config.hearModel) { app.ai.setHearModel(model.id) }
        }
    }
    if (hearers != null && hearers.isEmpty()) Hint(stringResource(R.string.ai_hear_none))

    Spacer(Modifier.height(10.dp))
    SettingsGroup {
        ChoiceRow(
            title = stringResource(R.string.ai_effort),
            options = listOf(
                Effort.LOW to stringResource(R.string.ai_effort_low),
                Effort.MEDIUM to stringResource(R.string.ai_effort_medium),
            ),
            selected = config.effort,
            onSelect = app.ai::setEffort,
        )
    }

    // Only while there is something to do: once it is the phone's assistant, the offer is gone.
    if (!isPhoneAssistant(context)) {
        Spacer(Modifier.height(10.dp))
        PrimaryAction(
            icon = Icons.Rounded.Mic,
            label = stringResource(R.string.ai_default_title),
            filled = false,
            onClick = { openAssistantSettings(context) },
        )
        Hint(stringResource(R.string.ai_default_hint))
    }

    Spacer(Modifier.height(10.dp))
    FollowSettings(app)
    McpSettings(app)
    Spacer(Modifier.height(10.dp))
    MemorySettings(app)

    Spacer(Modifier.height(10.dp))
    GroupLabel(stringResource(R.string.ai_spent_title))
    SettingsGroup {
        SpentRow(stringResource(R.string.ai_spent_today), spent.today)
        Divider()
        SpentRow(stringResource(R.string.ai_spent_total), spent.total)
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun ModelRow(model: ModelInfo, selected: Boolean, onClick: () -> Unit) {
    val colors = Aura.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Icon(
            if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) colors.accent else colors.inkFaint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(model.id, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            if (model.base.isNotBlank() && model.base != model.id) {
                Text(model.base, style = MaterialTheme.typography.bodySmall, color = colors.inkFaint)
            }
        }
    }
}

@Composable
private fun SpentRow(title: String, usage: Usage) {
    val tokens = usage.input + usage.output
    val cachedPct = if (usage.input > 0) (usage.cached * 100 / usage.input).toInt() else 0
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        RowTitle(
            title = title,
            subtitle = stringResource(R.string.ai_spent_line, compact(tokens), cachedPct, usage.searches),
        )
    }
}

/** 12 345 → "12,3 mil"-ish, in the shortest form that still reads. */
internal fun compact(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.getDefault(), "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(java.util.Locale.getDefault(), "%.1fk", n / 1_000.0)
    else -> n.toString()
}

/** Whether the assistant button already opens this one. */
private fun isPhoneAssistant(context: android.content.Context): Boolean =
    android.service.voice.VoiceInteractionService.isActiveService(
        context, android.content.ComponentName(context, com.aura.launcher.assist.AuraVoiceService::class.java),
    )

/** Where Android lets the person pick the digital assistant; names differ by brand, so a few tries. */
private fun openAssistantSettings(context: android.content.Context) {
    val tries = listOf(
        android.content.Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS),
        android.content.Intent("android.settings.MANAGE_DEFAULT_APPS_SETTINGS"),
        android.content.Intent(android.provider.Settings.ACTION_SETTINGS),
    )
    for (intent in tries) {
        val ok = runCatching {
            context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        if (ok) return
    }
}
