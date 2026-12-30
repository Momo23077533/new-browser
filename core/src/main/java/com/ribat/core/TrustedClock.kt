// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

interface ClockSource {
    fun elapsedRealtime(): Long
    fun wallTime(): Long
    fun bootId(): Long
}

fun interface DateSource {
    fun fetch(endpoint: URL): Long?
}

class HttpDates(private val timeoutMs: Int = 3500) : DateSource {
    override fun fetch(endpoint: URL): Long? {
        require(endpoint.protocol == "https")
        val connection = endpoint.openConnection() as HttpURLConnection
        return try {
            connection.apply {
                instanceFollowRedirects = false
                requestMethod = "HEAD"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache, no-store")
            }
            val age = connection.getHeaderField("Age")
            if (connection.responseCode !in 200..299 || (age != null && age.trim() != "0")) null
            else connection.date.takeIf { it > 0 }
        } finally {
            connection.disconnect()
        }
    }
}

data class ClockAnchor(val utc: Long, val elapsed: Long, val boot: Long, val wall: Long)

interface TrustedClock {
    fun synchronize(previous: ClockAnchor?): ClockAnchor?
    fun now(anchor: ClockAnchor): Long?
}

/** Blocking sampling belongs on an I/O dispatcher. Wall time can invalidate but never advance UTC. */
class ConsensusClock(
    private val time: ClockSource,
    private val dates: DateSource,
    endpoints: List<URL>,
) : TrustedClock {
    private val origins = endpoints.distinctBy { it.host.lowercase() }

    init {
        require(origins.size >= 2 && origins.all { it.protocol == "https" && it.host.isNotEmpty() })
    }

    override fun synchronize(previous: ClockAnchor?): ClockAnchor? {
        val boot = time.bootId()
        if (boot < 0) return null
        val offsets = origins.mapNotNull { url ->
            val start = time.elapsedRealtime()
            val utc = try { dates.fetch(url) } catch (_: IOException) { null }
            val rtt = time.elapsedRealtime() - start
            if (utc == null || utc !in 1..253402300799999L || rtt !in 0..3000) null
            else utc - (start + rtt / 2)
        }.sorted()
        val window = offsets.indices.map { i ->
            offsets.drop(i).takeWhile { it - offsets[i] <= 2500L }
        }.maxByOrNull { it.size } ?: return null
        if (window.size <= origins.size / 2 || window.size < 2 || time.bootId() != boot) return null
        val elapsed = time.elapsedRealtime()
        val utc = elapsed + window[(window.size - 1) / 2]
        val floor = previous?.let {
            it.utc + if (it.boot == boot) (elapsed - it.elapsed).coerceAtLeast(0) else 0
        } ?: 0
        if (utc < floor - 2500L) return null
        return ClockAnchor(maxOf(utc, floor), elapsed, boot, time.wallTime())
    }

    override fun now(anchor: ClockAnchor): Long? {
        val delta = time.elapsedRealtime() - anchor.elapsed
        if (time.bootId() != anchor.boot || delta !in 0..86_400_000L) return null
        if (abs(time.wallTime() - anchor.wall - delta) > 5000) return null
        return anchor.utc + delta
    }
}

/** Invalidation is sticky until a new consensus sample arrives. Call on the foreground dispatcher. */
class VerifiedTime(private val clock: TrustedClock) {
    var anchor: ClockAnchor? = null
        private set
    private var last = 0L
    private var invalid = true

    fun accept(sample: ClockAnchor, floor: Long): Boolean {
        val current = clock.now(sample) ?: return false
        if (current < maxOf(last, floor)) return false
        anchor = sample
        last = current
        invalid = false
        return true
    }

    fun now(): Long? {
        if (invalid) return null
        val current = anchor?.let(clock::now)
        if (current == null || current < last) {
            invalid = true
            return null
        }
        last = current
        return current
    }
}
