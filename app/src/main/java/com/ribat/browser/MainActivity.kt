// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import android.graphics.Bitmap
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

class MainActivity : ComponentActivity() {
    private val browser get() = (application as RibatApp).browser

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = Appearance(applicationContext)
        setContent {
            val dark = prefs.theme == ThemeMode.DARK || (prefs.theme == ThemeMode.SYSTEM && isSystemInDarkTheme())
            val privateMode = browser.active?.privateMode == true
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
                if (privateMode) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            RibatTheme(dark, prefs.accent, prefs.bold) {
                Surface(Modifier.fillMaxSize(), color = paper) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) { BrowserScreen(browser, prefs) }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        browser.lifecycle("Foreground")
    }

    override fun onResume() {
        super.onResume()
        browser.foreground(true)
    }

    override fun onPause() {
        browser.foreground(false)
        super.onPause()
    }

    override fun onStop() {
        browser.foreground(false)
        browser.lifecycle("Background")
        super.onStop()
    }
}

@Composable
private fun BrowserScreen(browser: Browser, prefs: Appearance) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    // A policy change temporarily removes the panel while the extension acknowledges it.
    val appearanceScroll = rememberScrollState()
    val tab = browser.active
    if (tab == null || !browser.ready) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Brand(60.dp)
            Text(tr(R.string.loading), style = titleStyle)
            Caption(if (browser.focus.failed) browser.persistence else browser.shield.status)
        }
        return
    }
    val profile = tab.profile
    val count = browser.tabs.count { it.privateMode == tab.privateMode }
    var editing by remember(tab) { mutableStateOf(false) }
    var finding by remember(tab) { mutableStateOf(false) }
    var engine by remember { mutableStateOf<GeckoView?>(null) }
    val manager = LocalFocusManager.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun show(page: Panel?) {
        manager.clearFocus()
        editing = false
        finding = false
        panel = page
        tab.hidden = false
    }
    fun navigate(url: String) {
        show(null)
        browser.navigate(url)
    }
    val gestures = Modifier.pointerInput(tab, rtl) {
        var x = 0f
        var y = 0f
        detectDragGestures(onDragStart = { x = 0f; y = 0f }, onDragEnd = {
            when (gesture(x / density, y / density, rtl, true)) {
                Swipe.NEXT -> browser.adjacent(1)
                Swipe.PREVIOUS -> browser.adjacent(-1)
                Swipe.SWITCHER -> show(Panel.TABS)
                else -> Unit
            }
        }) { change, delta ->
            change.consume()
            x += delta.x
            y += delta.y
        }
    }
    val home = tab.home && tab.blocked == null && tab.retryUrl == null
    val overlay = panel != null && panel != Panel.MENU && panel != Panel.SITE
    DisposableEffect(overlay) {
        browser.covered(overlay)
        onDispose { if (overlay) browser.covered(false) }
    }
    BackHandler(panel != null || finding || editing || tab.canBack || browser.tabs.size > 1) {
        when {
            panel != null || editing || finding -> show(null)
            tab.canBack -> browser.back()
            else -> browser.closeTab(tab)
        }
    }

    LaunchedEffect(tab, engine, tab.loading, tab.address, panel) {
        val view = engine ?: return@LaunchedEffect
        if (tab.privateMode || tab.address.isBlank() || tab.loading || tab.blocked != null) return@LaunchedEffect
        if (panel != Panel.TABS) delay(900)
        val address = tab.address
        if (view.session !== tab.session || !view.isAttachedToWindow || view.width == 0) return@LaunchedEffect
        runCatching {
            view.capturePixels().accept({ bitmap ->
                if (bitmap != null && tab.address == address && view.session === tab.session && !tab.privateMode) {
                    val height = (bitmap.height * 360 / bitmap.width).coerceIn(1, 900)
                    browser.preview(tab, Bitmap.createScaledBitmap(bitmap, 360, height, true))
                }
            }, { })
        }
    }

    @Composable fun tools() {
        val visible = !home || editing
        AnimatedVisibility(visible && (editing || finding || !tab.hidden || tab.canBack && tab.blocked != null),
            enter = expandVertically(tween(190)), exit = shrinkVertically(tween(175))) {
            when {
                editing -> AddressEditor(tab.retryUrl ?: tab.address, { show(null) }, ::navigate)
                finding -> FindBar(tab) { show(null) }
                else -> Chrome(tab.retryUrl ?: tab.address, tab.privateMode, tab.secure && tab.retryUrl == null,
                    tab.loading, tab.blocked != null, count, gestures, { editing = true }, ::show,
                    { tab.session.stop() }, browser::reload,
                    listOfNotNull(
                        if (browser.vision.code > 0) visualStatus(tab.visualState, browser.shield.visual.state) else null,
                        if (browser.voice.enabled) voiceStatus(tab.voiceState, browser.shield.pack) else null
                    ).joinToString("\n").ifEmpty { null })
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (tab.loading && tab.blocked == null && !home) LinearProgressIndicator(
            progress = { tab.progress / 100f }, modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
            color = accent, trackColor = control)
        if (prefs.top) tools()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                tab.blocked != null -> EmptyPage(Glyph.Shield, tr(R.string.blocked),
                    tr(requireNotNull(tab.blocked).copyId()), tr(R.string.go_back), browser::back)
                tab.retryUrl != null -> EmptyPage(Glyph.Error, tr(if (tab.offline) R.string.offline else R.string.error_title),
                    tr(R.string.error_hint), tr(R.string.retry)) { tab.retryUrl?.let(::navigate) }
                home -> StartPage(profile, tab.privateMode, count, browser.focus.live.rules.size + 705,
                    browser.focus.live.locked,
                    recentPages(browser.tabs.filterNot { it.privateMode }.map { it.address }.reversed(),
                        profile.history, tab.privateMode), ::show, { editing = true }, { url ->
                        val existing = browser.tabs.firstOrNull { !it.privateMode && it.address == url }
                        if (existing != null) browser.selectTab(existing) else navigate(url)
                    }, browser::pin, { browser.newTab() }, {
                        val other = browser.tabs.lastOrNull { it.privateMode != tab.privateMode }
                        if (other != null) browser.selectTab(other) else if (!tab.privateMode && !browser.shield.privateReady)
                            show(Panel.TABS) else browser.newTab(!tab.privateMode)
                    }, gestures)
                else -> {
                    AndroidView(factory = { GeckoView(it).also { view -> engine = view } },
                        modifier = Modifier.fillMaxSize().pointerInput(tab, rtl) {
                            awaitEachGesture {
                                val down = awaitFirstDown(false, PointerEventPass.Initial)
                                val origin = down.position
                                val edge = minOf(origin.x, size.width - origin.x) < 24.dp.toPx()
                                val top = tab.scrollY <= 0
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val p = event.changes.singleOrNull() ?: break
                                    if (!p.pressed) {
                                        val d = (p.position - origin) / density
                                        when (gesture(d.x, d.y, rtl, false, edge, top && tab.scrollY <= 0)) {
                                            Swipe.BACK -> browser.back()
                                            Swipe.FORWARD -> browser.forward()
                                            Swipe.REFRESH -> if (!tab.loading && tab.address.startsWith("https://") &&
                                                tab.session === browser.active?.session) browser.reload()
                                            else -> Unit
                                        }
                                        break
                                    }
                                }
                            }
                        },
                        onRelease = { it.releaseSession(); if (engine === it) engine = null },
                        update = { view ->
                            if (view.session !== tab.session) {
                                view.releaseSession()
                                view.setSession(tab.session)
                            }
                        })
                }
            }
        }
        if (!prefs.top) tools()
    }
    if (overlay) {
        val page = requireNotNull(panel)
        // Consume hit tests on panel whitespace so underlying content never receives taps.
        Box(Modifier.fillMaxSize().pointerInput(page) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Final)
            }
        }) { PanelScreen(page, browser, prefs, appearanceScroll, ::show, ::navigate) }
    } else if (panel != null) {
        MenuSheet(browser, tab, panel == Panel.SITE, ::show) { show(null); finding = true }
    }
}

