// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class VoicePolicyTest {
    private val old = PolicySnapshot.restore(4, 2, focus = FocusState(untilUtcMs = 90000, verifiedFloor = 1200))
    private val strict = old.next(voice = VoiceSettings(true, true))
    private val edition = Edition("com.ribat.test")
    private val codec = GcmStateCodec(edition, KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())

    @Test fun legacyKeepsExistingLockAndDefaultsToOff() {
        val migrated = codec.open(codec.seal(old, 3), 4).next()
        assertEquals(3, migrated.schemaVersion)
        assertEquals(VoiceSettings(), migrated.voice)
        assertEquals(90000L, migrated.focus.untilUtcMs)
        assertEquals(1200L, migrated.focus.verifiedFloor)
    }

    @Test fun downgradeOrEarlierImportCannotDisableIsolation() {
        assertThrows(IllegalArgumentException::class.java) { strict.next(voice = VoiceSettings()) }
        assertThrows(IllegalArgumentException::class.java) { strict.importBackup(old) }
        assertThrows(IllegalArgumentException::class.java) { strict.importBackup(old.next()) }
        val mono = strict.next(voice = VoiceSettings(true))
        assertTrue(mono.checkpoint(mono.focus, null).voice.enabled)
        assertFalse(mono.checkpoint(mono.focus, 90000).next(voice = VoiceSettings()).voice.enabled)
    }

    @Test fun schemaThreeAuthenticatedAndPortable() {
        val bytes = codec.seal(strict, 4)
        assertEquals(strict.voice, codec.open(bytes, 5).voice)
        bytes[3] = 2
        assertThrows(java.security.GeneralSecurityException::class.java) { codec.open(bytes, 5) }
        val backup = PortableBackup(edition)
        val pass = "backup passphrase".toCharArray()
        val imported = old.importBackup(backup.open(backup.export(strict, pass), pass))
        assertEquals(strict.voice, imported.voice)
        assertTrue(imported.focus.locked)
    }
}
