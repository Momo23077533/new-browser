// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class StateTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val secret = key()
    private val edition = Edition("com.ribat.browser")
    private val codec = GcmStateCodec(edition, secret)
    private val policy = PolicySnapshot.restore(4, 1, listOf(SiteRule("*.example.org", "/test*")), listOf("A b"))
    private val bytes = codec.seal(policy, 3)

    @Test fun roundTripAndFreshNonces() {
        assertFalse(bytes.contentEquals(codec.seal(policy, 3)))
        val result = codec.open(bytes, 4)
        assertEquals(policy.rules, result.rules)
        assertEquals(policy.terms, result.terms)
        assertEquals(4, result.revision)
    }

    @Test fun editionAndKeyBoundaries() {
        val other = Edition("com.ribat.other")
        assertNotEquals(other.filename, edition.filename)
        assertNotEquals(other.keyPrefix, edition.keyPrefix)
        assertNotEquals(other.saltDomain, edition.saltDomain)
        assertThrows(java.security.GeneralSecurityException::class.java) {
            GcmStateCodec(other, secret).open(bytes, 0)
        }
        assertThrows(java.security.GeneralSecurityException::class.java) {
            GcmStateCodec(edition, key()).open(bytes, 0)
        }
    }

    @Test fun headerSaltNoncePayloadAndTagAreBound() {
        for (i in bytes.indices) {
            val bad = bytes.clone()
            bad[i] = (bad[i].toInt() xor 1).toByte()
            assertTrue("mutation at $i", runCatching { codec.open(bad, 0) }.isFailure)
        }
    }

    @Test fun rollbackReplayAndTruncationFail() {
        assertThrows(IllegalArgumentException::class.java) { codec.open(bytes, 5) }
        assertThrows(IllegalArgumentException::class.java) { codec.seal(policy, 4) }
        assertThrows(IllegalArgumentException::class.java) { codec.open(bytes.copyOf(22), 0) }
        assertEquals(5, codec.open(codec.seal(policy.next(), 4), 5).revision)
    }
}
