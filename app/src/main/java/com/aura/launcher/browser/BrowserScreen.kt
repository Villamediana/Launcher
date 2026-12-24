package com.aura.launcher.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aura.launcher.R
import com.aura.launcher.ui.theme.Aura
import com.aura.launcher.ui.theme.PaperTexture

/**
 * The page, and one bar under the thumb. Everything else — the tabs, the
 * address, the menu — comes over it when called and leaves again.
 */
@Composable
internal fun BrowserScreen(
    hub: BrowserHub,
    inFront: Boolean,
    question: Question?,
    video: View?,
    onAnswered: () -> Unit,
    onLeaveVideo: () -> Unit,
    onAssistant: () -> Unit,
    onShare: (Tab) -> Unit,
    onOutside: (Tab) -> Unit,
    onLeave: () -> Unit,
) {
    val colors = Aura.colors
    val tab = hub.current
    var typing by remember { mutableStateOf(false) }
    var tabsOpen by remember { mutableStateOf(false) }
    var finding by remember(tab?.id) { mutableStateOf(false) }

    // No tab at all is the start page.
    LaunchedEffect(tab) { if (tab == null) hub.open() }

    BackHandler {
        when {
            video != null -> onLeaveVideo()
            typing -> typing = false
            tabsOpen -> tabsOpen = false
            finding -> { finding = false; tab?.view?.clearMatches() }
            tab?.canGoBack == true -> tab.view?.goBack()
            // A tab opened from another closes back into it.
            tab?.opener != null && hub.tabs.any { it.id == tab.opener } -> hub.close(tab)
            else -> onLeave()
        }
    }

    Box(Modifier.fillMaxSize().background(colors.paper)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
            // Under the address page the keyboard is not this page's business: it keeps its size.
            .then(if (typing) Modifier else Modifier.imePadding())) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tab != null) key(tab.id, tab.lives) {
                    if (tab.blank) StartPage(hub, onOpen = { tab.lent = false; hub.go(tab, it) })
                    else {
                        if (inFront) PageView(hub, tab, writing = typing || finding)
                        tab.trouble?.let { Trouble(tab, it) { hub.reload(tab) } }
                    }
                }
                Loading(tab, Modifier.align(Alignment.BottomCenter))
                if (tab != null && hub.driven === tab) Working(Modifier.align(Alignment.TopCenter))
            }
            if (finding && tab != null) FindBar(tab) { finding = false }
            else Bar(
                hub, tab,
                onAddress = { typing = true },
                onTabs = { tab?.let(hub::keepPicture); tabsOpen = true },
                onAssistant = onAssistant,
                onFind = { finding = true },
                onShare = onShare, onOutside = onOutside,
            )
        }
        AnimatedVisibility(tabsOpen, enter = fadeIn(tween(160)) + slideInVertically(spring(dampingRatio = 0.9f, stiffness = 500f)) { it / 6 }, exit = fadeOut(tween(120))) {
            TabsPage(hub, onDone = { tabsOpen = false })
        }
        AnimatedVisibility(typing, enter = fadeIn(tween(120)), exit = fadeOut(tween(100)) + slideOutVertically { it / 8 }) {
            AddressPage(hub, tab, onGo = { typed -> typing = false; hub.current?.let { it.lent = false; hub.go(it, typed) } }, onClose = { typing = false })
        }
        // The page itself stays clean; the paper is for what is ours.
        if (tab?.blank != false || tabsOpen || typing) PaperTexture()
        if (video != null) AndroidView(
            factory = { FrameLayout(it).apply { setBackgroundColor(android.graphics.Color.BLACK) } },
            update = { f -> if (video.parent !== f) { (video.parent as? ViewGroup)?.removeView(video); f.removeAllViews(); f.addView(video) } },
            onRelease = { it.removeAllViews() },
            modifier = Modifier.fillMaxSize(),
        )
        question?.let { Ask(it, onAnswered) }
    }
}

/**
 * The tab's page, borrowed from the hub for as long as this is on the screen.
 * [writing]: the person is in a box of ours in this same window, and needs the keyboard.
 */
