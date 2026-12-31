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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextDirection
import com.ribat.core.Reason

enum class Panel(val title: Int) {
    TABS(R.string.tabs), PROFILES(R.string.profiles), MENU(R.string.more),
    BOOKMARKS(R.string.bookmarks), HISTORY(R.string.history), SHIELD(R.string.shield_focus),
    FOCUS(R.string.focus), SETTINGS(R.string.settings), LAB(R.string.diagnostics), SITE(R.string.site_info)
}

// Cable elevations are drawn in normalized coordinates at the actual canvas density.
@Composable
fun BridgeArt() {
    val color = accent
    val stroke = muted.copy(alpha = .64f)
    val faint = muted.copy(alpha = .24f)
    Canvas(Modifier.fillMaxWidth().height(124.dp)) {
        val w = size.width
        val h = size.height
        fun point(x: Float, y: Float) = Offset(w * x, h * y)
        fun segment(x: Float, y: Float, u: Float, v: Float, tint: Color = stroke, weight: Float = .8f) =
            drawLine(tint, point(x, y), point(u, v), weight.dp.toPx())
        for (i in 1..11) segment(i/12f, .08f, i/12f, .94f, faint, .35f)
        for (i in 1..5) segment(.01f, i/6f, .99f, i/6f, faint, .35f)
        drawCircle(color, 22.dp.toPx(), point(.72f, .36f))
        for (x in listOf(.083f, .917f)) for (y in listOf(.167f, .833f)) {
            segment(x - .012f, y, x + .012f, y)
            segment(x, y - .032f, x, y + .032f)
        }
        val cable = Path().apply {
            moveTo(0f, h * .71f)
            quadraticTo(w * .15f, h * .64f, w * .30f, h * .16f)
            quadraticTo(w * .55f, h * 1.10f, w * .80f, h * .28f)
            quadraticTo(w * .91f, h * .64f, w, h * .69f)
        }
        drawPath(cable, stroke, style = androidx.compose.ui.graphics.drawscope.Stroke(1.1.dp.toPx()))
        for (i in 1..39) {
            val x = i / 40f
            val t = if (x < .3f) x / .3f else if (x < .8f) (x-.3f)/.5f else (x-.8f)/.2f
            val v = 1 - t
            val y = when {
                x < .3f -> .71f*v*v + 1.28f*v*t + .16f*t*t
                x < .8f -> .16f*v*v + 2.20f*v*t + .28f*t*t
                else -> .28f*v*v + 1.28f*v*t + .69f*t*t
            }
            segment(x, y, x, .71f, stroke, .55f)
        }
        for (x in listOf(.30f,.80f)) {
            val y = if (x < .5f) .12f else .24f
            segment(x, y, x, .87f, color, 3f)
            segment(x-.024f,.87f,x+.024f,.87f,color,1.8f)
        }
        segment(0f,.71f,1f,.71f,color,1.8f)
        segment(0f,.74f,1f,.74f,stroke)
        for (i in 0..2) segment(.36f+i*.035f,.8f+i*.047f,.65f-i*.04f,.8f+i*.047f, faint)
    }
}

@Composable
fun ProfileChip(name: String, tone: Color, onClick: () -> Unit) {
    Box(Modifier.widthIn(max = 174.dp).tap(action = onClick), contentAlignment = Alignment.Center) {
        Row(Modifier.frame(24, card, tone, 1.5.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(tone)
            Text(name, Modifier.weight(1f, false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = labelStyle)
            IconMark(Glyph.Down, muted, 16.dp)
        }
    }
}

@Composable
fun TabButton(count: Int, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).tap(label = tr(R.string.tabs) + " " + count, action = onClick),
        contentAlignment = Alignment.Center) {
        Box(Modifier.sizeIn(minWidth = 24.dp, minHeight = 24.dp)
            .border(1.8.dp, ink, RoundedCornerShape(7.dp)).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Text(tabCount(count), style = numberStyle, color = ink)
        }
    }
}

