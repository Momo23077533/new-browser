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
import android.content.Intent
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext

@Composable
fun PanelScreen(page: Panel, browser: Browser, prefs: Appearance, appearanceScroll: ScrollState,
                show: (Panel?) -> Unit, open: (String) -> Unit) {
    Column(Modifier.fillMaxSize().background(paper).padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Action(Glyph.Back, R.string.back) {
                show(if (page == Panel.FOCUS) Panel.SHIELD else null)
            }
            Text(tr(page.title), Modifier.weight(1f), style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (page == Panel.TABS) {
                ProfileChip(browser.selected.label(), hue(browser.selected.id)) { show(Panel.PROFILES) }
            }
        }
        HorizontalDivider(color = line)
        Spacer(Modifier.height(12.dp))
        Box(Modifier.weight(1f)) {
            when (page) {
                Panel.TABS -> Switcher(browser, show)
                Panel.PROFILES -> Profiles(browser) { show(null) }
                Panel.HISTORY, Panel.BOOKMARKS -> Library(browser, page == Panel.BOOKMARKS, open)
                Panel.SETTINGS -> AppearancePage(prefs, show, appearanceScroll) { VisualPanel(browser); VoicePanel(browser) }
                Panel.FOCUS -> FocusSettings(browser.focus)
                Panel.SHIELD -> Protection(browser, show)
                Panel.LAB -> Diagnostics(browser, open) { show(null); browser.fixture() }
                else -> Unit
            }
        }
    }
}

@Composable
private fun Switcher(browser: Browser, show: (Panel?) -> Unit) {
    val selected = browser.active ?: return
    var privateMode by remember { mutableStateOf(selected.privateMode) }
    var query by remember { mutableStateOf("") }
    var grouping by remember { mutableStateOf<Tab?>(null) }
    val modeTabs = browser.tabs.filter { it.privateMode == privateMode }
    val matches = modeTabs.filter { tabMatches(query, it.title, it.address, it.group) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(control, RoundedCornerShape(24.dp)).padding(3.dp)) {
            for (private in listOf(false, true)) {
                val picked = privateMode == private
                Row(Modifier.weight(1f).tap { privateMode = private; query = "" }
                    .background(when {
                        !picked -> Color.Transparent
                        private -> Color(0xFF29374B)
                        else -> card
                    }, CircleShape), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
                    val tint = if (picked && private) Color.White else if (picked) ink else muted
                    IconMark(if (private) Glyph.Private else Glyph.Tabs, tint, 18.dp)
                    Text(tr(if (private) R.string.private_tabs else R.string.tabs), color = tint, style = labelStyle)
                    Text(browser.tabs.count { it.privateMode == private }.toString(), style = numberStyle, color = tint)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), shape = CircleShape,
            singleLine = true, leadingIcon = { IconMark(Glyph.Search, muted) },
            placeholder = { Caption(tr(R.string.search_tabs)) })
        if (privateMode) Text(tr(if (browser.shield.privateReady) R.string.private_note else R.string.private_wait),
            Modifier.padding(vertical = 10.dp), color = muted, style = labelStyle)
        if (matches.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(tr(if (query.isEmpty()) R.string.no_tabs else R.string.no_matches), color = muted)
        } else LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            matches.groupBy { it.group }.forEach { (name, members) ->
                val tone = hue(name.ifEmpty { selected.profile.id })
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Dot(tone)
                        Text(name.ifEmpty { selected.profile.label() }, Modifier.weight(1f), style = labelStyle)
                        Text(members.size.toString(), style = numberStyle, color = muted)
                    }
                }
                items(members) { tab ->
                    val title = domain(tab.address).ifBlank {
                        tr(if (tab.blocked != null) R.string.blocked else R.string.new_tab)
                    }
                    TabCard(title, tab.title, name, tone, tab === selected, privateMode,
                        tab.preview?.asImageBitmap(), { browser.selectTab(tab); show(null) },
                        { browser.closeTab(tab) }, { grouping = tab })
                }
            }
        }
        Primary(tr(R.string.new_tab), Modifier.fillMaxWidth().padding(vertical = 10.dp),
            !privateMode || browser.shield.privateReady, Glyph.Plus) {
            browser.newTab(privateMode)
            show(null)
        }
    }
    grouping?.let { tab ->
        var name by remember(tab) { mutableStateOf(tab.group) }
        AlertDialog(onDismissRequest = { grouping = null }, title = { Text(tr(R.string.group)) },
            text = {
                Column {
                    Field(tr(R.string.group_name), name) { name = it.take(32) }
                    Choices {
                        modeTabs.map { it.group }.distinct().filter { it.isNotBlank() }.forEach { group ->
                            TextButton(onClick = { name = group }) { Dot(hue(group)); Text("  $group") }
                        }
                    }
                    if (tab.group.isNotEmpty()) TextButton(onClick = {
                        tab.group = ""
                        grouping = null
                    }) { Text(tr(R.string.ungroup)) }
                }
            }, confirmButton = {
                TextButton(onClick = { tab.group = name.trim(); grouping = null }, enabled = name.isNotBlank()) {
                    Text(tr(R.string.save))
                }
            }, dismissButton = { TextButton(onClick = { grouping = null }) { Text(tr(R.string.cancel)) } })
    }
}

