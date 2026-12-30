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
import kotlinx.coroutines.delay
import org.mozilla.geckoview.GeckoView

class MainActivity : ComponentActivity() {
    private val browser get() = (application as RibatApp).browser

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme { Surface { BrowserScreen(browser) } } }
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

@Composable
private fun BrowserScreen(browser: Browser) {
    var drawer by rememberSaveable { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val tab = browser.active
    val shield = browser.shield
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 6.dp)) {
        if (tab == null) {
            Text("${stringResource(R.string.app_name)} · ${browser.persistence} · ${shield.status}")
            return@Column
        }
        var address by remember(tab, tab.address) { mutableStateOf(tab.address) }
        var invalid by remember(tab) { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        fun open() {
            invalid = !browser.navigate(address)
            if (!invalid) focus.clearFocus()
        }
        BackHandler(drawer || tab.back || browser.tabs.size > 1) {
            when {
                drawer -> drawer = false
                tab.back -> tab.session.goBack()
                else -> browser.closeTab()
            }
        }
        Row(Modifier.fillMaxWidth()) {
            OutlinedTextField(address, { address = it; invalid = false },
                modifier = Modifier.weight(1f), singleLine = true, isError = invalid,
                placeholder = { Text(if (invalid) "Invalid address" else "Ribat · Web address") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { open() }))
            TextButton(onClick = { open() }) { Text("Go") }
        }
        Strip {
            TextButton(onClick = { tab.session.goBack() }, enabled = tab.back) { Text("Back") }
            TextButton(onClick = { tab.session.goForward() }, enabled = tab.forward) { Text("Forward") }
            TextButton(onClick = { tab.session.reload() }) { Text("Reload") }
            TextButton(onClick = { drawer = !drawer }) { Text(if (drawer) "Hide" else "Diagnostics") }
        }
        Strip {
            Profile.entries.forEach { profile ->
                FilterChip(browser.selected == profile, { browser.switch(profile) }, { Text(profile.title) })
            }
            TextButton(onClick = browser::newTab) { Text("+ Tab") }
            if (browser.tabs.size > 1) {
                TextButton(onClick = browser::closeTab) { Text("Close (${browser.tabs.size})") }
            }
        }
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
        if (drawer) {
            Diagnostics(browser, tab, Modifier.weight(1.25f)) { clearing = true }
        }
        if (clearing) {
            AlertDialog(
                onDismissRequest = { clearing = false },
                title = { Text("Clear ${tab.profile.title}?") },
                text = { Text("All tabs, sign-ins and site data in this profile will be cleared.") },
                confirmButton = { TextButton(onClick = {
                    clearing = false
                    browser.clearProfile()
                }) { Text("Clear profile") } },
                dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } }
            )
        }
    }
}

@Composable
private fun Diagnostics(browser: Browser, tab: Tab, modifier: Modifier, clear: () -> Unit) {
    val shield = browser.shield
    var clock by remember { mutableStateOf(browser.clockDisplay()) }
    LaunchedEffect(browser) {
        while (true) {
            clock = browser.clockDisplay()
            delay(1000)
        }
    }
    LazyColumn(modifier.fillMaxWidth()) {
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
                TextButton(onClick = { tab.session.loadUri(shield.fixture) }) { Text("Fixture") }
                TextButton(onClick = { browser.navigate("https://m.youtube.com/") }) { Text("Mobile video") }
                TextButton(onClick = { browser.navigate("https://youtube.com/") }) { Text("Video") }
            }
            Strip {
                TextButton(onClick = browser::refreshTime, enabled = !browser.syncing) { Text("Sync time") }
                TextButton(onClick = browser::updatePolicy, enabled = !browser.busy) { Text("Next revision") }
                TextButton(onClick = clear) { Text("Clear profile") }
            }
            Text("0 = awaiting canary. Enable probes before loading. Reload to restore original media routing.",
                style = MaterialTheme.typography.bodySmall)
        }
        items(tab.events) { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
