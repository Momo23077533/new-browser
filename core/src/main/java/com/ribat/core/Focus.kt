// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.util.Collections
import java.util.TimeZone

enum class RuleKind { ALWAYS_BLOCK, DAILY_QUOTA, SCHEDULE }
enum class LockMode { UNLOCKED, TIME_LOCKED }

enum class Category(val hosts: List<String>) {
    VIDEO(listOf("youtube.com", "youtu.be", "youtube-nocookie.com", "vimeo.com", "twitch.tv", "dailymotion.com",
        "rumble.com", "bilibili.com", "netflix.com", "kick.com") + FeedHosts.tiktok),
    SOCIAL(listOf("instagram.com", "facebook.com", "reddit.com", "x.com", "twitter.com",
        "threads.net", "snapchat.com", "pinterest.com", "redd.it", "fb.com", "t.co") + FeedHosts.tiktok),
    SHOPPING(listOf("amazon.com", "ebay.com", "aliexpress.com", "etsy.com"))
}

private const val DAY = 86_400_000L
private const val MINUTE = 60_000L
private const val MAX_UTC = 253402300799999L
private val zones by lazy { TimeZone.getAvailableIDs().toSet() }

/** Targets are canonical host/path prefixes or predefined categories. Monday is bit zero. */
data class FocusRule(
    val target: String,
    val kind: RuleKind,
    val minutes: Int = 0,
    val days: Int = 0,
    val start: Int = 0,
    val end: Int = 0,
    val zone: String = "UTC",
) {
    val category = if (target.startsWith("@")) Category.valueOf(target.drop(1)) else null
    private val host = target.substringBefore('/')
    private val path = "/" + target.substringAfter('/', "")
    private val timeZone by lazy { TimeZone.getTimeZone(zone) }

    init {
        require(target.length in 1..512 && (category != null || canonical(target) == target))
        require(zone in zones)
        when (kind) {
            RuleKind.ALWAYS_BLOCK -> require(minutes == 0 && days == 0)
            RuleKind.DAILY_QUOTA -> require(minutes in 1..1440 && days == 0)
            RuleKind.SCHEDULE -> require(minutes == 0 && days in 1..127 &&
                start in 0..1439 && end in 0..1439 && start != end)
        }
    }

    fun matches(url: SiteUrl): Boolean = category?.hosts?.any(url.host::within)
        ?: (url.host.within(host) && (path == "/" || url.path.equals(path, true) ||
            url.path.startsWith("$path/", true)))

    // Map each instant to local civil time. Both occurrences of a repeated minute match.
    private fun local(utc: Long) = utc + timeZone.getOffset(utc)
    fun day(utc: Long) = local(utc) / DAY
    fun scheduled(utc: Long): Boolean {
        val wall = local(utc)
        val minute = (wall % DAY / MINUTE).toInt()
        var weekday = ((wall / DAY + 3) % 7).toInt()
        if (start < end) {
            if (minute !in start until end) return false
        } else if (minute < end) {
            weekday = (weekday + 6) % 7
        } else if (minute < start) return false
        return days and (1 shl weekday) != 0
    }

    fun remaining(usage: Usage?, utc: Long?): Long {
        // During a civil-date reversal the earlier bucket has already been retired.
        // Do not issue a second allowance or debit the newer day until it resumes.
        val current = utc?.let(::day)
        if (usage != null && current != null && current < usage.day) return 0
        val used = if (usage == null || (current != null && current > usage.day)) 0 else usage.millis
        return (minutes * MINUTE - used).coerceAtLeast(0)
    }

    internal fun charge(old: Usage?, from: Long, duration: Long): Usage {
        val last = from + duration
        val day = maxOf(day(last), day(from), old?.day ?: 0L)
        // Integrate the final civil date separately in each constant-offset interval.
        // A rollback after midnight may visit a date twice with yesterday in between.
        var cursor = maxOf(from, last - 3 * DAY)
        var charged = 0L
        while (cursor < last) {
            val offset = timeZone.getOffset(cursor)
            var stop = minOf(cursor + 15 * MINUTE, last)
            if (timeZone.getOffset(stop - 1) != offset) {
                // Only the instant of the offset transition is searched, never the civil date.
                var lo = cursor
                var hi = stop - 1
                while (hi - lo > 1) {
                    val mid = lo + (hi - lo) / 2
                    if (timeZone.getOffset(mid) == offset) lo = mid else hi = mid
                }
                stop = hi
            }
            val midnight = day * DAY - offset
            charged += (minOf(stop, midnight + DAY) - maxOf(cursor, midnight)).coerceAtLeast(0)
            cursor = stop
        }
        val used = if (old?.day == day) old.millis else 0
        return Usage(day, (used + charged).coerceAtMost(2 * DAY))
    }

    companion object {
        fun canonical(input: String): String {
            val value = input.trim()
            require('?' !in value && '#' !in value)
            val url = requireNotNull(WebUrls.parse(if ("://" in value) value else "https://$value"))
            return url.host.removePrefix("www.") + url.path.trimEnd('/').lowercase()
        }
    }
}

