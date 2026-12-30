// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ribat.core.Reason
import kotlinx.coroutines.delay
import org.mozilla.geckoview.GeckoView

class MainActivity : ComponentActivity() {
    private val browser get() = (application as RibatApp).browser

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme { Surface { BrowserScreen(browser) } } }
    }

    override fun onResume() {
        super.onResume()
        browser.foreground(true)
    }

    override fun onPause() {
        browser.foreground(false)
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        browser.lifecycle("Foreground")
    }

    override fun onStop() {
        browser.lifecycle("Background")
        super.onStop()
    }
}

@Composable
private fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

private enum class Panel(val label: String) {
    TABS("Tabs"), PROFILES("Profiles"), BOOKMARKS("Bookmarks"), HISTORY("History"),
    FOCUS("Focus"), SHIELD("Shield"), DIAGNOSTICS("Diagnostics")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserScreen(browser: Browser) {
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    val tab = browser.active
    val shield = browser.shield
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 6.dp)) {
        if (tab == null || !browser.ready) {
            Text("${stringResource(R.string.app_name)} · ${browser.persistence} · ${shield.status}")
            return@Column
        }
        var address by remember(tab, tab.address, tab.blocked) { mutableStateOf(tab.address) }
        val focus = LocalFocusManager.current
        fun open() {
            browser.navigate(address)
            focus.clearFocus()
        }
        BackHandler(tab.blocked != null || tab.back || browser.tabs.size > 1) {
            if (tab.blocked != null || tab.back) browser.back() else browser.closeTab(tab)
        }
        Row(Modifier.fillMaxWidth()) {
            OutlinedTextField(address, { address = it },
                modifier = Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Ribat · Search or address") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { open() }))
            TextButton(onClick = { open() }) { Text("Go") }
        }
        Strip {
            TextButton(onClick = browser::back, enabled = tab.blocked != null || tab.back) { Text("Back") }
            TextButton(onClick = browser::forward, enabled = tab.forward && tab.blocked == null) { Text("Forward") }
            TextButton(onClick = browser::reload, enabled = tab.blocked == null) { Text("Reload") }
            FilterChip(true, { panel = Panel.PROFILES }, { Text(tab.profile.title) })
        }
        Strip {
            TextButton(onClick = browser::newTab) { Text("+ New Tab") }
            Panel.entries.filter { it != Panel.PROFILES }.forEach { item ->
                TextButton(onClick = { panel = item }) {
                    Text(if (item == Panel.TABS) "Tabs (${browser.tabs.size})" else item.label)
                }
            }
        }
        if (browser.cleanup.isNotEmpty()) Text(browser.cleanup)
        val reason = tab.blocked
        if (reason != null) {
            Blocked(reason, browser::back)
        } else {
            AndroidView(
                factory = { GeckoView(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                onRelease = { it.releaseSession() },
                update = { view ->
                    if (view.session !== tab.session) {
                        view.releaseSession()
                        view.setSession(tab.session)
                    }
                }
            )
        }
        panel?.let { page ->
            val dismiss = { panel = null }
            ModalBottomSheet(onDismissRequest = dismiss) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding()) {
                    Text(page.label + " · " + tab.profile.title, style = MaterialTheme.typography.titleMedium)
                    when (page) {
                        Panel.PROFILES -> Profiles(browser, dismiss)
                        Panel.TABS -> {
                            TextButton(onClick = { browser.newTab(); dismiss() }) { Text("+ New Tab") }
                            LazyColumn {
                                items(browser.tabs.reversed()) { item ->
                                    Row {
                                        TextButton(onClick = { browser.selectTab(item); dismiss() },
                                            modifier = Modifier.weight(1f)) {
                                            Text(item.address.ifEmpty { "Ribat" }, maxLines = 2)
                                        }
                                        TextButton(onClick = { browser.closeTab(item) }) { Text("Close") }
                                    }
                                }
                            }
                        }
                        Panel.FOCUS -> FocusSettings(browser.focus)
                        Panel.SHIELD -> ShieldSettings(browser)
                        Panel.DIAGNOSTICS -> Diagnostics(browser, tab)
                        else -> Library(browser, tab, page == Panel.BOOKMARKS, dismiss)
                    }
                }
            }
        }
    }
}

@Composable
private fun Blocked(reason: Reason, back: () -> Unit) {
    Text("Ribat Shield blocked this page", style = MaterialTheme.typography.titleLarge)
    Text(when (reason) {
        Reason.SITE -> "This address is on the built-in blocklist."
        Reason.TERMS -> "The search or address contains a restricted term."
        Reason.UNSAFE -> "Strict search cannot be disabled."
        Reason.SHORTS -> "Shorts are blocked in all profiles."
        Reason.REELS -> "Reels are blocked in all profiles."
        Reason.TIKTOK -> "This video feed is blocked in all profiles."
        Reason.SCHEME -> "Opening an external app is disabled."
        Reason.INVALID -> "Ribat could not verify this address."
        Reason.FOCUS -> "A global Focus rule blocks this site."
        Reason.QUOTA -> "Today's shared time allowance has been used."
        Reason.SCHEDULE -> "This site is blocked during the scheduled window."
        Reason.CLOCK -> "Verified time is required. Sync time in Diagnostics."
        Reason.EXTERNAL -> "External responses cannot be opened in another app."
        Reason.WAITING -> "Waiting for the current Shield revision."
    })
    Button(onClick = back) { Text("Go back") }
}

