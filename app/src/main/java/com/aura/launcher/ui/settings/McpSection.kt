package com.aura.launcher.ui.settings

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.ai.mcp.McpAuthMode
import com.aura.launcher.ai.mcp.McpState
import com.aura.launcher.ai.mcp.McpTool
import com.aura.launcher.ai.mcp.McpTools
import com.aura.launcher.ai.memory.MemoryGraph
import com.aura.launcher.ui.theme.Aura
import kotlinx.coroutines.launch

/**
 * The MCP server the assistant uses, folded into one line until opened: the
 * address, the login (or a fixed token), and a switch per tool — grouped by
 * the name's first word (whatsapp_…), each group folded too.
 */
@Composable
internal fun McpSettings(app: AuraApp) {
    val state by app.mcp.state.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    GroupLabel(stringResource(R.string.mcp_title))
    SettingsGroup {
        FoldHeader(
            icon = Icons.Rounded.Hub,
            title = state.server.ifBlank { stringResource(R.string.mcp_title) },
            subtitle = when {
                state.busy -> stringResource(R.string.mcp_loading)
                state.connected -> stringResource(R.string.mcp_on, state.enabled.size, state.tools.size)
                else -> stringResource(R.string.mcp_off)
            },
            open = open,
        ) { open = !open }
        if (open) {
            Divider()
            TextRow(
                title = stringResource(R.string.mcp_url),
                value = state.url,
                placeholder = stringResource(R.string.mcp_url_hint),
            ) { app.mcp.setUrl(it) }
            Divider()
            TextRow(
                title = stringResource(R.string.mcp_token),
                value = "",
                placeholder = stringResource(if (state.mode == McpAuthMode.TOKEN) R.string.mcp_token_saved else R.string.mcp_token_paste),
                secret = true,
            ) { if (it.isNotBlank()) app.mcp.useToken(it) }
        }
    }
    if (!open) return

    Spacer(Modifier.height(10.dp))
    PrimaryAction(
        icon = Icons.Rounded.Login,
        label = stringResource(if (state.mode == McpAuthMode.OAUTH) R.string.mcp_login_again else R.string.mcp_login),
        enabled = state.url.isNotBlank() && !state.busy,
        onClick = {
            scope.launch {
                runCatching { context.startActivity(app.mcp.loginIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        },
    )
    Hint(stringResource(R.string.mcp_login_hint))
    state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Aura.colors.danger, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }

    if (!state.connected) return
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            PrimaryAction(icon = Icons.Rounded.Refresh, label = stringResource(R.string.mcp_refresh), filled = false, enabled = !state.busy, onClick = { app.mcp.refreshTools() })
        }
        Box(Modifier.weight(1f)) {
            PrimaryAction(icon = Icons.Rounded.LinkOff, label = stringResource(R.string.mcp_disconnect), filled = false, tint = Aura.colors.danger, onClick = { app.mcp.disconnect() })
        }
    }
    if (state.tools.isNotEmpty()) ToolSwitches(app, state)
}

@Composable
private fun ToolSwitches(app: AuraApp, state: McpState) {
    GroupLabel(stringResource(R.string.mcp_tools_title))
    val groups = remember(state.tools) { groupsOf(state.tools) }
    SettingsGroup {
        SwitchRow(
            title = stringResource(R.string.mcp_all),
            subtitle = stringResource(R.string.mcp_group, state.enabled.size, state.tools.size),
            checked = state.disabled.isEmpty(),
        ) { app.mcp.setAllEnabled(it) }
        groups.forEach { (group, tools) ->
            Divider()
            if (tools.size == 1) {
                ToolRow(app, state, tools.single())
            } else {
                var open by rememberSaveable(group) { mutableStateOf(false) }
                val on = tools.count { it.name !in state.disabled }
                FoldHeader(
                    icon = null,
                    title = group,
                    subtitle = stringResource(R.string.mcp_group, on, tools.size),
                    open = open,
                    trailing = {
                        AuraSwitch(on > 0) { v -> tools.forEach { app.mcp.setEnabled(it.name, v) } }
                    },
                ) { open = !open }
                if (open) tools.forEach { t ->
                    Divider()
                    Box(Modifier.padding(start = 12.dp)) { ToolRow(app, state, t, group) }
                }
            }
        }
    }
    Hint(stringResource(R.string.mcp_tools_hint))
}

