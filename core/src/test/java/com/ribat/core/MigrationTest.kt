// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.KeyGenerator

class MigrationTest {
    private val keys = (1L..4L).associateWith {
        GcmStateCodec(Edition("com.ribat.test"), KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
    }
    private fun restore(data: ByteArray?, vararg aliases: Long) =
        readLegacyPolicy(aliases.toList(), data) { g, bytes -> keys.getValue(g).open(bytes, g) }

    private val locked = PolicySnapshot.restore(1, 2, generation = 2,
        focus = FocusState(untilUtcMs = 555555, verifiedFloor = 111111))

    @Test fun legacyKillAfterKeygenKeepsAuthenticatedLock() {
        val bytes = keys.getValue(2).seal(locked, 1)
        val recovered = restore(bytes, 2, 3)!!
        assertEquals(2L, recovered.generation)
        assertEquals(555555L, recovered.focus.untilUtcMs)
        assertEquals(111111L, recovered.focus.verifiedFloor)
        assertThrows(IllegalArgumentException::class.java) { recovered.next(focus = FocusState()) }
    }

    @Test fun legacyKillAfterFileCommitUsesNewKey() {
        val bytes = keys.getValue(2).seal(locked, 1)
        assertEquals(2L, restore(bytes, 1, 2)!!.generation)
        assertThrows(IllegalStateException::class.java) { restore(bytes, 3) }
        assertThrows(IllegalStateException::class.java) { restore(bytes, 2, 4) }
        bytes[bytes.lastIndex]++
        assertThrows(javax.crypto.AEADBadTagException::class.java) { restore(bytes, 2, 3) }
    }

    @Test fun missingFileAllowedOnlyDuringInitialBootstrap() {
        assertNull(restore(null))
        assertNull(restore(null, 1))
        assertThrows(IllegalStateException::class.java) { restore(null, 2) }
        assertThrows(IllegalStateException::class.java) { restore(null, 1, 2) }
        assertThrows(IllegalArgumentException::class.java) { restore(byteArrayOf(), 1) }
    }

    @Test fun schemaOneCanMigrateWithStagedSuccessor() {
        val old = PolicySnapshot.restore(1, 1, terms = listOf("example"))
        val upgraded = restore(keys.getValue(1).seal(old, 0), 1, 2)!!.next()
        assertEquals(2, upgraded.schemaVersion)
        assertEquals(2L, upgraded.generation)
        assertEquals(old.terms, upgraded.terms)
    }
}