@Composable
internal fun PageView(hub: BrowserHub, tab: Tab, modifier: Modifier = Modifier.fillMaxSize(), writing: Boolean = false) {
    val window = LocalView.current.context.activity()?.window
    val noKeyboard = hub.handsFree(tab) && !writing
    // A page calls the keyboard as soon as one of its fields is tapped, whoever tapped it. Refusing it
    // is up to the whole window: Android has no way to say it of one view.
    DisposableEffect(window, noKeyboard) {
        if (noKeyboard) {
            // The last one to have had the keyboard may still call it. If that was the page, its frame takes that place.
            tab.view?.takeIf { it.hasFocus() }?.let { (it.parent as? View)?.requestFocus() }
            window?.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        }
        onDispose { if (noKeyboard) window?.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM) }
    }
    AndroidView(
        factory = { PageFrame(it) { hub.touched(tab) } },
        update = { hub.mount(tab, it) },
        onRelease = { hub.unmount(tab, it) },
        modifier = modifier,
    )
}

/** What the page sits in. Only the person's fingers come through here: the assistant's go straight to the page. */
private class PageFrame(context: Context, private val onFinger: () -> Unit) : FrameLayout(context) {
    init { isFocusableInTouchMode = true }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) onFinger()
        return super.dispatchTouchEvent(e)
    }
}

private tailrec fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

@Composable
private fun Bar(
    hub: BrowserHub, tab: Tab?,
    onAddress: () -> Unit, onTabs: () -> Unit, onAssistant: () -> Unit,
    onFind: () -> Unit, onShare: (Tab) -> Unit, onOutside: (Tab) -> Unit,
) {
    val colors = Aura.colors
    var menu by remember { mutableStateOf(false) }
    var pulled by remember { mutableStateOf(0f) }
    val lean by animateFloatAsState(pulled.coerceIn(-90f, 90f), spring(dampingRatio = 0.8f, stiffness = 900f), label = "lean")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        BarButton(Icons.Rounded.AutoAwesome, stringResource(R.string.browser_assistant), onAssistant, tint = colors.accent)
        // The address. A swipe along it goes to the next tab.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .graphicsLayer { translationX = lean }
                .clip(RoundedCornerShape(22.dp))
                .background(colors.surface)
                .border(1.dp, colors.hairline, RoundedCornerShape(22.dp))
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { pulled = 0f },
                        onDragCancel = { pulled = 0f },
                        onDragEnd = {
                            val step = if (pulled < -SWIPE_PX) 1 else if (pulled > SWIPE_PX) -1 else 0
                            pulled = 0f
                            hub.tabs.getOrNull(hub.tabs.indexOf(hub.current) + step)?.takeIf { step != 0 }?.let(hub::select)
                        },
                    ) { change, by -> change.consume(); pulled += by }
                }
                .clickable(onClick = onAddress)
                .padding(start = 16.dp, end = 4.dp),
        ) {
            Text(
                if (tab == null || tab.blank) stringResource(R.string.browser_type) else Address.host(tab.url),
                style = MaterialTheme.typography.bodyMedium,
                color = if (tab == null || tab.blank) colors.inkFaint else colors.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (tab != null && !tab.blank) Box(
                Modifier.size(36.dp).clip(CircleShape).clickable { if (tab.loading) tab.view?.stopLoading() else hub.reload(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (tab.loading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                    stringResource(if (tab.loading) R.string.assist_stop else R.string.browser_reload),
                    tint = colors.inkMuted, modifier = Modifier.size(18.dp),
                )
            }
        }
        // The tabs, counted.
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onTabs), contentAlignment = Alignment.Center) {
            Box(Modifier.size(22.dp).border(1.5.dp, colors.inkMuted, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
                Text(hub.tabs.size.coerceAtLeast(1).toString(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified), color = colors.ink, maxLines = 1)
            }
        }
        Box {
            BarButton(Icons.Rounded.MoreVert, stringResource(R.string.browser_more), { menu = true })
            DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = colors.surfaceRaised) {
                if (tab == null || tab.blank) {
                    Item(Icons.Rounded.Search, R.string.browser_type) { menu = false; onAddress() }
                } else {
                    val pinned = hub.store.isPinned(tab.url)
                    if (tab.canGoForward) Item(Icons.AutoMirrored.Rounded.ArrowForward, R.string.browser_forward) { menu = false; tab.view?.goForward() }
                    Item(Icons.Rounded.PushPin, if (pinned) R.string.browser_unpin else R.string.browser_pin) { menu = false; hub.store.pin(tab.url, tab.name, !pinned); hub.save() }
                    Item(Icons.Rounded.Search, R.string.browser_find) { menu = false; onFind() }
                    Item(Icons.Rounded.Computer, if (tab.desktop) R.string.browser_phone_version else R.string.browser_desktop) { menu = false; hub.setDesktop(tab, !tab.desktop) }
                    Item(Icons.Rounded.Share, R.string.browser_share) { menu = false; onShare(tab) }
                    Item(Icons.AutoMirrored.Rounded.OpenInNew, R.string.browser_outside) { menu = false; onOutside(tab) }
                }
            }
        }
    }
}

