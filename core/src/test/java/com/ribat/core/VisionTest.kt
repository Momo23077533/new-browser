// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class VisionTest {
    private val edition = Edition("com.ribat.browser")
    private val codec = GcmStateCodec(edition, KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
    private val locked = FocusState(untilUtcMs = 50000, verifiedFloor = 500)
    private val v3 = PolicySnapshot.restore(8, 3, focus = locked, voice = VoiceSettings(true))

    @Test fun migrateEachSchemaWithoutWeakeningAudioOrFocus() {
        for (original in listOf(PolicySnapshot.restore(8, 1), PolicySnapshot.restore(8, 2, focus = locked), v3)) {
            val next = codec.open(codec.seal(original, 7), 8).next()
            assertEquals(4, next.schemaVersion)
            assertEquals(original.focus.untilUtcMs, next.focus.untilUtcMs)
            assertEquals(original.voice, next.voice)
            assertEquals(VisionMode.OFF, next.vision)
        }
        assertThrows(IllegalArgumentException::class.java) { PolicySnapshot.restore(2, 3, vision = VisionMode.STRICT) }
        assertThrows(IllegalArgumentException::class.java) { VisionMode.decode(4) }
    }

    @Test fun expiryPublishesOnceAtExactlyTheNextGeneration() {
        val active = v3.next(vision = VisionMode.STRICT)
        val before = active.checkpoint(locked, 49999)
        assertEquals(active.revision, before.revision)
        val expired = before.checkpoint(before.focus, 50000)
        assertEquals(before.revision + 1, expired.revision)
        assertEquals(before.generation + 1, expired.generation)
        assertFalse(expired.focus.locked)
        assertEquals(VisionMode.STRICT, expired.vision)
        assertEquals(expired.revision, expired.checkpoint(expired.focus, 50001).revision)
    }

    @Test fun lockMatrixAndExpiry() {
        for (mode in VisionMode.entries) {
            val policy = v3.next(vision = mode)
            for (other in VisionMode.entries) {
                if (other.code < mode.code) {
                    assertThrows(IllegalArgumentException::class.java) { policy.next(vision = other) }
                    assertThrows(IllegalArgumentException::class.java) { policy.importBackup(v3.next(vision = other)) }
                } else assertEquals(other, policy.next(vision = other).vision)
            }
            assertEquals(mode, policy.checkpoint(locked, null).vision)
            assertEquals(VisionMode.OFF, policy.checkpoint(locked, 50000).next(vision = VisionMode.OFF).vision)
        }
    }

    @Test fun strictBackupRejectsDowngradeAndAuthenticatesSchema() {
        val policy = v3.next(vision = VisionMode.STRICT)
        val portable = PortableBackup(edition)
        val password = "ribat test password".toCharArray()
        val decoded = portable.open(portable.export(policy, password), password)
        assertEquals(VisionMode.STRICT, v3.importBackup(decoded).vision)
        assertThrows(IllegalArgumentException::class.java) { decoded.importBackup(v3) }
        val bytes = codec.seal(policy, 8)
        bytes[3] = 3
        assertThrows(java.security.GeneralSecurityException::class.java) { codec.open(bytes, 9) }
    }

    @Test fun threeLevelsUnknownAndMultipleFigures() {
        fun accepted(risk: Float, vararg male: Float, unknown: Boolean = false) =
            VisionMode.entries.drop(1).count { it.allow(VisionSignals(risk, male.toList(), unknown)) }
        assertEquals(3, accepted(.01f, .98f))
        assertEquals(2, accepted(.01f, .88f))
        assertEquals(1, accepted(.01f, .54f))
        assertEquals(0, accepted(.01f, .99f, .01f))
        assertEquals(2, accepted(.01f, unknown = true))
        assertEquals(2, accepted(.2f))
        assertEquals(1, accepted(.5f))
        assertEquals(0, accepted(.91f))
        assertEquals(0, accepted(Float.NaN))
        assertEquals(0, accepted(.01f, Float.NaN))
        assertFalse(VisionMode.STRICT.allow(null))
    }
}