@Composable
private fun Profiles(browser: Browser, dismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Boolean?>(null) }
    val valid = name.isNotBlank() && browser.profiles.none { it.title.equals(name.trim(), true) }
    LazyColumn {
        item {
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("Profile name") }, singleLine = true)
            Strip {
                TextButton(onClick = { browser.nameProfile(name, true); dismiss() }, enabled = valid) { Text("Create") }
                TextButton(onClick = { browser.nameProfile(name, false); dismiss() }, enabled = valid) { Text("Rename current") }
            }
            Strip {
                TextButton(onClick = { deleting = false }) { Text("Clear current") }
                TextButton(onClick = { deleting = true }, enabled = browser.profiles.size > 1) { Text("Delete current") }
            }
        }
        items(browser.profiles) { profile ->
            FilterChip(profile == browser.selected, { browser.switch(profile); dismiss() },
                { Text("${profile.title} · ${profile.tabs.size} tabs") })
        }
    }
    deleting?.let { delete ->
        val action = if (delete) "Delete" else "Clear"
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text("$action ${browser.selected.title}?") },
            text = { Text("This removes the profile’s tabs, sign-ins, site data, bookmarks and history.") },
            confirmButton = { TextButton(onClick = { browser.removeProfile(delete); dismiss() }) { Text(action) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
}

@Composable
private fun Library(browser: Browser, tab: Tab, bookmarks: Boolean, dismiss: () -> Unit) {
    val entries = if (bookmarks) tab.profile.bookmarks else tab.profile.history
    if (bookmarks && tab.address.isNotEmpty() && tab.address !in entries) {
        TextButton(onClick = { browser.bookmark(tab.address) }) { Text("Bookmark current page") }
    }
    if (entries.isEmpty()) Text("No saved pages yet.")
    LazyColumn {
        items(entries) { url ->
            Row {
                TextButton(onClick = { browser.navigate(url); dismiss() }, modifier = Modifier.weight(1f)) {
                    Text(url, maxLines = 2)
                }
                if (bookmarks) TextButton(onClick = { browser.bookmark(url) }) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun ShieldSettings(browser: Browser) {
    val flags = browser.feeds
    Text(if (browser.focus.live.locked) "Time lock active · add restrictions only" else "Global settings for all profiles")
    @Composable fun toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
        Row {
            Text(label, Modifier.weight(1f))
            Switch(checked, change, enabled = browser.ready && !browser.busy && !(checked && browser.focus.live.locked))
        }
    }
    toggle("Block YouTube Shorts", flags.shorts) { browser.updatePolicy(flags.copy(shorts = it)) }
    toggle("Block Instagram Reels", flags.reels) { browser.updatePolicy(flags.copy(reels = it)) }
    toggle("Block TikTok", flags.tiktok) { browser.updatePolicy(flags.copy(tiktok = it)) }
    Text(browser.persistence)
}

@Composable
private fun Diagnostics(browser: Browser, tab: Tab) {
    val shield = browser.shield
    var clock by remember { mutableStateOf(browser.clockDisplay()) }
    LaunchedEffect(browser) {
        while (true) {
            clock = browser.clockDisplay()
            delay(1000)
        }
    }
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            Text("Context · ${tab.contextId}", style = MaterialTheme.typography.bodySmall)
            Text("Rule ${shield.revision} · Background ${shield.backgroundAck} · Tab ${tab.ack}")
            Text(browser.persistence, style = MaterialTheme.typography.bodySmall)
            Text("$clock · ${browser.sampleStatus}", style = MaterialTheme.typography.bodySmall)
            Strip {
                FilterChip(shield.diagnostics, {
                    shield.configure(!shield.diagnostics, false)
                }, { Text("Audio + frames") })
                FilterChip(shield.experiment, {
                    shield.configure(true, !shield.experiment)
                }, { Text("Loopback headers") }, enabled = shield.diagnostics)
            }
            Strip {
                TextButton(onClick = browser::fixture) { Text("Fixture") }
                TextButton(onClick = { browser.navigate("https://m.youtube.com/") }) { Text("Mobile video") }
                TextButton(onClick = { browser.navigate("https://youtube.com/") }) { Text("Video") }
            }
            Strip {
                TextButton(onClick = browser::refreshTime, enabled = !browser.syncing) { Text("Sync time") }
                TextButton(onClick = { browser.updatePolicy() }, enabled = !browser.busy) { Text("Next revision") }
            }
            Text("0 = awaiting canary. Enable probes before loading. Reload to restore original media routing.",
                style = MaterialTheme.typography.bodySmall)
        }
        items(tab.events) { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
