// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.io.IOException
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class ClockTest : ClockSource {
    private var ticks = 5000L
    private var wall = 80000L
    private var boot = 1L
    private val urls = listOf("a", "b", "c").map { URL("https://$it.example/") }
    override fun elapsedRealtime() = ticks
    override fun wallTime() = wall
    override fun bootId() = boot
    private fun advance(ms: Long) { ticks += ms; wall += ms }
    private fun clock(fetch: (URL) -> Long? = { ticks + 10000 }) =
        ConsensusClock(this, DateSource(fetch), urls)

    @Test fun consensusRejectsOutlierAndUsesMidpoint() {
        val clock = clock {
            advance(200)
            if (it == urls[0]) 900000 else ticks - 100 + 10000
        }
        val anchor = requireNotNull(clock.synchronize(null))
        assertEquals(15600L, anchor.utc)
        advance(60000)
        assertEquals(75600L, clock.now(anchor))
    }

    @Test fun timeoutAndMissingDateAreNotVotes() {
        assertNull(clock {
            when (it) {
                urls[0] -> throw IOException()
                urls[1] -> null
                else -> ticks
            }
        }.synchronize(null))
        assertNull(clock { advance(3001); ticks }.synchronize(null))
        assertNull(clock { (urls.indexOf(it) + 1) * 10000L }.synchronize(null))
    }

    @Test fun invalidAndDuplicateOrigins() {
        assertThrows(IllegalArgumentException::class.java) {
            ConsensusClock(this, DateSource { 1 }, listOf(urls.first(), URL("https://a.example/test")))
        }
        assertThrows(IllegalArgumentException::class.java) { HttpDates().fetch(URL("http://a.example")) }
    }

    @Test fun rebootAndWallTamperInvalidate() {
        val clock = clock()
        val sample = requireNotNull(clock.synchronize(null))
        wall += 6000
        assertNull(clock.now(sample))
        wall -= 6000
        boot++
        assertNull(clock.now(sample))
        assertNull(clock { 5000 }.synchronize(sample))
    }

    @Test fun rollbackExpiryAndMonotonicResync() {
        val clock = clock()
        val sample = requireNotNull(clock.synchronize(null))
        assertEquals(sample.utc, clock { sample.utc - 500 }.synchronize(sample)?.utc)
        ticks--
        assertNull(clock.now(sample))
        ticks++
        advance(86_400_001)
        assertNull(clock.now(sample))
    }
}
