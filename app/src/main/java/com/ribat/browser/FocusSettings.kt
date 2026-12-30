// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ribat.core.Category
import com.ribat.core.FocusRule
import com.ribat.core.RuleKind
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.TimeZone

private fun minute(input: String): Int {
    require(input.matches(Regex("[0-2][0-9]:[0-5][0-9]")))
    return input.take(2).toInt() * 60 + input.takeLast(2).toInt()
}

private fun hhmm(value: Int) = (value / 60).toString().padStart(2, '0') + ":" +
    (value % 60).toString().padStart(2, '0')

private fun remaining(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0L) + 999) / 1000
    return "${seconds / 3600}h ${seconds / 60 % 60}m ${seconds % 60}s"
}

@Composable
private fun Field(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
}

@Composable
private fun Choices(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content)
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
    val weekdays = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Text("Shared by all profiles", style = MaterialTheme.typography.titleMedium)
            Text(if (now == null) "Time unavailable · sync in Diagnostics" else "UTC · " + Instant.ofEpochMilli(now))
            Text(if (state.locked) "Locked until " + Instant.ofEpochMilli(state.untilUtcMs) +
                (now?.let { " · " + remaining(state.untilUtcMs - it) } ?: " · awaiting verified time")
                else "Unlocked")
            Text(focus.status)
            Text(focus.message)
        }
        items(state.rules) { rule ->
            val detail = when (rule.kind) {
                RuleKind.ALWAYS_BLOCK -> "Always blocked"
                RuleKind.DAILY_QUOTA -> "${rule.minutes} min/day · ${rule.zone} · " +
                    remaining(rule.remaining(state.usage[rule.target], now)) + " remaining"
                RuleKind.SCHEDULE -> weekdays.filterIndexed { i, _ -> rule.days and (1 shl i) != 0 }
                    .joinToString(" ") + " · ${hhmm(rule.start)}–${hhmm(rule.end)} · ${rule.zone}"
            }
            Text(rule.target + " · " + detail)
            Choices {
                if (rule.kind == RuleKind.DAILY_QUOTA) TextButton(onClick = {
                    target = rule.target
                    kind = rule.kind
                    quota = rule.minutes.toString()
                    zone = rule.zone
                }) { Text("Edit quota") }
                TextButton(onClick = { focus.remove(rule) }, enabled = enabled && !state.locked) { Text("Remove") }
            }
        }
        item {
            Field("Host or host/path", target) { target = it }
            Choices {
                Category.entries.forEach { category ->
                    val key = "@" + category.name
                    FilterChip(target == key, { target = key }, { Text(category.name) })
                }
            }
            Category.entries.find { target == "@" + it.name }?.let { Text(it.hosts.joinToString()) }
            Choices {
                RuleKind.entries.forEach { mode ->
                    FilterChip(kind == mode, { kind = mode }, { Text(when (mode) {
                        RuleKind.ALWAYS_BLOCK -> "Block"
                        RuleKind.DAILY_QUOTA -> "Daily quota"
                        RuleKind.SCHEDULE -> "Schedule"
                    }) })
                }
            }
            if (kind == RuleKind.DAILY_QUOTA) Field("Minutes per day (1–1440)", quota) { quota = it }
            if (kind != RuleKind.ALWAYS_BLOCK) Field("Time zone ID", zone) { zone = it }
            if (kind == RuleKind.SCHEDULE) {
                Text("Select start days. Overnight windows continue the next day.")
                Choices {
                    weekdays.forEachIndexed { index, day ->
                        val bit = 1 shl index
                        FilterChip(days and bit != 0, { days = days xor bit }, { Text(day) })
                    }
                }
                Field("Start HH:mm", start) { start = it }
                Field("End HH:mm", end) { end = it }
            }
            Button(onClick = {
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
                if (rule != null) focus.put(rule) else error = "Check the target, minutes, days and time zone."
            }, enabled = enabled) { Text("Save rule") }
            Text(error)
            Text(focus.message)
        }
        item {
            Field("Lock until UTC · YYYY-MM-DD HH:mm", until) { until = it }
            Button(onClick = {
                val time = runCatching {
                    LocalDateTime.parse(until.trim().replace(' ', 'T')).toInstant(ZoneOffset.UTC).toEpochMilli()
                }.getOrNull()
                if (time != null && time > maxOf(now ?: 0L, state.untilUtcMs)) {
                    error = ""
                    confirm = time
                } else error = "Enter a later date and time in UTC."
            }, enabled = enabled && now != null) { Text(if (state.locked) "Extend lock" else "Time lock") }
            Text(error)
        }
        item {
            Text("Encrypted backup · global rules, lock and quota usage")
            Text("Import replaces settings. It cannot weaken an active lock.")
            OutlinedTextField(password, { password = it.take(1024) }, Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Passphrase · 12+ characters") },
                visualTransformation = PasswordVisualTransformation())
            Choices {
                Button(onClick = { export.launch("Ribat-focus.ribat") },
                    enabled = enabled && password.length >= 12) { Text("Export") }
                Button(onClick = { restore.launch(arrayOf("*/*")) },
                    enabled = enabled && password.length >= 12) { Text("Import") }
            }
            Text(focus.message)
        }
    }
    confirm?.let { endTime ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text("Lock all profiles?") },
            text = { Text("Until ${Instant.ofEpochMilli(endTime)}, you can only add restrictions, tighten quotas or extend the lock. It cannot be canceled early. Expiry requires verified time.") },
            confirmButton = { TextButton(onClick = { focus.lock(endTime); confirm = null }) { Text("Lock") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}
