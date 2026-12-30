// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class FocusTest {
    private fun utc(value: String) = Instant.parse(value).toEpochMilli()
    private fun url(host: String) = requireNotNull(WebUrls.parse("https://$host"))
    private val noon = utc("2026-03-09T12:00:00Z")
    private val video = url("m.youtube.com/watch")
    private val quota = FocusRule("youtube.com", RuleKind.DAILY_QUOTA, 1)
    private val blocked = FocusRule("example.org/games", RuleKind.ALWAYS_BLOCK)
    private val window = FocusRule("@SOCIAL", RuleKind.SCHEDULE, days = 1, start = 1320, end = 120)

    @Test fun canonicalHostPathAndCategoryBoundaries() {
        assertEquals("xn--bcher-kva.example/game", FocusRule.canonical("https://www.BÜCHER.example/Game/"))
        assertTrue(blocked.matches(url("sub.example.org/Games/one")))
        assertFalse(blocked.matches(url("example.org/gameshow")))
        assertFalse(blocked.matches(url("badexample.org/games")))
        assertTrue(window.matches(url("www.instagram.com")))
        assertFalse(window.matches(video))
        assertEquals(Reason.FOCUS, FocusState(listOf(blocked)).reason(url("example.org/games"), null))
        assertThrows(IllegalArgumentException::class.java) { FocusRule.canonical("http://user@site.test/") }
    }

    @Test fun singleForegroundCursorSharesQuotaAcrossProfilesAndPauses() {
        val ledger = UsageLedger()
        var state = FocusState(listOf(quota))
        fun step(seconds: Long, next: SiteUrl?) {
            state = ledger.transition(state, seconds * 1000, noon + seconds * 1000, next)
        }
        step(0, video) // Default
        step(20, null) // paused
        step(100, url("www.youtube.com/results")) // Work
        step(110, url("example.org"))
        step(120, video) // Personal
        step(120, video)
        step(149, video)
        assertNull(state.reason(video, noon + 149000))
        assertEquals(1000, quota.remaining(state.usage[quota.target], noon + 149000))
        step(150, null)
        assertEquals(Reason.QUOTA, state.reason(video, noon + 150000))
        assertEquals(60000, state.usage.getValue(quota.target).millis)
        assertEquals(Reason.CLOCK, state.reason(video, null))
        assertEquals(0, quota.remaining(state.usage[quota.target], null))
        assertNull(state.reason(video, noon + 86400000))
    }

    @Test fun matchingCategoryAndSiteChargeExactlyOnceEach() {
        val group = quota.copy(target = "@VIDEO")
        val ledger = UsageLedger()
        val initial = FocusState(listOf(quota, group))
        ledger.transition(initial, 0, noon, video)
        val updated = ledger.transition(initial, 3000, noon + 3000, null)
        assertEquals(setOf(3000L), updated.usage.values.map { it.millis }.toSet())
        assertEquals(2, updated.usage.size)
        assertTrue(initial.usage.isEmpty())
    }

    @Test fun midnightAndDstDayLengths() {
        val local = quota.copy(zone = "America/New_York")
        for ((start, length) in listOf("2026-03-08T05:00:00Z" to 23, "2026-11-01T04:00:00Z" to 25)) {
            val midnight = utc(start)
            val boundary = midnight + length * 3600000L
            assertEquals(local.day(midnight), local.day(boundary - 1))
            assertEquals(local.day(midnight) + 1, local.day(boundary))
            val ledger = UsageLedger()
            val initial = FocusState(listOf(local))
            ledger.transition(initial, 0, boundary - 5000, video)
            val after = ledger.transition(initial, 8000, boundary + 3000, null)
            assertEquals(3000, after.usage.getValue(local.target).millis)
        }
    }

    @Test fun overnightUsesStartingWeekdayAndHalfOpenEnd() {
        assertFalse(window.scheduled(utc("2026-03-09T21:59:59Z")))
        assertTrue(window.scheduled(utc("2026-03-09T22:00:00Z")))
        assertTrue(window.scheduled(utc("2026-03-10T01:59:59Z")))
        assertFalse(window.scheduled(utc("2026-03-10T02:00:00Z")))
        assertFalse(window.scheduled(utc("2026-03-09T01:00:00Z")))
    }

    @Test fun springGapAndBothAutumnOccurrences() {
        val sunday = window.copy(days = 64, start = 90, end = 180, zone = "America/New_York")
        assertTrue(sunday.scheduled(utc("2026-03-08T06:59:59Z")))
        assertFalse(sunday.scheduled(utc("2026-03-08T07:00:00Z")))
        assertTrue(sunday.scheduled(utc("2026-11-01T05:45:00Z")))
        assertTrue(sunday.scheduled(utc("2026-11-01T06:45:00Z")))
        val state = FocusState(listOf(sunday))
        assertEquals(Reason.SCHEDULE, state.reason(url("instagram.com"), utc("2026-11-01T06:45:00Z")))
        assertEquals(Reason.CLOCK, state.reason(url("instagram.com"), null))
    }

    @Test fun offlineOrBackwardTimeCannotResetUsageOrUnlock() {
        val state = FocusState(listOf(quota), mapOf(quota.target to Usage(quota.day(noon), 60000)),
            noon + 10, noon)
        val policy = PolicySnapshot.restore(8, 2, focus = state)
        for (time in listOf(null, noon - 1, noon + 9)) {
            val saved = policy.checkpoint(state, time)
            assertTrue(saved.focus.locked)
            assertEquals(0L, quota.remaining(saved.focus.usage[quota.target], time))
        }
        val expired = policy.checkpoint(state, noon + 10)
        assertEquals(LockMode.UNLOCKED, expired.focus.mode)
        assertEquals(9L, expired.generation)
        assertEquals(8L, expired.revision)
    }

    @Test fun strictModeAcceptsOnlyTightening() {
        val original = FocusState(listOf(quota.copy(minutes = 15), window, blocked), untilUtcMs = noon)
        val policy = PolicySnapshot.restore(7, 2, feeds = FeedSettings(tiktok = false), focus = original)
        val more = original.put(quota).put(blocked.copy(target = "games.test"))
        val tighter = policy.next(focus = more.edit(more.rules, noon + 1), feeds = FeedSettings())
        assertEquals(4, tighter.focus.rules.size)
        for (invalid in listOf(original.edit(original.rules, noon - 1), original.edit(emptyList()),
            original.put(quota.copy(minutes = 16)), original.put(quota.copy(zone = "Asia/Tokyo")),
            original.edit(original.rules - window), original.edit(original.rules - blocked))) {
            assertThrows(IllegalArgumentException::class.java) { policy.next(focus = invalid) }
        }
        assertThrows(IllegalArgumentException::class.java) { tighter.next(feeds = FeedSettings(shorts = false)) }
    }

    @Test fun invalidRuleInputsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { quota.copy(minutes = 0) }
        assertThrows(IllegalArgumentException::class.java) { quota.copy(minutes = 1441) }
        assertThrows(IllegalArgumentException::class.java) { window.copy(days = 0) }
        assertThrows(IllegalArgumentException::class.java) { window.copy(zone = "Unknown/Test") }
        assertThrows(IllegalArgumentException::class.java) { window.copy(start = window.end) }
        assertThrows(IllegalArgumentException::class.java) { FocusState(listOf(quota, quota.copy(minutes = 2))) }
        assertThrows(IllegalArgumentException::class.java) { Usage(0, -1) }
    }
}