@Composable
fun TabCard(domain: String, title: String, group: String, tone: Color, selected: Boolean,
            privateMode: Boolean, image: androidx.compose.ui.graphics.ImageBitmap?,
            select: () -> Unit, close: () -> Unit, assign: () -> Unit) {
    Column(Modifier.fillMaxWidth().frame(18, if (privateMode) Color(0xFF202938) else card, tone, 1.5.dp)) {
        val tint = if (privateMode) Color.White else ink
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).tap(action = select).padding(start = 12.dp), contentAlignment = Alignment.CenterStart) {
                Text(domain, color = tint, style = labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Action(Glyph.Close, R.string.close, tint, onClick = close)
        }
        Box(Modifier.fillMaxWidth().height(128.dp).tap(action = select)
            .background(if (privateMode) Color(0xFF15202E) else control), contentAlignment = Alignment.Center) {
            if (image != null && !privateMode) Image(image, null, Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (privateMode) IconMark(Glyph.Private, Color.White, 34.dp) else Brand()
                Text(title.ifBlank { domain }, Modifier.padding(horizontal = 12.dp), style = labelStyle,
                    color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth().tap(action = assign).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconMark(Glyph.Folder, tint, 16.dp)
            Text(group.ifBlank { tr(R.string.group) }, Modifier.weight(1f), color = tint,
                style = labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selected) IconMark(Glyph.Check, if (privateMode) Color.White else accent, 18.dp)
        }
    }
}

@Composable
private fun Profiles(browser: Browser, dismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var delete by remember { mutableStateOf<Boolean?>(null) }
    val valid = name.isNotBlank() && browser.profiles.none { it.title.equals(name.trim(), true) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(tr(R.string.profile_hint), color = muted, style = MaterialTheme.typography.bodyMedium) }
        items(browser.profiles) { profile ->
            val current = browser.selected == profile
            Row(Modifier.fillMaxWidth().tap { browser.switch(profile); dismiss() }
                .frame(18, card, hue(profile.id), 1.5.dp).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Dot(hue(profile.id))
                Column(Modifier.weight(1f)) {
                    Text(profile.label(), fontWeight = FontWeight.Bold)
                    Caption(tr(R.string.tabs) + " · " + profile.tabs.size)
                }
                if (current) IconMark(Glyph.Check, accent) else IconMark(Glyph.Chevron, muted)
            }
        }
        item {
            Field(tr(R.string.profile_name), name) { name = it.take(40) }
            Choices {
                TextButton(onClick = { browser.nameProfile(name, true); dismiss() }, enabled = valid) { Text(tr(R.string.create)) }
                TextButton(onClick = { browser.nameProfile(name, false); dismiss() }, enabled = valid) {
                    Text(tr(R.string.rename) + " · " + browser.selected.label())
                }
            }
            HorizontalDivider()
            Entry(Glyph.Refresh, tr(R.string.clear), browser.selected.label()) { delete = false }
            Entry(Glyph.Trash, tr(R.string.delete), browser.selected.label(), browser.profiles.size > 1) { delete = true }
        }
    }
    delete?.let { deleting ->
        val label = tr(if (deleting) R.string.delete else R.string.clear)
        AlertDialog(onDismissRequest = { delete = null }, title = { Text(label + " · " + browser.selected.label()) },
            text = { Text(tr(R.string.confirm_profile)) },
            confirmButton = { TextButton(onClick = { browser.removeProfile(deleting); dismiss() }) { Text(label) } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text(tr(R.string.cancel)) } })
    }
}