@Composable
internal fun Chrome(address: String, privateMode: Boolean, secure: Boolean, loading: Boolean,
                    blocked: Boolean, count: Int, gestures: Modifier, edit: () -> Unit, show: (Panel) -> Unit,
                    stop: () -> Unit, reload: () -> Unit, voiceLabel: String? = null) {
    Row(Modifier.fillMaxWidth().background(paper).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).then(gestures).clip(RoundedCornerShape(24.dp))
            .background(if (privateMode) Color(0xFF243043) else control),
            verticalAlignment = Alignment.CenterVertically) {
            val tint = if (privateMode) Color.White else ink
            Action(if (privateMode) Glyph.Private else if (secure) Glyph.Shield else Glyph.Globe,
                R.string.site_info, if (secure && !privateMode) accent else tint) { show(Panel.SITE) }
            Column(Modifier.weight(1f).tap(action = edit), verticalArrangement = Arrangement.Center) {
                Text(domain(address).ifBlank { tr(R.string.app_name) }, color = tint,
                    style = labelStyle.copy(textDirection = TextDirection.ContentOrLtr, letterSpacing = 0.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (voiceLabel != null) Text(voiceLabel, color = if (privateMode) Color.White else accent,
                    style = labelStyle.copy(fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.sp))
            }
            if (loading) Action(Glyph.Close, R.string.stop, tint, onClick = stop)
            else Action(Glyph.Refresh, R.string.reload, tint, !blocked, reload)
        }
        TabButton(count) { show(Panel.TABS) }
        Action(Glyph.More, R.string.more) { show(Panel.MENU) }
    }
}