@Composable
private fun Item(icon: ImageVector, label: Int, onClick: () -> Unit) {
    val colors = Aura.colors
    DropdownMenuItem(
        text = { Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = colors.ink) },
        leadingIcon = { Icon(icon, null, tint = colors.inkMuted, modifier = Modifier.size(19.dp)) },
        onClick = onClick,
    )
}

@Composable
internal fun BarButton(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = Aura.colors.inkMuted) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(21.dp))
    }
}

/** A thread of ink over the bar while the page comes in. */
@Composable
private fun Loading(tab: Tab?, modifier: Modifier) {
    val on = tab != null && !tab.blank && tab.loading
    val far by animateFloatAsState(if (on) (tab!!.progress / 100f).coerceAtLeast(0.08f) else 0f, tween(220), label = "far")
    AnimatedVisibility(on, modifier = modifier.fillMaxWidth(), enter = fadeIn(), exit = fadeOut(tween(300))) {
        Box(Modifier.fillMaxWidth(far).height(2.dp).background(Aura.colors.accent))
    }
}

/** The assistant has the wheel: said on the page itself, so a screen that moves by itself is no surprise. */
@Composable
private fun Working(modifier: Modifier) {
    val colors = Aura.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.padding(top = 10.dp).clip(RoundedCornerShape(16.dp)).background(colors.ink).padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Icon(Icons.Rounded.AutoAwesome, null, tint = colors.paper, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.browser_working), style = MaterialTheme.typography.bodySmall, color = colors.paper)
    }
}

@Composable
private fun Trouble(tab: Tab, why: String, onRetry: () -> Unit) {
    val colors = Aura.colors
    Column(
        Modifier.fillMaxSize().background(colors.paper).padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.browser_trouble), style = MaterialTheme.typography.titleMedium, color = colors.ink)
        Spacer(Modifier.height(6.dp))
        Text(
            if (why == "certificate") stringResource(R.string.browser_bad_certificate) else Address.host(tab.url) + "\n" + why.removePrefix("net::"),
            style = MaterialTheme.typography.bodySmall, color = colors.inkFaint, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        Text(
            stringResource(R.string.ai_models_retry), style = MaterialTheme.typography.labelLarge, color = colors.paper,
            modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(colors.ink).clickable(onClick = onRetry).padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun FindBar(tab: Tab, onClose: () -> Unit) {
    val colors = Aura.colors
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        Box(
            Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(22.dp)).background(colors.surface).border(1.dp, colors.hairline, RoundedCornerShape(22.dp)).padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Field(text, { text = it; tab.view?.findAllAsync(it) }, stringResource(R.string.browser_find), focus, ImeAction.Search) { tab.view?.findNext(true) }
        }
        BarButton(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.browser_previous), { tab.view?.findNext(false) })
        BarButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.browser_next), { tab.view?.findNext(true) })
        BarButton(Icons.Rounded.Close, stringResource(R.string.browser_close), { tab.view?.clearMatches(); onClose() })
    }
}

@Composable
internal fun Field(
    text: String, onText: (String) -> Unit, hint: String, focus: FocusRequester? = null, action: ImeAction = ImeAction.Next,
    hidden: Boolean = false, onAction: () -> Unit = {},
) {
    val colors = Aura.colors
    Box(Modifier.fillMaxWidth()) {
        if (text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = colors.inkFaint, maxLines = 1)
        BasicTextField(
            value = text, onValueChange = onText, singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.ink),
            cursorBrush = SolidColor(colors.accent),
            visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = action, autoCorrectEnabled = false),
            keyboardActions = if (action == ImeAction.Next) KeyboardActions.Default else KeyboardActions(onAny = { onAction() }),
            modifier = Modifier.fillMaxWidth().let { m -> if (focus != null) m.focusRequester(focus) else m },
        )
    }
}