@Composable
fun StartPage(profile: Profile, privateMode: Boolean, count: Int, rules: Int, locked: Boolean,
              recent: List<String>, show: (Panel) -> Unit, edit: () -> Unit,
              open: (String) -> Unit, pin: (String, Boolean) -> Boolean, newTab: () -> Unit,
              togglePrivate: () -> Unit, barGesture: Modifier = Modifier) {
    var pinDialog by remember(profile) { mutableStateOf<String?>(null) }
    var arranging by remember(profile) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(paper)) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 21.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Brand(35.dp)
                Spacer(Modifier.width(6.dp))
                Text(tr(R.string.app_name), style = TextStyleLogo(), color = ink)
                Spacer(Modifier.weight(1f))
                ProfileChip(profile.label(), hue(profile.id)) { show(Panel.PROFILES) }
            }
            Spacer(Modifier.height(12.dp))
            BridgeArt()
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().then(barGesture).tap(action = edit).frame(24, control)
                .padding(start = 17.dp, end = 9.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconMark(Glyph.Search, muted)
                Text(tr(R.string.search), Modifier.padding(horizontal = 8.dp).weight(1f), color = muted,
                    style = MaterialTheme.typography.bodyMedium)
                Box(Modifier.size(38.dp).background(accent, CircleShape), contentAlignment = Alignment.Center) {
                    IconMark(Glyph.Next, solidInk, 20.dp)
                }
            }
            Row(Modifier.fillMaxWidth().tap(action = { show(Panel.SHIELD) }).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                IconMark(Glyph.Shield, accent, 18.dp)
                Caption(tr(R.string.shield_on), ink)
                Text("·", color = muted)
                Text(tr(R.string.rule_count, rules), Modifier.weight(1f), style = labelStyle, color = muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (locked) IconMark(Glyph.Lock, accent, 17.dp)
                IconMark(Glyph.Chevron, muted, 16.dp)
            }
            Spacer(Modifier.height(17.dp))
            if (privateMode) {
                Column(Modifier.fillMaxWidth().frame(18, Color(0xFF202938), hues[0], 1.5.dp).padding(20.dp)) {
                    IconMark(Glyph.Private, Color.White, 30.dp)
                    Text(tr(R.string.privacy), style = titleStyle, color = Color.White)
                    Text(tr(R.string.private_note), color = Color(0xFFD0D7E4), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(R.string.shortcuts), Modifier.weight(1f), style = titleStyle)
                    if (profile.pins.isNotEmpty()) Action(if (arranging) Glyph.Check else Glyph.Edit,
                        if (arranging) R.string.done else R.string.edit, muted) { arranging = !arranging }
                    if (profile.pins.size < 24) Action(Glyph.Plus, R.string.pin_site, accent) { pinDialog = "" }
                }
                if (profile.pins.isEmpty()) Caption(tr(R.string.empty_pins))
                val width = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
                val columns = if (width < with(androidx.compose.ui.platform.LocalDensity.current) { 420.dp.roundToPx() }) 3 else 4
                for (row in profile.pins.chunked(columns)) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { url ->
                            val host = domain(url)
                            Column(Modifier.weight(1f).tap {
                                if (arranging) pinDialog = url else open(url)
                            }, horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.fillMaxWidth().height(64.dp).frame(12), contentAlignment = Alignment.Center) {
                                    if (arranging) IconMark(Glyph.Trash, accent)
                                    else Text(host.take(1).uppercase(), fontSize = 25.sp, fontWeight = FontWeight.Black)
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(host.substringBefore('.').replaceFirstChar { it.uppercase() },
                                    style = labelStyle.copy(fontSize = 12.sp, lineHeight = 17.sp,
                                        letterSpacing = 0.sp, textDirection = TextDirection.ContentOrLtr),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Spacer(Modifier.height(23.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(R.string.continue_title), Modifier.weight(1f), style = titleStyle)
                    Action(Glyph.History, R.string.history, muted) { show(Panel.HISTORY) }
                }
                if (recent.isEmpty()) Row(Modifier.fillMaxWidth().frame(12).padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconMark(Glyph.History, muted, 25.dp)
                    Text(tr(R.string.empty_recent), color = muted, style = MaterialTheme.typography.bodyMedium)
                } else LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recent) { url ->
                        Column(Modifier.width(205.dp).tap { open(url) }.frame(12).padding(14.dp)) {
                            IconMark(Glyph.Globe, accent, 18.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(domain(url), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Caption(url.substringAfter("://").substringAfter('/', "/"))
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp).fillMaxWidth().frame(24)
            .padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Action(Glyph.Settings, R.string.settings) { show(Panel.SETTINGS) }
            Action(Glyph.Private, R.string.privacy, if (privateMode) hues[0] else ink, onClick = togglePrivate)
            Box(Modifier.size(48.dp).tap(label = tr(R.string.new_tab), action = newTab)
                .background(accent, CircleShape), contentAlignment = Alignment.Center) { IconMark(Glyph.Plus, solidInk) }
            TabButton(count) { show(Panel.TABS) }
            Action(Glyph.More, R.string.more) { show(Panel.MENU) }
        }
    }
    pinDialog?.let { url ->
        var value by remember(url) { mutableStateOf(url) }
        var error by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { pinDialog = null }, title = {
            Text(tr(if (url.isBlank()) R.string.pin_site else R.string.remove))
        }, text = {
            if (url.isEmpty()) Column {
                Field(tr(R.string.address), value) { value = it }
                if (error) Text(tr(R.string.invalid_address))
            } else Text(domain(value))
        }, confirmButton = {
            TextButton(onClick = { if (pin(value, url.isNotEmpty())) pinDialog = null else error = true }) {
                Text(tr(if (url.isEmpty()) R.string.add else R.string.remove))
            }
        }, dismissButton = { TextButton(onClick = { pinDialog = null }) { Text(tr(R.string.cancel)) } })
    }
}

@Composable
private fun TextStyleLogo() = androidx.compose.ui.text.TextStyle(fontSize = 31.sp, lineHeight = 42.sp,
    fontWeight = FontWeight.ExtraBold, letterSpacing = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 0.sp else (-1).sp)

@Composable
fun EmptyPage(icon: Glyph, title: String, hint: String, button: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().background(paper).verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(68.dp).frame(18), contentAlignment = Alignment.Center) { IconMark(icon, accent, 34.dp) }
        Spacer(Modifier.height(24.dp))
        Text(title, fontSize = 34.sp, lineHeight = 46.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(12.dp))
        Text(hint, color = muted)
        Spacer(Modifier.height(24.dp))
        Primary(button, icon = Glyph.Back, action = onClick)
    }
}

fun Reason.copyId() = when (this) {
    Reason.SITE -> R.string.block_site
    Reason.TERMS -> R.string.block_terms
    Reason.UNSAFE -> R.string.block_unsafe
    Reason.SHORTS -> R.string.block_shorts
    Reason.REELS -> R.string.block_reels
    Reason.TIKTOK -> R.string.block_tiktok
    Reason.SCHEME -> R.string.block_scheme
    Reason.INVALID -> R.string.block_invalid
    Reason.WAITING -> R.string.block_waiting
    Reason.FOCUS -> R.string.block_focus
    Reason.SCHEDULE -> R.string.block_schedule
    Reason.QUOTA -> R.string.block_quota
    Reason.CLOCK -> R.string.block_clock
    Reason.EXTERNAL -> R.string.block_external
}
