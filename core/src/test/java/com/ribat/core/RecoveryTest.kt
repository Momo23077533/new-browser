// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.Instant
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class RecoveryTest {
    private class Slots : GenerationStorage {
        val keys = mutableMapOf<Long, SecretKey>()
        val files = mutableMapOf<Long, ByteArray>()
        var marker: Long? = null
        var interrupt = ""
        override fun committed() = marker
        override fun legacy(): PolicySnapshot? = null
        private fun codec(g: Long) = GcmStateCodec(Edition("com.ribat.test"), keys.getValue(g))
        override fun open(generation: Long) = codec(generation).open(files.getValue(generation), generation)
        override fun stage(snapshot: PolicySnapshot, floor: Long) {
            val g = snapshot.generation
            keys[g] = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            if (interrupt == "key") throw IOException()
            files[g] = codec(g).seal(snapshot, floor)
            if (interrupt == "file") throw IOException()
            if (interrupt == "corrupt") files.getValue(g)[20]++
        }
        override fun mark(generation: Long) {
            if (interrupt == "before") throw IOException()
            marker = generation
            if (interrupt == "after") throw IOException()
        }
        override fun discardExcept(committed: Long?) {
            keys.keys.retainAll(setOfNotNull(committed))
            files.keys.retainAll(setOfNotNull(committed))
        }
    }

    private val locked = PolicySnapshot.restore(1, 2, focus = FocusState(untilUtcMs = 99999999))
    private val extended = locked.next(focus = FocusState(untilUtcMs = 111111111))

    @Test fun failedStagesNeverAdvanceFloorOrLoseLock() {
        for (failure in listOf("key", "file", "corrupt", "before")) {
            val disk = Slots()
            GenerationStore(disk).save(locked)
            disk.interrupt = failure
            assertTrue(runCatching { GenerationStore(disk).save(extended) }.isFailure)
            val restarted = GenerationStore(disk)
            assertEquals(locked.focus.untilUtcMs, restarted.read()!!.focus.untilUtcMs)
            assertEquals(setOf(1L), disk.keys.keys)
            disk.interrupt = ""
            restarted.save(extended)
            assertEquals(extended.focus.untilUtcMs, restarted.read()!!.focus.untilUtcMs)
        }
    }

    @Test fun crashAfterCommitKeepsNewestAndRejectsRollback() {
        val disk = Slots()
        val store = GenerationStore(disk)
        store.save(locked)
        val stale = disk.files.getValue(1)
        disk.interrupt = "after"
        assertThrows(IOException::class.java) { store.save(extended) }
        assertEquals(extended.focus.untilUtcMs, GenerationStore(disk).read()!!.focus.untilUtcMs)
        disk.files[2] = stale
        assertTrue(runCatching { store.read() }.isFailure)
        disk.files.remove(2)
        assertTrue(runCatching { store.read() }.isFailure)
        assertEquals(2L, disk.marker)
    }

    @Test fun freshInstallAndCompetingGeneration() {
        val disk = Slots()
        disk.interrupt = "key"
        val first = GenerationStore(disk)
        assertThrows(IOException::class.java) { first.save(locked) }
        assertNull(GenerationStore(disk).read())
        disk.interrupt = ""
        first.save(locked)
        assertThrows(IllegalArgumentException::class.java) { GenerationStore(disk).save(locked) }
    }

    @Test fun eagerBoundsAndImportedFloor() {
        assertThrows(IllegalArgumentException::class.java) { locked.next(terms = List(4097) { "same" }) }
        val rule = SiteRule("example.org")
        assertThrows(IllegalArgumentException::class.java) { locked.next(rules = List(4097) { rule }) }
        val newer = PolicySnapshot.restore(1, 2, focus = FocusState(verifiedFloor = 5000))
        val older = PolicySnapshot.restore(1, 2, focus = FocusState(verifiedFloor = 4000))
        assertEquals(5000, newer.importBackup(older).focus.verifiedFloor)
        assertEquals(5000, older.importBackup(newer).focus.verifiedFloor)
    }

    private fun usage(from: String, awake: Long, utcDelta: Long, zone: String = "UTC"): Long {
        val start = Instant.parse(from).toEpochMilli()
        val rule = FocusRule("site.test", RuleKind.DAILY_QUOTA, 15, zone = zone)
        val state = FocusState(listOf(rule))
        val cursor = UsageLedger()
        cursor.transition(state, 100, start, WebUrls.parse("https://site.test/"))
        return cursor.transition(state, 100 + awake, start + utcDelta, null).usage["site.test"]?.millis ?: 0L
    }

    @Test fun jitterAcrossMidnightUsesVerifiedDayAndSleepDoesNotAccrue() {
        assertEquals(2000, usage("2026-03-01T23:59:58Z", 5000, 4000))
        assertEquals(1000, usage("2026-03-01T23:59:58Z", 5000, 3000))
        assertEquals(500, usage("2026-03-01T10:00:00Z", 500, 3600500))
        assertEquals(0, usage("2026-03-01T10:00:00Z", 0, 3600000))
    }

    @Test fun offsetRollbackRepeatsDateWithoutChargingTheInterveningHour() {
        assertEquals(120000, usage("2009-11-01T02:29:00Z", 3720000, 3720000, "America/St_Johns"))
        assertEquals(3660000, usage("2026-11-01T03:59:00Z", 3720000, 3720000, "America/Havana"))
        assertEquals(60000, usage("2026-03-08T04:59:00Z", 120000, 120000, "America/Havana"))
    }

    @Test fun repeatedDateWithMultipleCheckpointsPreservesTheNewDay() {
        val start = Instant.parse("2009-11-01T02:29:00Z").toEpochMilli()
        val quota = FocusRule("site.test", RuleKind.DAILY_QUOTA, 15, zone = "America/St_Johns")
        val ledger = UsageLedger()
        var state = FocusState(listOf(quota))
        for (minute in 0L..62L) {
            val tick = minute * 60000L
            state = ledger.transition(state, tick, start + tick, WebUrls.parse("https://site.test/"))
            if (minute == 20L) assertEquals(Reason.QUOTA, state.reason(quota, start + tick))
        }
        assertEquals(120000L, state.usage.getValue(quota.target).millis)
        assertNull(state.reason(quota, start + 3720000L))
    }

    @Test fun expandedCategories() {
        val video = FocusRule("@VIDEO", RuleKind.ALWAYS_BLOCK)
        val social = FocusRule("@SOCIAL", RuleKind.ALWAYS_BLOCK)
        for (host in listOf("twitch.tv", "dailymotion.com")) assertTrue(video.matches(SiteUrl(host, "/", "")))
        for (host in listOf("threads.net", "snapchat.com", "pinterest.com", "redd.it", "fb.com", "t.co"))
            assertTrue(social.matches(SiteUrl("www.$host", "/", "")))
    }
}