@Composable
private fun Library(browser: Browser, bookmarks: Boolean, open: (String) -> Unit) {
    val entries = if (bookmarks) browser.selected.bookmarks else browser.selected.history
    if (entries.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(tr(if (bookmarks) R.string.empty_bookmarks else R.string.empty_history), color = muted)
    }
    LazyColumn {
        items(entries) { url ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).tap { open(url) }.padding(vertical = 14.dp)) {
                    Text(domain(url), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Caption(url)
                }
                if (bookmarks) Action(Glyph.Close, R.string.remove) { browser.bookmark(url) }
            }
            HorizontalDivider()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuSheet(browser: Browser, tab: Tab, info: Boolean, show: (Panel?) -> Unit, find: () -> Unit) {
    val context = LocalContext.current
    val usable = tab.address.isNotBlank() && tab.blocked == null && tab.retryUrl == null
    val saved = tab.address in tab.profile.bookmarks
    val dismiss = { show(null) }
    ModalBottomSheet(onDismissRequest = dismiss, shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        containerColor = card, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.padding(horizontal = 14.dp)) {
            if (info) {
                item {
                    val secure = tab.secure && usable
                    val url = tab.retryUrl ?: tab.address
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconMark(if (secure) Glyph.Lock else Glyph.Globe)
                        Column {
                            Text(domain(url).ifBlank { tr(R.string.app_name) }, fontWeight = FontWeight.Bold)
                            Caption(tr(if (secure) R.string.secure else R.string.not_secure))
                        }
                    }
                    Text(url, Modifier.padding(12.dp), style = labelStyle, color = muted, maxLines = 5,
                        overflow = TextOverflow.Ellipsis)
                    Entry(Glyph.Shield, tr(R.string.shield_on), tr(R.string.global)) { show(Panel.SHIELD) }
                }
            } else {
                item {
                    VisualPanel(browser, compact = true)
                    VoicePanel(browser, compact = true)
                    Spacer(Modifier.height(10.dp))
                    ActionMenu(usable, saved, tab.privateMode, tab.forward && tab.blocked == null,
                        tab.desktop, browser.focus.live.locked, show, find,
                        bookmark = { browser.bookmark(tab.address); dismiss() },
                        reload = { browser.reload(); dismiss() },
                        forward = { browser.forward(); dismiss() },
                        desktop = { browser.toggleDesktop(); dismiss() },
                        share = {
                            val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, tab.address)
                            context.startActivity(Intent.createChooser(intent, null))
                            dismiss()
                        })
                }
            }
        }
    }
}

@Composable
internal fun ActionMenu(usable: Boolean, saved: Boolean, privateMode: Boolean, canForward: Boolean,
                        desktopMode: Boolean, locked: Boolean, show: (Panel) -> Unit, find: () -> Unit,
                        bookmark: () -> Unit, reload: () -> Unit, forward: () -> Unit,
                        desktop: () -> Unit, share: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth),
            horizontalArrangement = Arrangement.SpaceAround) {
            @Composable fun quick(icon: Glyph, id: Int, enabled: Boolean, run: () -> Unit) {
                Box(Modifier.size(48.dp).tap(enabled, tr(id), run).background(control, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center) { IconMark(icon) }
            }
            quick(if (saved) Glyph.Check else Glyph.Bookmark, if (saved) R.string.unbookmark else R.string.bookmark,
                usable && !privateMode, bookmark)
            quick(Glyph.Refresh, R.string.reload, usable, reload)
            quick(Glyph.Next, R.string.forward, canForward, forward)
            quick(Glyph.Share, R.string.share, usable && !locked, share)
            quick(Glyph.Globe, R.string.site_info, usable) { show(Panel.SITE) }
            quick(Glyph.Profile, R.string.switch_profile, true) { show(Panel.PROFILES) }
        }
    }
    Spacer(Modifier.height(14.dp))
    HorizontalDivider()
    Entry(Glyph.Search, tr(R.string.find), enabled = usable, action = find)
    Entry(Glyph.Laptop, tr(R.string.desktop), enabled = usable,
        end = { Switch(desktopMode, null, enabled = usable) }, action = desktop)
    HorizontalDivider()
    Entry(Glyph.Bookmark, tr(R.string.bookmarks), enabled = !privateMode) { show(Panel.BOOKMARKS) }
    Entry(Glyph.History, tr(R.string.history), enabled = !privateMode) { show(Panel.HISTORY) }
    HorizontalDivider()
    Entry(Glyph.Shield, tr(R.string.shield_focus)) { show(Panel.SHIELD) }
    Entry(Glyph.Lab, tr(R.string.diagnostics)) { show(Panel.LAB) }
    Entry(Glyph.Settings, tr(R.string.settings)) { show(Panel.SETTINGS) }
}
