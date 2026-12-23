package com.aura.launcher.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aura.launcher.R
import com.aura.launcher.ui.theme.Aura
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An empty tab: the person's own places, near the thumb. The pinned first, then the ones they go to most. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StartPage(hub: BrowserHub, onOpen: (String) -> Unit) {
    val colors = Aura.colors
    var changed by remember { mutableIntStateOf(0) }
    val places = remember(changed) { hub.store.start() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(places, key = { it.url }) { site ->
                var menu by remember { mutableStateOf(false) }
                val name = site.title.substringBefore(" - ").substringBefore(" | ").substringBefore(" · ").ifBlank { Address.host(site.url) }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .animateItem()
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(onClick = { onOpen(site.url) }, onLongClick = { menu = true })
                        .padding(vertical = 8.dp),
                ) {
                    val icon by produceState<android.graphics.Bitmap?>(null, site.url) { value = withContext(Dispatchers.IO) { hub.store.icon(site.url) } }
                    SiteMark(icon, name, 54.dp)
                    Spacer(Modifier.height(8.dp))
                    Text(name, style = MaterialTheme.typography.bodySmall, color = if (site.pinned) colors.ink else colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 4.dp))
                    DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = colors.surfaceRaised) {
                        DropdownMenuItem(
                            text = { Text(stringResource(if (site.pinned) R.string.browser_unpin else R.string.browser_pin), color = colors.ink) },
                            leadingIcon = { Icon(Icons.Rounded.PushPin, null, tint = colors.inkMuted, modifier = Modifier.size(18.dp)) },
                            onClick = { menu = false; hub.store.pin(site.url, site.title, !site.pinned); hub.save(); changed++ },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browser_forget), color = colors.ink) },
                            leadingIcon = { Icon(Icons.Rounded.Close, null, tint = colors.inkMuted, modifier = Modifier.size(18.dp)) },
                            onClick = { menu = false; hub.store.forget(site.url); hub.save(); changed++ },
                        )
                    }
                }
            }
        }
    }
}

/** Every tab as it looks. */
@Composable
internal fun TabsPage(hub: BrowserHub, onDone: () -> Unit) {
    val colors = Aura.colors
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = hub.tabs.indexOf(hub.current).coerceAtLeast(0))
    Column(Modifier.fillMaxSize().background(colors.paper).clickable(enabled = false) {}.systemBarsPadding()) {
        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(hub.tabs, key = { it.id }) { tab ->
                val here = tab === hub.current
                Column(
                    Modifier
                        .animateItem()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.surface)
                        .border(if (here) 2.dp else 1.dp, if (here) colors.ink else colors.hairline, RoundedCornerShape(20.dp))
                        .clickable { hub.select(tab); onDone() },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
                        Text(
                            tab.name.ifBlank { stringResource(R.string.browser_new_tab) }, style = MaterialTheme.typography.bodySmall, color = colors.ink,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Box(Modifier.size(38.dp).clip(CircleShape).clickable { hub.close(tab); if (hub.tabs.isEmpty()) { hub.open(); onDone() } }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.browser_close), tint = colors.inkMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                    val picture = tab.picture
                    Box(Modifier.fillMaxWidth().height(170.dp).background(colors.paperDeep), contentAlignment = Alignment.Center) {
                        if (picture != null) Image(
                            picture.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                            colorFilter = if (colors.eInk) com.aura.launcher.ui.theme.PaperGrayscale else null,
                        ) else {
                            val icon by produceState(tab.icon, tab.url) { if (value == null && !tab.blank) value = withContext(Dispatchers.IO) { hub.store.icon(tab.url) } }
                            if (!tab.blank) SiteMark(icon, tab.name, 48.dp)
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(bottom = 14.dp), contentAlignment = Alignment.Center) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clip(RoundedCornerShape(24.dp)).background(colors.ink).clickable { hub.open(); onDone() }.padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Icon(Icons.Rounded.Add, null, tint = colors.paper, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.browser_new_tab), style = MaterialTheme.typography.labelLarge, color = colors.paper)
            }
        }
    }
}

/** Typing an address or a search, with the person's own pages above the keyboard as they type. */
@Composable
internal fun AddressPage(hub: BrowserHub, tab: Tab?, onGo: (String) -> Unit, onClose: () -> Unit) {
    val colors = Aura.colors
    val start = tab?.url.orEmpty()
    var field by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val found = remember(field.text) { if (field.text == start) emptyList() else hub.store.suggest(field.text) }
    Column(
        Modifier.fillMaxSize().background(colors.paper).clickable(interactionSource = null, indication = null, onClick = onClose).systemBarsPadding().imePadding(),
        verticalArrangement = Arrangement.Bottom,
    ) {
        // The likeliest one is the closest to the thumb.
        LazyColumn(reverseLayout = true, modifier = Modifier.weight(1f, fill = false), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(found, key = { it.url }) { site ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.animateItem().fillMaxWidth().clickable { onGo(site.url) }.padding(horizontal = 20.dp, vertical = 9.dp),
                ) {
                    val icon by produceState<android.graphics.Bitmap?>(null, site.url) { value = withContext(Dispatchers.IO) { hub.store.icon(site.url) } }
                    SiteMark(icon, site.title.ifBlank { Address.host(site.url) }, 34.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(site.title.ifBlank { Address.host(site.url) }, style = MaterialTheme.typography.bodyMedium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(site.url.substringAfter("://").removePrefix("www."), style = MaterialTheme.typography.bodySmall, color = colors.inkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().height(50.dp)
                .clip(RoundedCornerShape(25.dp)).background(colors.surfaceRaised).border(1.dp, colors.hairline, RoundedCornerShape(25.dp))
                .padding(start = 18.dp, end = 4.dp),
        ) {
            Icon(Icons.Rounded.Search, null, tint = colors.inkFaint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (field.text.isEmpty()) Text(stringResource(R.string.browser_type), style = MaterialTheme.typography.bodyLarge, color = colors.inkFaint, maxLines = 1)
                BasicTextField(
                    value = field, onValueChange = { field = it }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink), cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { if (field.text.isNotBlank()) onGo(field.text) else onClose() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            if (field.text.isNotEmpty()) BarButton(Icons.Rounded.Close, stringResource(R.string.drawer_clear_cd), { field = TextFieldValue("") })
        }
    }
}
