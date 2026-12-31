// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribat.core.Category
import com.ribat.core.FocusRule
import com.ribat.core.RuleKind
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.TimeZone

private fun minute(input: String): Int {
    require(input.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")))
    return input.take(2).toInt() * 60 + input.takeLast(2).toInt()
}

private fun hhmm(value: Int) = (value / 60).toString().padStart(2, '0') + ":" +
    (value % 60).toString().padStart(2, '0')

private fun remaining(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0L) + 999) / 1000
    return listOf(seconds / 3600, seconds / 60 % 60, seconds % 60).joinToString(":") { it.toString().padStart(2, '0') }
}

@Composable
fun Field(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, shape = RoundedCornerShape(12.dp), singleLine = true)
}

@Composable
fun Choices(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
fun FocusSettings(focus: FocusController) {
    val state = focus.live
    val now = focus.now
    val enabled = !focus.busy && !focus.transferring
    var target by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(RuleKind.ALWAYS_BLOCK) }
    var quota by remember { mutableStateOf("15") }
    var zone by remember { mutableStateOf(TimeZone.getDefault().id) }
    var start by remember { mutableStateOf("22:00") }
    var end by remember { mutableStateOf("07:00") }
    var days by remember { mutableIntStateOf(127) }
    var until by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) focus.transfer(it, false, password.toCharArray())
        password = ""
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) focus.transfer(it, true, password.toCharArray())
        password = ""
    }
    val weekdays = listOf(R.string.monday, R.string.tuesday, R.string.wednesday, R.string.thursday,
        R.string.friday, R.string.saturday, R.string.sunday).map { tr(it) }
    val categories = listOf(tr(R.string.video), tr(R.string.social), tr(R.string.shopping))
    LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            Column(Modifier.fillMaxWidth().frame().padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconMark(if (state.locked) Glyph.Lock else Glyph.Focus, accent)
                    Text(tr(if (state.locked) R.string.locked else R.string.unlocked), style = titleStyle)
                }
                if (state.locked) {
                    if (now != null) Text(remaining(state.untilUtcMs - now), style = numberStyle.copy(
                        fontSize = 30.sp,
                        lineHeight = 40.sp), color = accent)
                    Text(tr(R.string.locked_until) + " · " + Instant.ofEpochMilli(state.untilUtcMs), style = labelStyle)
                }
                StatusCaption(if (now == null) tr(R.string.waiting) else "UTC · " + Instant.ofEpochMilli(now).toString().take(19))
                StatusCaption(focus.status)
                if (focus.message.isNotBlank()) Text(focus.message, color = accent, style = labelStyle)
            }
        }
        if (state.rules.isNotEmpty()) item { Text(tr(R.string.all_rules), style = titleStyle) }
        items(state.rules) { rule ->
            Column(Modifier.fillMaxWidth().frame().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(rule.category?.let { categories[it.ordinal] } ?: rule.target, fontWeight = FontWeight.Bold)
                when (rule.kind) {
                    RuleKind.ALWAYS_BLOCK -> StatusCaption(tr(R.string.block))
                    RuleKind.DAILY_QUOTA -> {
                        val left = rule.remaining(state.usage[rule.target], now)
                        LinearProgressIndicator(progress = { left / (60000f * rule.minutes) },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(8.dp)),
                            color = accent, trackColor = control)
                        Text(remaining(left) + " · " + tr(R.string.remaining), style = numberStyle)
                        StatusCaption("${rule.minutes} " + tr(R.string.minutes_short) + " · " + rule.zone)
                    }
                    RuleKind.SCHEDULE -> {
                        Text(weekdays.filterIndexed { i, _ -> rule.days and (1 shl i) != 0 }.joinToString(" · "),
                            style = labelStyle)
                        Text("${hhmm(rule.start)}–${hhmm(rule.end)} · ${rule.zone}", style = numberStyle)
                    }
                }
                if (!state.locked || rule.kind == RuleKind.DAILY_QUOTA) Choices {
                    if (rule.kind == RuleKind.DAILY_QUOTA) TextButton(onClick = {
                        target = rule.target
                        kind = rule.kind
                        quota = rule.minutes.toString()
                        zone = rule.zone
                    }) { Text(tr(R.string.edit)) }
                    if (!state.locked) TextButton(onClick = { focus.remove(rule) }, enabled = enabled) { Text(tr(R.string.remove)) }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().frame().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr(R.string.new_rule), style = titleStyle)
                Field(tr(R.string.target), target) { target = it }
                Choices {
                    Category.entries.forEach { category ->
                        val key = "@" + category.name
                        FilterChip(target == key, { target = key }, { Text(categories[category.ordinal]) })
                    }
                }
                Category.entries.find { target == "@" + it.name }?.let { Text(it.hosts.joinToString(), color = muted, style = labelStyle) }
                Choices {
                    RuleKind.entries.forEach { mode ->
                        FilterChip(kind == mode, { kind = mode }, { Text(tr(when (mode) {
                            RuleKind.ALWAYS_BLOCK -> R.string.block
                            RuleKind.DAILY_QUOTA -> R.string.allowance
                            RuleKind.SCHEDULE -> R.string.schedule
                        })) })
                    }
                }
                if (kind == RuleKind.DAILY_QUOTA) Field(tr(R.string.minutes), quota) { quota = it }
                if (kind != RuleKind.ALWAYS_BLOCK) Field(tr(R.string.zone), zone) { zone = it }
                if (kind == RuleKind.SCHEDULE) {
                    Text(tr(R.string.days_hint), style = labelStyle)
                    Choices {
                        weekdays.forEachIndexed { index, day ->
                            val bit = 1 shl index
                            FilterChip(days and bit != 0, { days = days xor bit }, { Text(day) })
                        }
                    }
                    Field(tr(R.string.window_start), start) { start = it }
                    Field(tr(R.string.window_end), end) { end = it }
                }
                val badRule = tr(R.string.invalid_rule)
                Primary(tr(R.string.save_rule), Modifier.fillMaxWidth(), enabled, Glyph.Plus) {
                    error = ""
                    val rule = runCatching {
                        val key = if (target.startsWith("@")) target else FocusRule.canonical(target)
                        when (kind) {
                            RuleKind.ALWAYS_BLOCK -> FocusRule(key, kind)
                            RuleKind.DAILY_QUOTA -> FocusRule(key, kind, quota.toInt(), zone = zone)
                            RuleKind.SCHEDULE -> FocusRule(key, kind, days = days, start = minute(start),
                                end = minute(end), zone = zone)
                        }
                    }.getOrNull()
                    if (rule != null) focus.put(rule) else error = badRule
                }
                if (error == badRule) Text(error, color = accent)
                if (focus.message.isNotEmpty()) Text(focus.message, style = labelStyle)
            }
        }
        item {
            Column(Modifier.fillMaxWidth().frame().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr(R.string.time_lock), style = titleStyle)
                Text(tr(R.string.lock_hint), style = labelStyle, color = muted)
                Field(tr(R.string.lock_time), until) { until = it }
                val invalid = tr(R.string.time_error)
                Primary(tr(if (state.locked) R.string.extend else R.string.time_lock), Modifier.fillMaxWidth(),
                    enabled && now != null, Glyph.Lock) {
                    val time = runCatching {
                        LocalDateTime.parse(until.trim().replace(' ', 'T')).toInstant(ZoneOffset.UTC).toEpochMilli()
                    }.getOrNull()
                    if (time != null && time > maxOf(now ?: 0L, state.untilUtcMs)) {
                        error = ""
                        confirm = time
                    } else error = invalid
                }
                if (error == invalid) Text(error, color = accent)
                if (now == null) Text(tr(R.string.block_clock), color = muted)
            }
        }
        item {
            Column(Modifier.fillMaxWidth().frame().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr(R.string.backup), style = titleStyle)
                Text(tr(R.string.backup_hint), style = labelStyle, color = muted)
                OutlinedTextField(password, { password = it.take(1024) }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text(tr(R.string.passphrase)) },
                    visualTransformation = PasswordVisualTransformation())
                Choices {
                    Button(onClick = { export.launch("Ribat-focus.ribat") },
                        enabled = enabled && password.length >= 12) { Text(tr(R.string.export_file)) }
                    Button(onClick = { restore.launch(arrayOf("*/*")) },
                        enabled = enabled && password.length >= 12) { Text(tr(R.string.import_file)) }
                }
                if (focus.message.isNotEmpty()) Text(focus.message)
            }
        }
    }
    confirm?.let { endTime ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(tr(R.string.confirm_lock)) },
            text = { Text(tr(R.string.lock_detail, Instant.ofEpochMilli(endTime).toString())) },
            confirmButton = { TextButton(onClick = { focus.lock(endTime); confirm = null }) { Text(tr(R.string.lock)) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr(R.string.cancel)) } })
    }
}