@Composable
private fun AddressEditor(initial: String, dismiss: () -> Unit, navigate: (String) -> Unit) {
    val requester = remember { FocusRequester() }
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Action(Glyph.Back, R.string.cancel, onClick = dismiss)
        Row(Modifier.weight(1f).background(control, CircleShape).border(2.dp, accent, CircleShape),
            verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(value, { value = it }, Modifier.weight(1f).padding(start = 14.dp).focusRequester(requester),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink, textDirection = TextDirection.Content),
                singleLine = true, cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigate(value.text) }),
                decorationBox = { inner -> Box { if (value.text.isEmpty()) StatusCaption(tr(R.string.search)); inner() } })
            Action(Glyph.Close, R.string.clear) { value = TextFieldValue("") }
        }
        Action(Glyph.Next, R.string.go, accent, value.text.isNotBlank()) { navigate(value.text) }
    }
    LaunchedEffect(Unit) { requester.requestFocus() }
}

@Composable
private fun FindBar(tab: Tab, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf("") }
    val finder = tab.session.finder
    fun find(previous: Boolean) {
        val term = query
        if (term.isBlank()) { finder.clear(); matches = ""; return }
        finder.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL)
        finder.find(term, if (previous) GeckoSession.FINDER_FIND_BACKWARDS else GeckoSession.FINDER_FIND_FORWARD)
            .accept({ result -> if (result != null && query == term) matches = "${result.current}/${result.total}" }, {})
    }
    DisposableEffect(tab) { onDispose { finder.clear() } }
    Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it; find(false) }, Modifier.weight(1f), singleLine = true,
            placeholder = { Caption(tr(R.string.find)) }, shape = CircleShape)
        Text(matches, style = numberStyle)
        Action(Glyph.Back, R.string.previous) { find(true) }
        Action(Glyph.Next, R.string.next) { find(false) }
        Action(Glyph.Close, R.string.close, onClick = close)
    }
}
