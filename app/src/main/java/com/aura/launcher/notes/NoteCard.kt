package com.aura.launcher.notes

import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aura.launcher.R
import com.aura.launcher.ui.theme.Aura

/**
 * A note or a list on the assistant's card: the thing itself, not a copy. What
 * is ticked here is ticked; the rest of it is a tap away.
 */
@Composable
internal fun NoteCard(notes: Notes, id: Int, onOpen: (Note) -> Unit) {
    val colors = Aura.colors
    val all by notes.all.collectAsState()
    val n = all.firstOrNull { it.id == id } ?: return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.paperDeep).animateContentSize()) {
        val gone = n.gone != 0L
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().then(if (gone) Modifier else Modifier.clickable { onOpen(n) }).padding(start = 16.dp, end = if (gone) 6.dp else 14.dp, top = if (gone) 4.dp else 12.dp, bottom = if (gone) 4.dp else 8.dp),
        ) {
            Text(
                n.name,
                style = MaterialTheme.typography.titleMedium.copy(textDecoration = if (gone) TextDecoration.LineThrough else null),
                color = if (gone) colors.inkMuted else colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (gone) Text(
                stringResource(R.string.assist_mem_undo), style = MaterialTheme.typography.labelLarge, color = colors.ink,
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { notes.restore(id) }.padding(horizontal = 12.dp, vertical = 9.dp),
            ) else {
                if (n.isList) Text("${n.done}/${n.items.orEmpty().size}", style = MaterialTheme.typography.bodySmall, color = colors.inkFaint)
                Spacer(Modifier.width(10.dp))
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = colors.inkFaint, modifier = Modifier.size(16.dp))
            }
        }
        if (gone) return@Column
        val items = n.items
        if (items == null) {
            val text = if (n.title.isBlank()) n.gist else n.text.trim()
            if (text.isNotBlank()) Text(
                text, style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted, maxLines = LINES, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable { onOpen(n) }.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            ) else Spacer(Modifier.height(4.dp))
            return@Column
        }
        // Chosen when the list grows or shrinks, not at every tick: nothing moves from under the finger.
        val shown = remember(items.map { it.id }.toSet()) { items.sortedBy { it.done }.take(LINES).map { it.id } }
        shown.mapNotNull { i -> items.firstOrNull { it.id == i } }.forEach { item ->
            key(item.id) {
                val flip = { on: Boolean -> notes.change(id) { it.tick(setOf(item.id), on) }; Unit }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { flip(!item.done) }.padding(start = 5.dp, end = 16.dp)) {
                    Tick(item.done, item.text, flip)
                    Text(
                        item.text,
                        style = MaterialTheme.typography.bodyLarge.copy(textDecoration = if (item.done) TextDecoration.LineThrough else null),
                        color = if (item.done) colors.inkFaint else colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (items.size > shown.size) Box(Modifier.fillMaxWidth().clickable { onOpen(n) }.padding(start = 49.dp, top = 8.dp, bottom = 14.dp)) {
            Text(stringResource(R.string.lists_more, items.size - shown.size), style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted)
        } else Spacer(Modifier.height(8.dp))
    }
}

/** What the card shows of it before the rest is a tap away. */
private const val LINES = 8
