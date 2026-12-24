package com.aura.launcher.ui.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.ai.follow.Follow
import com.aura.launcher.ai.follow.Follows
import com.aura.launcher.ui.theme.Aura
import kotlinx.coroutines.delay

/** What the assistant follows, on its page of the settings. Nothing there, nothing shown. */
@Composable
internal fun FollowSettings(app: AuraApp) {
    val items by app.follows.list.collectAsState()
    if (items.isEmpty()) return
    GroupLabel(stringResource(R.string.follow_title))
    SettingsGroup { FollowList(app.follows) }
    Spacer(Modifier.height(10.dp))
}

/** Each thing it follows: how it stands and when it looks again; opened, everything about it can be changed. */
@Composable
internal fun FollowList(follows: Follows) {
    val items by follows.list.collectAsState()
    val looking by follows.looking.collectAsState()
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    // "18:00" turns into "tomorrow 18:00" and back as the day goes by.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(items) { while (true) { now = System.currentTimeMillis(); delay(60_000) } }
    Column {
        items.sortedWith(compareBy({ it.over }, { it.paused }, { it.next })).forEachIndexed { i, f ->
            key(f.id) {
                if (i > 0) Divider()
                FollowRow(f, looking?.id == f.id, open == f.id, now, follows) { open = if (open == f.id) null else f.id }
            }
        }
    }
}

@Composable
private fun FollowRow(f: Follow, looking: Boolean, open: Boolean, now: Long, follows: Follows, onOpen: () -> Unit) {
    val colors = Aura.colors
    val res = LocalContext.current.resources
    Column(Modifier.animateContentSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 13.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(f.title, style = MaterialTheme.typography.bodyLarge, color = if (f.live) colors.ink else colors.inkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (looking) stringResource(R.string.follow_looking) else f.line(res, now),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (f.trouble.isNotBlank() && !looking) colors.danger else colors.inkFaint,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = colors.inkFaint)
        }
        if (open) {
            TextRow(title = stringResource(R.string.follow_what), value = f.task, placeholder = "", multiline = true) { t -> if (t.isNotBlank()) follows.change(f.id) { it.copy(task = t.trim()) } }
            val mine = f.every to f.times
            ChoiceRow(
                title = stringResource(R.string.follow_when),
                options = (listOf(f).filter { it.every !in RHYTHMS } + RHYTHMS.map { f.copy(every = it, times = emptyList(), days = emptyList()) }).map { (it.every to it.times) to it.rhythm(res) },
                selected = mine,
            ) { (every, times) ->
                if (every to times != mine) follows.change(f.id) { c ->
                    val n = c.copy(every = every, times = times, days = if (every > 0) emptyList() else c.days)
                    n.copy(next = n.after(System.currentTimeMillis()) ?: c.next)
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Act(stringResource(R.string.follow_now), colors.ink, Modifier.weight(1f)) { follows.lookNow(f.id) }
                Act(stringResource(if (f.live) R.string.follow_pause else R.string.follow_resume), colors.ink, Modifier.weight(1f)) { follows.pause(f.id, f.live) }
                Act(stringResource(R.string.follow_drop), colors.danger, Modifier.weight(1f)) { follows.remove(f.id) }
            }
        }
    }
}

@Composable
private fun Act(label: String, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(13.dp)).border(1.dp, Aura.colors.hairline, RoundedCornerShape(13.dp)).clickable(onClick = onClick).padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
}

/** Minutes offered by hand; anything else is said to the assistant. */
private val RHYTHMS = listOf(30, 60, 3 * 60, 6 * 60, Follow.DAY)
