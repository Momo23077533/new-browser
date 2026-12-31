// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import com.ribat.core.VisionMode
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.delay

@Composable
private fun Options(labels: List<Int>, selected: Int, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().frame(24, control).padding(3.dp)) {
        labels.forEachIndexed { index, label ->
            val active = selected == index
            Box(Modifier.weight(1f).tap { select(index) }.background(if (active) card else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center) { StatusCaption(tr(label), if (active) ink else muted) }
        }
    }
}

@Composable
fun AppearancePage(prefs: Appearance, show: (Panel) -> Unit, scroll: ScrollState = rememberScrollState(),
                   voicePanel: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Text(tr(R.string.appearance), style = titleStyle)
        StatusCaption(tr(R.string.theme))
        Options(ThemeMode.entries.map { it.label }, prefs.theme.ordinal) { prefs.update(mode = ThemeMode.entries[it]) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.accent), Modifier.weight(1f))
            accents(Dark.current).forEachIndexed { i, tint ->
                Box(Modifier.size(48.dp).tap(label = tr(listOf(R.string.vermilion, R.string.apricot, R.string.cobalt)[i])) {
                    prefs.update(color = i)
                }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(34.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                        if (i == prefs.accent) IconMark(Glyph.Check, solidInk, 19.dp)
                    }
                }
            }
        }
        StatusCaption(tr(R.string.position))
        Options(listOf(R.string.bottom, R.string.top), if (prefs.top) 1 else 0) { prefs.update(above = it == 1) }
        StatusCaption(tr(R.string.style_mode))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(false, true).forEach { bold ->
                val active = bold == prefs.bold
                Column(Modifier.weight(1f).tap { prefs.update(outlined = bold) }
                    .border(if (active) 2.dp else 1.dp, if (active) accent else line, RoundedCornerShape(18.dp))
                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CompositionLocalProvider(Neo provides bold) {
                        Column(Modifier.fillMaxWidth().frame(12).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Brand(21.dp)
                                Spacer(Modifier.weight(1f))
                                IconMark(Glyph.More, muted, 18.dp)
                            }
                            Box(Modifier.fillMaxWidth().height(22.dp).frame(24, control))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                repeat(3) { Box(Modifier.weight(1f).height(22.dp).frame(6, control)) }
                            }
                        }
                    }
                    StatusCaption(tr(if (bold) R.string.neo else R.string.refined), if (active) accent else ink)
                }
            }
        }
        voicePanel()
        Column(Modifier.fillMaxWidth().frame()) {
            Entry(Glyph.Shield, tr(R.string.shield_focus)) { show(Panel.SHIELD) }
            HorizontalDivider()
            Entry(Glyph.Lab, tr(R.string.diagnostics)) { show(Panel.LAB) }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
fun Protection(browser: Browser, show: (Panel) -> Unit) {
    val state = browser.focus.live
    val flags = browser.feeds
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Column(Modifier.fillMaxWidth().frame().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IconMark(Glyph.Shield, accent, 32.dp)
            Text(tr(R.string.protected_count, 705), style = titleStyle)
            Text(tr(R.string.shield_hint), color = muted, style = MaterialTheme.typography.bodyMedium)
        }
        Column(Modifier.fillMaxWidth().frame()) {
            Entry(Glyph.Focus, tr(R.string.focus), tr(R.string.rule_count, state.rules.size) + " · " +
                tr(if (state.locked) R.string.locked else R.string.unlocked)) { show(Panel.FOCUS) }
        }
        VisualPanel(browser)
        StatusCaption(tr(R.string.short_feeds))
        Column(Modifier.fillMaxWidth().frame()) {
            @Composable fun option(id: Int, checked: Boolean, update: (Boolean) -> Unit) {
                val enabled = browser.ready && !browser.busy && !(checked && state.locked)
                Row(Modifier.fillMaxWidth().tap(enabled) { update(!checked) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(id), Modifier.weight(1f))
                    Switch(checked, null, enabled = enabled)
                }
            }
            option(R.string.shorts, flags.shorts) { browser.updatePolicy(flags.copy(shorts = it)) }
            HorizontalDivider()
            option(R.string.reels, flags.reels) { browser.updatePolicy(flags.copy(reels = it)) }
            HorizontalDivider()
            option(R.string.tiktok, flags.tiktok) { browser.updatePolicy(flags.copy(tiktok = it)) }
        }
        if (state.locked) Text(tr(R.string.lock_hint), color = muted)
        Entry(Glyph.Lab, tr(R.string.diagnostics)) { show(Panel.LAB) }
    }
}