data class Usage(val day: Long, val millis: Long) {
    init { require(day in 0..3_000_000 && millis in 0..2 * DAY) }
}

class FocusState(
    rules: Collection<FocusRule> = emptyList(),
    usage: Map<String, Usage> = emptyMap(),
    val untilUtcMs: Long = 0,
    val verifiedFloor: Long = 0,
) {
    val rules = Collections.unmodifiableList(rules.toList())
    val usage = Collections.unmodifiableMap(usage.toMap())
    val mode get() = if (untilUtcMs == 0L) LockMode.UNLOCKED else LockMode.TIME_LOCKED
    val locked get() = mode == LockMode.TIME_LOCKED
    init {
        require(untilUtcMs in 0..MAX_UTC && verifiedFloor in 0..MAX_UTC)
        require(this.rules.size <= 512 && this.rules.distinct().size == this.rules.size)
        val quotas = this.rules.filter { it.kind == RuleKind.DAILY_QUOTA }.map { it.target }
        require(quotas.distinct().size == quotas.size && quotas.containsAll(usage.keys))
    }

    fun edit(next: List<FocusRule>, until: Long = untilUtcMs): FocusState {
        val targets = next.filter { it.kind == RuleKind.DAILY_QUOTA }.map { it.target }.toSet()
        return FocusState(next, usage.filterKeys { it in targets }, until, verifiedFloor)
    }

    fun put(rule: FocusRule): FocusState {
        val keep = rules.filterNot { it == rule || (rule.kind == RuleKind.DAILY_QUOTA &&
            it.kind == rule.kind && it.target == rule.target) }
        return edit(keep + rule)
    }

    fun checkedTime(utc: Long?): Long? = utc?.takeIf { it >= verifiedFloor }

    fun reason(url: SiteUrl, utc: Long?): Reason? {
        for (rule in rules) if (rule.matches(url)) reason(rule, utc)?.let { return it }
        return null
    }

    fun reason(rule: FocusRule, utc: Long?): Reason? {
        val time = checkedTime(utc)
        if (rule.kind == RuleKind.ALWAYS_BLOCK) return Reason.FOCUS
        if (time == null) return Reason.CLOCK
        if (rule.kind == RuleKind.SCHEDULE && rule.scheduled(time)) return Reason.SCHEDULE
        if (rule.kind == RuleKind.DAILY_QUOTA && rule.remaining(usage[rule.target], time) == 0L)
            return Reason.QUOTA
        return null
    }

    /** Called only with the trusted clock reading, never a wall time or imported timestamp. */
    fun verified(utc: Long?): FocusState {
        val time = checkedTime(utc) ?: return this
        return FocusState(rules, usage, if (time >= untilUtcMs) 0 else untilUtcMs, time)
    }

    internal fun validate(next: FocusState) {
        if (!locked) return
        require(next.untilUtcMs >= untilUtcMs)
        for (old in rules) {
            require(next.rules.any { rule ->
                rule == old || (old.kind == RuleKind.DAILY_QUOTA && rule.kind == old.kind &&
                    rule.target == old.target && rule.zone == old.zone && rule.minutes <= old.minutes)
            })
        }
        for ((target, spent) in usage) {
            val other = requireNotNull(next.usage[target])
            require(other.day > spent.day || (other.day == spent.day && other.millis >= spent.millis))
        }
    }
}

/** One cursor for the entire browser. Every transition settles the previous foreground interval. */
class UsageLedger {
    private var active: SiteUrl? = null
    private var uptime = 0L
    private var startUtc: Long? = null

    /** ticks are monotonic foreground-capable uptime, excluding deep sleep. */
    fun transition(state: FocusState, ticks: Long, utc: Long?, next: SiteUrl?): FocusState {
        val previous = active
        val from = startUtc
        val duration = ticks - uptime
        val now = state.checkedTime(utc)
        uptime = ticks
        startUtc = now
        active = next
        if (previous == null || from == null || duration <= 0) return state
        val spent = state.usage.toMutableMap()
        for (rule in state.rules) {
            if (rule.kind != RuleKind.DAILY_QUOTA || !rule.matches(previous)) continue
            val old = spent[rule.target]
            // Never grant a fresh day when a formerly trusted sample has become invalid.
            spent[rule.target] = if (now == null || now < from) {
                Usage(maxOf(rule.day(from), old?.day ?: 0L),
                    ((old?.millis ?: 0L) + duration).coerceAtMost(2 * DAY))
            } else {
                // A small UTC adjustment shifts the attribution window, never its uptime budget.
                // For long suspend gaps, charge only the awake prefix preceding suspension.
                val drift = now - from - duration
                val end = if (drift in -2000L..2000L) now else from + duration
                rule.charge(old, end - duration, duration)
            }
        }
        return if (spent == state.usage) state else FocusState(state.rules, spent, state.untilUtcMs, state.verifiedFloor)
    }
}
