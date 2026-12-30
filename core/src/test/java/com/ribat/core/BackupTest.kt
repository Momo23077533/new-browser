// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class BackupTest {
    private val edition = Edition("com.ribat.browser")
    private val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val codec = GcmStateCodec(edition, secret)
    private val quota = FocusRule("example.org", RuleKind.DAILY_QUOTA, 5)
    private val other = FocusRule("games.test", RuleKind.ALWAYS_BLOCK)
    private val state = FocusState(listOf(quota, other), mapOf(quota.target to Usage(20000, 45000)),
        untilUtcMs = 1800000000000, verifiedFloor = 1728000000000)
    private val locked = PolicySnapshot.restore(3, 2, focus = state, generation = 14)
    private val pass = "fresh backup test phrase".toCharArray()

    @Test fun legacySchemaMigratesWithoutDroppingPolicy() {
        val old = PolicySnapshot.restore(7, 1, listOf(SiteRule("*.site.test")), listOf("Test"),
            FeedSettings(shorts = false))
        val upgraded = codec.open(codec.seal(old, 6), 7).next()
        assertEquals(2, upgraded.schemaVersion)
        assertEquals(8L, upgraded.generation)
        assertEquals(old.feeds, upgraded.feeds)
        assertEquals(old.rules, upgraded.rules)
        assertEquals(old.terms, upgraded.terms)
        assertFalse(upgraded.focus.locked)
    }

    @Test fun authenticatedGenerationTypeAndEdition() {
        val bytes = codec.seal(locked, 13)
        val restored = codec.open(bytes, 14)
        assertEquals(3L, restored.revision)
        assertEquals(state.rules, restored.focus.rules)
        assertEquals(state.usage, restored.focus.usage)
        assertEquals(state.verifiedFloor, restored.focus.verifiedFloor)
        assertThrows(IllegalArgumentException::class.java) { codec.open(bytes, 15) }
        for (reader in listOf(GcmStateCodec(edition, secret, RecordType.BACKUP),
                GcmStateCodec(Edition("com.ribat.other"), secret))) {
            assertThrows(java.security.GeneralSecurityException::class.java) { reader.open(bytes, 0) }
        }
        for (index in listOf(3, 11, 12, 34, bytes.lastIndex)) {
            val corrupted = bytes.clone()
            corrupted[index] = (corrupted[index].toInt() xor 1).toByte()
            assertTrue(runCatching { codec.open(corrupted, 0) }.isFailure)
        }
    }

    @Test fun portableRoundTripAndWrongPassphrase() {
        val source = PortableBackup(edition)
        val bytes = source.export(locked, pass)
        val second = source.export(locked, pass)
        assertFalse(bytes.copyOfRange(7, 23).contentEquals(second.copyOfRange(7, 23)))
        val restored = PortableBackup(edition).open(bytes, pass)
        val fresh = PolicySnapshot.restore(1, 2).importBackup(restored)
        assertEquals(2L, fresh.generation)
        assertEquals(state.usage, fresh.focus.usage)
        assertEquals(state.untilUtcMs, fresh.focus.untilUtcMs)
        assertEquals(state.verifiedFloor, fresh.focus.verifiedFloor)
        assertThrows(java.security.GeneralSecurityException::class.java) {
            source.open(bytes, "another passphrase".toCharArray())
        }
        assertThrows(IllegalArgumentException::class.java) { source.open(ByteArray(12), pass) }
        assertThrows(IllegalArgumentException::class.java) { source.export(locked, "short".toCharArray()) }
    }

    @Test fun rejectStalePortableStateEvenWithNewerForeignGeneration() {
        fun imported(focus: FocusState, feeds: FeedSettings = FeedSettings()) =
            PolicySnapshot.restore(90, 2, focus = focus, feeds = feeds)
        for (unsafe in listOf(
            imported(FocusState()), imported(state.edit(state.rules, state.untilUtcMs - 1)),
            imported(state.edit(listOf(quota))), imported(state.put(quota.copy(minutes = 7))),
            imported(state, FeedSettings(reels = false)),
            imported(FocusState(state.rules, mapOf(quota.target to Usage(20000, 1)), state.untilUtcMs)),
            imported(FocusState(state.rules, mapOf(quota.target to Usage(20001, 1)), state.untilUtcMs))
        )) assertThrows(IllegalArgumentException::class.java) { locked.importBackup(unsafe) }
        val stricter = locked.importBackup(imported(state.put(quota.copy(minutes = 4))))
        assertEquals(15L, stricter.generation)
        assertEquals(state.usage, stricter.focus.usage)
        assertTrue(stricter.focus.locked)
    }
}