@Composable
fun Diagnostics(browser: Browser, open: (String) -> Unit, fixture: () -> Unit) {
    val tab = browser.active ?: return
    val shield = browser.shield
    var clock by remember { mutableStateOf(browser.clockDisplay()) }
    LaunchedEffect(browser) {
        while (true) {
            clock = browser.clockDisplay()
            delay(1000)
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.fillMaxWidth().frame().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusCaption(tr(R.string.context))
                Text(tab.contextId, style = numberStyle)
                Text(tr(R.string.revision) + " · " + shield.revision, color = accent)
                Text(tr(R.string.background) + " " + shield.backgroundAck + "  /  " + tr(R.string.document) + " " + tab.ack)
                Text(browser.persistence, style = labelStyle)
                Text(tr(R.string.vision_title) + " · " + visionPackStatus(shield.visual.state), style = labelStyle)
                VisionDetail(shield.visual.detail)
                Text(clock + " · " + browser.sampleStatus, style = labelStyle)
                if (browser.cleanup.isNotEmpty()) Text(browser.cleanup)
            }
            Choices {
                TextButton(onClick = browser::refreshTime, enabled = !browser.syncing) { Text(tr(R.string.sync)) }
                TextButton(onClick = { browser.updatePolicy() }, enabled = !browser.busy) { Text(tr(R.string.next_revision)) }
            }
            Text(tr(R.string.probe_note), color = muted, style = labelStyle)
            if (browser.voice.enabled) StatusCaption(tr(R.string.voice_probe))
            Entry(Glyph.Lab, tr(R.string.probe), enabled = !browser.voice.enabled,
                end = { Switch(shield.diagnostics, null, enabled = !browser.voice.enabled) }) {
                shield.configure(!shield.diagnostics, false)
            }
            Entry(Glyph.Settings, tr(R.string.headers), enabled = shield.diagnostics, end = {
                Switch(shield.experiment, null, enabled = shield.diagnostics)
            }) { shield.configure(true, !shield.experiment) }
            Choices {
                TextButton(onClick = fixture) { Text(tr(R.string.fixture)) }
                TextButton(onClick = { open("https://m.youtube.com/") }) { Text(tr(R.string.mobile_video)) }
                TextButton(onClick = { open("https://youtube.com/") }) { Text(tr(R.string.video)) }
            }
            HorizontalDivider()
        }
        if (tab.events.isEmpty()) item { StatusCaption(tr(R.string.empty_lab)) }
        items(tab.events) { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
fun voiceStatus(state: String, pack: String) = tr(when {
    pack != "ready" -> R.string.voice_missing
    state == "filtered" -> R.string.voice_run
    state == "protected" -> R.string.voice_protected
    state == "unreadable" -> R.string.voice_unreadable
    state == "warming" -> R.string.voice_warm
    state == "failed" -> R.string.voice_failed
    else -> R.string.voice_wait
})

@Composable
fun VoicePanel(browser: Browser, compact: Boolean = false) {
    val settings = browser.voice
    val pack = browser.shield.pack
    val locked = browser.focus.live.locked && settings.enabled
    val enabled = browser.ready && !browser.busy && !browser.focus.transferring
    VoiceControls(settings, pack, locked, enabled, browser.active?.voiceState.orEmpty(), compact,
        browser.focus::voice, browser.shield::download)
}

@Composable
internal fun VoiceControls(settings: com.ribat.core.VoiceSettings, pack: String, locked: Boolean, enabled: Boolean,
                           state: String, compact: Boolean, change: (Boolean, Boolean) -> Unit, download: () -> Unit) {
    val status = if (settings.enabled) voiceStatus(state, pack)
        else tr(R.string.voice_off)
    Column(Modifier.fillMaxWidth().frame().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().tap(enabled && !locked) {
            change(!settings.enabled, settings.stereo)
        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconMark(if (locked) Glyph.Lock else Glyph.Lab, if (settings.enabled) accent else ink)
            Column(Modifier.weight(1f)) {
                Text(tr(R.string.isolation), fontWeight = FontWeight.Bold)
                StatusCaption(status)
            }
            Switch(settings.enabled, null, enabled = enabled && !locked)
        }
        if (locked) StatusCaption(tr(R.string.voice_locked))
        if (!compact) {
            Text(tr(R.string.voice_only), fontWeight = FontWeight.Bold)
            Text(tr(R.string.voice_hint), style = labelStyle, color = muted)
            Options(listOf(R.string.voice_mono, R.string.voice_stereo), if (settings.stereo) 1 else 0) {
                if (enabled) change(settings.enabled, it == 1)
            }
            Text(tr(R.string.voice_download_hint), style = labelStyle, color = muted)
        }
        if (!compact || settings.enabled) {
            StatusCaption(tr(when (pack) {
                "missing" -> R.string.pack_missing
                "downloading" -> R.string.pack_fetch
                "ready" -> R.string.pack_ready
                "invalid" -> R.string.pack_error
                else -> R.string.pack_check
            }))
            if (pack == "missing" || pack == "invalid") Primary(tr(R.string.pack_get),
                Modifier.fillMaxWidth(), enabled, action = download)
        }
    }
}

@Composable
internal fun visualStatus(state: String, pack: String) = tr(when {
    pack != "ready" -> R.string.vision_required
    state == "blocked" -> R.string.vision_hidden
    state == "clear" -> R.string.vision_clear
    state == "manual" -> R.string.vision_manual
    else -> R.string.vision_on
})

@Composable
fun VisualPanel(browser: Browser, compact: Boolean = false) {
    val visual = browser.shield.visual
    VisualControls(browser.vision, visual.state, browser.focus.live.locked,
        browser.ready && !browser.busy && !browser.focus.transferring, compact,
        browser.focus::vision, visual::download, visual.detail)
}

@Composable
internal fun VisualControls(mode: VisionMode, pack: String, locked: Boolean, enabled: Boolean,
                            compact: Boolean, change: (VisionMode) -> Unit, download: () -> Unit,
                            detail: String = "") {
    val active = mode != VisionMode.OFF
    val toggle = enabled && !(locked && active)
    val levels = listOf(R.string.vision_low, R.string.vision_medium, R.string.vision_high)
    Column(Modifier.fillMaxWidth().frame().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth().tap(toggle) {
            change(if (active) VisionMode.OFF else VisionMode.BALANCED)
        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconMark(if (locked && active) Glyph.Lock else Glyph.Shield, if (active) accent else ink)
            Column(Modifier.weight(1f)) {
                Text(tr(R.string.vision_title), fontWeight = FontWeight.Bold)
                StatusCaption(tr(if (active) levels[mode.code - 1] else R.string.voice_off))
            }
            Switch(active, null, enabled = toggle)
        }
        if (locked && active) StatusCaption(tr(R.string.voice_locked))
        if (!compact) {
            Text(tr(R.string.vision_hint), style = labelStyle, color = muted)
            Options(levels, mode.code - 1) {
                val next = VisionMode.decode(it + 1)
                if (enabled && (!locked || next.code >= mode.code)) change(next)
            }
            Text(tr(R.string.vision_privacy), style = labelStyle, color = muted)
        }
        if (!compact || active) {
            StatusCaption(visionPackStatus(pack))
            VisionDetail(detail)
            if (pack == "missing" || pack == "invalid") Primary(tr(R.string.vision_get),
                Modifier.fillMaxWidth(), enabled, action = download)
        }
    }
}

@Composable
private fun visionPackStatus(pack: String) = tr(when (pack) {
    "ready" -> R.string.vision_ready
    "missing" -> R.string.vision_required
    "downloading" -> R.string.pack_fetch
    "invalid" -> R.string.pack_error
    else -> R.string.vision_check
})

@Composable
private fun VisionDetail(detail: String) {
    if (detail.isNotEmpty()) Text(detail, color = accent,
        style = labelStyle.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr))
}