@Composable
private fun ToolRow(app: AuraApp, state: McpState, t: McpTool, group: String? = null) {
    // Inside "Whatsapp", "whatsapp_list_chats" reads as "List chats".
    val label = t.title?.takeIf { it.isNotBlank() }
        ?: if (group != null) t.name.substringAfter('_').replace('_', ' ').replaceFirstChar { it.uppercase() } else McpTools.labelOf(t)
    SwitchRow(
        title = label,
        subtitle = t.description.substringBefore('\n').substringBefore(". ").take(90).ifBlank { null },
        checked = t.name !in state.disabled,
    ) { app.mcp.setEnabled(t.name, it) }
}

/** "whatsapp_send_message" → group "Whatsapp". Tools without a shared first word stand alone. */
internal fun groupsOf(tools: List<McpTool>): List<Pair<String, List<McpTool>>> {
    val firstWord = { t: McpTool -> t.name.substringBefore('_').substringBefore('-').substringBefore('.') }
    val counts = tools.groupingBy(firstWord).eachCount()
    return tools.groupBy { t -> if ((counts[firstWord(t)] ?: 0) > 1) firstWord(t).replaceFirstChar { it.uppercase() } else McpTools.labelOf(t) }
        .toList()
}

/**
 * What the assistant remembers, folded: how many things, and when opened, each
 * one with its facts and a way to forget it.
 */
@Composable
internal fun MemorySettings(app: AuraApp) {
    val graph by app.memory.graph.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    GroupLabel(stringResource(R.string.memory_title))
    SettingsGroup {
        FoldHeader(
            icon = Icons.Rounded.Psychology,
            title = stringResource(R.string.memory_title),
            subtitle = if (graph.nodes.isEmpty()) stringResource(R.string.memory_empty) else stringResource(R.string.memory_count, graph.nodes.size),
            open = open,
        ) { open = !open }
        if (open) graph.nodes.sortedWith(compareByDescending<com.aura.launcher.ai.memory.MemNode> { it.kind == MemoryGraph.SELF }.thenByDescending { it.updated }).take(200).forEach { n ->
            Divider()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    val title = if (n.kind == MemoryGraph.SELF) stringResource(R.string.memory_me) else "${n.name} · ${n.kind}"
                    Text(title, style = MaterialTheme.typography.bodyLarge, color = Aura.colors.ink)
                    val lines = n.facts.takeLast(3).map { it.text } +
                        listOfNotNull(n.secrets.keys.takeIf { it.isNotEmpty() }?.let { "🔒 " + it.joinToString(", ") })
                    if (lines.isNotEmpty()) Text(
                        lines.joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = Aura.colors.inkFaint,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.memory_delete),
                    tint = Aura.colors.inkFaint,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { app.memory.delete(n.id) }.padding(8.dp).size(20.dp),
                )
            }
        }
    }
    Hint(stringResource(R.string.memory_hint))
    if (open && graph.nodes.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        PrimaryAction(
            icon = Icons.Rounded.DeleteOutline,
            label = stringResource(if (confirmClear) R.string.memory_clear_sure else R.string.memory_clear),
            filled = false,
            tint = Aura.colors.danger,
            onClick = { if (confirmClear) { app.memory.clear(); confirmClear = false } else confirmClear = true },
        )
    }
}

@Composable
private fun FoldHeader(
    icon: ImageVector?,
    title: String,
    subtitle: String,
    open: Boolean,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = Aura.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
        }
        Box(Modifier.weight(1f)) { RowTitle(title, subtitle) }
        trailing?.let { Spacer(Modifier.width(8.dp)); it() }
        Spacer(Modifier.width(4.dp))
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = colors.inkFaint)
    }
}

@Composable
private fun AuraSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = Aura.colors
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = colors.surfaceRaised,
            checkedTrackColor = colors.accent,
            uncheckedThumbColor = colors.inkFaint,
            uncheckedTrackColor = colors.surface,
            uncheckedBorderColor = colors.hairline,
        ),
    )
}