@Composable
private fun Ask(q: Question, onAnswered: () -> Unit) {
    val colors = Aura.colors
    var name by remember(q) { mutableStateOf((q as? Question.Text)?.start.orEmpty()) }
    var secret by remember(q) { mutableStateOf("") }
    fun answer(yes: Boolean) {
        onAnswered()
        if (!yes) return q.drop()
        when (q) {
            is Question.Note -> q.read()
            is Question.YesNo -> q.answer(true)
            is Question.Text -> q.answer(name)
            is Question.Login -> q.answer(name to secret)
        }
    }
    AlertDialog(
        onDismissRequest = { answer(false) },
        containerColor = colors.surfaceRaised,
        text = {
            // A page may say a great deal; it scrolls instead of pushing the buttons away.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (q) {
                    is Question.Note -> Text(q.text, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
                    is Question.YesNo -> Text(q.text, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
                    is Question.Text -> {
                        Text(q.text, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
                        Field(name, { name = it }, "", action = ImeAction.Done) { answer(true) }
                    }
                    is Question.Login -> {
                        Text(q.where, style = MaterialTheme.typography.titleMedium, color = colors.ink)
                        Field(name, { name = it }, stringResource(R.string.browser_user))
                        Field(secret, { secret = it }, stringResource(R.string.browser_password), action = ImeAction.Done, hidden = true) { answer(true) }
                    }
                }
            }
        },
        confirmButton = {
            val label = when (q) { is Question.Note, is Question.Text -> R.string.browser_ok; is Question.YesNo -> R.string.browser_yes; is Question.Login -> R.string.mcp_login }
            TextButton({ answer(true) }) { Text(stringResource(label), color = colors.ink) }
        },
        dismissButton = if (q is Question.Note) null else { { TextButton({ answer(false) }) { Text(stringResource(R.string.browser_no), color = colors.inkMuted) } } },
    )
}

/**
 * The page in the assistant's card: one line, folded, because the assistant
 * needs nobody watching. Unfolded it is the page itself, live while the work
 * goes on and still afterwards; a tap on it opens the browser there.
 * [writing]: see [PageView].
 */
@Composable
fun BrowserPeek(hub: BrowserHub, writing: Boolean = false, onOpen: () -> Unit) {
    val colors = Aura.colors
    val tab = hub.worked ?: return
    // Already on the screen behind the card: showing it twice would take it away from there.
    if (hub.window != null) return
    val live = hub.driven === tab
    var open by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, spring(dampingRatio = 0.7f), label = "chevron")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.paperDeep).animateContentSize(spring(dampingRatio = 0.85f, stiffness = 420f)),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Icon(Icons.Rounded.Public, null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(tab.name, style = MaterialTheme.typography.labelLarge, color = colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (open) R.string.browser_hide else R.string.browser_show), style = MaterialTheme.typography.labelMedium, color = colors.inkFaint)
            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = colors.inkFaint, modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = turn })
        }
        if (open) BoxWithConstraints(Modifier.fillMaxWidth().height(300.dp).clipToBounds()) {
            val config = androidx.compose.ui.platform.LocalConfiguration.current
            val wide = config.screenWidthDp.dp
            val k = maxWidth / wide
            if (live) key(tab.id, tab.lives) {
                // Laid out as wide as the phone, so the page is the phone's page; only drawn smaller.
                PageView(
                    hub, tab,
                    Modifier
                        .wrapContentSize(Alignment.TopStart, unbounded = true)
                        .requiredSize(wide, (config.screenHeightDp * Backstage.HEIGHT).dp)
                        .graphicsLayer { scaleX = k; scaleY = k; transformOrigin = TransformOrigin(0f, 0f) },
                    writing = writing,
                )
            } else tab.picture?.let {
                Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter)
            }
            Box(Modifier.fillMaxSize().clickable(onClickLabel = stringResource(R.string.browser_title), onClick = onOpen))
        }
    }
}

/** A site's picture, or its first letter. */
@Composable
internal fun SiteMark(icon: android.graphics.Bitmap?, name: String, size: androidx.compose.ui.unit.Dp) {
    val colors = Aura.colors
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 3.4f)).background(colors.surface).border(1.dp, colors.hairline, RoundedCornerShape(size / 3.4f)),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(size * 0.5f), colorFilter = if (colors.eInk) com.aura.launcher.ui.theme.PaperGrayscale else null)
        else Text(name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "·", style = MaterialTheme.typography.titleMedium, color = colors.inkMuted)
    }
}

private const val SWIPE_PX = 110f
